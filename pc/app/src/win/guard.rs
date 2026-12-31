//! Windows shields programs that run as administrator, like Task Manager: keys, clicks and even the pointer's movement
//! from an ordinary program stop there without a word. This keeps the pointer moving anyway, so nobody gets trapped,
//! lets go of whatever was held, and tells the phone what Windows didn't let through. No click, key or scroll ever gets
//! into a shielded window this way: what is shielded stays shielded.
use super::{aim::Sprite, front, keys, shot};
use linkwand_core::input::Input;
use std::collections::HashMap;
use std::sync::{
    atomic::{AtomicBool, AtomicU64, Ordering::Relaxed},
    Mutex,
};
use std::time::{Duration, Instant};
use windows::Win32::{Foundation::*, UI::WindowsAndMessaging::*};

/// How often something was refused. The phone sees the number change.
pub static REFUSED: AtomicU64 = AtomicU64::new(0);
static HELD: Mutex<Vec<Input>> = Mutex::new(Vec::new());
static OWED: Mutex<Vec<Input>> = Mutex::new(Vec::new());
static KNOWN: Mutex<Option<HashMap<u32, (Option<String>, Instant)>>> = Mutex::new(None);
static LAST: Mutex<Option<Instant>> = Mutex::new(None);
/// When taking the front from a shielded window last failed. Trying at every movement would only make everything slow.
static TRIED: Mutex<Option<Instant>> = Mutex::new(None);

/// The name of the program this window belongs to, if Windows shields it from us.
fn shield(h: HWND) -> Option<String> {
    if h.is_invalid() {
        return None;
    }
    let mut pid = 0;
    unsafe {
        GetWindowThreadProcessId(h, Some(&mut pid));
    }
    if pid == 0 {
        return None;
    }
    let mut k = KNOWN.lock().unwrap();
    let k = k.get_or_insert_with(Default::default);
    if let Some((n, t)) = k.get(&pid) {
        if t.elapsed() < Duration::from_secs(4) {
            return n.clone();
        }
    }
    if k.len() > 300 {
        k.clear()
    }
    let n = front::above(h).then(|| front::app(h).1).map(|n| if n.is_empty() { "This program".into() } else { n });
    k.insert(pid, (n.clone(), Instant::now()));
    n
}

fn root(p: POINT) -> HWND {
    unsafe { GetAncestor(WindowFromPoint(p), GA_ROOT) }
}

pub fn at(x: i32, y: i32) -> bool {
    shield(root(POINT { x, y })).is_some()
}

/// What lies under the pointer, and what is in front.
pub fn sight() -> (Option<String>, Option<String>) {
    let mut p = POINT::default();
    let under = if unsafe { GetCursorPos(&mut p) }.is_ok() { shield(root(p)) } else { None };
    (under, shield(unsafe { GetForegroundWindow() }))
}

#[derive(Debug, PartialEq)]
enum Way {
    Send,
    Place,
    Refuse,
    Owe,
}

/// Pure, so it can be tested: what to do with one thing from the phone.
fn way(i: &Input, over: bool, front: bool, held: bool) -> Way {
    match i {
        Input::Move(..) | Input::Place(..) => {
            if over || front {
                Way::Place
            } else {
                Way::Send
            }
        }
        Input::Button(_, false) => {
            if over {
                if held {
                    Way::Owe
                } else {
                    Way::Refuse
                }
            } else {
                Way::Send
            }
        }
        Input::Key(_, false) => {
            if front {
                if held {
                    Way::Owe
                } else {
                    Way::Refuse
                }
            } else {
                Way::Send
            }
        }
        Input::Button(..) | Input::Wheel(..) => {
            if over {
                Way::Refuse
            } else {
                Way::Send
            }
        }
        Input::Key(..) | Input::Text(_) => {
            if front {
                Way::Refuse
            } else {
                Way::Send
            }
        }
    }
}

fn same(a: &Input, b: &Input) -> bool {
    match (a, b) {
        (Input::Button(x, _), Input::Button(y, _)) => x == y,
        (Input::Key(x, _), Input::Key(y, _)) => x == y,
        _ => false,
    }
}

fn note(i: &Input) {
    let mut h = HELD.lock().unwrap();
    match i {
        Input::Button(_, d) | Input::Key(_, d) => {
            h.retain(|x| !same(x, i));
            if *d {
                h.push(i.clone())
            }
        }
        _ => {}
    }
}

/// Is a mouse button held from the phone? Then the pointer stops at the edge of a shielded window instead of taking the
/// drag in there.
pub fn dragging() -> bool {
    HELD.lock().unwrap().iter().any(|i| matches!(i, Input::Button(..)))
}

