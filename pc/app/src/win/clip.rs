//! The clipboard: notices what is copied here, and puts here what was copied on the phone.
use anyhow::{bail, Context, Result};
use linkwand_core::desk::{Clip, Event};
use std::path::PathBuf;
use std::sync::OnceLock;
use tokio::sync::mpsc::UnboundedSender;
use windows::core::{w, PCWSTR};
use windows::Win32::{
    Foundation::*,
    System::{DataExchange::*, LibraryLoader::GetModuleHandleW, Memory::*, Ole::*},
    UI::{Input::KeyboardAndMouse::*, Shell::*, WindowsAndMessaging::*},
};

static TX: OnceLock<UnboundedSender<Event>> = OnceLock::new();

fn format(name: PCWSTR) -> u32 {
    unsafe { RegisterClipboardFormatW(name) }
}

struct Open;

impl Open {
    /// Another app may be using it this very moment, so ask a few times.
    fn new(h: Option<HWND>) -> Result<Open> {
        for i in 0..12 {
            if unsafe { OpenClipboard(h) }.is_ok() {
                return Ok(Open);
            }
            std::thread::sleep(std::time::Duration::from_millis(8 + i * 8))
        }
        bail!("another app is holding the clipboard")
    }
}

impl Drop for Open {
    fn drop(&mut self) {
        unsafe {
            let _ = CloseClipboard();
        }
    }
}

/// What lies there as plain bytes. Bitmaps, metafiles and the like are other kinds of handles, and reading those as
/// bytes would crash.
fn bytes(f: u32) -> Option<Vec<u8>> {
    if matches!(f, 2 | 3 | 9 | 14 | 0x80..=0x8E | 0x200..=0x3FF) {
        return None;
    }
    unsafe {
        let h = GetClipboardData(f).ok()?;
        let g = HGLOBAL(h.0);
        let n = GlobalSize(g);
        let p = GlobalLock(g) as *const u8;
        if p.is_null() {
            return None;
        }
        let v = std::slice::from_raw_parts(p, n).to_vec();
        let _ = GlobalUnlock(g);
        Some(v)
    }
}

fn put(f: u32, b: &[u8]) -> Result<()> {
    unsafe {
        let g = GlobalAlloc(GMEM_MOVEABLE, b.len().max(1))?;
        let p = GlobalLock(g) as *mut u8;
        if p.is_null() {
            bail!("out of memory")
        }
        std::ptr::copy_nonoverlapping(b.as_ptr(), p, b.len());
        let _ = GlobalUnlock(g);
        if let Err(e) = SetClipboardData(f, Some(HANDLE(g.0))) {
            let _ = GlobalFree(Some(g));
            return Err(e.into());
        }
        Ok(())
    }
}

fn read() -> Option<Clip> {
    let _o = Open::new(None).ok()?;
    unsafe {
        // Password managers mark what must not be passed on. That is respected here. So is what this app put there
        // itself.
        for f in
            [w!("ExcludeClipboardContentFromMonitorProcessing"), w!("Clipboard Viewer Ignore"), w!("LinkWandFromPhone")]
        {
            if IsClipboardFormatAvailable(format(f)).is_ok() {
                return None;
            }
        }
        for f in [w!("CanIncludeInClipboardHistory"), w!("CanUploadToCloudClipboard")] {
            let f = format(f);
            if IsClipboardFormatAvailable(f).is_ok() && bytes(f).is_some_and(|b| b.len() >= 4 && b[..4] == [0; 4]) {
                return None;
            }
        }
        if IsClipboardFormatAvailable(CF_HDROP.0 as u32).is_ok() {
            let h = HDROP(GetClipboardData(CF_HDROP.0 as u32).ok()?.0);
            let n = DragQueryFileW(h, u32::MAX, None);
            let mut v = vec![];
            for i in 0..n {
                let l = DragQueryFileW(h, i, None) as usize;
                let mut b = vec![0u16; l + 1];
                DragQueryFileW(h, i, Some(&mut b));
                v.push(PathBuf::from(String::from_utf16_lossy(&b[..l])))
            }
            return (!v.is_empty()).then_some(Clip::Files(v));
        }
        if IsClipboardFormatAvailable(CF_UNICODETEXT.0 as u32).is_ok() {
            let b = bytes(CF_UNICODETEXT.0 as u32)?;
            let u: Vec<u16> =
                b.chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).take_while(|c| *c != 0).collect();
            let t = String::from_utf16_lossy(&u).replace("\r\n", "\n");
            return (!t.is_empty()).then_some(Clip::Text(t));
        }
        let png = format(w!("PNG"));
        if IsClipboardFormatAvailable(png).is_ok() {
            if let Some(b) = bytes(png).filter(|b| b.starts_with(b"\x89PNG")) {
                return Some(Clip::Image(b));
            }
        }
        if IsClipboardFormatAvailable(CF_DIB.0 as u32).is_ok() {
            return from_dib(&bytes(CF_DIB.0 as u32)?).ok().map(Clip::Image);
        }
    }
    None
}

