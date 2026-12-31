//! Dragging photos, files and folders of the phone's out of LinkWand's window. They aren't on this PC yet, so nothing
//! Windows could hand over exists. Instead a small card follows the pointer and names the folder below it, and once let
//! go they are fetched into that folder, with the same progress, the same Try again and whole folders like any other
//! transfer.
use super::{
    aim::{self, Sprite},
    shot,
};
use std::path::{Path, PathBuf};
use std::sync::{
    atomic::{AtomicBool, Ordering::Relaxed},
    mpsc, Mutex,
};
use std::time::Duration;
use windows::{
    core::w,
    Win32::{
        Foundation::*,
        Graphics::Gdi::*,
        UI::{Input::KeyboardAndMouse::*, WindowsAndMessaging::*},
    },
};

pub enum End {
    Into(PathBuf),
    Nowhere,
    Back,
}
static BUSY: AtomicBool = AtomicBool::new(false);
/// What the card says right now, for tests.
static SAYS: Mutex<String> = Mutex::new(String::new());
#[cfg(feature = "lab")]
pub fn says() -> String {
    SAYS.lock().unwrap().clone()
}

fn down(k: VIRTUAL_KEY) -> bool {
    unsafe { GetAsyncKeyState(k.0 as i32) as u16 & 0x8000 != 0 }
}

/// Down now, or pressed since the last look: a key typed on the phone comes and goes within a moment.
fn hit(k: VIRTUAL_KEY) -> bool {
    unsafe { GetAsyncKeyState(k.0 as i32) != 0 }
}

fn at() -> (i32, i32) {
    let mut p = POINT::default();
    unsafe {
        let _ = GetCursorPos(&mut p);
    }
    (p.x, p.y)
}

fn name(p: &Path) -> String {
    p.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_else(|| p.display().to_string())
}

/// Follows the pointer until the button is let go. `own` is LinkWand's window: letting go there puts everything back.
pub fn start(title: String, own: isize, end: impl FnOnce(End) + Send + 'static) {
    if BUSY.swap(true, Relaxed) {
        return end(End::Back);
    }
    std::thread::spawn(move || {
        let button = if unsafe { GetSystemMetrics(SM_SWAPBUTTON) } != 0 { VK_RBUTTON } else { VK_LBUTTON };
        let other = if button == VK_LBUTTON { VK_RBUTTON } else { VK_LBUTTON };
        let (ask, asked) = mpsc::channel::<(i32, i32)>();
        let (say, said) = mpsc::channel();
        // Explorer can take a moment to answer, and the card has to keep up with the hand.
        std::thread::spawn(move || {
            while let Ok(mut p) = asked.recv() {
                while let Ok(q) = asked.try_recv() {
                    p = q
                }
                if say.send(look(p, own)).is_err() {
                    break;
                }
            }
        });
        let (x, y) = at();
        let s = shot::monitors().iter().find(|m| m.has(x, y)).map(shot::dpi).unwrap_or(1.0) as f32;
        let mut to: Option<PathBuf> = None;
        let mut was = (i32::MIN, 0);
        let (mut wait, mut seen) = (false, (i32::MIN, 0));
        let mut card = draw(&title, None, s);
        let w = Sprite::new(x, y, card.0, card.1).ok();
        let mut back = !down(button);
        let mut fresh = true;
        let off = ((14.0 * s) as i32, (16.0 * s) as i32); // below and right of the pointer
        hit(VK_ESCAPE);
        hit(other); // what was pressed before counts for nothing
        while !back && down(button) {
            if hit(VK_ESCAPE) || hit(other) {
                back = true;
                break;
            }
            let p = at();
            if !wait && p != seen {
                seen = p;
                wait = ask.send(p).is_ok()
            }
            if let Ok(t) = said.try_recv() {
                wait = false;
                if t != to {
                    to = t;
                    card = draw(&title, to.as_deref(), s);
                    fresh = true
                }
            }
            if p != was || fresh {
                if let Some(w) = &w {
                    let _ = w.draw(p.0 + off.0, p.1 + off.1, card.0, card.1, &card.2);
                    if was.0 == i32::MIN {
                        w.show()
                    }
                }
                was = p;
                fresh = false
            }
            let mut m = MSG::default();
            while unsafe { PeekMessageW(&mut m, None, 0, 0, PM_REMOVE) }.as_bool() {
                unsafe {
                    DispatchMessageW(&m);
                }
            }
            std::thread::sleep(Duration::from_millis(8));
        }
        let p = at();
        drop(w);
        SAYS.lock().unwrap().clear();
        BUSY.store(false, Relaxed);
        end(if back || aim::under(p.0, p.1).is_some_and(|h| h.0 as isize == own) {
            End::Back
        } else {
            match look(p, own) {
                Some(d) => End::Into(d),
                None => End::Nowhere,
            }
        });
    });
}

