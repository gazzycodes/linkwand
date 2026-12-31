//! Monitors, windows and pictures of them.
use anyhow::{bail, Result};
use serde_json::{json, Value};
use windows::core::BOOL;
use windows::Win32::{
    Foundation::*,
    Graphics::{Dwm::*, Gdi::*},
    Storage::Xps::{PrintWindow, PRINT_WINDOW_FLAGS},
    UI::{HiDpi::*, WindowsAndMessaging::*},
};

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Area {
    pub x: i32,
    pub y: i32,
    pub w: i32,
    pub h: i32,
}

impl Area {
    pub fn of(r: RECT) -> Area {
        Area { x: r.left, y: r.top, w: r.right - r.left, h: r.bottom - r.top }
    }

    pub fn has(&self, x: i32, y: i32) -> bool {
        x >= self.x && y >= self.y && x < self.x + self.w && y < self.y + self.h
    }
}

/// The main monitor first, then from left to right.
pub fn monitors() -> Vec<Area> {
    extern "system" fn each(_: HMONITOR, _: HDC, r: *mut RECT, l: LPARAM) -> BOOL {
        unsafe { (*(l.0 as *mut Vec<Area>)).push(Area::of(*r)) }
        TRUE
    }
    let mut v: Vec<Area> = vec![];
    unsafe {
        let _ = EnumDisplayMonitors(None, None, Some(each), LPARAM(&mut v as *mut _ as isize));
    }
    v.sort_by_key(|a| (!(a.x == 0 && a.y == 0), a.x, a.y));
    v
}

pub fn dpi(a: &Area) -> f64 {
    unsafe {
        let m = MonitorFromPoint(POINT { x: a.x + 1, y: a.y + 1 }, MONITOR_DEFAULTTONEAREST);
        let (mut x, mut y) = (96, 96);
        let _ = GetDpiForMonitor(m, MDT_EFFECTIVE_DPI, &mut x, &mut y);
        x as f64 / 96.0
    }
}

pub fn title(h: HWND) -> String {
    let mut b = [0u16; 512];
    let n = unsafe { GetWindowTextW(h, &mut b) };
    String::from_utf16_lossy(&b[..n.max(0) as usize])
}

pub fn class(h: HWND) -> String {
    let mut b = [0u16; 128];
    let n = unsafe { GetClassNameW(h, &mut b) };
    String::from_utf16_lossy(&b[..n.max(0) as usize])
}

pub fn bounds(h: HWND) -> Area {
    let mut r = RECT::default();
    unsafe {
        if DwmGetWindowAttribute(h, DWMWA_EXTENDED_FRAME_BOUNDS, &mut r as *mut _ as _, 16).is_err() {
            let _ = GetWindowRect(h, &mut r);
        }
    }
    Area::of(r)
}

fn cloaked(h: HWND) -> bool {
    let mut c = 0u32;
    unsafe { DwmGetWindowAttribute(h, DWMWA_CLOAKED, &mut c as *mut _ as _, 4).is_ok() && c != 0 }
}

/// The windows a person can see, front to back.
pub fn windows() -> Vec<HWND> {
    extern "system" fn each(h: HWND, l: LPARAM) -> BOOL {
        unsafe {
            let ex = GetWindowLongW(h, GWL_EXSTYLE) as u32;
            if IsWindowVisible(h).as_bool()
                && !IsIconic(h).as_bool()
                && ex & (WS_EX_TOOLWINDOW.0 | WS_EX_TRANSPARENT.0) == 0
                && !cloaked(h)
                && GetWindowTextLengthW(h) > 0
            {
                let a = bounds(h);
                if a.w > 60 && a.h > 40 && !matches!(class(h).as_str(), "Progman" | "WorkerW") {
                    (*(l.0 as *mut Vec<HWND>)).push(h)
                }
            }
        }
        TRUE
    }
    let mut v: Vec<HWND> = vec![];
    unsafe {
        let _ = EnumWindows(Some(each), LPARAM(&mut v as *mut _ as isize));
    }
    v
}

pub fn list() -> Value {
    let m = monitors();
    Value::Array(
        windows()
            .into_iter()
            .take(30)
            .filter_map(|h| {
                let a = bounds(h);
                let (cx, cy) = (a.x + a.w / 2, a.y + a.h / 2);
                let n = m
                    .iter()
                    .position(|r| r.has(cx, cy))
                    .or_else(|| m.iter().position(|r| r.has(a.x + 20, a.y + 20)))?;
                Some(json!({
                    "id": h.0 as isize,
                    "m": n,
                    "x": a.x - m[n].x,
                    "y": a.y - m[n].y,
                    "w": a.w,
                    "h": a.h,
                    "title": title(h),
                    "app": super::front::app(h).1
                }))
            })
            .collect(),
    )
}

struct Canvas {
    dc: HDC,
    bmp: HBITMAP,
    old: HGDIOBJ,
    w: i32,
    h: i32,
}

impl Canvas {
    fn new(w: i32, h: i32) -> Result<Canvas> {
        unsafe {
            let s = GetDC(None);
            let dc = CreateCompatibleDC(Some(s));
            let bmp = CreateCompatibleBitmap(s, w, h);
            ReleaseDC(None, s);
            if bmp.is_invalid() {
                let _ = DeleteDC(dc);
                bail!("no picture possible")
            }
            let old = SelectObject(dc, bmp.into());
            Ok(Canvas { dc, bmp, old, w, h })
        }
    }

