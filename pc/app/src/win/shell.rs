//! Folders, icons, the bin, opening things: what Explorer does.
use anyhow::{bail, Context, Result};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use windows::core::{Interface, GUID, HSTRING, PCWSTR};
use windows::Win32::{
    Foundation::*,
    Graphics::Gdi::*,
    Storage::FileSystem::*,
    System::Com::*,
    UI::{Shell::*, WindowsAndMessaging::SW_SHOWNORMAL},
};

pub fn known(n: &str) -> Option<PathBuf> {
    let id: GUID = match n {
        "desktop" => FOLDERID_Desktop,
        "downloads" => FOLDERID_Downloads,
        "documents" => FOLDERID_Documents,
        "pictures" => FOLDERID_Pictures,
        "videos" => FOLDERID_Videos,
        "music" => FOLDERID_Music,
        "screenshots" => FOLDERID_Screenshots,
        "recent" => FOLDERID_Recent,
        "public" => FOLDERID_PublicDesktop,
        "sendto" => FOLDERID_SendTo,
        "programs" => FOLDERID_Programs,
        "local" => FOLDERID_LocalAppData,
        "programfiles" => FOLDERID_ProgramFiles,
        _ => return None,
    };
    unsafe {
        let p = SHGetKnownFolderPath(&id, KF_FLAG_DEFAULT, None).ok()?;
        let s = p.to_string().ok();
        CoTaskMemFree(Some(p.0 as _));
        s.map(PathBuf::from)
    }
}

/// What is on the desktop comes from two folders: this person's and everyone's.
pub fn desktops() -> Vec<PathBuf> {
    ["desktop", "public"].iter().filter_map(|n| known(n)).collect()
}

pub fn places() -> Vec<Value> {
    let mut v: Vec<Value> = [
        ("Desktop", "desktop"),
        ("Downloads", "downloads"),
        ("Documents", "documents"),
        ("Pictures", "pictures"),
        ("Screenshots", "screenshots"),
        ("Videos", "videos"),
        ("Music", "music"),
    ]
    .iter()
    .filter_map(|(n, k)| known(k).filter(|p| p.is_dir()).map(|p| json!({"name": n, "kind": k, "path": p})))
    .collect();
    let bits = unsafe { GetLogicalDrives() };
    for i in 0..26 {
        if bits >> i & 1 == 0 {
            continue;
        }
        let root = format!("{}:\\", (b'A' + i as u8) as char);
        let r = HSTRING::from(&root);
        unsafe {
            let kind = GetDriveTypeW(&r);
            if kind < 2 || kind == 5 {
                continue;
            }
            let (mut free, mut total) = (0u64, 0u64);
            if GetDiskFreeSpaceExW(&r, Some(&mut free), Some(&mut total), None).is_err() {
                continue;
            }
            let mut b = [0u16; 64];
            let _ = GetVolumeInformationW(&r, Some(&mut b), None, None, None, None);
            let l = String::from_utf16_lossy(&b[..b.iter().position(|c| *c == 0).unwrap_or(0)]);
            let l = if l.is_empty() {
                match kind {
                    2 => "USB drive",
                    4 => "Network",
                    _ => "Local disk",
                }
                .to_string()
            } else {
                l
            };
            v.push(json!({
                "name": format!("{l} ({}:)", &root[..1]),
                "kind": "drive",
                "path": root,
                "free": free,
                "total": total
            }))
        }
    }
    v
}

fn item(p: &Path) -> Result<IShellItem> {
    unsafe { Ok(SHCreateItemFromParsingName(&HSTRING::from(p.as_os_str()), None)?) }
}

fn sta<T: Send>(f: impl FnOnce() -> Result<T> + Send) -> Result<T> {
    std::thread::scope(|s| {
        s.spawn(|| unsafe {
            let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED | COINIT_DISABLE_OLE1DDE);
            let r = f();
            CoUninitialize();
            r
        })
        .join()
        .unwrap_or_else(|_| bail!("Windows gave no answer"))
    })
}

