//! Names, folders and moving files. One side sends a batch, the other receives it; both directions use the same two
//! functions.
use crate::frame::{self, Frame, CHUNK};
use crate::id::b64;
use anyhow::{bail, Context, Result};
use ring::digest;
use serde_json::{json, Value};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncRead, AsyncWrite};

pub const PART: &str = ".linkwand-part";

/// Makes a name from the other device safe to create here: one plain file name, never a path, never a Windows device.
pub fn clean(name: &str) -> String {
    let last = name.rsplit(['/', '\\']).next().unwrap_or("");
    let mut s: String = last
        .chars()
        .map(|c| {
            if c.is_control()
                || "<>:\"|?*".contains(c)
                || ('\u{202a}'..='\u{202e}').contains(&c)
                || ('\u{2066}'..='\u{2069}').contains(&c)
            {
                '_'
            } else {
                c
            }
        })
        .collect();
    s = s.trim_end_matches(['.', ' ']).trim_start().to_string();
    let stem = s.split('.').next().unwrap_or("").trim_end().to_uppercase();
    let device = matches!(stem.as_str(), "CON" | "PRN" | "AUX" | "NUL" | "CONIN$" | "CONOUT$")
        || (stem.chars().count() == 4
            && (stem.starts_with("COM") || stem.starts_with("LPT"))
            && stem.chars().nth(3).is_some_and(|c| c.is_ascii_digit() || "¹²³".contains(c)));
    if s.is_empty() || device {
        s = format!("_{s}")
    }
    // Keep the ending when shortening: 200 characters leaves room for the folder.
    if s.chars().count() > 200 {
        let ext: String =
            s.rsplit_once('.').map(|(_, e)| e).filter(|e| e.len() < 12).map(|e| format!(".{e}")).unwrap_or_default();
        s = s.chars().take(200 - ext.chars().count()).collect::<String>() + &ext;
    }
    s
}

/// A path relative to the batch: folders are kept, every piece is cleaned, and it can't climb out.
pub fn clean_path(name: &str) -> PathBuf {
    name.split(['/', '\\'])
        .filter(|p| !p.is_empty() && *p != "." && *p != "..")
        .map(clean)
        .take(40)
        .collect::<PathBuf>()
}

/// `photo.jpg`, then `photo (2).jpg`: nothing is ever overwritten.
pub fn free_name(p: &Path) -> PathBuf {
    if !p.exists() {
        return p.into();
    }
    let stem = p.file_stem().unwrap_or_default().to_string_lossy().into_owned();
    let ext = p.extension().map(|e| format!(".{}", e.to_string_lossy())).unwrap_or_default();
    (2..).map(|n| p.with_file_name(format!("{stem} ({n}){ext}"))).find(|q| !q.exists()).unwrap()
}

pub fn millis(t: SystemTime) -> i64 {
    t.duration_since(UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0)
}

pub fn list(dir: &Path, hidden: bool) -> Result<Vec<Value>> {
    let mut v: Vec<(bool, String, Value)> = Vec::new();
    for e in std::fs::read_dir(dir).with_context(|| format!("can't open {}", dir.display()))?.flatten() {
        // Follows links, so a linked folder opens like a folder.
        let Ok(m) = std::fs::metadata(e.path()) else { continue };
        let name = e.file_name().to_string_lossy().into_owned();
        if name.ends_with(PART) || (!hidden && is_hidden(&name, &m)) {
            continue;
        }
        v.push((
            !m.is_dir(),
            name.to_lowercase(),
            json!({
                "n": name,
                "d": m.is_dir(),
                "s": m.len(),
                "m": m.modified().map(millis).unwrap_or(0)
            }),
        ));
    }
    v.sort_by(|a, b| (a.0, &a.1).cmp(&(b.0, &b.1)));
    Ok(v.into_iter().map(|x| x.2).collect())
}

#[cfg(windows)]
fn is_hidden(_: &str, m: &std::fs::Metadata) -> bool {
    use std::os::windows::fs::MetadataExt;
    m.file_attributes() & 0x6 != 0
}

#[cfg(not(windows))]
fn is_hidden(n: &str, _: &std::fs::Metadata) -> bool {
    n.starts_with('.')
}