fn look((x, y): (i32, i32), own: isize) -> Option<PathBuf> {
    if aim::under(x, y).is_some_and(|h| h.0 as isize == own) {
        None
    } else {
        aim::drop_at(x, y)
    }
}

/// White words on black: how light a pixel is says how much of it a letter covers.
fn words(t: &str, px: i32, bold: bool, most: i32) -> (i32, i32, Vec<u8>) {
    unsafe {
        let s = GetDC(None);
        let dc = CreateCompatibleDC(Some(s));
        let f = CreateFontW(
            -px,
            0,
            0,
            0,
            if bold { 600 } else { 400 },
            0,
            0,
            0,
            DEFAULT_CHARSET,
            OUT_DEFAULT_PRECIS,
            CLIP_DEFAULT_PRECIS,
            ANTIALIASED_QUALITY,
            0,
            w!("Segoe UI"),
        );
        let of = SelectObject(dc, f.into());
        let mut u: Vec<u16> = t.encode_utf16().collect();
        let mut r = RECT { right: most, bottom: px * 2, ..Default::default() };
        let k = DT_SINGLELINE | DT_NOPREFIX | DT_END_ELLIPSIS;
        DrawTextW(dc, &mut u, &mut r, k | DT_CALCRECT);
        let (w, h) = (r.right.clamp(1, most), r.bottom.max(1));
        let bi = BITMAPINFO {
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
        let mut p = std::ptr::null_mut();
        let mut v = vec![0u8; (w * h) as usize];
        if let Ok(b) = CreateDIBSection(Some(s), &bi, DIB_RGB_COLORS, &mut p, None, 0) {
            let o = SelectObject(dc, b.into());
            SetTextColor(dc, COLORREF(0xffffff));
            SetBkMode(dc, TRANSPARENT);
            let mut u: Vec<u16> = t.encode_utf16().collect();
            let mut r = RECT { right: w, bottom: h, ..Default::default() };
            DrawTextW(dc, &mut u, &mut r, k);
            let _ = GdiFlush();
            for (i, d) in v.iter_mut().enumerate() {
                *d = *(p as *const u8).add(i * 4 + 1)
            }
            SelectObject(dc, o);
            let _ = DeleteObject(b.into());
        }
        SelectObject(dc, of);
        let _ = DeleteObject(f.into());
        let _ = DeleteDC(dc);
        ReleaseDC(None, s);
        (w, h, v)
    }
}

/// The card: what is carried, and where it would land.
fn draw(title: &str, to: Option<&Path>, s: f32) -> (i32, i32, Vec<u8>) {
    let z = |v: f32| (v * s).round() as i32;
    let sub = match to {
        Some(p) => format!("Save in {}", name(p)),
        None => "Let go on the desktop or a folder".into(),
    };
    *SAYS.lock().unwrap() = sub.clone();
    let a = words(title, z(14.0), true, z(260.0));
    let b = words(&sub, z(12.0), false, z(260.0));
    let (l, pad) = (z(40.0), z(14.0));
    let w = l + a.0.max(b.0) + pad;
    let h = z(10.0) * 2 + a.1 + z(1.0) + b.1;
    let mut v = vec![0u8; (w * h * 4) as usize];
    let edge: [f32; 3] = if to.is_some() { [255.0, 224.0, 53.0] } else { [140.0, 116.0, 98.0] };
    let base = [34.0f32, 20.0, 13.0];
    let r = 14.0 * s;
    let (hw, hh) = (w as f32 / 2.0, h as f32 / 2.0); // blue, green, red
    let mut put = |x: i32, y: i32, c: [f32; 3], k: f32| {
        if x >= 0 && y >= 0 && x < w && y < h && k > 0.0 {
            let i = ((y * w + x) * 4) as usize;
            let k = k.min(1.0);
            for n in 0..3 {
                v[i + n] = (v[i + n] as f32 * (1.0 - k) + c[n] * k) as u8
            }
            v[i + 3] = (v[i + 3] as f32 * (1.0 - k) + 255.0 * k) as u8
        }
    };
    for y in 0..h {
        for x in 0..w {
            let (dx, dy) = ((x as f32 + 0.5 - hw).abs() - hw + r, (y as f32 + 0.5 - hh).abs() - hh + r);
            let d = (dx.max(0.0).powi(2) + dy.max(0.0).powi(2)).sqrt() + dx.max(dy).min(0.0) - r;
            let fill = (0.5 - d).clamp(0.0, 1.0);
            put(x, y, base, fill * 0.97);
            put(x, y, edge, fill * (d + 1.6 * s + 0.5).clamp(0.0, 1.0));
            // An arrow into a tray.
            let (u, t) = ((x as f32 + 0.5 - 22.0 * s) / s, (y as f32 + 0.5 - hh) / s);
            let line = |ax: f32, ay: f32, bx: f32, by: f32| {
                let (px, py, qx, qy) = (u - ax, t - ay, bx - ax, by - ay);
                let k = ((px * qx + py * qy) / (qx * qx + qy * qy)).clamp(0.0, 1.0);
                ((px - qx * k).powi(2) + (py - qy * k).powi(2)).sqrt()
            };
            let d = [
                line(0.0, -8.0, 0.0, 3.0),
                line(-4.5, -1.0, 0.0, 3.5),
                line(4.5, -1.0, 0.0, 3.5),
                line(-8.0, 4.0, -8.0, 8.0),
                line(-8.0, 8.0, 8.0, 8.0),
                line(8.0, 8.0, 8.0, 4.0),
            ]
            .into_iter()
            .fold(f32::MAX, f32::min);
            put(x, y, edge, (1.4 - d) * s.max(1.0));
        }
    }
    for (m, top, c) in [(&a, z(10.0), [255.0f32, 246.0, 238.0]), (&b, z(11.0) + a.1, [214.0, 190.0, 172.0])] {
        for y in 0..m.1 {
            for x in 0..m.0 {
                put(l + x, top + y, c, m.2[(y * m.0 + x) as usize] as f32 / 255.0)
            }
        }
    }
    (w, h, v)
}

#[cfg(feature = "lab")]
pub fn sample(p: &Path) {
    for (n, t, to, s) in [
        ("carry-1", "IMG_0001.jpg and 11 more", None, 1.0),
        (
            "carry-2",
            "A photo with quite a long name that goes on and on.jpg",
            Some(Path::new("C:\\Users\\me\\Desktop")),
            2.0,
        ),
    ] {
        let (w, h, mut v) = draw(t, to, s);
        v.chunks_mut(4).for_each(|c| c.swap(0, 2));
        let _ = image::save_buffer(p.join(format!("{n}.png")), &v, w as u32, h as u32, image::ColorType::Rgba8);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn the_card_has_words_and_an_edge() {
        let (w, h, v) = draw("a.jpg", Some(Path::new("C:\\x\\Trips")), 1.0);
        assert_eq!(v.len(), (w * h * 4) as usize);
        assert!(w > 90 && h > 30);
        assert_eq!(v[3], 0);
        assert!(v[((h / 2) * w * 4 + 3) as usize] > 200);
        assert!(v.chunks(4).filter(|c| c[0] > 200 && c[1] > 200 && c[2] > 200).count() > 20);
    }
}
