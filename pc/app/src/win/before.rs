//! Until version 0.18 LinkWand was called Sidekick. What that one knew (this PC's keys, its phones, its settings, the
//! webcam's looks) comes along, and it's taken off this PC only once LinkWand really runs with all of it. If anything
//! goes wrong before that, it's started again as if nothing had happened.
use super::{setup, shell};
use anyhow::{bail, Context, Result};
use serde_json::Value;
use std::{
    path::{Path, PathBuf},
    time::Duration,
};
use windows::core::{w, PCWSTR};
use windows::Win32::System::Registry::*;

const RUN: PCWSTR = w!("Software\\Microsoft\\Windows\\CurrentVersion\\Run");
const GONE: PCWSTR = w!("Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\Sidekick");
const TOASTS: PCWSTR = w!("Software\\Classes\\AppUserModelId\\com.uruj.sidekick");

fn local() -> Option<PathBuf> {
    shell::known("local")
}

fn data() -> Option<PathBuf> {
    // A test with a folder of its own never touches what is really on this PC, unless it names a folder for this too.
    match (std::env::var_os("LINKWAND_BEFORE"), std::env::var_os("LINKWAND_DATA")) {
        (Some(d), _) => Some(d.into()),
        (None, Some(_)) => None,
        _ => Some(local()?.join("Sidekick")),
    }
}

fn program() -> Option<PathBuf> {
    Some(local()?.join("Programs").join("Sidekick").join("Sidekick.exe"))
}

fn read(file: &Path) -> Option<Value> {
    serde_json::from_slice(&std::fs::read(file).ok()?).ok()
}

/// This PC's own proof of who it is. Without the same one no phone would know it again.
fn cert(v: &Value) -> Option<&str> {
    v["cert"].as_str().filter(|c| !c.is_empty())
}