/// What is on its way, readable from the window while it moves.
#[derive(Default)]
pub struct Progress {
    pub total: AtomicU64,
    pub done: AtomicU64,
    pub stop: AtomicBool,
    pub files: AtomicU64,
    pub file: std::sync::Mutex<String>,
    pub note: std::sync::Mutex<String>,
}

impl Progress {
    fn go(&self) -> Result<()> {
        if self.stop.load(Relaxed) {
            bail!("cancelled")
        }
        Ok(())
    }
}

pub struct Item {
    pub path: PathBuf,
    pub name: String,
    pub size: u64,
    pub mtime: i64,
}

/// Everything one batch carries: the files, the folders with nothing in them, and what has to stay behind.
#[derive(Default)]
pub struct Load {
    pub items: Vec<Item>,
    pub empty: Vec<String>,
    pub left: Vec<String>,
}

impl Load {
    pub fn is_empty(&self) -> bool {
        self.items.is_empty() && self.empty.is_empty()
    }

    /// Said on both sides, so nobody finds out later that something is missing.
    fn note(&self) -> String {
        left(&self.left)
    }
}

fn left(l: &[String]) -> String {
    match l.len() {
        0 => String::new(),
        1 => format!("{} stayed behind: it is a link or can't be read", l[0]),
        n => format!(
            "{n} things stayed behind, because they are links or can't be read: {}{}",
            l[..n.min(3)].join(", "),
            if n > 3 { format!(" and {} more", n - 3) } else { String::new() }
        ),
    }
}

/// Files and whole folders as one flat list. Links inside are skipped, so a loop can't trap it.
pub fn gather(paths: &[PathBuf]) -> Result<Load> {
    let mut out = Load::default();
    fn add(p: &Path, name: String, out: &mut Load) -> Result<()> {
        let m = std::fs::metadata(p).with_context(|| format!("can't read {}", p.display()))?;
        if m.is_dir() {
            let mut any = false;
            for e in std::fs::read_dir(p)?.flatten() {
                any = true;
                let inside = format!("{name}/{}", e.file_name().to_string_lossy());
                if e.file_type().map(|t| t.is_symlink()).unwrap_or(true) {
                    out.left.push(inside);
                    continue;
                }
                let n = (out.items.len(), out.empty.len());
                if let Err(x) = add(&e.path(), inside.clone(), out) {
                    if out.items.len() > 100_000 {
                        return Err(x);
                    }
                    if (out.items.len(), out.empty.len()) == n {
                        out.left.push(inside)
                    }
                }
            }
            if !any && out.empty.len() < 5000 {
                out.empty.push(name)
            }
        } else {
            out.items.push(Item { path: p.into(), name, size: m.len(), mtime: m.modified().map(millis).unwrap_or(0) })
        }
        if out.items.len() > 100_000 {
            bail!("more than 100,000 files at once")
        }
        Ok(())
    }
    for p in paths {
        add(p, p.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_else(|| "drive".into()), &mut out)?
    }
    Ok(out)
}

