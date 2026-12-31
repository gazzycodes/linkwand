//! The receiving side of a transfer: every file goes to a name of its own until all of it has arrived and is right.
use super::send::reply;
use super::*;

/// What a batch already finished, kept between tries so a broken link never starts it over.
#[derive(Default)]
pub struct Memo {
    roots: Vec<(String, PathBuf)>,
    got: std::collections::BTreeMap<u64, PathBuf>,
    half: Option<PathBuf>,
}

impl Memo {
    /// Nobody goes on with this batch: what came of the last file goes.
    pub fn sweep(&mut self) {
        if let Some(p) = self.half.take() {
            let _ = std::fs::remove_file(p);
        }
    }
}

/// Half files that are being written right now. The same file sent twice at once must not end up in one.
pub(super) static BUSY: std::sync::Mutex<std::collections::BTreeSet<PathBuf>> =
    std::sync::Mutex::new(std::collections::BTreeSet::new());

pub(super) struct Half(PathBuf);

impl Half {
    fn take(to: &Path, size: u64, mtime: i64) -> Half {
        let mut b = BUSY.lock().unwrap();
        let n = to.file_name().unwrap_or_default().to_string_lossy().into_owned();
        let p = (1..)
            .map(|k| {
                to.with_file_name(if k == 1 {
                    format!("{n}.{size:x}{mtime:x}{PART}")
                } else {
                    format!("{n}.{size:x}{mtime:x}.{k}{PART}")
                })
            })
            .find(|p| !b.contains(p))
            .unwrap();
        b.insert(p.clone());
        Half(p)
    }
}

impl Drop for Half {
    fn drop(&mut self) {
        BUSY.lock().unwrap().remove(&self.0);
    }
}

/// Finding a free name and taking it is one step, or two batches could pick the same.
pub(super) static NAMING: std::sync::Mutex<()> = std::sync::Mutex::new(());

pub async fn receive<S: AsyncRead + AsyncWrite + Unpin>(
    s: &mut S,
    into: &Into,
    p: &Progress,
    memo: &mut Memo,
) -> Result<Vec<PathBuf>> {
    let head = message(s).await?;
    if head["t"] != "batch" {
        bail!("expected a batch")
    }
    let n = head["n"].as_u64().unwrap_or(0);
    p.total.store(head["size"].as_u64().unwrap_or(0), Relaxed);
    p.done.store(0, Relaxed);
    p.files.store(0, Relaxed);
    let short = |d: &Path, n: u64| room(d).is_some_and(|r| r < n + (50 << 20));
    let all = p.total.load(Relaxed);
    if short(&into.files, all) && into.photos.as_ref().is_none_or(|d| short(d, all)) {
        let e = "Not enough space on the PC";
        frame::write(s, &Frame::msg(json!({"err": e}))).await?;
        bail!(e)
    }
    *p.note.lock().unwrap() = into.note.clone();
    frame::write(s, &Frame::msg(json!({"ok": true, "note": into.note, "gone": true}))).await?;
    let roots = &mut memo.roots;
    let mut missing: Vec<String> = vec![];
    let behind: String = head["left"].as_str().unwrap_or("").chars().take(400).collect();
    let tell = |missing: &[String]| {
        *p.note.lock().unwrap() = [into.note.clone(), behind.clone(), left(missing)]
            .into_iter()
            .filter(|t| !t.is_empty())
            .collect::<Vec<_>>()
            .join(". ")
    };
    tell(&[]);
    for k in 0..n {
        let h = reply(s).await?;
        p.go()?;
        let size = h["size"].as_u64().context("no size")?;
        let mtime = h["mtime"].as_i64().unwrap_or(0);
        if memo.got.contains_key(&k) {
            frame::write(s, &Frame::msg(json!({"skip": true}))).await?;
            p.done.fetch_add(size, Relaxed);
            p.files.fetch_add(1, Relaxed);
            continue;
        }
        if h["gone"] == true {
            missing.push(h["name"].as_str().unwrap_or("").chars().take(200).collect());
            tell(&missing);
            p.done.fetch_add(size, Relaxed);
            frame::write(s, &Frame::msg(json!({"ok": true}))).await?;
            continue;
        }
        let rel = clean_path(h["name"].as_str().unwrap_or(""));
        if rel.as_os_str().is_empty() {
            bail!("a file without a name")
        }
        *p.file.lock().unwrap() = rel.to_string_lossy().into_owned();
        // A folder that already exists gets a new name once per batch, so two folders never get mixed.
        let mut parts = rel.components();
        let first = parts.next().unwrap().as_os_str().to_string_lossy().into_owned();
        let rest = parts.as_path().to_path_buf();
        let dir: &Path = match &into.photos {
            Some(d) if rest.as_os_str().is_empty() && media(&first) => d,
            _ => &into.files,
        };
        if into.photos.is_some() && short(dir, size) {
            let e = "Not enough space on the PC";
            frame::write(s, &Frame::msg(json!({"err": e}))).await?;
            bail!(e)
        }
        let to = if rest.as_os_str().is_empty() { dir.join(&first) } else { root(roots, dir, first)?.join(rest) };
        if let Some(d) = to.parent() {
            std::fs::create_dir_all(d)?
        }
        let half = Half::take(&to, size, mtime);
        let part = &half.0;
        let mut f = std::fs::OpenOptions::new()
            .create(true)
            .read(true)
            .append(true)
            .open(part)
            .with_context(|| format!("can't write in {}", dir.display()))?;
        memo.half = Some(part.clone());
        let mut have = f.metadata()?.len();
        if have > size {
            f.set_len(0)?;
            have = 0
        }
        let mut d = digest::Context::new(&digest::SHA256);
        if have > 0 {
            (f, d) = read_again(f, d).await?
        }
        frame::write(s, &Frame::msg(json!({"have": have}))).await?;
        p.done.fetch_add(have, Relaxed);
        let whole = take_in(s, &mut f, &mut d, have, size, p).await? == b64(d.finish().as_ref());
        if !whole {
            drop(f);
            memo.sweep();
            bail!("{} {DAMAGED}", to.display())
        }
        from_outside(part, &to);
        if mtime > 0 {
            let _ = f.set_modified(UNIX_EPOCH + Duration::from_millis(mtime as u64));
        }
        drop(f);
        let to = {
            let _one = NAMING.lock().unwrap();
            let to = free_name(&to);
            std::fs::rename(part, &to)?;
            to
        };
        memo.half = None;
        // On record before the answer: if the answer gets lost, the next try skips it instead of making a second copy.
        memo.got.insert(k, to);
        p.files.fetch_add(1, Relaxed);
        frame::write(s, &Frame::msg(json!({"ok": true}))).await?;
    }
    // Folders with nothing in them come last, next to what they belong to.
    for d in head["dirs"].as_array().into_iter().flatten().take(5000).filter_map(|d| d.as_str()) {
        let rel = clean_path(d);
        let mut parts = rel.components();
        let Some(first) = parts.next() else { continue };
        std::fs::create_dir_all(
            root(roots, &into.files, first.as_os_str().to_string_lossy().into_owned())?.join(parts.as_path()),
        )?;
    }
    Ok(if memo.got.is_empty() {
        memo.roots.iter().map(|r| r.1.clone()).collect()
    } else {
        memo.got.values().cloned().collect()
    })
}