/// Asks the old one to close, if it runs, and waits until it has. True when it did run.
fn quit(data: &Path) -> bool {
    let pipe = crate::app::pipe_of("sidekick", data);
    if !crate::app::tell(&pipe, &serde_json::json!({"quit": true})) {
        return false;
    }
    for _ in 0..40 {
        std::thread::sleep(Duration::from_millis(150));
        // Only a look: opening it would count as a caller.
        if !std::fs::read_dir(r"\\.\pipe\")
            .is_ok_and(|mut l| l.any(|p| p.is_ok_and(|p| pipe.ends_with(&*p.file_name().to_string_lossy()))))
        {
            break;
        }
    }
    std::thread::sleep(Duration::from_millis(300));
    true
}

fn copy(from: &Path, to: &Path) -> Result<()> {
    std::fs::create_dir_all(to)?;
    for f in std::fs::read_dir(from)? {
        let (f, to) = (f?, to.to_path_buf());
        let to = to.join(f.file_name());
        if f.file_type()?.is_dir() {
            copy(&f.path(), &to)?
        } else {
            std::fs::copy(f.path(), &to).with_context(|| format!("can't copy {}", f.path().display()))?;
        }
    }
    Ok(())
}

/// Brings over what the old one knew. Does nothing when there was none, or when this one has settings already.
/// The settings themselves are written last and in one go, so half a move never counts.
pub fn adopt() -> Result<()> {
    let to = setup::data();
    let Some(from) = data().filter(|d| d.join("sidekick.json").is_file()) else { return Ok(()) };
    if to.join("linkwand.json").exists() {
        return Ok(());
    }
    let ran = quit(&from);
    let moved = (|| {
        // Unreadable or without keys: nothing any phone would know, so this one starts afresh and leaves that alone.
        let Some(mut v) = read(&from.join("sidekick.json")).filter(|v| cert(v).is_some()) else { return Ok(()) };
        // A new LinkWand starts green, Sidekick was blue. Whoever comes from there keeps what they see, picked or not.
        if (v["settings"].is_object() || v["settings"].is_null())
            && v["settings"]["theme"].as_str().is_none_or(str::is_empty)
        {
            v["settings"]["theme"] = "aurora".into();
        }
        std::fs::create_dir_all(&to)?;
        if from.join("studio").is_dir() {
            let half = to.join("studio.half");
            let _ = std::fs::remove_dir_all(&half);
            copy(&from.join("studio"), &half)?;
            let _ = std::fs::remove_dir_all(to.join("studio"));
            std::fs::rename(&half, to.join("studio"))?;
        }
        let new = to.join("linkwand.json.new");
        {
            let mut f = std::fs::File::create(&new)?;
            std::io::Write::write_all(&mut f, &serde_json::to_vec_pretty(&v)?)?;
            f.sync_all()?;
        }
        if read(&new) != Some(v) {
            bail!("the copy isn't the same")
        }
        std::fs::rename(&new, to.join("linkwand.json"))?;
        Ok(())
    })();
    if moved.is_err() && ran {
        if let Some(p) = program().filter(|p| p.is_file()) {
            let _ = std::process::Command::new(p).arg("--quiet").spawn();
        }
    }
    moved.context("What Sidekick knew couldn't be brought over, so it stays as it was")
}

/// Takes the old one off this PC. Called once this one runs, and only acts when both have the same keys.
pub fn clear() {
    let (Some(from), Some(exe)) = (data(), program()) else { return };
    // No settings there, or ones that can't be read: then nothing of it came along, so nothing of it is touched either.
    let (old, mine) = (read(&from.join("sidekick.json")), read(&setup::data().join("linkwand.json")));
    match (old.as_ref().and_then(cert), mine.as_ref().and_then(cert)) {
        (Some(o), Some(m)) if o == m => {}
        _ => return,
    }
    quit(&from);
    unsafe {
        let mut k = HKEY::default();
        if RegOpenKeyExW(HKEY_CURRENT_USER, RUN, None, KEY_WRITE, &mut k).is_ok() {
            let _ = RegDeleteValueW(k, w!("Sidekick"));
            let _ = RegCloseKey(k);
        }
        let _ = RegDeleteTreeW(HKEY_CURRENT_USER, GONE);
        let _ = RegDeleteTreeW(HKEY_CURRENT_USER, TOASTS);
    }
    for (k, n) in [("programs", "Sidekick.lnk"), ("sendto", "My phone (Sidekick).lnk")] {
        if let Some(d) = shell::known(k) {
            let _ = std::fs::remove_file(d.join(n));
        }
    }
    // A program that just closed is let go of a moment later.
    for _ in 0..20 {
        let _ = std::fs::remove_file(&exe);
        if !exe.exists() {
            break;
        }
        std::thread::sleep(Duration::from_millis(250));
    }
    if let Some(d) = exe.parent() {
        let _ = std::fs::remove_file(d.join("Sidekick.old.exe"));
        let _ = std::fs::remove_dir(d);
    }
    if exe.exists() {
        return; // Its settings stay as long as it does. The next start tries again.
    }
    // The page's own browser lives on for some seconds after its window, and the camera's library may still be open in
    // a program that shows the webcam. What can't go now goes at a later start: the settings file stays until all of it
    // is gone.
    let left = || {
        ["page", "studio", "camera"]
            .iter()
            .filter(|d| std::fs::remove_dir_all(from.join(d)).is_err() && from.join(d).exists())
            .count()
    };
    for _ in 0..30 {
        if left() == 0 {
            break;
        }
        std::thread::sleep(Duration::from_millis(500));
    }
    for f in ["sidekick.json.new", "sidekick.broken.json", "last-problem.txt"] {
        let _ = std::fs::remove_file(from.join(f));
    }
    if !["page", "studio", "camera"].iter().any(|d| from.join(d).exists()) {
        let _ = std::fs::remove_file(from.join("sidekick.json"));
        let _ = std::fs::remove_dir(&from);
    }
}