pub async fn send<S: AsyncRead + AsyncWrite + Unpin>(s: &mut S, load: &Load, p: &Progress) -> Result<()> {
    let items = &load.items;
    let mut gone: Vec<String> = vec![];
    p.total.store(items.iter().map(|i| i.size).sum(), Relaxed);
    p.done.store(0, Relaxed);
    p.files.store(0, Relaxed);
    frame::write(
        s,
        &Frame::msg(json!({
            "t": "batch",
            "n": items.len(),
            "size": p.total.load(Relaxed),
            "dirs": load.empty,
            "left": load.note()
        })),
    )
    .await?;
    // An app from before this says nothing about files that vanish on the way, so there the batch stops, as it always
    // did.
    let head = reply(s).await?;
    let knows = head["gone"] == true;
    let said = |more: &[String]| {
        let mut l = load.left.clone();
        l.extend_from_slice(more);
        [head["note"].as_str().unwrap_or("").chars().take(400).collect::<String>(), left(&l)]
            .into_iter()
            .filter(|t| !t.is_empty())
            .collect::<Vec<_>>()
            .join(". ")
    };
    *p.note.lock().unwrap() = said(&[]);
    for i in items {
        p.go()?;
        *p.file.lock().unwrap() = i.name.clone();
        let mut f = match std::fs::File::open(&i.path) {
            Ok(f) => f,
            Err(_) if knows && items.len() > 1 => {
                frame::write(s, &Frame::msg(json!({"t": "file", "gone": true, "name": i.name, "size": i.size})))
                    .await?;
                reply(s).await?;
                gone.push(i.name.clone());
                *p.note.lock().unwrap() = said(&gone);
                p.done.fetch_add(i.size, Relaxed);
                continue;
            }
            Err(e) => return Err(e).with_context(|| format!("can't open {}", i.name)),
        };
        frame::write(s, &Frame::msg(json!({"t": "file", "name": i.name, "size": i.size, "mtime": i.mtime}))).await?;
        let r = reply(s).await?;
        if r["skip"] == true {
            p.done.fetch_add(i.size, Relaxed);
            p.files.fetch_add(1, Relaxed);
            continue;
        }
        let have = r["have"].as_u64().unwrap_or(0).min(i.size);
        // The digest covers the whole file, also the part the other side kept from an earlier try.
        let mut d = digest::Context::new(&digest::SHA256);
        let mut buf = vec![0u8; CHUNK];
        let mut at = 0u64;
        while at < i.size {
            p.go()?;
            let want = CHUNK.min((if at < have { have } else { i.size } - at) as usize);
            let n = f.read(&mut buf[..want])?;
            if n == 0 {
                bail!("{} got shorter while it was being sent", i.name)
            }
            d.update(&buf[..n]);
            at += n as u64;
            if at > have {
                frame::write(s, &Frame::Chunk(buf[..n].to_vec())).await?
            }
            p.done.fetch_add(n as u64, Relaxed);
        }
        frame::write(s, &Frame::msg(json!({"t": "end", "sha": b64(d.finish().as_ref())}))).await?;
        reply(s).await?;
        p.files.fetch_add(1, Relaxed);
    }
    Ok(())
}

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
static BUSY: std::sync::Mutex<std::collections::BTreeSet<PathBuf>> =
    std::sync::Mutex::new(std::collections::BTreeSet::new());
struct Half(PathBuf);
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
static NAMING: std::sync::Mutex<()> = std::sync::Mutex::new(());

/// Where things go: files and folders in one, loose photos and videos in another when there is one.
/// The note says what couldn't be used; the other side hears it too.
pub struct Into {
    pub files: PathBuf,
    pub photos: Option<PathBuf>,
    pub note: String,
}

impl Into {
    pub fn all(d: &Path) -> Into {
        Into { files: d.into(), photos: None, note: String::new() }
    }
}

/// Is this a photo or a video, going by its name?
pub fn media(n: &str) -> bool {
    let e = n.rsplit_once('.').map(|x| x.1.to_ascii_lowercase()).unwrap_or_default();
    matches!(
        e.as_str(),
        "jpg"
            | "jpeg"
            | "png"
            | "gif"
            | "webp"
            | "heic"
            | "heif"
            | "avif"
            | "bmp"
            | "tif"
            | "tiff"
            | "dng"
            | "raw"
            | "mp4"
            | "m4v"
            | "mov"
            | "mkv"
            | "webm"
            | "avi"
            | "3gp"
            | "3gpp"
    )
}