/// For tests: which kinds of content are there, and what was made of them.
#[cfg(feature = "lab")]
pub fn describe() -> String {
    let mut v = vec![];
    if let Ok(_o) = Open::new(None) {
        let mut f = 0;
        loop {
            f = unsafe { EnumClipboardFormats(f) };
            if f == 0 {
                break;
            }
            let mut n = [0u16; 80];
            let l = unsafe { GetClipboardFormatNameW(f, &mut n) }.max(0) as usize;
            v.push(format!(
                "{f} {}:{}",
                String::from_utf16_lossy(&n[..l]),
                bytes(f).map(|b| format!("{} {:02x?}", b.len(), &b[..b.len().min(40)])).unwrap_or_default()
            ))
        }
    }
    format!(
        "{v:?} -> {}",
        match read() {
            Some(Clip::Image(b)) => format!("image {}", b.len()),
            Some(c) => format!("{c:?}"),
            None => "nothing".into(),
        }
    )
}

/// A Windows bitmap without its file header, as PNG.
pub fn from_dib(b: &[u8]) -> Result<Vec<u8>> {
    if b.len() < 40 {
        bail!("short bitmap")
    }
    match plain_dib(b) {
        Ok(v) => Ok(v),
        Err(_) => {
            // Palettes and other old kinds are rare, and slower to read.
            let d = image::codecs::bmp::BmpDecoder::new_without_file_header(std::io::Cursor::new(b))?;
            let mut o = std::io::Cursor::new(vec![]);
            image::DynamicImage::from_decoder(d)?.write_to(&mut o, image::ImageFormat::Png)?;
            Ok(o.into_inner())
        }
    }
}

fn plain_dib(b: &[u8]) -> Result<Vec<u8>> {
    let u = |i: usize| b.get(i..i + 4).map(|x| u32::from_le_bytes(x.try_into().unwrap())).context("short bitmap");
    let (head, w, h, bits, kind, used) = (
        u(0)? as usize,
        u(4)? as i32,
        u(8)? as i32,
        u16::from_le_bytes([b[14], b[15]]) as usize,
        u(16)?,
        u(32)? as usize,
    );
    if head < 40
        || used > 256
        || w <= 0
        || h == 0
        || w > 32000
        || h.unsigned_abs() > 32000
        || !matches!(bits, 24 | 32)
        || !matches!(kind, 0 | 3)
    {
        bail!("a kind of bitmap this app doesn't read")
    }
    let start = head + if kind == 3 && head == 40 { 12 } else { 0 } + used * 4;
    let row = (w as usize * bits / 8).div_ceil(4) * 4;
    let n = h.unsigned_abs() as usize;
    let px = b.get(start..start + row * n).context("short bitmap")?;
    // Many apps leave the fourth byte at zero. Then it isn't transparency.
    let alpha = bits == 32 && px.chunks_exact(4).any(|p| p[3] != 0);
    let img = image::RgbaImage::from_fn(w as u32, n as u32, |x, y| {
        let y = if h > 0 { n - 1 - y as usize } else { y as usize };
        let i = y * row + x as usize * bits / 8;
        image::Rgba([px[i + 2], px[i + 1], px[i], if alpha { px[i + 3] } else { 255 }])
    });
    let mut o = std::io::Cursor::new(vec![]);
    img.write_to(&mut o, image::ImageFormat::Png)?;
    Ok(o.into_inner())
}

pub fn write(c: &Clip) -> Result<()> {
    fill(c, false)
}

/// A sign-in code: to paste once, and not for Windows' clipboard history or its cloud.
pub fn write_once(t: &str) -> Result<()> {
    fill(&Clip::Text(t.into()), true)
}