/// What an earlier try already brought, for the sum over the whole file. Many gigabytes take a while to read again, so it
/// happens aside and the link goes on meanwhile.
async fn read_again(mut f: std::fs::File, mut d: digest::Context) -> Result<(std::fs::File, digest::Context)> {
    tokio::task::spawn_blocking(move || {
        f.seek(SeekFrom::Start(0))?;
        let mut b = vec![0u8; CHUNK];
        loop {
            let n = f.read(&mut b)?;
            if n == 0 {
                break;
            }
            d.update(&b[..n])
        }
        Ok((f, d))
    })
    .await?
}

/// Writes down the rest of one file, piece by piece. Gives the sum the other side says it has to have, or nothing when it
/// ended too early.
async fn take_in<S: AsyncRead + Unpin>(
    s: &mut S,
    f: &mut std::fs::File,
    d: &mut digest::Context,
    have: u64,
    size: u64,
    p: &Progress,
) -> Result<String> {
    let mut at = have;
    loop {
        match frame::read(s).await? {
            Frame::Chunk(b) => {
                p.go()?;
                at += b.len() as u64;
                if at > size {
                    bail!("more than it said")
                }
                f.write_all(&b)?;
                d.update(&b);
                p.done.fetch_add(b.len() as u64, Relaxed);
            }
            Frame::Msg(v, _) if v["t"] == "end" => {
                let sum = v["sha"].as_str().unwrap_or("");
                return Ok(if at == size { sum.to_string() } else { String::new() });
            }
            Frame::Msg(v, _) if v["err"].is_string() => bail!("{}", v["err"].as_str().unwrap_or("")),
            _ => bail!("not a piece of a file"),
        }
    }
}

/// The folder a batch puts its own folder `first` in: a new name once when there is one like it already, then always
/// the same.
pub(super) fn root(roots: &mut Vec<(String, PathBuf)>, dir: &Path, first: String) -> Result<PathBuf> {
    Ok(match roots.iter().find(|r| r.0 == first) {
        Some(r) => r.1.clone(),
        None => {
            let _one = NAMING.lock().unwrap();
            let r = free_name(&dir.join(&first));
            std::fs::create_dir_all(&r)?;
            roots.push((first, r.clone()));
            r
        }
    })
}

/// Free bytes where this folder lives, if the system says.
#[cfg(windows)]
pub(super) fn room(dir: &Path) -> Option<u64> {
    use std::os::windows::ffi::OsStrExt;
    #[link(name = "kernel32")]
    extern "system" {
        fn GetDiskFreeSpaceExW(p: *const u16, free: *mut u64, total: *mut u64, all: *mut u64) -> i32;
    }
    let w: Vec<u16> = dir.as_os_str().encode_wide().chain([0]).collect();
    let mut f = 0u64;
    (unsafe { GetDiskFreeSpaceExW(w.as_ptr(), &mut f, std::ptr::null_mut(), std::ptr::null_mut()) } != 0).then_some(f)
}

pub async fn message<S: AsyncRead + Unpin>(s: &mut S) -> Result<Value> {
    match frame::read(s).await? {
        Frame::Msg(v, _) => Ok(v),
        _ => bail!("expected a message"),
    }
}

/// Something went wrong on the way. The next try starts that file over.
pub const DAMAGED: &str = "arrived damaged";