pub fn send(list: &[Input]) {
    *LAST.lock().unwrap() = Some(Instant::now());
    let (over, mut ahead) = sight();
    // Whoever moves the pointer wants to use it. Words and keys never do this: they were meant for the window in front.
    if ahead.is_some()
        && list
            .iter()
            .any(|i| matches!(i, Input::Move(..) | Input::Place(..) | Input::Wheel(..) | Input::Button(_, true)))
    {
        let mut t = TRIED.lock().unwrap();
        if t.is_none_or(|t| t.elapsed() > Duration::from_secs(3)) {
            let (ok, _) = free(false);
            *t = if ok { None } else { Some(Instant::now()) };
            ahead = sight().1;
            front::again()
        }
    }
    if over.is_none() && ahead.is_none() {
        settle();
        for i in list {
            note(i)
        }
        keys::send(list);
        if at_pointer() {
            front::again()
        }
        return;
    }
    let mut go: Vec<Input> = vec![];
    let mut no = false;
    let flush = |go: &mut Vec<Input>| {
        if !go.is_empty() {
            keys::send(go);
            go.clear()
        }
    };
    for i in list {
        let held = HELD.lock().unwrap().iter().any(|h| same(h, i));
        match way(i, over.is_some(), ahead.is_some(), held) {
            Way::Send => {
                note(i);
                go.push(i.clone())
            }
            Way::Place => {
                flush(&mut go);
                keys::place(i)
            }
            Way::Owe => {
                note(i);
                go.push(i.clone());
                OWED.lock().unwrap().push(i.clone())
            }
            Way::Refuse => no |= !matches!(i, Input::Button(_, false) | Input::Key(_, false)),
        }
    }
    flush(&mut go);
    if no {
        REFUSED.fetch_add(1, Relaxed);
    }
    if no || sight() != (over, ahead) {
        front::again()
    }
    mark();
}

fn at_pointer() -> bool {
    sight().0.is_some()
}

/// What had to be let go over a shielded window is let go once more outside, in case Windows didn't hear it.
pub fn settle() {
    let l = std::mem::take(&mut *OWED.lock().unwrap());
    if !l.is_empty() {
        keys::send(&l)
    }
}

/// Called now and then while the phone is on: the person may have left with the real mouse, or closed the window.
pub fn look() {
    let (o, a) = sight();
    if o.is_none() && a.is_none() {
        settle()
    } else if o.is_some() {
        mark()
    }
}

// ---- a small lock beside the pointer ----
static SHOWN: AtomicBool = AtomicBool::new(false);

fn lock(n: i32) -> Vec<u8> {
    let mut v = vec![0u8; (n * n * 4) as usize];
    let u = n as f32 / 32.0;
    let cover = |d: f32| (0.5 - d).clamp(0.0, 1.0);
    for y in 0..n {
        for x in 0..n {
            let (fx, fy) = (x as f32 + 0.5, y as f32 + 0.5);
            let c = n as f32 / 2.0;
            let disc = cover(((fx - c).powi(2) + (fy - c).powi(2)).sqrt() - 14.5 * u);
            let ring = disc - cover(((fx - c).powi(2) + (fy - c).powi(2)).sqrt() - 13.0 * u);
            let body = {
                let (dx, dy) = ((fx - c).abs() - 5.2 * u, (fy - 18.6 * u).abs() - 4.0 * u);
                cover((dx.max(0.0).powi(2) + dy.max(0.0).powi(2)).sqrt() + dx.max(dy).min(0.0) - 1.2 * u)
            };
            let bow = {
                let d = ((fx - c).powi(2) + (fy - 13.2 * u).powi(2)).sqrt();
                if fy < 13.2 * u {
                    cover((d - 3.9 * u).abs() - 1.1 * u)
                } else if fy < 16.0 * u {
                    cover(((fx - c).abs() - 3.9 * u).abs() - 1.1 * u)
                } else {
                    0.0
                }
            };
            let ink = body.max(bow).max(ring.max(0.0));
            let i = ((y * n + x) * 4) as usize;
            let (bg, fg) = ([38.0f32, 18.0, 12.0], [66.0f32, 186.0, 255.0]); // deep blue and amber, as blue green red
            for k in 0..3 {
                v[i + k] = ((bg[k] * (1.0 - ink) + fg[k] * ink) * disc) as u8
            }
            v[i + 3] = (disc * 240.0) as u8;
        }
    }
    v
}

