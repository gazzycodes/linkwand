//! Installing, starting with Windows, "Send to", and removing it all again. Everything is for this person only, so no
//! administrator is needed.
use super::shell;
use anyhow::{bail, Context, Result};
use std::path::{Path, PathBuf};
use windows::core::{w, HSTRING, PCWSTR};
use windows::Win32::{Foundation::*, System::Registry::*};

const RUN: PCWSTR = w!("Software\\Microsoft\\Windows\\CurrentVersion\\Run");
const GONE: PCWSTR = w!("Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\LinkWand");

pub fn home() -> PathBuf {
    shell::known("local").unwrap_or_else(std::env::temp_dir).join("Programs").join("LinkWand")
}

pub fn data() -> PathBuf {
    std::env::var_os("LINKWAND_DATA")
        .map(PathBuf::from)
        .unwrap_or_else(|| shell::known("local").unwrap_or_else(std::env::temp_dir).join("LinkWand"))
}

pub fn installed() -> PathBuf {
    home().join("LinkWand.exe")
}

pub fn is_installed_copy() -> bool {
    std::env::current_exe().ok().and_then(|p| p.canonicalize().ok()) == installed().canonicalize().ok()
}

fn write(key: PCWSTR, name: &str, v: &str) -> Result<()> {
    unsafe {
        let mut k = HKEY::default();
        RegCreateKeyExW(HKEY_CURRENT_USER, key, None, None, REG_OPTION_NON_VOLATILE, KEY_WRITE, None, &mut k, None)
            .ok()?;
        let b: Vec<u8> = super::front::wide(v).iter().flat_map(|u| u.to_le_bytes()).collect();
        let r = RegSetValueExW(k, &HSTRING::from(name), None, REG_SZ, Some(&b));
        let _ = RegCloseKey(k);
        r.ok()?;
        Ok(())
    }
}

pub fn autostart(on: bool) -> Result<()> {
    if on {
        write(RUN, "LinkWand", &format!("\"{}\" --quiet", installed().display()))
    } else {
        unsafe {
            let mut k = HKEY::default();
            if RegOpenKeyExW(HKEY_CURRENT_USER, RUN, None, KEY_WRITE, &mut k).is_ok() {
                let _ = RegDeleteValueW(k, w!("LinkWand"));
                let _ = RegCloseKey(k);
            }
        }
        Ok(())
    }
}

/// Copies this program to its own folder and puts it in the Start menu and in "Send to".
pub fn install() -> Result<PathBuf> {
    let me = std::env::current_exe()?;
    let to = installed();
    std::fs::create_dir_all(home())?;
    // The old copy may still be closing.
    let old = home().join("LinkWand.old.exe");
    let _ = std::fs::remove_file(&old);
    let mut done = false;
    for _ in 0..25 {
        if to.exists() {
            let _ = std::fs::rename(&to, &old);
        }
        if std::fs::copy(&me, &to).is_ok() {
            done = true;
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(200))
    }
    if !done {
        // The one that was there goes back, or a full disk would leave no LinkWand at all.
        let _ = std::fs::remove_file(&to);
        let _ = std::fs::rename(&old, &to);
        if room(&me) {
            bail!("LinkWand is still running. Close it and try again.")
        }
        bail!("There isn't enough space on this PC")
    }
    let _ = std::fs::remove_file(&old);
    shell::shortcut(
        &shell::known("programs").context("no Start menu")?.join("LinkWand.lnk"),
        &to,
        "",
        "Your phone and your PC working as one",
    )?;
    shell::shortcut(
        &shell::known("sendto").context("no Send to")?.join("My phone (LinkWand).lnk"),
        &to,
        "--send",
        "Send to your phone",
    )?;
    for (n, v) in [
        ("DisplayName", "LinkWand".to_string()),
        ("DisplayVersion", env!("CARGO_PKG_VERSION").into()),
        ("DisplayIcon", to.display().to_string()),
        ("InstallLocation", home().display().to_string()),
        ("UninstallString", format!("\"{}\" --uninstall", to.display())),
        ("Publisher", "URUJ Labs".into()),
    ] {
        write(GONE, n, &v)?
    }
    Ok(to)
}

/// Is there space for one more copy of this program?
fn room(me: &Path) -> bool {
    let n = std::fs::metadata(me).map(|m| m.len()).unwrap_or(0);
    let mut f = 0u64;
    unsafe {
        windows::Win32::Storage::FileSystem::GetDiskFreeSpaceExW(
            &HSTRING::from(home().as_os_str()),
            Some(&mut f),
            None,
            None,
        )
    }
    .is_err()
        || f > n + (4 << 20)
}

/// Removes the program and its settings. Files that came from the phone stay.
pub fn uninstall() {
    super::cam::remove();
    super::pops::uninstall();
    let _ = autostart(false);
    for (k, n) in [("programs", "LinkWand.lnk"), ("sendto", "My phone (LinkWand).lnk")] {
        if let Some(d) = shell::known(k) {
            let _ = std::fs::remove_file(d.join(n));
        }
    }
    unsafe {
        let _ = RegDeleteTreeW(HKEY_CURRENT_USER, GONE);
        let _ = RegDeleteTreeW(HKEY_CURRENT_USER, w!("Software\\Classes\\AppUserModelId\\com.urujlabs.linkwand"));
    }
    for f in ["linkwand.json", "linkwand.json.new", "linkwand.broken.json", "last-problem.txt"] {
        let _ = std::fs::remove_file(data().join(f));
    }
    let _ = std::fs::remove_dir_all(data().join("page"));
    let _ = std::fs::remove_dir(data());
    // A running program can't delete itself, so a small command does it a moment later.
    let d = home();
    if d.ends_with("Programs\\LinkWand") || d.ends_with(Path::new("Programs/LinkWand")) {
        use std::os::windows::process::CommandExt;
        let _ = std::process::Command::new("cmd")
            .raw_arg(format!(
                "/c ping -n 3 127.0.0.1 >nul & del \"{0}\\LinkWand.exe\" \"{0}\\LinkWand.old.exe\" 2>nul & rmdir \"{0}\"",
                d.display()
            ))
            .creation_flags(0x0800_0000)
            .spawn();
    }
}

#[allow(unused)]
fn _e(_: WIN32_ERROR) {}