    fn rgb(&self) -> Result<image::RgbImage> {
        let mut i = BITMAPINFO {
            bmiHeader: BITMAPINFOHEADER {
                biSize: 40,
                biWidth: self.w,
                biHeight: -self.h,
                biPlanes: 1,
                biBitCount: 32,
                ..Default::default()
            },
            ..Default::default()
        };
        let mut b = vec![0u8; (self.w * self.h * 4) as usize];
        if unsafe { GetDIBits(self.dc, self.bmp, 0, self.h as u32, Some(b.as_mut_ptr() as _), &mut i, DIB_RGB_COLORS) }
            == 0
        {
            bail!("no picture possible")
        }
        Ok(image::RgbImage::from_vec(
            self.w as u32,
            self.h as u32,
            b.chunks_exact(4).flat_map(|p| [p[2], p[1], p[0]]).collect(),
        )
        .unwrap())
    }
}

impl Drop for Canvas {
    fn drop(&mut self) {
        unsafe {
            SelectObject(self.dc, self.old);
            let _ = DeleteObject(self.bmp.into());
            let _ = DeleteDC(self.dc);
        }
    }
}

/// A quick look at a part of the screen as it is, four bytes a pixel, without what only floats above it, like the
/// markers for the phone.
pub fn glance(a: Area) -> Result<Vec<u8>> {
    let c = Canvas::new(a.w, a.h)?;
    unsafe {
        let s = GetDC(None);
        let r = BitBlt(c.dc, 0, 0, a.w, a.h, Some(s), a.x, a.y, SRCCOPY);
        ReleaseDC(None, s);
        r?;
    }
    let mut i = BITMAPINFO {
        bmiHeader: BITMAPINFOHEADER {
            biSize: 40,
            biWidth: a.w,
            biHeight: -a.h,
            biPlanes: 1,
            biBitCount: 32,
            ..Default::default()
        },
        ..Default::default()
    };
    let mut b = vec![0u8; (a.w * a.h * 4) as usize];
    if unsafe { GetDIBits(c.dc, c.bmp, 0, a.h as u32, Some(b.as_mut_ptr() as _), &mut i, DIB_RGB_COLORS) } == 0 {
        bail!("no picture possible")
    }
    Ok(b)
}

pub fn screen(a: Area) -> Result<image::RgbImage> {
    let c = Canvas::new(a.w, a.h)?;
    unsafe {
        let s = GetDC(None);
        let r = BitBlt(c.dc, 0, 0, a.w, a.h, Some(s), a.x, a.y, SRCCOPY | CAPTUREBLT);
        ReleaseDC(None, s);
        r?
    }
    c.rgb()
}

/// Some apps, like password managers, tell Windows that nobody may take a picture of their window.
pub fn shut(h: HWND) -> bool {
    let mut n = 0;
    unsafe { GetWindowDisplayAffinity(h, &mut n).is_ok() && n != 0 }
}
pub const SHUT: &str = "That app doesn't let its window be read or pictured";

/// A picture of one window, even when others cover it.
pub fn window(h: HWND) -> Result<image::RgbImage> {
    if shut(h) {
        bail!(SHUT)
    }
    let mut r = RECT::default();
    unsafe { GetWindowRect(h, &mut r)? }
    let full = Area::of(r);
    let b = bounds(h);
    let c = Canvas::new(full.w, full.h)?;
    if unsafe { PrintWindow(h, c.dc, PRINT_WINDOW_FLAGS(2)) }.as_bool() {
        let i = c.rgb()?;
        let i = image::imageops::crop_imm(
            &i,
            (b.x - full.x).max(0) as u32,
            (b.y - full.y).max(0) as u32,
            b.w.min(full.w) as u32,
            b.h.min(full.h) as u32,
        )
        .to_image();
        // Some apps draw nothing when asked this way.
        let f = *i.get_pixel(0, 0);
        if i.pixels().step_by(37).any(|p| *p != f) {
            return Ok(i);
        }
    }
    screen(b)
}

pub fn jpeg(i: &image::RgbImage, max: u32, q: u8) -> Result<Vec<u8>> {
    let mut o = std::io::Cursor::new(vec![]);
    let e = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut o, q);
    let big = i.width().max(i.height());
    if big > max {
        let k = max as f64 / big as f64;
        image::imageops::resize(
            i,
            (i.width() as f64 * k) as u32,
            (i.height() as f64 * k) as u32,
            image::imageops::Triangle,
        )
        .write_with_encoder(e)?
    } else {
        i.write_with_encoder(e)?
    }
    Ok(o.into_inner())
}

pub fn shot(v: &Value) -> Result<(Value, Vec<u8>)> {
    let m = monitors();
    let n = v["m"].as_u64().unwrap_or(0) as usize;
    let Some(a) = m.get(n).copied() else { bail!("No such monitor") };
    let i = screen(a)?;
    Ok((
        json!({"m": n, "count": m.len(), "w": a.w, "h": a.h, "windows": list()}),
        jpeg(&i, v["max"].as_u64().unwrap_or(1600).clamp(200, 4000) as u32, 72)?,
    ))
}

/// For tests: a window of this app that nobody may take a picture of.
#[cfg(feature = "lab")]
pub fn close_to_pictures(v: &Value) -> Value {
    unsafe {
        let h = HWND(v["id"].as_i64().unwrap_or(0) as _);
        json!(SetWindowDisplayAffinity(h, if v["on"] == true { WDA_EXCLUDEFROMCAPTURE } else { WDA_NONE }).is_ok())
    }
}