/// Follows the pointer while the phone leads it over a shielded window, and is gone the moment it's out.
fn mark() {
    if !sight().0.is_some() || SHOWN.swap(true, Relaxed) {
        return;
    }
    std::thread::spawn(|| {
        let mut p = POINT::default();
        unsafe {
            let _ = GetCursorPos(&mut p);
        }
        let s = shot::monitors().iter().find(|a| a.has(p.x, p.y)).map(shot::dpi).unwrap_or(1.0);
        let n = (32.0 * s) as i32;
        let px = lock(n);
        let off = (16.0 * s) as i32;
        if let Ok(w) = Sprite::new(p.x + off, p.y + off, n, n) {
            let mut was = (i32::MIN, 0);
            loop {
                if sight().0.is_none() || LAST.lock().unwrap().is_none_or(|t| t.elapsed() > Duration::from_secs(4)) {
                    break;
                }
                let mut p = POINT::default();
                unsafe {
                    let _ = GetCursorPos(&mut p);
                }
                if (p.x, p.y) != was {
                    if w.draw(p.x + off, p.y + off, n, n, &px).is_err() {
                        break;
                    }
                    if was.0 == i32::MIN {
                        w.show()
                    }
                    was = (p.x, p.y)
                }
                let mut m = MSG::default();
                while unsafe { PeekMessageW(&mut m, None, 0, 0, PM_REMOVE) }.as_bool() {
                    unsafe {
                        DispatchMessageW(&m);
                    }
                }
                std::thread::sleep(Duration::from_millis(16));
            }
        }
        SHOWN.store(false, Relaxed);
        front::again();
    });
}

/// While a shielded window is in front, Windows ignores everything an ordinary program sends, on the whole screen. An
/// unseen window of our own, put away and brought back, may take the front the way any program's window does, and hands
/// it to the desktop: no window moves, closes or gets covered, the shielded one only isn't in front any more. Says how
/// it went and how long it took.
fn free(app: bool) -> (bool, u128) {
    let t = Instant::now();
    let ok = std::thread::spawn(move || unsafe {
        use windows::{core::w, Win32::System::LibraryLoader::GetModuleHandleW};
        let Ok(i) = GetModuleHandleW(None) else { return false };
        extern "system" fn proc(h: HWND, m: u32, a: WPARAM, b: LPARAM) -> LRESULT {
            unsafe { DefWindowProcW(h, m, a, b) }
        }
        let c = w!("LinkWandFront");
        RegisterClassW(&WNDCLASSW {
            lpfnWndProc: Some(proc),
            hInstance: i.into(),
            lpszClassName: c,
            ..Default::default()
        });
        let Ok(h) = CreateWindowExW(
            WS_EX_LAYERED | if app { WS_EX_APPWINDOW } else { WS_EX_TOOLWINDOW },
            c,
            w!("LinkWand"),
            WS_POPUP | WS_MINIMIZEBOX | WS_SYSMENU,
            0,
            0,
            1,
            1,
            None,
            None,
            Some(i.into()),
            None,
        ) else {
            return false;
        };
        let _ = SetLayeredWindowAttributes(h, COLORREF(0), 0, LWA_ALPHA);
        let pump = |ms: u64, done: &dyn Fn() -> bool| {
            let end = Instant::now() + Duration::from_millis(ms);
            let mut m = MSG::default();
            loop {
                while PeekMessageW(&mut m, None, 0, 0, PM_REMOVE).as_bool() {
                    DispatchMessageW(&m);
                }
                if done() {
                    return true;
                }
                if Instant::now() > end {
                    return false;
                }
                std::thread::sleep(Duration::from_millis(2))
            }
        };
        let _ = ShowWindow(h, SW_SHOWMINIMIZED);
        pump(20, &|| false);
        let _ = ShowWindow(h, SW_RESTORE);
        let mut ok = pump(300, &|| GetForegroundWindow() == h);
        if ok {
            // The desktop, as after a click on it. Where that runs as administrator too, the ordinary window that lies
            // on top.
            let to = Some(GetShellWindow())
                .filter(|s| !s.is_invalid() && shield(*s).is_none())
                .or_else(|| shot::windows().into_iter().find(|w| shield(*w).is_none()));
            if let Some(t) = to {
                let _ = SetForegroundWindow(t);
            }
            ok = pump(300, &|| {
                let f = GetForegroundWindow();
                f != h && shield(f).is_none()
            })
        }
        let _ = DestroyWindow(h);
        ok || shield(GetForegroundWindow()).is_none()
    })
    .join()
    .unwrap_or(false);
    (ok, t.elapsed().as_millis())
}