/// The same preview Explorer shows: pictures, videos, documents, or else the file's icon.
pub fn icon(p: &Path, n: u32) -> Result<Vec<u8>> {
    let p = p.to_path_buf();
    sta(move || unsafe {
        let f: IShellItemImageFactory = item(&p)?.cast()?;
        let n = n.min(1024) as i32;
        let b = f.GetImage(SIZE { cx: n, cy: n }, SIIGBF_RESIZETOFIT | SIIGBF_BIGGERSIZEOK)?;
        let mut m = BITMAP::default();
        GetObjectW(b.into(), std::mem::size_of::<BITMAP>() as i32, Some(&mut m as *mut _ as _));
        let (w, h) = (m.bmWidth, m.bmHeight.abs());
        let mut i = BITMAPINFO {
            bmiHeader: BITMAPINFOHEADER {
                biSize: 40,
                biWidth: w,
                biHeight: -h,
                biPlanes: 1,
                biBitCount: 32,
                ..Default::default()
            },
            ..Default::default()
        };
        let mut px = vec![0u8; (w * h * 4) as usize];
        let s = GetDC(None);
        let got = GetDIBits(s, b, 0, h as u32, Some(px.as_mut_ptr() as _), &mut i, DIB_RGB_COLORS);
        ReleaseDC(None, s);
        let _ = DeleteObject(b.into());
        if got == 0 || w == 0 {
            bail!("no preview")
        }
        let clear = px.chunks_exact(4).any(|p| p[3] != 255) && px.chunks_exact(4).any(|p| p[3] != 0);
        let mut o = std::io::Cursor::new(vec![]);
        if clear {
            image::RgbaImage::from_vec(
                w as u32,
                h as u32,
                px.chunks_exact(4)
                    .flat_map(|p| {
                        let u = |c: u8| if p[3] == 0 { 0 } else { (c as u32 * 255 / p[3] as u32).min(255) as u8 };
                        [u(p[2]), u(p[1]), u(p[0]), p[3]]
                    })
                    .collect(),
            )
            .unwrap()
            .write_to(&mut o, image::ImageFormat::Png)?
        } else {
            image::RgbImage::from_vec(w as u32, h as u32, px.chunks_exact(4).flat_map(|p| [p[2], p[1], p[0]]).collect())
                .unwrap()
                .write_with_encoder(image::codecs::jpeg::JpegEncoder::new_with_quality(&mut o, 82))?
        }
        Ok(o.into_inner())
    })
}

/// To the Recycle Bin. If Windows can't put it there, nothing is deleted.
pub fn trash(p: &Path) -> Result<()> {
    if !p.exists() {
        bail!("It's no longer there")
    }
    let q = p.to_path_buf();
    sta(move || unsafe {
        let o: IFileOperation = CoCreateInstance(&FileOperation, None, CLSCTX_ALL)?;
        o.SetOperationFlags(
            FOF_ALLOWUNDO | FOF_NOCONFIRMATION | FOF_SILENT | FOF_NOERRORUI | FOFX_RECYCLEONDELETE | FOFX_EARLYFAILURE,
        )?;
        o.DeleteItem(&item(&q)?, None)?;
        o.PerformOperations()?;
        if o.GetAnyOperationsAborted()?.as_bool() {
            bail!("Windows didn't move it to the bin")
        }
        Ok(())
    })?;
    if p.exists() {
        bail!("Windows didn't move it to the bin")
    }
    Ok(())
}

pub fn open(what: &str) -> Result<()> {
    let w = what.to_string();
    sta(move || {
        let r = unsafe { ShellExecuteW(None, &HSTRING::from("open"), &HSTRING::from(&w), None, None, SW_SHOWNORMAL) };
        if r.0 as isize <= 32 {
            bail!("Windows couldn't open it")
        }
        Ok(())
    })
}

pub fn reveal(p: &Path) -> Result<()> {
    let p = p.to_path_buf();
    sta(move || unsafe {
        let id = ILCreateFromPathW(&HSTRING::from(p.as_os_str()));
        if id.is_null() {
            bail!("It's no longer there")
        }
        let r = SHOpenFolderAndSelectItems(id, None, 0);
        ILFree(Some(id));
        r?;
        Ok(())
    })
}

/// Where a shortcut leads.
pub fn target(p: &Path) -> Option<PathBuf> {
    unsafe {
        let l: IShellLinkW = CoCreateInstance(&ShellLink, None, CLSCTX_ALL).ok()?;
        l.cast::<IPersistFile>().ok()?.Load(&HSTRING::from(p.as_os_str()), STGM_READ).ok()?;
        let mut b = [0u16; 1024];
        l.GetPath(&mut b, std::ptr::null_mut(), SLGP_RAWPATH.0 as u32).ok()?;
        let s = String::from_utf16_lossy(&b[..b.iter().position(|c| *c == 0).unwrap_or(0)]);
        (!s.is_empty()).then(|| PathBuf::from(s))
    }
}

pub fn shortcut(at: &Path, to: &Path, args: &str, about: &str) -> Result<()> {
    let (at, to, a, d) = (at.to_path_buf(), to.to_path_buf(), args.to_string(), about.to_string());
    sta(move || unsafe {
        let l: IShellLinkW = CoCreateInstance(&ShellLink, None, CLSCTX_ALL)?;
        l.SetPath(&HSTRING::from(to.as_os_str()))?;
        if !a.is_empty() {
            l.SetArguments(&HSTRING::from(&a))?
        }
        l.SetDescription(&HSTRING::from(&d))?;
        if let Some(p) = at.parent() {
            let _ = std::fs::create_dir_all(p);
        }
        l.cast::<IPersistFile>()?.Save(&HSTRING::from(at.as_os_str()), true)?;
        Ok(())
    })
    .context("shortcut")
}

#[allow(unused)]
fn _k(_: PCWSTR) {}
