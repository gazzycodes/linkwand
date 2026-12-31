//! Moves the pointer and presses keys, the way a real mouse and keyboard would.
use linkwand_core::input::Input;
use std::sync::Mutex;
use windows::Win32::{
    Foundation::POINT,
    UI::{Input::KeyboardAndMouse::*, WindowsAndMessaging::*},
};

/// Where the pointer is between pixels, so slow movements aren't lost to rounding.
static AT: Mutex<(f64, f64, i32, i32)> = Mutex::new((0.0, 0.0, i32::MIN, 0));

fn screen() -> (i32, i32, i32, i32) {
    unsafe {
        (
            GetSystemMetrics(SM_XVIRTUALSCREEN),
            GetSystemMetrics(SM_YVIRTUALSCREEN),
            GetSystemMetrics(SM_CXVIRTUALSCREEN).max(1),
            GetSystemMetrics(SM_CYVIRTUALSCREEN).max(1),
        )
    }
}

fn mouse(flags: MOUSE_EVENT_FLAGS, x: i32, y: i32, data: u32) -> INPUT {
    INPUT {
        r#type: INPUT_MOUSE,
        Anonymous: INPUT_0 {
            mi: MOUSEINPUT { dx: x, dy: y, mouseData: data, dwFlags: flags, time: 0, dwExtraInfo: 0 },
        },
    }
}

fn to(x: i32, y: i32) -> INPUT {
    let (l, t, w, h) = screen();
    let scale = |v: i32, n: i32| ((v as i64 * 65536 + 32768) / n as i64) as i32;
    mouse(MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK, scale(x - l, w), scale(y - t, h), 0)
}