/// Tries one way of moving the pointer, whatever is below it or in front, and tells where it was, where it is, and what
/// Windows said.
#[cfg(feature = "lab")]
pub fn attempt(how: &str, dx: i32, dy: i32) -> serde_json::Value {
    use windows::Win32::{
        Graphics::Gdi::*,
        UI::{HiDpi::*, Input::KeyboardAndMouse::*},
    };
    let at = || {
        let mut p = POINT::default();
        let ok = unsafe { GetCursorPos(&mut p) }.is_ok();
        (p.x, p.y, ok)
    };
    let a = at();
    let rel = || unsafe {
        SendInput(
            &[INPUT {
                r#type: INPUT_MOUSE,
                Anonymous: INPUT_0 { mi: MOUSEINPUT { dx, dy, dwFlags: MOUSEEVENTF_MOVE, ..Default::default() } },
            }],
            size_of::<INPUT>() as i32,
        )
    };
    let said =
        |r: windows::core::Result<()>| r.map(|_| "ok".to_string()).unwrap_or_else(|e| format!("{:x}", e.code().0));
    let r = unsafe {
        match how {
            "send" => format!("{} sent", rel()),
            "abs" => {
                let (w, h) = (GetSystemMetrics(SM_CXSCREEN), GetSystemMetrics(SM_CYSCREEN));
                format!(
                    "{} sent",
                    SendInput(
                        &[INPUT {
                            r#type: INPUT_MOUSE,
                            Anonymous: INPUT_0 {
                                mi: MOUSEINPUT {
                                    dx: (a.0 + dx) * 65536 / w + 32,
                                    dy: (a.1 + dy) * 65536 / h + 32,
                                    dwFlags: MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE,
                                    ..Default::default()
                                }
                            }
                        }],
                        size_of::<INPUT>() as i32
                    )
                )
            }
            "set" => said(SetCursorPos(a.0 + dx, a.1 + dy)),
            "phys" => said(SetPhysicalCursorPos(a.0 + dx, a.1 + dy)),
            "clip" => {
                let r = said(ClipCursor(Some(&RECT {
                    left: a.0 + dx,
                    top: a.1 + dy,
                    right: a.0 + dx + 1,
                    bottom: a.1 + dy + 1,
                })));
                let _ = ClipCursor(None);
                r
            }
            // A window of our own right below the pointer: then the pointer isn't over the shielded one any more.
            "carpet" => {
                let n = 160;
                let Ok(w) = Sprite::new(a.0 - n / 2, a.1 - n / 2, n, n) else { return serde_json::json!("no window") };
                let s = GetWindowLongPtrW(w.h, GWL_EXSTYLE);
                SetWindowLongPtrW(w.h, GWL_EXSTYLE, s & !(WS_EX_TRANSPARENT.0 as isize));
                let mut px = vec![0u8; (n * n * 4) as usize];
                px.chunks_mut(4).for_each(|c| c[3] = 1);
                let d = w.draw(a.0 - n / 2, a.1 - n / 2, n, n, &px);
                w.show();
                let pump = || {
                    let end = Instant::now() + Duration::from_millis(60);
                    let mut m = MSG::default();
                    while Instant::now() < end {
                        while PeekMessageW(&mut m, None, 0, 0, PM_REMOVE).as_bool() {
                            DispatchMessageW(&m);
                        }
                        std::thread::sleep(Duration::from_millis(4))
                    }
                };
                pump();
                let own = WindowFromPoint(POINT { x: a.0, y: a.1 }) == w.h;
                let k = rel();
                pump();
                let b = at();
                let s = SetCursorPos(b.0 + dx, b.1 + dy);
                pump();
                format!(
                    "drawn {}, ours below: {own}, {k} sent, after sending {:?}, then set {}",
                    d.is_ok(),
                    (b.0, b.1),
                    said(s)
                )
            }
            _ => String::new(),
        }
    };
    let _ = GetThreadDpiAwarenessContext;
    let _ = GetDC;
    std::thread::sleep(Duration::from_millis(40));
    let b = at();
    serde_json::json!({"from": [a.0, a.1], "to": [b.0, b.1], "moved": a != b, "said": r})
}