fn fill(c: &Clip, once: bool) -> Result<()> {
    let hwnd = HWND(WND.load(std::sync::atomic::Ordering::Relaxed) as _);
    // Prepared before opening, so the clipboard is held only for a moment.
    let mut parts: Vec<(u32, Vec<u8>)> = vec![(format(w!("LinkWandFromPhone")), vec![1])];
    if once {
        for f in [
            w!("ExcludeClipboardContentFromMonitorProcessing"),
            w!("CanIncludeInClipboardHistory"),
            w!("CanUploadToCloudClipboard"),
        ] {
            parts.push((format(f), vec![0; 4]))
        }
    }
    match c {
        Clip::Text(t) => parts.push((
            CF_UNICODETEXT.0 as u32,
            t.replace("\r\n", "\n")
                .replace('\n', "\r\n")
                .encode_utf16()
                .chain([0])
                .flat_map(|u| u.to_le_bytes())
                .collect(),
        )),
        Clip::Image(b) => {
            let i = image::load_from_memory(b)?.to_rgba8();
            let (w, h) = i.dimensions();
            let mut png = std::io::Cursor::new(vec![]);
            i.write_to(&mut png, image::ImageFormat::Png)?;
            let mut d = Vec::with_capacity(40 + (w * h * 4) as usize);
            for x in [40u32, w, h, 1 | 32 << 16, 0, w * h * 4, 0, 0, 0, 0] {
                d.extend_from_slice(&x.to_le_bytes())
            }
            for y in (0..h).rev() {
                for x in 0..w {
                    let p = i.get_pixel(x, y).0;
                    d.extend_from_slice(&[p[2], p[1], p[0], p[3]])
                }
            }
            parts.push((format(w!("PNG")), png.into_inner()));
            parts.push((CF_DIB.0 as u32, d));
        }
        Clip::Files(f) => {
            let mut d: Vec<u8> = vec![20, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0];
            use std::os::windows::ffi::OsStrExt;
            for p in f {
                d.extend(p.as_os_str().encode_wide().chain([0]).flat_map(|u| u.to_le_bytes()))
            }
            d.extend([0, 0]);
            parts.push((CF_HDROP.0 as u32, d));
        }
    }
    let _o = Open::new((!hwnd.is_invalid()).then_some(hwnd))?;
    unsafe { EmptyClipboard()? }
    for (f, b) in parts {
        put(f, &b)?
    }
    Ok(())
}

static WND: std::sync::atomic::AtomicIsize = std::sync::atomic::AtomicIsize::new(0);
const STOP: i32 = 1;

extern "system" fn proc(h: HWND, m: u32, wp: WPARAM, lp: LPARAM) -> LRESULT {
    match m {
        // The app that copied may still be filling the clipboard in, so give it a moment, and look once for a burst.
        WM_CLIPBOARDUPDATE => unsafe {
            SetTimer(Some(h), 1, 60, None);
        },
        WM_TIMER => {
            unsafe {
                let _ = KillTimer(Some(h), 1);
            }
            if let (Some(t), Some(c)) = (TX.get(), read()) {
                let _ = t.send(Event::Clip(c));
            }
        }
        WM_HOTKEY if wp.0 as i32 == STOP => {
            if let Some(t) = TX.get() {
                let _ = t.send(Event::StopKey);
            }
        }
        WM_POWERBROADCAST if matches!(wp.0 as u32, PBT_APMRESUMEAUTOMATIC | PBT_APMRESUMESUSPEND) => {
            if let Some(t) = TX.get() {
                let _ = t.send(Event::Woke);
            }
        }
        _ => return unsafe { DefWindowProcW(h, m, wp, lp) },
    }
    LRESULT(0)
}

/// A hidden window that Windows tells about copies, the stop shortcut and waking up.
pub fn watch(tx: UnboundedSender<Event>) {
    let _ = TX.set(tx);
    std::thread::spawn(|| unsafe {
        let i = GetModuleHandleW(None).unwrap_or_default();
        let c = w!("LinkWandEars");
        RegisterClassW(&WNDCLASSW {
            lpfnWndProc: Some(proc),
            hInstance: i.into(),
            lpszClassName: c,
            ..Default::default()
        });
        let Ok(h) = CreateWindowExW(
            WINDOW_EX_STYLE(0),
            c,
            w!(""),
            WINDOW_STYLE(0),
            0,
            0,
            0,
            0,
            None,
            None,
            Some(i.into()),
            None,
        ) else {
            return;
        };
        WND.store(h.0 as isize, std::sync::atomic::Ordering::Relaxed);
        let _ = AddClipboardFormatListener(h);
        let _ = RegisterHotKey(Some(h), STOP, MOD_CONTROL | MOD_ALT | MOD_NOREPEAT, 0xBE); // Ctrl+Alt+.
        let mut m = MSG::default();
        while GetMessageW(&mut m, None, 0, 0).as_bool() {
            DispatchMessageW(&m);
        }
    });
}