fn key(k: KEYBDINPUT) -> INPUT {
    INPUT { r#type: INPUT_KEYBOARD, Anonymous: INPUT_0 { ki: k } }
}

fn press(vk: u16, down: bool) -> INPUT {
    let scan = unsafe { MapVirtualKeyW(vk as u32, MAPVK_VK_TO_VSC_EX) };
    // These sit on the grey part of a keyboard and carry a mark that says so.
    let extended =
        scan >> 8 == 0xE0 || matches!(vk, 0x21..=0x28 | 0x2C..=0x2E | 0x5B..=0x5D | 0x6F | 0x90 | 0xA3 | 0xA5..=0xB7);
    let mut f = KEYBD_EVENT_FLAGS(0);
    if extended {
        f |= KEYEVENTF_EXTENDEDKEY
    }
    if !down {
        f |= KEYEVENTF_KEYUP
    }
    key(KEYBDINPUT { wVk: VIRTUAL_KEY(vk), wScan: (scan & 0xff) as u16, dwFlags: f, time: 0, dwExtraInfo: 0 })
}

/// Moves the pointer by putting it somewhere. Windows allows that also where it ignores a mouse that isn't real.
pub fn place(i: &Input) {
    let mut p = POINT::default();
    let mut at = AT.lock().unwrap();
    if unsafe { GetCursorPos(&mut p) }.is_err() {
        return;
    }
    let n = match i {
        Input::Move(dx, dy) => step(&mut at, p, *dx, *dy),
        Input::Place(m, x, y) => match super::shot::monitors().get(*m as usize) {
            Some(r) => (r.x + (*x as i64 * r.w as i64 / 65536) as i32, r.y + (*y as i64 * r.h as i64 / 65536) as i32),
            None => return,
        },
        _ => return,
    };
    if super::guard::dragging() && super::guard::at(n.0, n.1) {
        at.2 = i32::MIN;
        return;
    }
    unsafe {
        let _ = SetCursorPos(n.0, n.1);
    }
    at.2 = n.0;
    at.3 = n.1;
}

fn step(at: &mut (f64, f64, i32, i32), p: POINT, dx: i16, dy: i16) -> (i32, i32) {
    // Someone moved the real mouse, or the pointer hit an edge: go on from where it is.
    if (p.x, p.y) != (at.2, at.3) {
        at.0 = p.x as f64;
        at.1 = p.y as f64
    }
    let (l, t, w, h) = screen();
    at.0 = (at.0 + dx as f64 / 8.0).clamp(l as f64, (l + w - 1) as f64);
    at.1 = (at.1 + dy as f64 / 8.0).clamp(t as f64, (t + h - 1) as f64);
    (at.0.round() as i32, at.1.round() as i32)
}

pub fn send(list: &[Input]) {
    let mut o: Vec<INPUT> = Vec::new();
    for i in list {
        match i {
            Input::Move(dx, dy) => {
                let mut p = POINT::default();
                let mut at = AT.lock().unwrap();
                if unsafe { GetCursorPos(&mut p) }.is_err() {
                    continue;
                }
                // Someone moved the real mouse, or the pointer hit an edge: go on from where it is.
                if o.is_empty() && (p.x, p.y) != (at.2, at.3) {
                    at.0 = p.x as f64;
                    at.1 = p.y as f64
                }
                let (l, t, w, h) = screen();
                at.0 = (at.0 + *dx as f64 / 8.0).clamp(l as f64, (l + w - 1) as f64);
                at.1 = (at.1 + *dy as f64 / 8.0).clamp(t as f64, (t + h - 1) as f64);
                let n = (at.0.round() as i32, at.1.round() as i32);
                if super::guard::dragging() && super::guard::at(n.0, n.1) {
                    at.2 = i32::MIN;
                    continue;
                }
                if n != (at.2, at.3) || (p.x, p.y) != n {
                    o.push(to(n.0, n.1))
                }
                at.2 = n.0;
                at.3 = n.1;
            }
            Input::Button(b, d) => {
                let b = if *b < 2 && unsafe { GetSystemMetrics(SM_SWAPBUTTON) } != 0 { 1 - *b } else { *b };
                let (f, data) = match (b, d) {
                    (0, true) => (MOUSEEVENTF_LEFTDOWN, 0),
                    (0, _) => (MOUSEEVENTF_LEFTUP, 0),
                    (1, true) => (MOUSEEVENTF_RIGHTDOWN, 0),
                    (1, _) => (MOUSEEVENTF_RIGHTUP, 0),
                    (2, true) => (MOUSEEVENTF_MIDDLEDOWN, 0),
                    (2, _) => (MOUSEEVENTF_MIDDLEUP, 0),
                    (n, true) => (MOUSEEVENTF_XDOWN, n as u32 - 2),
                    (n, _) => (MOUSEEVENTF_XUP, n as u32 - 2),
                };
                o.push(mouse(f, 0, 0, data));
            }
            Input::Wheel(v, h) => {
                if *v != 0 {
                    o.push(mouse(MOUSEEVENTF_WHEEL, 0, 0, *v as i32 as u32))
                }
                if *h != 0 {
                    o.push(mouse(MOUSEEVENTF_HWHEEL, 0, 0, *h as i32 as u32))
                }
            }
            Input::Key(k, d) => o.push(press(*k, *d)),
            Input::Text(t) => {
                for u in t.replace("\r\n", "\n").encode_utf16() {
                    match u {
                        10 => o.extend([press(0x0D, true), press(0x0D, false)]),
                        9 => o.extend([press(9, true), press(9, false)]),
                        8 => o.extend([press(8, true), press(8, false)]),
                        u => {
                            for f in [KEYEVENTF_UNICODE, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP] {
                                o.push(key(KEYBDINPUT {
                                    wVk: VIRTUAL_KEY(0),
                                    wScan: u,
                                    dwFlags: f,
                                    time: 0,
                                    dwExtraInfo: 0,
                                }))
                            }
                        }
                    }
                }
            }
            Input::Place(m, x, y) => {
                if let Some(r) = super::shot::monitors().get(*m as usize) {
                    o.push(to(
                        r.x + (*x as i64 * r.w as i64 / 65536) as i32,
                        r.y + (*y as i64 * r.h as i64 / 65536) as i32,
                    ))
                }
            }
        }
    }
    for c in o.chunks(500) {
        unsafe {
            SendInput(c, std::mem::size_of::<INPUT>() as i32);
        }
    }
}