/// Can files be made in here? The only sure way to know is to make one.
pub fn writable(d: &Path) -> bool {
    if !d.is_dir() {
        return false;
    }
    let t = d.join(format!(
        ".{:x}{PART}",
        std::time::SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0)
    ));
    let ok = std::fs::OpenOptions::new().write(true).create_new(true).open(&t).is_ok();
    if ok {
        let _ = std::fs::remove_file(&t);
    }
    ok
}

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
        // Many gigabytes take a while to read again, so it happens aside and the link goes on meanwhile.
        if have > 0 {
            (f, d) = tokio::task::spawn_blocking(move || -> Result<_> {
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
            .await??
        }
        frame::write(s, &Frame::msg(json!({"have": have}))).await?;
        p.done.fetch_add(have, Relaxed);
        let mut at = have;
        let sha;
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
                    sha = v["sha"].as_str().unwrap_or("").to_string();
                    break;
                }
                Frame::Msg(v, _) if v["err"].is_string() => bail!("{}", v["err"].as_str().unwrap_or("")),
                _ => bail!("not a piece of a file"),
            }
        }
        if at != size || sha != b64(d.finish().as_ref()) {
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

/// The folder a batch puts its own folder `first` in: a new name once when there is one like it already, then always
/// the same.
fn root(roots: &mut Vec<(String, PathBuf)>, dir: &Path, first: String) -> Result<PathBuf> {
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

pub async fn message<S: AsyncRead + Unpin>(s: &mut S) -> Result<Value> {
    match frame::read(s).await? {
        Frame::Msg(v, _) => Ok(v),
        _ => bail!("expected a message"),
    }
}

async fn reply<S: AsyncRead + Unpin>(s: &mut S) -> Result<Value> {
    let v = message(s).await?;
    if let Some(e) = v["err"].as_str() {
        bail!("{e}")
    }
    Ok(v)
}

/// Free bytes where this folder lives, if the system says.
#[cfg(windows)]
fn room(dir: &Path) -> Option<u64> {
    use std::os::windows::ffi::OsStrExt;
    #[link(name = "kernel32")]
    extern "system" {
        fn GetDiskFreeSpaceExW(p: *const u16, free: *mut u64, total: *mut u64, all: *mut u64) -> i32;
    }
    let w: Vec<u16> = dir.as_os_str().encode_wide().chain([0]).collect();
    let mut f = 0u64;
    (unsafe { GetDiskFreeSpaceExW(w.as_ptr(), &mut f, std::ptr::null_mut(), std::ptr::null_mut()) } != 0).then_some(f)
}

#[cfg(not(windows))]
fn room(_: &Path) -> Option<u64> {
    None
}

/// Was it the link that failed, so that trying again makes sense?
/// Something went wrong on the way. The next try starts that file over.
pub const DAMAGED: &str = "arrived damaged";

/// Programs, scripts and documents that can run something get the mark Windows puts on downloads, so it asks before it
/// starts one.
pub fn runs(n: &str) -> bool {
    let e = n.rsplit_once('.').map(|x| x.1.to_ascii_lowercase()).unwrap_or_default();
    matches!(
        e.as_str(),
        "exe"
            | "msi"
            | "msix"
            | "appx"
            | "msixbundle"
            | "appinstaller"
            | "bat"
            | "cmd"
            | "com"
            | "scr"
            | "pif"
            | "cpl"
            | "ps1"
            | "psm1"
            | "vbs"
            | "vbe"
            | "js"
            | "jse"
            | "wsf"
            | "wsh"
            | "hta"
            | "lnk"
            | "url"
            | "reg"
            | "inf"
            | "jar"
            | "chm"
            | "iso"
            | "img"
            | "vhd"
            | "vhdx"
            | "docm"
            | "dotm"
            | "xlsm"
            | "xltm"
            | "xlam"
            | "xll"
            | "pptm"
            | "ppsm"
            | "ppam"
            | "zip"
            | "7z"
            | "rar"
    )
}

#[cfg(windows)]
fn from_outside(p: &Path, name: &Path) {
    if runs(&name.to_string_lossy()) {
        let mut s = p.as_os_str().to_owned();
        s.push(":Zone.Identifier");
        let _ = std::fs::write(s, "[ZoneTransfer]\r\nZoneId=3\r\n");
    }
}

#[cfg(not(windows))]
fn from_outside(_: &Path, _: &Path) {}

/// Halves that nobody came back for, a week old or more. Looks in the folder and one below, where they are made.
pub fn tidy(dir: &Path, deep: u8) {
    for e in std::fs::read_dir(dir).into_iter().flatten().flatten() {
        let Ok(m) = e.metadata() else { continue };
        let old = m.modified().is_ok_and(|t| t.elapsed().is_ok_and(|a| a > Duration::from_secs(7 * 86400)));
        if m.is_dir() {
            if deep > 0 {
                tidy(&e.path(), deep - 1)
            }
        } else if old && e.file_name().to_string_lossy().ends_with(PART) {
            let _ = std::fs::remove_file(e.path());
        }
    }
}

/// Did the way to the other side break? Then trying again helps.
pub fn link_broke(e: &anyhow::Error) -> bool {
    use std::io::ErrorKind::*;
    e.chain().any(|c| {
        c.downcast_ref::<std::io::Error>().is_some_and(|i| {
            matches!(
                i.kind(),
                UnexpectedEof
                    | ConnectionReset
                    | ConnectionAborted
                    | BrokenPipe
                    | TimedOut
                    | NotConnected
                    | ConnectionRefused
                    | HostUnreachable
                    | NetworkUnreachable
                    | NetworkDown
            )
        })
    }) || e.to_string().contains("link closed")
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn names_from_outside_are_tamed() {
        for (a, b) in [
            ("a.txt", "a.txt"),
            ("../../etc/passwd", "passwd"),
            ("C:\\Windows\\x.dll", "x.dll"),
            ("con", "_con"),
            ("NUL.txt", "_NUL.txt"),
            ("COM1", "_COM1"),
            ("com10", "com10"),
            ("a:b?.jpg", "a_b_.jpg"),
            ("x. . ", "x"),
            ("", "_"),
            ("..", "_"),
            ("inv\u{202e}gpj.exe", "inv_gpj.exe"),
            ("日本.png", "日本.png"),
        ] {
            assert_eq!(clean(a), b, "{a}");
        }
        assert!(clean(&("x".repeat(400) + ".jpeg")).ends_with(".jpeg"));
        assert_eq!(clean(&"é".repeat(400)).chars().count(), 200);
        assert_eq!(clean_path("a/../../b\\c.txt"), PathBuf::from("a").join("b").join("c.txt"));
        assert_eq!(clean_path("/etc/x"), PathBuf::from("etc").join("x"));
    }

    #[tokio::test]
    async fn batch_folders_resume_and_damage() {
        let a = tempfile::tempdir().unwrap();
        let b = tempfile::tempdir().unwrap();
        let ib = Into::all(b.path());
        std::fs::create_dir_all(a.path().join("trip/day 1")).unwrap();
        let big: Vec<u8> = (0..3_000_000u32).map(|i| (i * 7 % 251) as u8).collect();
        std::fs::write(a.path().join("trip/day 1/big.bin"), &big).unwrap();
        std::fs::write(a.path().join("trip/none.txt"), b"").unwrap();
        std::fs::write(a.path().join("one.txt"), b"one").unwrap();
        std::fs::write(b.path().join("one.txt"), b"mine").unwrap();
        std::fs::create_dir(b.path().join("trip")).unwrap();
        let items = gather(&[a.path().join("trip"), a.path().join("one.txt")]).unwrap();
        assert_eq!(items.items.len(), 3);
        let mut m = Memo::default();
        let (mut x, mut y) = tokio::io::duplex(1 << 20);
        let (p, q) = (Progress::default(), Progress::default());
        let (s, r) = tokio::join!(send(&mut x, &items, &p), receive(&mut y, &ib, &q, &mut m));
        s.unwrap();
        let r = r.unwrap();
        assert_eq!(r.len(), 3);
        assert_eq!(std::fs::read(b.path().join("trip (2)/day 1/big.bin")).unwrap(), big);
        assert_eq!(std::fs::read(b.path().join("one.txt")).unwrap(), b"mine");
        assert_eq!(std::fs::read(b.path().join("one (2).txt")).unwrap(), b"one");
        assert_eq!(p.done.load(Relaxed), p.total.load(Relaxed));
        assert_eq!(q.done.load(Relaxed), 3_000_003);

        // The link breaks half way; the second try sends only the rest.
        let mut m = Memo::default();
        let c = tempfile::tempdir().unwrap();
        let one = gather(&[a.path().join("trip/day 1/big.bin")]).unwrap();
        let ic = Into::all(c.path());
        let (mut x, mut y) = tokio::io::duplex(1 << 16);
        let (p, q) = (Progress::default(), Progress::default());
        {
            let s = send(&mut x, &one, &p);
            let r = receive(&mut y, &ic, &q, &mut m);
            tokio::pin!(s, r);
            loop {
                tokio::select! {
                    biased;
                    _ = &mut s => panic!(),
                    _ = &mut r => panic!(),
                    _ = tokio::time::sleep(Duration::from_micros(10)) => if q.done.load(Relaxed) > 1_000_000 { break },
                }
            }
        }
        drop((x, y));
        assert!(!c.path().join("big.bin").exists());
        let (mut x, mut y) = tokio::io::duplex(1 << 20);
        let (p2, q2) = (Progress::default(), Progress::default());
        let (s, r) = tokio::join!(send(&mut x, &one, &p2), receive(&mut y, &ic, &q2, &mut m));
        s.unwrap();
        r.unwrap();
        assert_eq!(std::fs::read(c.path().join("big.bin")).unwrap(), big);
        assert_eq!(std::fs::read_dir(c.path()).unwrap().count(), 1);

        // A spoiled half is noticed and thrown away.
        let mut m = Memo::default();
        let part = c.path().join(format!("big.bin.{:x}{:x}{PART}", one.items[0].size, one.items[0].mtime));
        std::fs::write(&part, vec![0u8; 500_000]).unwrap();
        let (mut x, mut y) = tokio::io::duplex(1 << 20);
        let (s, r) = tokio::join!(
            async {
                let r = send(&mut x, &one, &p2).await;
                drop(x);
                r
            },
            async {
                let r = receive(&mut y, &ic, &q2, &mut m).await;
                drop(y);
                r
            }
        );
        assert!(s.is_err() && r.is_err());
        assert!(!part.exists());
    }

    #[tokio::test]
    async fn empty_folders_odd_names_and_what_stays_behind() {
        let a = tempfile::tempdir().unwrap();
        let b = tempfile::tempdir().unwrap();
        let box_ = a.path().join("box");
        let long = "l".repeat(150) + ".txt";
        std::fs::create_dir_all(box_.join("in/deeper/nothing")).unwrap();
        std::fs::create_dir_all(box_.join("void")).unwrap();
        std::fs::create_dir_all(a.path().join("alone")).unwrap();
        std::fs::create_dir(b.path().join("alone")).unwrap();
        for n in ["LICENSE", "naïve 日本 🙂.txt", "a & b (1) #% 'q'.tar.gz", ".hidden", &long] {
            std::fs::write(box_.join("in").join(n), n).unwrap();
        }
        std::fs::write(box_.join("goes.txt"), "x").unwrap();
        #[cfg(unix)]
        std::os::unix::fs::symlink(a.path(), box_.join("loop")).unwrap();
        let l = gather(&[box_.clone(), a.path().join("alone")]).unwrap();
        assert_eq!(l.items.len(), 6);
        assert_eq!(l.empty.len(), 3);
        if cfg!(unix) {
            assert_eq!(l.left, ["box/loop"])
        }
        std::fs::remove_file(box_.join("goes.txt")).unwrap(); // vanishes after the list was made
        let mut m = Memo::default();
        let ib = Into::all(b.path());
        let (mut x, mut y) = tokio::io::duplex(1 << 20);
        let (p, q) = (Progress::default(), Progress::default());
        let (s, r) = tokio::join!(send(&mut x, &l, &p), receive(&mut y, &ib, &q, &mut m));
        s.unwrap();
        assert_eq!(r.unwrap().len(), 5);
        for d in ["box/in/deeper/nothing", "box/void", "alone (2)"] {
            assert!(b.path().join(d).is_dir(), "{d}");
        }
        for n in ["LICENSE", "naïve 日本 🙂.txt", "a & b (1) #% 'q'.tar.gz", ".hidden", &long] {
            assert_eq!(std::fs::read_to_string(b.path().join("box/in").join(n)).unwrap(), n);
        }
        for n in [&p, &q] {
            let n = n.note.lock().unwrap().clone();
            assert!(n.contains("box/goes.txt"), "{n}");
            if cfg!(unix) {
                assert!(n.contains("box/loop"), "{n}")
            }
        }
        // Only a folder with nothing in it: it arrives, and it's what the PC can show afterwards.
        let l = gather(&[a.path().join("alone")]).unwrap();
        let mut m = Memo::default();
        let (mut x, mut y) = tokio::io::duplex(1 << 20);
        let (s, r) = tokio::join!(send(&mut x, &l, &p), receive(&mut y, &ib, &q, &mut m));
        s.unwrap();
        assert_eq!(r.unwrap(), [b.path().join("alone (3)")]);
    }
}