/// Tries one way of bringing an ordinary window to the front while a shielded one is there.
#[cfg(feature = "lab")]
pub fn regain(how: &str, title: &str) -> serde_json::Value {
    use windows::{
        core::*,
        Win32::{
            System::{Com::*, Threading::*},
            UI::{Accessibility::*, Shell::*},
        },
    };
    let front = || {
        let h = unsafe { GetForegroundWindow() };
        format!("{} ({})", shot::title(h), front::app(h).1)
    };
    let a = front();
    let t = HSTRING::from(title);
    let h = unsafe { FindWindowW(PCWSTR::null(), &t) }.unwrap_or_default();
    let how = how.to_string();
    let hh = h.0 as isize;
    let said =
        |r: windows::core::Result<()>| r.map(|_| "ok".to_string()).unwrap_or_else(|e| format!("{:x}", e.code().0));
    let r = std::thread::spawn(move || unsafe {
        let h = HWND(hh as _);
        let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
        let shell = || CoCreateInstance::<_, IShellDispatch5>(&Shell, None, CLSCTX_ALL);
        let r = match how.as_str() {
            "own tool" => format!("{:?} ms", free(false)),
            "own app" => format!("{:?} ms", free(true)),
            "set" => SetForegroundWindow(h).as_bool().to_string(),
            "switch" => {
                SwitchToThisWindow(h, true);
                "asked".into()
            }
            "own" => match Sprite::new(0, 0, 60, 60) {
                Ok(w) => {
                    let _ = w.draw(0, 0, 60, 60, &[200; 14400]);
                    w.show();
                    let r = SetForegroundWindow(w.h).as_bool();
                    let end = Instant::now() + Duration::from_millis(300);
                    let mut m = MSG::default();
                    while Instant::now() < end {
                        while PeekMessageW(&mut m, None, 0, 0, PM_REMOVE).as_bool() {
                            DispatchMessageW(&m);
                        }
                        std::thread::sleep(Duration::from_millis(4))
                    }
                    format!("{r}, ours in front: {}", GetForegroundWindow() == w.h)
                }
                Err(e) => e.to_string(),
            },
            "attach" => {
                let f = GetWindowThreadProcessId(GetForegroundWindow(), None);
                let r = AttachThreadInput(GetCurrentThreadId(), f, true).as_bool();
                let s = SetForegroundWindow(h).as_bool();
                let _ = AttachThreadInput(GetCurrentThreadId(), f, false);
                format!("attached {r}, {s}")
            }
            "raise" => said(BringWindowToTop(h)),
            "desktop" => said(shell().and_then(|s| s.ToggleDesktop())),
            "switcher" => said(shell().and_then(|s| s.WindowSwitcher())),
            "minimize" => said(shell().and_then(|s| s.MinimizeAll())),
            "focus" => said(
                CoCreateInstance::<_, IUIAutomation>(&CUIAutomation, None, CLSCTX_ALL)
                    .and_then(|u| u.ElementFromHandle(h))
                    .and_then(|e| e.SetFocus()),
            ),
            "restore" => {
                let _ = ShowWindow(h, SW_MINIMIZE);
                std::thread::sleep(Duration::from_millis(300));
                let _ = ShowWindow(h, SW_RESTORE);
                "asked".into()
            }
            _ => String::new(),
        };
        CoUninitialize();
        r
    })
    .join()
    .unwrap_or_default();
    std::thread::sleep(Duration::from_millis(900));
    serde_json::json!({"before": a, "after": front(), "said": r})
}

#[cfg(feature = "lab")]
pub fn marked() -> bool {
    SHOWN.load(Relaxed)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn what_goes_where() {
        let m = Input::Move(8, 8);
        let (d, u) = (Input::Button(0, true), Input::Button(0, false));
        let (kd, ku) = (Input::Key(65, true), Input::Key(65, false));
        assert_eq!(
            [way(&m, false, false, false), way(&m, true, false, false), way(&m, false, true, false)],
            [Way::Send, Way::Place, Way::Place]
        );
        assert_eq!(
            [
                way(&d, true, false, false),
                way(&d, false, true, false),
                way(&u, true, false, true),
                way(&u, false, true, true)
            ],
            [Way::Refuse, Way::Send, Way::Owe, Way::Send]
        );
        assert_eq!(
            [way(&kd, false, true, false), way(&kd, true, false, false), way(&ku, false, true, true)],
            [Way::Refuse, Way::Send, Way::Owe]
        );
        assert_eq!(
            [
                way(&Input::Wheel(120, 0), true, true, false),
                way(&Input::Text("a".into()), true, true, false),
                way(&Input::Text("a".into()), true, false, false)
            ],
            [Way::Refuse, Way::Refuse, Way::Send]
        );
    }

    #[test]
    fn the_lock_is_there() {
        let v = lock(32);
        assert_eq!(v[3], 0);
        assert!(v[(16 * 32 + 16) * 4 + 3] > 200);
        assert!(v.chunks(4).any(|c| c[2] > 200 && c[0] < 120));
    }
}
