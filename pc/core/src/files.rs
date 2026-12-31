//! Names, folders and moving files. One side sends a batch, the other receives it; both directions use the same two
//! functions.
mod names;
mod receive;
mod send;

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

pub use names::{clean, clean_path, free_name, runs, PART};
pub use receive::{message, receive, Memo, DAMAGED};
pub use send::send;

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

#[cfg(not(windows))]
fn room(_: &Path) -> Option<u64> {
    None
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
mod tests;
