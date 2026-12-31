//! Point to grab, on the PC's side: shows the markers for the phone's camera, and finds out what is at the place it
//! points to.
use super::{
    front, shell,
    shot::{self, Area},
};
use anyhow::{bail, Context, Result};
use linkwand_core::{card, marks};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::sync::{mpsc, Mutex, OnceLock};
use std::time::{Duration, SystemTime};
use windows::core::{w, Interface, BSTR};
use windows::Win32::{
    Foundation::*,
    Graphics::Gdi::*,
    System::{Com::*, LibraryLoader::GetModuleHandleW, Threading::*, Variant::*},
    UI::{Accessibility::*, Shell::*, WindowsAndMessaging::*},
};

// ---- the markers ----

enum Do {
    Show(bool),
    Quit,
}
static TX: OnceLock<Mutex<mpsc::Sender<Do>>> = OnceLock::new();

/// Windows that are only a picture: always on top, clicks go through, never in front of the keyboard.
pub struct Sprite {
    pub h: HWND,
}

impl Sprite {
    pub fn new(x: i32, y: i32, w: i32, h: i32) -> Result<Sprite> {
        unsafe {
            let i = GetModuleHandleW(None)?;
            let c = w!("LinkWandLight");
            extern "system" fn proc(h: HWND, m: u32, a: WPARAM, b: LPARAM) -> LRESULT {
                unsafe { DefWindowProcW(h, m, a, b) }
            }
            RegisterClassW(&WNDCLASSW {
                lpfnWndProc: Some(proc),
                hInstance: i.into(),
                lpszClassName: c,
                ..Default::default()
            });
            Ok(Sprite {
                h: CreateWindowExW(
                    WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE,
                    c,
                    w!(""),
                    WS_POPUP,
                    x,
                    y,
                    w,
                    h,
                    None,
                    None,
                    Some(i.into()),
                    None,
                )?,
            })
        }
    }

    /// `px` holds blue, green, red, alpha for each pixel, colours already multiplied by alpha.
    pub fn draw(&self, x: i32, y: i32, w: i32, h: i32, px: &[u8]) -> Result<()> {
        unsafe {
            let s = GetDC(None);
            let dc = CreateCompatibleDC(Some(s));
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
            let b = CreateDIBSection(Some(s), &bi, DIB_RGB_COLORS, &mut p, None, 0);
            if b.is_err() || p.is_null() {
                let _ = DeleteDC(dc);
                ReleaseDC(None, s);
                bail!("no picture possible")
            }
            let b = b?;
            std::ptr::copy_nonoverlapping(px.as_ptr(), p as *mut u8, (w * h * 4) as usize);
            let old = SelectObject(dc, b.into());
            let f = BLENDFUNCTION {
                BlendOp: AC_SRC_OVER as u8,
                BlendFlags: 0,
                SourceConstantAlpha: 255,
                AlphaFormat: AC_SRC_ALPHA as u8,
            };
            let r = UpdateLayeredWindow(
                self.h,
                Some(s),
                Some(&POINT { x, y }),
                Some(&SIZE { cx: w, cy: h }),
                Some(dc),
                Some(&POINT::default()),
                COLORREF(0),
                Some(&f),
                ULW_ALPHA,
            );
            SelectObject(dc, old);
            let _ = DeleteObject(b.into());
            let _ = DeleteDC(dc);
            ReleaseDC(None, s);
            r?;
            Ok(())
        }
    }

    pub fn show(&self) {
        unsafe {
            let _ = SetWindowPos(
                self.h,
                Some(HWND_TOPMOST),
                0,
                0,
                0,
                0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_SHOWWINDOW,
            );
        }
    }
}

impl Drop for Sprite {
    fn drop(&mut self) {
        unsafe {
            let _ = DestroyWindow(self.h);
        }
    }
}

/// Dark parts are deep blue and light parts a cool white: strong contrast for a camera, still easy on the eye.
fn picture(id: usize, unit: i32) -> Vec<u8> {
    let s = unit * 8;
    let r = unit as f32 * 0.9;
    let mut v = vec![0u8; (s * s * 4) as usize];
    for y in 0..s {
        for x in 0..s {
            let c = if marks::light(id, (x / unit) as usize, (y / unit) as usize) {
                [255u8, 248, 226]
            } else {
                [38, 14, 6]
            };
            // Rounded outer corners.
            let (fx, fy) = (x as f32 + 0.5, y as f32 + 0.5);
            let e = s as f32;
            let (dx, dy) = ((r - fx).max(fx - (e - r)).max(0.0), (r - fy).max(fy - (e - r)).max(0.0));
            let a = (r - (dx * dx + dy * dy).sqrt() + 0.5).clamp(0.0, 1.0);
            let i = ((y * s + x) * 4) as usize;
            for k in 0..3 {
                v[i + k] = (c[k] as f32 * a) as u8
            }
            v[i + 3] = (255.0 * a) as u8;
        }
    }
    v
}

fn painter() -> mpsc::Sender<Do> {
    TX.get_or_init(|| {
        let (tx, rx) = mpsc::channel();
        std::thread::spawn(move || {
            let mut up: Vec<Sprite> = vec![];
            loop {
                match rx.recv_timeout(std::time::Duration::from_millis(if up.is_empty() { 3_600_000 } else { 15 })) {
                    Ok(Do::Show(true)) if up.is_empty() => {
                        for (n, a) in shot::monitors().iter().enumerate() {
                            for m in marks::place(n, a.w, a.h) {
                                let (x, y, s) = (a.x + m.x, a.y + m.y, m.unit * 8);
                                if let Ok(w) = Sprite::new(x, y, s, s) {
                                    if w.draw(x, y, s, s, &picture(m.id, m.unit)).is_ok() {
                                        w.show();
                                        up.push(w)
                                    }
                                }
                            }
                        }
                    }
                    Ok(Do::Show(true)) => {
                        for w in &up {
                            w.show()
                        }
                    }
                    Ok(Do::Show(false)) => up.clear(),
                    Ok(Do::Quit) | Err(mpsc::RecvTimeoutError::Disconnected) => return,
                    Err(_) => {}
                }
                let mut m = MSG::default();
                while unsafe { PeekMessageW(&mut m, None, 0, 0, PM_REMOVE) }.as_bool() {
                    unsafe {
                        DispatchMessageW(&m);
                    }
                }
            }
        });
        Mutex::new(tx)
    })
    .lock()
    .unwrap()
    .clone()
}

pub fn aim(on: bool) -> Result<Value> {
    let _ = painter().send(Do::Show(on));
    if !on {
        return Ok(json!({}));
    }
    warm();
    let m: Vec<Value> = shot::monitors()
        .iter()
        .enumerate()
        .map(|(n, a)| {
            json!({
                "n": n,
                "w": a.w,
                "h": a.h,
                "scale": shot::dpi(a),
                "marks": marks::place(n, a.w, a.h)
                    .iter()
                    .map(|m| json!({"id": m.id, "x": m.x + m.unit, "y": m.y + m.unit, "s": m.unit * 6}))
                    .collect::<Vec<_>>()
            })
        })
        .collect();
    Ok(json!({"monitors": m, "windows": shot::list()}))
}

/// Browsers get their pages ready for reading only once somebody asks, and Firefox needs a few seconds for it. So they
/// are asked when the phone is raised, not when it grabs. That happens once for each time of aiming, and never
/// otherwise.
pub fn warm() {
    static LAST: Mutex<Option<std::time::Instant>> = Mutex::new(None);
    let old = LAST.lock().unwrap().replace(std::time::Instant::now());
    if old.is_some_and(|t| t.elapsed() < Duration::from_secs(10)) {
        return;
    }
    std::thread::spawn(|| {
        let _ = com(|| unsafe {
            let a = uia()?;
            let all = a.ControlViewWalker()?;
            for h in shot::windows().into_iter().take(12) {
                if !BROWSERS.contains(&super::front::app(h).0.as_str()) {
                    continue;
                }
                let b = shot::bounds(h);
                let p = POINT { x: b.x + b.w / 2, y: b.y + b.h * 2 / 3 };
                if GetAncestor(WindowFromPoint(p), GA_ROOT) == h {
                    if let Ok(e) = a.ElementFromPoint(p) {
                        let _ = all.GetFirstChildElement(&e);
                    }
                }
            }
            Ok(())
        });
    });
}

#[allow(unused)]
pub fn quit() {
    let _ = painter().send(Do::Quit);
}

// ---- what is there ----

/// `{m: monitor, x, y}` in that monitor's pixels, turned into a place on the whole desktop.
pub(super) fn spot(v: &Value) -> Result<(i32, i32, Area)> {
    let m = shot::monitors();
    let a = *m.get(v["m"].as_u64().unwrap_or(0) as usize).context("No such monitor")?;
    let (x, y) = (v["x"].as_f64().context("no place")?, v["y"].as_f64().context("no place")?);
    Ok((a.x + (x as i32).clamp(0, a.w - 1), a.y + (y as i32).clamp(0, a.h - 1), a))
}

pub(super) fn under(x: i32, y: i32) -> Option<HWND> {
    shot::windows().into_iter().find(|h| shot::bounds(*h).has(x, y))
}

pub(super) fn com<T>(f: impl FnOnce() -> Result<T> + Send) -> Result<T>
where
    T: Send,
{
    std::thread::scope(|s| {
        s.spawn(|| unsafe {
            let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
            let r = f();
            CoUninitialize();
            r
        })
        .join()
        .unwrap_or_else(|_| bail!("couldn't look there"))
    })
}

fn file(p: &Path) -> Value {
    json!({
        "kind": if p.is_dir() { "folder" } else { "file" },
        "path": p,
        "name": p.file_name().map(|n| n.to_string_lossy()),
        "size": std::fs::metadata(p).map(|m| m.len()).unwrap_or(0)
    })
}

/// One place Explorer shows: a window on Windows 10, a tab of a window on Windows 11, or the desktop.
struct Tab {
    own: HWND,
    view: IFolderView2,
}

fn text(p: windows::core::PWSTR) -> Option<String> {
    unsafe {
        let s = p.to_string().ok();
        CoTaskMemFree(Some(p.0 as _));
        s
    }
}

/// Drives and places without a file behind them are not something to hand over.
fn real(i: &IShellItem) -> Option<PathBuf> {
    unsafe {
        i.GetDisplayName(SIGDN_FILESYSPATH)
            .ok()
            .and_then(text)
            .map(PathBuf::from)
            .filter(|p| p.file_name().is_some() && p.exists())
    }
}

impl Tab {
    fn of(d: &IDispatch) -> Option<Tab> {
        unsafe {
            let sb = d.cast::<IServiceProvider>().ok()?.QueryService::<IShellBrowser>(&SID_STopLevelBrowser).ok()?;
            let v = sb.QueryActiveShellView().ok()?;
            Some(Tab { own: sb.GetWindow().ok()?, view: v.cast().ok()? })
        }
    }

    /// Nothing for Home, This PC, a search and the like: those are not a folder on the disk.
    fn folder(&self) -> Option<PathBuf> {
        unsafe {
            let id = self.view.GetFolder::<IPersistFolder2>().ok()?.GetCurFolder().ok()?;
            let mut b = [0u16; 1024];
            let ok = SHGetPathFromIDListEx(id, &mut b, GPFIDL_DEFAULT).as_bool();
            CoTaskMemFree(Some(id as _));
            ok.then(|| PathBuf::from(String::from_utf16_lossy(&b[..b.iter().position(|c| *c == 0).unwrap_or(0)])))
                .filter(|p| p.is_dir())
        }
    }

    fn selected(&self) -> Vec<PathBuf> {
        unsafe {
            let Ok(l) = self.view.Items::<IShellItemArray>(SVGIO_SELECTION) else { return vec![] };
            (0..l.GetCount().unwrap_or(0).min(200)).filter_map(|k| real(&l.GetItemAt(k).ok()?)).collect()
        }
    }

    /// The file behind an icon or row. Asks Explorer itself, since `Report` can be Report.pdf or Report.docx, and a
    /// search shows files from many folders.
    fn file(&self, hit: &Hit) -> Option<PathBuf> {
        unsafe {
            let at = |i: i32| self.view.GetItem::<IShellItem>(i).ok();
            let called = |i: &IShellItem| {
                i.GetDisplayName(SIGDN_NORMALDISPLAY).ok().and_then(text).is_some_and(|n| n == hit.name)
            };
            if let Some(i) = hit.id.parse().ok().and_then(at).filter(called) {
                return real(&i);
            }
            let n = self.view.ItemCount(SVGIO_ALLVIEW).unwrap_or(0);
            if n <= 3000 {
                let v: Vec<_> = (0..n).filter_map(at).filter(called).take(2).collect();
                if v.len() == 1 {
                    return real(&v[0]);
                }
                if v.len() > 1 {
                    return None;
                }
            }
            named(&[self.folder()?], &hit.name)
        }
    }
}

/// Everything Explorer shows inside this window. Windows 11 lists each tab as if it were a window of its own.
fn tabs(h: HWND) -> Vec<Tab> {
    unsafe {
        let Ok(ws) = CoCreateInstance::<_, IShellWindows>(&ShellWindows, None, CLSCTX_ALL) else { return vec![] };
        (0..ws.Count().unwrap_or(0))
            .filter_map(|i| Tab::of(&ws.Item(&VARIANT::from(i)).ok()?))
            .filter(|t| GetAncestor(t.own, GA_ROOT) == h)
            .collect()
    }
}

/// The windows that hold the tabs, the one in front first. None on Windows 10.
fn holders(h: HWND) -> Vec<HWND> {
    let mut v = vec![];
    let mut last = None;
    while let Ok(w) = unsafe { FindWindowExW(Some(h), last, w!("ShellTabWindowClass"), None) } {
        if w.is_invalid() || v.len() > 500 {
            break;
        }
        v.push(w);
        last = Some(w)
    }
    v
}

/// The tab a person sees. When that can't be told there is no answer: another tab's folder would be a wrong one.
fn open_tab(h: HWND) -> Option<Tab> {
    let front = holders(h).into_iter().next();
    let mut t: Vec<Tab> = tabs(h).into_iter().filter(|t| front.is_none_or(|f| f == t.own)).collect();
    if t.len() == 1 {
        t.pop()
    } else {
        None
    }
}

fn desktop_view() -> Option<Tab> {
    unsafe {
        let ws: IShellWindows = CoCreateInstance(&ShellWindows, None, CLSCTX_ALL).ok()?;
        let mut h = 0;
        let v = VARIANT::default();
        Tab::of(&ws.FindWindowSW(&v, &v, SWC_DESKTOP, &mut h, SWFO_NEEDDISPATCH).ok()?)
    }
}

/// For questions that can wait for no one: an app that hangs is given up on after a moment.
fn quick() -> Result<IUIAutomation> {
    unsafe {
        let Ok(a) = CoCreateInstance::<_, IUIAutomation2>(&CUIAutomation8, None, CLSCTX_ALL) else { return uia() };
        let _ = a.SetConnectionTimeout(600);
        let _ = a.SetTransactionTimeout(900);
        Ok(a.cast()?)
    }
}

pub(super) fn uia() -> Result<IUIAutomation> {
    unsafe { Ok(CoCreateInstance(&CUIAutomation, None, CLSCTX_ALL)?) }
}

/// An icon or row: the words under it, and the number Explorer gives it.
struct Hit {
    name: String,
    id: String,
}

/// The icon or row at a place. The tree on the left doesn't count: its names have nothing to do with the open folder.
fn item_at(x: i32, y: i32) -> Option<Hit> {
    unsafe {
        let a = uia().ok()?;
        let mut e = a.ElementFromPoint(POINT { x, y }).ok()?;
        let w = a.ControlViewWalker().ok()?;
        for _ in 0..6 {
            let t = e.CurrentControlType().ok()?;
            if t == UIA_ListItemControlTypeId || t == UIA_DataItemControlTypeId {
                return Some(Hit {
                    name: e.CurrentName().ok()?.to_string(),
                    id: e.CurrentAutomationId().map(|i| i.to_string()).unwrap_or_default(),
                })
                .filter(|h| !h.name.is_empty());
            }
            e = w.GetParentElement(&e).ok()?
        }
        None
    }
}

/// Explorer may hide endings, so `Report` can mean `Report.pdf`, but only when no other file could be meant.
fn named(dirs: &[PathBuf], n: &str) -> Option<PathBuf> {
    let l = n.to_lowercase();
    let v: Vec<PathBuf> = dirs
        .iter()
        .flat_map(|d| std::fs::read_dir(d).into_iter().flatten().flatten())
        .map(|e| e.path())
        .filter(|p| {
            p.file_name().is_some_and(|s| s.to_string_lossy().to_lowercase() == l)
                || p.file_stem().is_some_and(|s| s.to_string_lossy().to_lowercase() == l)
        })
        .take(2)
        .collect();
    if v.len() == 1 {
        v.into_iter().next()
    } else {
        None
    }
}

const BROWSERS: [&str; 9] = ["chrome", "msedge", "firefox", "brave", "opera", "vivaldi", "arc", "zen", "chromium"];

/// These take anyone who asks what they show for a screen reader, and offer to change how they work. So they are never
/// asked.
const EDITORS: [&str; 7] = ["code", "code - insiders", "vscodium", "cursor", "windsurf", "azuredatastudio", "positron"];

/// The address of the page at a place, read the way a screen reader would. Two pages can stand side by side, and what
/// is in the address bar may be half typed, so the page itself is asked first.
fn address(h: HWND, x: i32, y: i32) -> Option<String> {
    unsafe {
        let a = uia().ok()?;
        let value = |e: &IUIAutomationElement| {
            e.GetCurrentPatternAs::<IUIAutomationValuePattern>(UIA_ValuePatternId)
                .and_then(|p| p.CurrentValue())
                .map(|v| v.to_string().trim().to_string())
                .unwrap_or_default()
        };
        let page =
            a.CreatePropertyCondition(UIA_ControlTypePropertyId, &VARIANT::from(UIA_DocumentControlTypeId.0)).ok()?;
        let up = a.CreateTreeWalker(&page).ok()?;
        if GetAncestor(WindowFromPoint(POINT { x, y }), GA_ROOT) == h {
            // A page can hold other pages. The outermost one is what the address bar would say.
            let mut e = a.ElementFromPoint(POINT { x, y }).and_then(|e| up.NormalizeElement(&e)).ok();
            let mut found = None;
            for _ in 0..12 {
                let Some(d) = e else { break };
                let v = value(&d);
                if v.contains("://") && linkwand_core::engine::web(&v) {
                    found = Some(v)
                }
                e = up.GetParentElement(&d).ok()
            }
            if found.is_some() {
                return found;
            }
        }
        let root = a.ElementFromHandle(h).ok()?;
        let c = a.CreatePropertyCondition(UIA_ControlTypePropertyId, &VARIANT::from(UIA_EditControlTypeId.0)).ok()?;
        let top = shot::bounds(h).y;
        let list = root.FindAll(TreeScope_Descendants, &c).ok()?;
        for i in 0..list.Length().ok()?.min(12) {
            // The page's own text fields are not the address bar.
            let e = list.GetElement(i).ok()?;
            let r = e.CurrentBoundingRectangle().unwrap_or_default();
            if r.top - top > 220 || up.GetParentElement(&e).is_ok() {
                continue;
            }
            let v = value(&e);
            if v.is_empty() || v.contains(' ') || !v.contains('.') && !v.contains("localhost") {
                continue;
            }
            if v.contains("://") {
                if linkwand_core::engine::web(&v) {
                    return Some(v);
                }
                continue;
            }
            // Address bars hide whether it is http or https, but the page of the open tab knows. A browser gets its
            // pages ready for reading only once someone asks, so the first look may come too early.
            let bare = |u: &str| {
                u.split_once("://")
                    .map(|x| x.1)
                    .unwrap_or(u)
                    .trim_end_matches('/')
                    .trim_start_matches("www.")
                    .to_lowercase()
            };
            let mut open = None;
            for _ in 0..5 {
                if let Ok(l) = root.FindAll(TreeScope_Descendants, &page) {
                    for k in 0..l.Length().unwrap_or(0).min(8) {
                        if let Ok(d) = l.GetElement(k) {
                            let u = value(&d);
                            if linkwand_core::engine::web(&u) {
                                if bare(&u) == bare(&v) {
                                    return Some(u);
                                }
                                open = open.or(Some(u))
                            }
                        }
                    }
                }
                // Something half typed is in the bar: the page that is there counts.
                if open.is_some() {
                    return open;
                }
                std::thread::sleep(Duration::from_millis(120));
            }
            let u = format!("https://{v}");
            if linkwand_core::engine::web(&u) {
                return Some(u);
            }
        }
        None
    }
}

/// Built from Chrome, as a whole or only in the part under this place, like many of today's apps that look like Windows
/// apps.
fn chromy(h: HWND, x: i32, y: i32) -> bool {
    shot::class(h).starts_with("Chrome_WidgetWin")
        || shot::class(unsafe { WindowFromPoint(POINT { x, y }) }).starts_with("Chrome_")
}
thread_local! { static HOW: std::cell::RefCell<String> = const { std::cell::RefCell::new(String::new()) }; }
/// A window whose page has so many pieces that listing them took long, and until when that counts.
static LONG: Mutex<Option<(isize, std::time::Instant, Duration)>> = Mutex::new(None);
fn full(h: HWND) -> bool {
    LONG.lock().unwrap().is_some_and(|(w, t, d)| w == h.0 as isize && t.elapsed() < d * 8)
}

/// Chrome, Edge and all apps built from them answer "what is at this place" from memory. After an empty place they go
/// on saying "only the page" for every place, until they had a moment without a question. So one place is asked, then
/// it goes up to the part that holds the whole circle, and from there down again through everything that reaches into
/// the circle. Where a page has so many pieces side by side that listing them takes long, only the neighbours of what
/// is found are asked, to both sides for as long as they reach into the circle, and the long way only now and then, so
/// that it stays a small part of the time. `sure` always takes the long way: for a grab that found nothing right under
/// the aim. Every link counts by its own box, never by an answer from memory.
fn inside(a: &IUIAutomation, h: HWND, x: i32, y: i32, r: f64, ms: u64, sure: bool) -> Vec<(i32, String, String, RECT)> {
    let long = || !sure && full(h);
    let start = std::time::Instant::now();
    let end = std::cell::Cell::new(Duration::from_millis(ms));
    let late = || start.elapsed() > end.get();
    let q = r as i32;
    let mut out: Vec<(i32, String, String, RECT)> = vec![];
    let far = |b: &RECT| {
        if b.right <= b.left || b.bottom <= b.top {
            q
        } else {
            (((b.left - x).max(x - b.right).max(0) as f64).hypot((b.top - y).max(y - b.bottom).max(0) as f64)) as i32
        }
    };
    let holds = |b: &RECT| b.left <= x - q && b.right >= x + q && b.top <= y - q && b.bottom >= y + q;
    let nap = |n: u64| std::thread::sleep(Duration::from_millis(n));
    let note = |t: &dyn Fn() -> String| {
        if cfg!(feature = "lab") {
            HOW.with(|w| {
                let mut w = w.borrow_mut();
                if w.len() < 1500 {
                    w.push_str(&format!("{} {}; ", start.elapsed().as_millis(), t()))
                }
            })
        }
    };
    if cfg!(feature = "lab") {
        HOW.with(|w| w.take());
    }
    let _ = (|| -> windows::core::Result<()> {
        unsafe {
            let c = a.CreateCacheRequest()?;
            for p in [
                UIA_ControlTypePropertyId,
                UIA_BoundingRectanglePropertyId,
                UIA_NamePropertyId,
                UIA_ValueValuePropertyId,
                UIA_NativeWindowHandlePropertyId,
            ] {
                c.AddProperty(p)?
            }
            let any = a.ControlViewCondition()?;
            let walk = a.ControlViewWalker()?;
            let kind = |e: &IUIAutomationElement| e.CachedControlType().unwrap_or_default();
            let place = |e: &IUIAutomationElement| e.CachedBoundingRectangle().unwrap_or_default();
            let name = |e: &IUIAutomationElement| e.CachedName().map(|n| n.to_string()).unwrap_or_default();
            let page = |e: &IUIAutomationElement| {
                kind(e) == UIA_DocumentControlTypeId
                    || kind(e) == UIA_WindowControlTypeId
                    || e.CachedNativeWindowHandle().is_ok_and(|w| w == h)
            };
            let top = |e: &IUIAutomationElement| page(e) || kind(e) != UIA_HyperlinkControlTypeId && holds(&place(e));
            let ask = |dx: f64, dy: f64| {
                let p = POINT { x: x + dx as i32, y: y + dy as i32 };
                if GetAncestor(WindowFromPoint(p), GA_ROOT) != h {
                    return None;
                }
                let e = a.ElementFromPointBuildCache(p, &c).ok()?;
                note(&|| format!("{},{} is {} {}", p.x, p.y, kind(&e).0, name(&e).chars().take(9).collect::<String>()));
                Some(e)
            };
            let mut seen = std::collections::HashSet::new();
            let mut new = |e: &IUIAutomationElement| {
                let b = place(e);
                seen.insert((kind(e).0, b.left, b.top, b.right, b.bottom, name(e)))
            };
            // Goes into everything given and keeps the links.
            let dig = |first: Vec<IUIAutomationElement>,
                       new: &mut dyn FnMut(&IUIAutomationElement) -> bool,
                       out: &mut Vec<(i32, String, String, RECT)>| {
                let mut todo: std::collections::VecDeque<_> = first.into();
                while let Some(e) = todo.pop_front() {
                    if late() || out.len() >= if ms > 1000 { 300 } else { 60 } {
                        break;
                    }
                    let b = place(&e);
                    if kind(&e) == UIA_HyperlinkControlTypeId {
                        let u = e
                            .GetCachedPropertyValue(UIA_ValueValuePropertyId)
                            .ok()
                            .and_then(|v| BSTR::try_from(&v).ok())
                            .map(|v| v.to_string())
                            .unwrap_or_default();
                        if b.right > b.left
                            && b.bottom > b.top
                            && linkwand_core::engine::web(&u)
                            && !out.iter().any(|o| o.1 == u && o.3 == b)
                        {
                            out.push((far(&b), u, name(&e), b))
                        }
                        continue;
                    }
                    let t = std::time::Instant::now();
                    let Ok(l) = e.FindAllBuildCache(TreeScope_Children, &any, &c) else { continue };
                    let n = l.Length().unwrap_or(0);
                    let mut v: Vec<(i32, IUIAutomationElement)> = (0..n.min(4000))
                        .filter_map(|i| l.GetElement(i).ok())
                        .map(|k| (far(&place(&k)), k))
                        .filter(|(d, k)| *d <= q && new(k))
                        .collect();
                    v.sort_by_key(|k| k.0);
                    todo.extend(v.into_iter().map(|k| k.1));
                    // That was too much to do it again soon, but what it brought is still looked through.
                    if t.elapsed() > Duration::from_millis(60) {
                        note(&|| format!("{n} pieces in {} ms", t.elapsed().as_millis()));
                        *LONG.lock().unwrap() = Some((h.0 as isize, std::time::Instant::now(), t.elapsed()));
                        end.set(end.get().max(start.elapsed() + Duration::from_millis(120)))
                    }
                }
            };
            if !long() {
                let Some(mut e) = ask(0.0, 0.0) else { return Ok(()) };
                if !page(&e) {
                    nap(8);
                    e = ask(0.0, 0.0).unwrap_or(e)
                }
                for _ in 0..40 {
                    if top(&e) || late() {
                        break;
                    }
                    let Ok(n) = walk.GetParentElementBuildCache(&e, &c) else { break };
                    e = n
                }
                dig(vec![e], &mut new, &mut out);
                return Ok(());
            }
            // Here only neighbours are asked. The aim can lie in the gap between two of them, so a few places around it
            // are tried too.
            for (n, (kx, ky)) in
                [(0.0, 0.0), (0.0, 0.16), (0.0, -0.16), (0.45, 0.0), (-0.45, 0.0), (0.0, 0.6), (0.0, -0.6)]
                    .into_iter()
                    .enumerate()
            {
                if late() || !out.is_empty() {
                    break;
                }
                let Some(mut e) = ask(kx * r, ky * r) else { continue };
                for wait in [14, 24, 30].into_iter().take(if n == 0 { 3 } else { 1 }) {
                    if n > 0 && !page(&e) {
                        break;
                    }
                    nap(wait);
                    if let Some(b) = ask(kx * r, ky * r) {
                        e = b
                    }
                    if !page(&e) {
                        break;
                    }
                }
                let mut found = vec![];
                for _ in 0..40 {
                    if top(&e) || !new(&e) || late() {
                        break;
                    }
                    if far(&place(&e)) <= q {
                        found.push(e.clone())
                    }
                    for back in [false, true] {
                        let (mut n, mut off) = (e.clone(), 0);
                        for _ in 0..60 {
                            let Ok(m) = (if back {
                                walk.GetPreviousSiblingElementBuildCache(&n, &c)
                            } else {
                                walk.GetNextSiblingElementBuildCache(&n, &c)
                            }) else {
                                break;
                            };
                            if late() {
                                break;
                            }
                            if far(&place(&m)) <= q {
                                off = 0;
                                if new(&m) {
                                    found.push(m.clone())
                                } else {
                                    break;
                                }
                            } else {
                                off += 1;
                                if off > 3 {
                                    break;
                                }
                            }
                            n = m;
                        }
                    }
                    let Ok(n) = walk.GetParentElementBuildCache(&e, &c) else { break };
                    e = n;
                }
                found.sort_by_key(|e| far(&place(e)));
                dig(found, &mut new, &mut out);
            }
            Ok(())
        }
    })();
    out.sort_by_key(|o| o.0);
    out
}

type Found = (String, String, RECT);
/// For tests: what a look at a thumbnail stumbled over.
fn why(t: &str) {
    if cfg!(feature = "lab") {
        WHY.lock().unwrap().push_str(&format!("{t}; "))
    }
}
static WHY: Mutex<String> = Mutex::new(String::new());
struct Kept {
    h: isize,
    pic: [i32; 4],
    print: Vec<Option<[u8; 3]>>,
    own: Vec<(String, String, [i32; 4])>,
    at: std::time::Instant,
}

/// A thumbnail at this place that has no link anybody could read, and the title it belongs to: one, or a few when that
/// isn't clear. With `kept` only what is known from a moment ago counts, which takes no question to the browser.
fn thumb(a: &IUIAutomation, h: HWND, x: i32, y: i32, k: f64, kept: bool) -> Option<(RECT, Vec<Found>)> {
    static LAST: Mutex<Option<Kept>> = Mutex::new(None);
    if kept && LAST.lock().unwrap().as_ref().is_none_or(|o| o.h != h.0 as isize) {
        return None;
    }
    let m = *shot::monitors().iter().find(|m| m.has(x, y))?;
    let b = shot::bounds(h);
    let (rw, rh) = ((670.0 * k) as i32, (530.0 * k) as i32);
    let (l, t) = ((x - rw).max(b.x).max(m.x), (y - rh).max(b.y).max(m.y));
    let (r, d) = ((x + rw).min(b.x + b.w).min(m.x + m.w), (y + rh).min(b.y + b.h).min(m.y + m.h));
    if r - l < 80 || d - t < 60 {
        return None;
    }
    let Ok(px) = shot::glance(shot::Area { x: l, y: t, w: r - l, h: d - t }) else {
        why("no shot");
        return None;
    };
    let px = std::rc::Rc::new(px);
    SEEN.with(|s| s.replace(Some((l, t, r, d, px.clone()))));
    // The markers for the phone and the lock may lie over the page. What is below them can't be seen, so they count for
    // nothing.
    let mut blind = vec![];
    unsafe {
        let mut last = None;
        while let Ok(s) = FindWindowExW(None, last, w!("LinkWandLight"), None) {
            if s.is_invalid() || blind.len() > 60 {
                break;
            }
            last = Some(s);
            let mut q = RECT::default();
            if IsWindowVisible(s).as_bool() && GetWindowRect(s, &mut q).is_ok() {
                blind.push(card::Rect { l: q.left - l, t: q.top - t, r: q.right - l, b: q.bottom - t })
            }
        }
    }
    let Some((p, look)) = card::picture(&px, r - l, d - t, x - l, y - t, k, &blind) else {
        why("no picture there");
        return None;
    };
    let pic = RECT { left: p.l + l, top: p.t + t, right: p.r + l, bottom: p.b + t };
    let same = |q: &[i32; 4]| [pic.left, pic.top, pic.right, pic.bottom].iter().zip(q).all(|(a, b)| (a - b).abs() <= 3);
    let rect = |q: &[i32; 4]| RECT { left: q[0], top: q[1], right: q[2], bottom: q[3] };
    // The same place and the same picture there: then it is the same thing. After scrolling another picture can lie in
    // the very same place.
    let print = card::print(&px, r - l, p, &blind);
    let mut spare = None;
    if let Some(o) = &*LAST.lock().unwrap() {
        if o.h == h.0 as isize && same(&o.pic) && card::alike(&o.print, &print) {
            let own = Some((pic, o.own.iter().map(|(u, n, b)| (u.clone(), n.clone(), rect(b))).collect()));
            if o.at.elapsed() < Duration::from_millis(if o.own.len() == 1 { 6000 } else { 1800 }) {
                return own;
            }
            // A browser that is busy for a moment says nothing. That is no reason to let go of what is still there.
            if o.own.len() == 1 && o.at.elapsed() < Duration::from_secs(25) {
                spare = own
            }
        }
    }
    if kept {
        return None;
    }
    let u = |v: f64| (v * k) as i32;
    let (cx, cy) = ((pic.left + pic.right) / 2, (pic.top + pic.bottom) / 2);
    let mut all: Vec<Found> = vec![];
    let here = |x: i32, y: i32| unsafe { GetAncestor(WindowFromPoint(POINT { x, y }), GA_ROOT) } == h;
    fn add(all: &mut Vec<Found>, f: Found) {
        if !all.iter().any(|o| o.0 == f.0 && o.2 == f.2) {
            all.push(f)
        }
    }
    let chrome = chromy(h, x, y);
    if chrome && !full(h) {
        let q = ((pic.right - pic.left).max(pic.bottom - pic.top) / 2) as f64 + 60.0 * k;
        for (_, a1, n, b) in inside(a, h, cx, cy, q, 240, false) {
            add(&mut all, (a1, n, b))
        }
        // A title far to the left of its picture, as in lists of results.
        for f in [130.0, 300.0] {
            let (px, py) = (pic.left - u(f), pic.top + u(14.0));
            if px > b.x && here(px, py) {
                for (_, a1, n, b) in inside(a, h, px, py, 70.0 * k, 90, false) {
                    add(&mut all, (a1, n, b))
                }
            }
        }
    }
    // Firefox answers for a place, and nothing else quickly. On a very full page that is the only quick way in the
    // others too: right where the title is written.
    if !chrome || all.is_empty() || full(h) {
        unsafe {
            let is = |t: UIA_CONTROLTYPE_ID| a.CreatePropertyCondition(UIA_ControlTypePropertyId, &VARIANT::from(t.0));
            let up = is(UIA_HyperlinkControlTypeId)
                .and_then(|l| a.CreateOrCondition(&l, &is(UIA_DocumentControlTypeId)?))
                .and_then(|w| a.CreateTreeWalker(&w))
                .ok()?;
            let mut at: Vec<(i32, i32)> = vec![];
            for f in [10.0, 22.0, 38.0] {
                for g in [14.0, 30.0] {
                    at.push((pic.right + u(g), pic.top + u(f)))
                }
                at.push((pic.left - u(26.0), pic.top + u(f)));
                at.push((pic.left - u(200.0), pic.top + u(f)))
            }
            for f in [12.0, 24.0, 38.0] {
                for g in [12.0, 62.0] {
                    at.push((pic.left + u(g), pic.bottom + u(f)));
                    at.push((pic.left + u(g), pic.top - u(f)))
                }
                at.push((cx, pic.bottom + u(f)))
            }
            // Only where something is written, the closest first: each question costs this browser several
            // milliseconds.
            let far = |q: &(i32, i32)| {
                (pic.left - q.0).max(q.0 - pic.right).max(0)
                    + (pic.top - q.1).max(q.1 - pic.bottom).max(0)
                    + if q.0 < pic.left || q.1 < pic.top { u(24.0) } else { 0 }
            };
            at.retain(|q| {
                let c =
                    card::Rect { l: q.0 - l - u(13.0), r: q.0 - l + u(13.0), t: q.1 - t - u(7.0), b: q.1 - t + u(7.0) };
                look.full(c) > 0.02 || look.seen(c) < 0.6
            });
            at.sort_by_key(far);
            let began = std::time::Instant::now();
            let mut empty = chrome;
            for (px, py) in at {
                if began.elapsed() > Duration::from_millis(if all.is_empty() { 900 } else { 420 }) {
                    break;
                }
                if !here(px, py)
                    || all.iter().any(|o| px >= o.2.left && px < o.2.right && py >= o.2.top && py < o.2.bottom)
                {
                    continue;
                }
                // After an empty place Chrome needs a moment, or it says the same for every other place.
                if chrome && empty {
                    std::thread::sleep(Duration::from_millis(18))
                }
                empty = true;
                let Ok(e) = a.ElementFromPoint(POINT { x: px, y: py }).and_then(|e| up.NormalizeElement(&e)) else {
                    continue;
                };
                if e.CurrentControlType().is_ok_and(|t| t == UIA_DocumentControlTypeId) {
                    continue;
                }
                empty = false;
                let v = e
                    .GetCurrentPatternAs::<IUIAutomationValuePattern>(UIA_ValuePatternId)
                    .and_then(|p| p.CurrentValue())
                    .map(|v| v.to_string())
                    .unwrap_or_default();
                let b = e.CurrentBoundingRectangle().unwrap_or_default();
                if linkwand_core::engine::web(&v) && b.right > b.left {
                    add(&mut all, (v, e.CurrentName().map(|n| n.to_string()).unwrap_or_default(), b))
                }
            }
        }
    }
    // A part of the page around the picture that isn't much larger says where the card ends.
    let frame = unsafe {
        (|| {
            let walk = a.ControlViewWalker().ok()?;
            let mut e = a.ElementFromPoint(POINT { x: cx, y: cy }).ok()?;
            for _ in 0..12 {
                if e.CurrentControlType().is_ok_and(|t| t == UIA_DocumentControlTypeId || t == UIA_WindowControlTypeId)
                {
                    return None;
                }
                let b = e.CurrentBoundingRectangle().ok()?;
                let size = |b: &RECT| (b.right - b.left) as i64 * (b.bottom - b.top) as i64;
                if b.left <= pic.left + 3
                    && b.top <= pic.top + 3
                    && b.right >= pic.right - 3
                    && b.bottom >= pic.bottom - 3
                    && size(&b) > size(&pic) * 5 / 4
                {
                    return (size(&b) < size(&pic) * 6).then_some(b);
                }
                e = walk.GetParentElement(&e).ok()?
            }
            None
        })()
    };
    let put = |b: &RECT| card::Rect { l: b.left - l, t: b.top - t, r: b.right - l, b: b.bottom - t };
    all.retain(|f| f.1.chars().any(char::is_alphanumeric));
    let boxes: Vec<card::Rect> = all.iter().map(|f| put(&f.2)).collect();
    let own = card::owner(p, &boxes, &look, frame.as_ref().map(put), k);
    let mut v: Vec<Found> = vec![];
    for i in own {
        if !v.iter().any(|o| o.0 == all[i].0) {
            v.push(all[i].clone())
        }
    }
    if v.is_empty() {
        why(&format!("{} links near, none fits", all.len()));
        return spare;
    }
    *LAST.lock().unwrap() = Some(Kept {
        h: h.0 as isize,
        pic: [pic.left, pic.top, pic.right, pic.bottom],
        print,
        own: v.iter().map(|(u, n, b)| (u.clone(), n.clone(), [b.left, b.top, b.right, b.bottom])).collect(),
        at: std::time::Instant::now(),
    });
    Some((pic, v))
}
thread_local! {
/// What the screen showed at the look before this one, within the same question: taking it again would cost a whole
/// frame.
 static SEEN: std::cell::RefCell<Option<(i32, i32, i32, i32, std::rc::Rc<Vec<u8>>)>> = const { std::cell::RefCell::new(None) } }
/// Lets go of that picture when the question is answered.
struct Unsee;
impl Drop for Unsee {
    fn drop(&mut self) {
        SEEN.with(|s| s.take());
    }
}

/// Whether a picture is drawn at this place that isn't most of what is seen there, like a film that plays. When nothing
/// else is known of it, the phone lets its owner choose.
fn drawn(h: HWND, x: i32, y: i32, k: f64) -> bool {
    let u = |v: f64| (v * k) as i32;
    let b = shot::bounds(h);
    let Some(m) = shot::monitors().into_iter().find(|m| m.has(x, y)) else { return false };
    let (l, t) = ((x - u(230.0)).max(b.x).max(m.x), (y - u(180.0)).max(b.y).max(m.y));
    let (r, d) = ((x + u(230.0)).min(b.x + b.w).min(m.x + m.w), (y + u(180.0)).min(b.y + b.h).min(m.y + m.h));
    if r - l < 60 || d - t < 60 {
        return false;
    }
    let (l, t, r, d, px) = match SEEN.with(|s| s.take()) {
        Some(s) if s.0 <= l && s.1 <= t && s.2 >= r && s.3 >= d => s,
        _ => {
            let Ok(px) = shot::glance(shot::Area { x: l, y: t, w: r - l, h: d - t }) else { return false };
            (l, t, r, d, std::rc::Rc::new(px))
        }
    };
    let at = |dx: f64, dy: f64| card::busy(&px, r - l, d - t, x - l + u(dx), y - t + u(dy), u(18.0));
    at(0.0, 0.0) && !(at(-200.0, 0.0) && at(200.0, 0.0) && at(0.0, -150.0) && at(0.0, 150.0))
}

fn both(a: &RECT, b: &RECT) -> RECT {
    RECT {
        left: a.left.min(b.left),
        top: a.top.min(b.top),
        right: a.right.max(b.right),
        bottom: a.bottom.max(b.bottom),
    }
}

fn tidy(n: &str, most: usize) -> String {
    n.split_whitespace().collect::<Vec<_>>().join(" ").chars().take(most).collect()
}

/// Links at a place in a page, the nearest first. Only what lies under the aim or a finger's width beside it is asked
/// for, never the whole page.
fn links(h: HWND, x: i32, y: i32, scale: f64, web: bool) -> Vec<Value> {
    let mut out: Vec<(i32, Value)> = vec![];
    let Ok(a) = quick() else { return vec![] };
    let start = std::time::Instant::now();
    unsafe {
        let Ok(c) = a.CreatePropertyCondition(UIA_ControlTypePropertyId, &VARIANT::from(UIA_HyperlinkControlTypeId.0))
        else {
            return vec![];
        };
        let Ok(d) = a.CreatePropertyCondition(UIA_ControlTypePropertyId, &VARIANT::from(UIA_DocumentControlTypeId.0))
        else {
            return vec![];
        };
        let Ok(page) = a.CreateTreeWalker(&d) else { return vec![] };
        // Upwards to a link, or to the page itself: whatever is above the page is never a link, and each step costs a
        // question to the browser.
        let Ok(both) = a.CreateOrCondition(&c, &d) else { return vec![] };
        let Ok(up) = a.CreateTreeWalker(&both) else { return vec![] };
        let link = |e: &IUIAutomationElement| {
            up.NormalizeElement(e)
                .ok()
                .filter(|l| l.CurrentControlType().is_ok_and(|t| t == UIA_HyperlinkControlTypeId))
        };
        let Ok(all) = a.ControlViewWalker() else { return vec![] };
        if GetAncestor(WindowFromPoint(POINT { x, y }), GA_ROOT) != h {
            return vec![];
        }
        // A browser gets its page ready for reading only once someone asks. Until then the page looks empty.
        let wait = if web {
            1200
        } else if chromy(h, x, y) {
            700
        } else {
            0
        };
        while wait > 0 {
            let ready = a.ElementFromPoint(POINT { x, y }).ok().is_some_and(|e| {
                link(&e).is_some() || page.NormalizeElement(&e).is_ok_and(|p| all.GetFirstChildElement(&p).is_ok())
            });
            if ready || start.elapsed() > Duration::from_millis(wait) {
                break;
            }
            std::thread::sleep(Duration::from_millis(60));
        }
        let chrome = chromy(h, x, y);
        if chrome {
            let _ = a.ElementFromPoint(POINT { x, y });
            std::thread::sleep(Duration::from_millis(12));
        }
        let mut seen: Vec<String> = vec![];
        let r = |n: f64| (n * scale) as i32;
        let around = std::iter::once((0, 0)).chain([9.0, 20.0, 34.0].into_iter().flat_map(|q| {
            (0..8).map(move |k| {
                let t = k as f64 * std::f64::consts::FRAC_PI_4;
                (r(q * t.cos()), r(q * t.sin()))
            })
        }));
        for (dx, dy) in around.take(if web && !chrome { 25 } else { 1 }) {
            // A browser that is busy answers late. Waiting a little longer is better than saying that there is nothing.
            if start.elapsed() > Duration::from_millis(if out.is_empty() { 2600 } else { 1200 }) {
                break;
            }
            let p = POINT { x: x + dx, y: y + dy };
            let Some(l) = a.ElementFromPoint(p).ok().and_then(|e| link(&e)) else { continue };
            let u = l
                .GetCurrentPatternAs::<IUIAutomationValuePattern>(UIA_ValuePatternId)
                .and_then(|p| p.CurrentValue())
                .map(|v| v.to_string())
                .unwrap_or_default();
            if !linkwand_core::engine::web(&u) || seen.contains(&u) {
                continue;
            }
            let b = l.CurrentBoundingRectangle().unwrap_or_default();
            let name = l.CurrentName().map(|n| n.to_string()).unwrap_or_default();
            let name = name.split_whitespace().collect::<Vec<_>>().join(" ");
            // How far the aim is from it, in pixels. A link that runs over two lines has a hole in its box, so the
            // point that found it counts too.
            let far = if (dx, dy) == (0, 0) {
                0
            } else {
                (((b.left - x).max(x - b.right).max(0).pow(2) + (b.top - y).max(y - b.bottom).max(0).pow(2)) as f64)
                    .sqrt()
                    .max(((dx * dx + dy * dy) as f64).sqrt() * 0.5) as i32
            };
            seen.push(u.clone());
            out.push((
                far,
                json!({
                    "kind": "link",
                    "url": u,
                    "name": name.chars().take(160).collect::<String>(),
                    "box": [b.left, b.top, b.right - b.left, b.bottom - b.top],
                    "far": (far as f64 / scale) as i32
                }),
            ));
        }
    }
    // With a link right under the aim the others are only an extra. Without one, a grab is worth the long way.
    if web && chromy(h, x, y) {
        for (far, u, n, b) in inside(&a, h, x, y, 34.0 * scale, 500, out.is_empty()) {
            if !out.iter().any(|o| o.1["url"] == u.as_str()) {
                out.push((far.max(1), json!({
                    "kind": "link",
                    "url": u,
                    "name": n.split_whitespace().collect::<Vec<_>>().join(" ").chars().take(160).collect::<String>(),
                    "box": [b.left, b.top, b.right - b.left, b.bottom - b.top],
                    "far": (far as f64 / scale) as i32
                })))
            }
        }
    }
    // On a thumbnail whose own link nobody can read, its title's counts.
    if web && !out.iter().any(|o| o.0 == 0) {
        // The page can be drawn anew just then. A second look costs little, and only where there was nothing.
        let look = || thumb(&a, h, x, y, scale, false);
        if let Some((pic, v)) = look().or_else(|| {
            std::thread::sleep(Duration::from_millis(90));
            let v = look();
            if v.is_some() {
                why("found with the second look")
            }
            v
        }) {
            let one = v.len() == 1;
            for (u, n, b) in v {
                let b = if one { both(&pic, &b) } else { b };
                out.retain(|o| o.1["url"] != u.as_str());
                out.push((
                    if one { 0 } else { 1 },
                    json!({
                        "kind": "link",
                        "url": u,
                        "name": tidy(&n, 160),
                        "box": [b.left, b.top, b.right - b.left, b.bottom - b.top],
                        "far": if one { 0 } else { 1 },
                        "card": true
                    }),
                ))
            }
        }
    }
    out.sort_by_key(|l| l.0);
    out.into_iter().take(3).map(|l| l.1).collect()
}

/// Office and others tell Windows which documents they have open.
fn running() -> Vec<PathBuf> {
    unsafe {
        let (Ok(t), Ok(c)) = (GetRunningObjectTable(0), CreateBindCtx(0)) else { return vec![] };
        let Ok(all) = t.EnumRunning() else { return vec![] };
        let mut v = vec![];
        for _ in 0..500 {
            let mut m = [None];
            let mut n = 0;
            if all.Next(&mut m, Some(&mut n)).is_err() || n == 0 {
                break;
            }
            if let Some(p) = m[0].take().and_then(|m| m.GetDisplayName(&c, None).ok()).and_then(text).map(PathBuf::from)
            {
                if p.is_absolute() && p.is_file() {
                    v.push(p)
                }
            }
        }
        v
    }
}

/// Many apps are started with the file they show.
fn started_with(h: HWND) -> Vec<PathBuf> {
    let line = (|| unsafe {
        let mut pid = 0;
        GetWindowThreadProcessId(h, Some(&mut pid));
        let p = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid).ok()?;
        #[link(name = "ntdll")]
        extern "system" {
            fn NtQueryInformationProcess(p: HANDLE, class: u32, out: *mut u8, n: u32, got: *mut u32) -> i32;
        }
        let mut b = vec![0u8; 66000];
        let mut n = 0;
        let r = NtQueryInformationProcess(p, 60, b.as_mut_ptr(), b.len() as u32, &mut n);
        let _ = CloseHandle(p);
        if r < 0 {
            return None;
        }
        // A counted string: its length in bytes, then a pointer into this same buffer.
        let l = u16::from_le_bytes([b[0], b[1]]) as usize;
        let s: Vec<u16> = b[16..16 + l].chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect();
        Some(s)
    })();
    let Some(mut l) = line else { return vec![] };
    l.push(0);
    let mut n = 0;
    unsafe {
        let a = CommandLineToArgvW(windows::core::PCWSTR(l.as_ptr()), &mut n);
        if a.is_null() {
            return vec![];
        }
        let v = (1..n as usize)
            .filter_map(|i| (*a.add(i)).to_string().ok())
            .map(PathBuf::from)
            .filter(|p| p.is_absolute() && p.is_file())
            .collect();
        LocalFree(Some(HLOCAL(a as _)));
        v
    }
}

/// Windows keeps a shortcut to every file opened lately: the file, and whether that was since `start`.
fn recent(title: &str, start: Option<SystemTime>) -> Vec<(PathBuf, bool)> {
    let Some(dir) = shell::known("recent") else { return vec![] };
    let mut all: Vec<_> = std::fs::read_dir(dir)
        .into_iter()
        .flatten()
        .flatten()
        .filter_map(|e| {
            let n = e.file_name().to_string_lossy().to_string();
            Some((e.metadata().ok()?.modified().ok()?, PathBuf::from(plain(n.strip_suffix(".lnk")?)), e.path()))
        })
        .collect();
    all.sort_by(|a, b| b.0.cmp(&a.0));
    all.into_iter()
        .take(150)
        .filter(|(_, n, _)| tells(title, n) > 0)
        .filter_map(|(t, _, p)| {
            shell::target(&p)
                .filter(|p| p.is_file())
                .map(|p| (p, start.is_some_and(|s| t + Duration::from_secs(10) >= s)))
        })
        .collect()
}

/// A second file of the same name gets a shortcut called "name (2)".
fn plain(n: &str) -> &str {
    n.strip_suffix(')')
        .and_then(|r| r.rsplit_once(" ("))
        .filter(|(a, k)| !a.is_empty() && !k.is_empty() && k.bytes().all(|c| c.is_ascii_digit()))
        .map(|x| x.0)
        .unwrap_or(n)
}

/// How sure a window's title is about a file: nothing, or more the more of it stands there. "Catalog.txt" says nothing
/// about log.txt.
fn tells(title: &str, file: &Path) -> usize {
    let tidy = |s: &str| {
        s.chars()
            .filter(|c| !matches!(c, '\u{200b}' | '\u{200e}' | '\u{200f}'))
            .collect::<String>()
            .to_lowercase()
            .split_whitespace()
            .collect::<Vec<_>>()
            .join(" ")
    };
    let t = tidy(title);
    let t = t.trim_start_matches(['*', '●', '•', ' ']);
    let Some(name) = file.file_name().map(|n| tidy(&n.to_string_lossy())).filter(|n| !n.is_empty()) else { return 0 };
    let whole = tidy(&file.to_string_lossy());
    if file.is_absolute() && t.contains(&whole) {
        return 1000 + whole.len();
    }
    let ends = |r: &str| {
        r.is_empty()
            || [" - ", " – ", " — ", " | ", " (", " [", " @", " •", " ●", " *", "*", "\"", "”", "]", ")", ","]
                .iter()
                .any(|e| r.starts_with(e))
    };
    if file.extension().is_some()
        && t.match_indices(&name).any(|(i, _)| {
            (i == 0
                || [" - ", " – ", " — ", " | ", "\\", "/", "[", "(", "\"", "“", ": "]
                    .iter()
                    .any(|b| t[..i].ends_with(b)))
                && ends(&t[i + name.len()..])
        })
    {
        return 500 + name.len();
    }
    // Endings can be hidden. Then only the very start of the title counts, with no more than the app's name behind it.
    let stem = file.file_stem().map(|n| tidy(&n.to_string_lossy())).unwrap_or_default();
    let Some(r) = t.strip_prefix(&stem).filter(|r| !stem.is_empty() && ends(r)) else { return 0 };
    let more = r.replace(['–', '—'], "-");
    if more
        .split(" - ")
        .map(str::trim)
        .filter(|p| !matches!(*p, "" | "saved" | "read-only" | "compatibility mode" | "protected view"))
        .count()
        <= 1
    {
        stem.len()
    } else {
        0
    }
}

#[cfg(test)]
#[test]
fn titles_and_files() {
    let best = |t: &str, l: &[&str]| {
        let mut v: Vec<_> = l.iter().map(|f| (tells(t, Path::new(f)), *f)).filter(|x| x.0 > 0).collect();
        v.sort();
        v.last().map(|x| x.1.to_string())
    };
    for (t, l, want) in [
        ("*Plan.txt - Notepad", &["Plan.txt", "Other.txt"][..], Some("Plan.txt")),
        ("Catalog.txt - Notepad", &["log.txt"], None),
        ("My log.txt - Notepad", &["log.txt"], None),
        ("Report - Word", &["Report.docx"], Some("Report.docx")),
        ("Report.docx - Word", &["Report.pdf"], None),
        ("Report - Q3.docx - Word", &["Report.docx", "Report - Q3.docx"], Some("Report - Q3.docx")),
        ("Report - Q3 - Word", &["Report.docx"], None),
        ("Letter.docx - Word", &["Word.docx"], None),
        ("Report.docx  -  Compatibility Mode - Word", &["Report.docx"], Some("Report.docx")),
        ("Report  -  Compatibility Mode - Word", &["Report.docx"], Some("Report.docx")),
        ("main.rs - project - Visual Studio Code", &["main.rs"], Some("main.rs")),
        ("\u{200e}clip.mp4 - Player", &["clip.mp4"], Some("clip.mp4")),
        ("face.psd @ 100% (RGB/8)", &["face.psd"], Some("face.psd")),
        ("Untitled - Notepad", &["Notes.txt"], None),
        ("Inbox - Mail", &["box.txt"], None),
    ] {
        assert_eq!(best(t, l).as_deref(), want, "{t}")
    }
    assert_eq!((plain("a.txt (2)"), plain("a (b)"), plain("(2)")), ("a.txt", "a (b)", "(2)"));
}

/// Many editors write the whole path into the title, with their own signs around it.
fn in_title(title: &str) -> Option<PathBuf> {
    let c: Vec<(usize, char)> = title.char_indices().collect();
    for (k, &(i, x)) in c.iter().enumerate() {
        let drive = x.is_ascii_alphabetic()
            && c.get(k + 1).is_some_and(|y| y.1 == ':')
            && c.get(k + 2).is_some_and(|y| matches!(y.1, '\\' | '/'))
            && (k == 0 || !c[k - 1].1.is_alphanumeric());
        // Drives only. Merely looking at a \\\\server path from a title could sign this PC in there.
        if !drive {
            continue;
        }
        // The longest piece that really is a file. Names may hold spaces, dashes and brackets, so every end is tried.
        for &(j, y) in c[k..].iter().rev() {
            let p = Path::new(title[i..j + y.len_utf8()].trim_end());
            if p.is_file() {
                return Some(p.to_path_buf());
            }
        }
    }
    None
}

#[cfg(test)]
#[test]
fn paths_in_titles() {
    let d = std::env::temp_dir().join("linkwand titles");
    std::fs::create_dir_all(&d).unwrap();
    let f = d.join("My notes - old (2).txt");
    std::fs::write(&f, "x").unwrap();
    let s = f.to_string_lossy().to_string();
    for t in [
        format!("{s} - Editor"),
        format!("{s} • (project) - Editor"),
        format!("*{s} - Editor"),
        format!("{s}* - Editor"),
        s.clone(),
    ] {
        assert_eq!(in_title(&t), Some(f.clone()), "{t}")
    }
    for t in
        ["Untitled - Editor", "C: - Editor", "http://example.com/a.txt - Browser", "C:\\no such\\file.txt - Editor"]
    {
        assert_eq!(in_title(t), None, "{t}")
    }
    let _ = std::fs::remove_dir_all(d);
}

/// The document a window shows. The title belongs to the open tab; files of the same name that can't be told apart give
/// no answer.
fn document(h: HWND, title: &str) -> Option<PathBuf> {
    if let Some(p) = in_title(title) {
        return Some(p);
    }
    let start = began(h);
    let mut all: Vec<(PathBuf, bool)> = running().into_iter().chain(started_with(h)).map(|p| (p, true)).collect();
    all.extend(recent(title, start));
    let sure = |p: &Path| tells(title, p);
    let top = all.iter().map(|x| sure(&x.0)).max().filter(|n| *n > 0)?;
    let mut v: Vec<(PathBuf, bool)> = vec![];
    for (p, now) in all.into_iter().filter(|x| sure(&x.0) == top) {
        match v.iter_mut().find(|x| same(&x.0, &p)) {
            Some(x) => x.1 |= now,
            None => v.push((p, now)),
        }
    }
    if v.len() > 1 {
        v.retain(|x| x.1)
    }
    if v.len() == 1 {
        v.pop().map(|x| x.0)
    } else {
        None
    }
}

/// The same file can be written in two ways, for example with a short name like RUNNER~1.
fn same(a: &Path, b: &Path) -> bool {
    a == b || matches!((std::fs::canonicalize(a), std::fs::canonicalize(b)), (Ok(x), Ok(y)) if x == y)
}

/// When the app of this window was started.
fn began(h: HWND) -> Option<SystemTime> {
    unsafe {
        let mut pid = 0;
        GetWindowThreadProcessId(h, Some(&mut pid));
        let p = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid).ok()?;
        let mut t = [FILETIME::default(); 4];
        let [a, b, c, d] = &mut t;
        let r = GetProcessTimes(p, a, b, c, d);
        let _ = CloseHandle(p);
        r.ok()?;
        let n = (t[0].dwHighDateTime as u64) << 32 | t[0].dwLowDateTime as u64;
        Some(SystemTime::UNIX_EPOCH + Duration::from_nanos(n.checked_sub(116_444_736_000_000_000)? * 100))
    }
}

/// The page's own title, without the browser's name and, in Edge, without the profile and the count of other tabs.
fn page_name(t: &str) -> String {
    if let Some(n) = [" \u{2014} Mozilla Firefox", " \u{2014} Mozilla Firefox Private Browsing"]
        .iter()
        .find_map(|e| t.strip_suffix(e))
    {
        return n.trim().to_string();
    }
    let mut n = t.rsplit_once(" - ").map(|x| x.0).unwrap_or(t);
    let extra = |p: &str| {
        matches!(p, "Personal" | "Work" | "InPrivate" | "School")
            || p.strip_prefix("Profile ").is_some_and(|d| d.parse::<u32>().is_ok())
    };
    if let Some((a, b)) = n.rsplit_once(" - ") {
        if extra(b) {
            n = a
        }
    }
    if let Some((a, b)) = n.rsplit_once(" and ") {
        if b.ends_with(" more page") || b.ends_with(" more pages") {
            n = a
        }
    }
    n.trim().to_string()
}

#[cfg(test)]
#[test]
fn names_of_pages() {
    for (t, n) in [
        ("Example Domain - Profile 1 - Microsoft\u{200b} Edge", "Example Domain"),
        ("A - B - Google Chrome", "A - B"),
        ("News and 3 more pages - Personal - Microsoft\u{200b} Edge", "News"),
        ("Mail", "Mail"),
        ("Links \u{2014} Mozilla Firefox", "Links"),
    ] {
        assert_eq!(page_name(t), n)
    }
}

pub fn grab(v: &Value) -> Result<Value> {
    let (x, y, area) = spot(v)?;
    com(move || {
        let _s = Unsee;
        let Some(h) = under(x, y) else {
            // Nothing but the desktop there: an icon, or the wallpaper.
            if let Some(p) = item_at(x, y).and_then(|n| match desktop_view() {
                Some(d) => d.file(&n),
                None => named(&shell::desktops(), &n.name),
            }) {
                return Ok(json!({
                    "title": p.file_name().map(|n| n.to_string_lossy()),
                    "app": "Desktop",
                    "items": [file(&p)]
                }));
            }
            return Ok(json!({
                "title": "Desktop",
                "app": "Desktop",
                "items": [],
                "shot": {"m": v["m"], "x": 0, "y": 0, "w": area.w, "h": area.h}
            }));
        };
        let (exe, app) = front::app(h);
        let title = shot::title(h);
        let mut items: Vec<Value> = vec![];
        if exe == "explorer" {
            if let Some(t) = open_tab(h) {
                let sel = t.selected();
                match item_at(x, y) {
                    Some(n) => {
                        if let Some(p) = t.file(&n) {
                            // Pointing at one of several selected files means all of them.
                            if sel.len() > 1 && sel.contains(&p) {
                                items.extend(sel.iter().map(|p| file(p)))
                            } else {
                                items.push(file(&p))
                            }
                        }
                    }
                    None if !sel.is_empty() => items.extend(sel.iter().map(|p| file(p))),
                    None => items.extend(t.folder().map(|d| file(&d))),
                }
            }
        } else if BROWSERS.contains(&exe.as_str()) {
            for mut l in links(h, x, y, shot::dpi(&area), true) {
                if let Some(b) = l["box"].as_array_mut() {
                    b[0] = json!(b[0].as_i64().unwrap_or(0) - area.x as i64);
                    b[1] = json!(b[1].as_i64().unwrap_or(0) - area.y as i64)
                }
                items.push(l)
            }
            if let Some(u) = address(h, x, y) {
                items.push(json!({"kind": "page", "url": u, "name": page_name(&title)}))
            }
        } else {
            // Many other apps show links too, in mails, chats and documents. There only the one right under the aim
            // counts, or else the document itself would be pushed aside.
            if !shot::shut(h) && !EDITORS.contains(&exe.as_str()) {
                for mut l in links(h, x, y, shot::dpi(&area), false)
                    .into_iter()
                    .filter(|l| l["far"].as_i64().unwrap_or(99) <= 3)
                    .take(1)
                {
                    if let Some(b) = l["box"].as_array_mut() {
                        b[0] = json!(b[0].as_i64().unwrap_or(0) - area.x as i64);
                        b[1] = json!(b[1].as_i64().unwrap_or(0) - area.y as i64)
                    }
                    items.push(l)
                }
            }
            items.extend(document(h, &title).map(|p| file(&p)))
        }
        let maybe = BROWSERS.contains(&exe.as_str())
            && !items.iter().any(|i| i["kind"] == "link" && i["far"].as_i64().unwrap_or(99) <= 3)
            && drawn(h, x, y, shot::dpi(&area));
        Ok(json!({
            "title": title,
            "app": app,
            "exe": exe,
            "items": items,
            "maybe": maybe,
            "window": h.0 as isize,
            "shut": shot::shut(h),
            "why": std::mem::take(&mut *WHY.lock().unwrap())
        }))
    })
}

/// On a thumbnail without a link of its own the aim holds its title's, and the frame goes round both. A grab then asks
/// at the title itself.
fn on_thumb(
    a: &IUIAutomation,
    h: HWND,
    x: i32,
    y: i32,
    k: f64,
    area: &Area,
    mut v: Vec<Value>,
    kept: bool,
) -> Vec<Value> {
    let n = |s: &Value, i: usize| s["box"][i].as_i64().unwrap_or(0) as i32;
    let (ax, ay) = (x - area.x, y - area.y);
    if v.iter().any(|s| ax >= n(s, 0) && ax < n(s, 0) + n(s, 2) && ay >= n(s, 1) && ay < n(s, 1) + n(s, 3)) {
        return v;
    }
    let Some((pic, own)) = thumb(a, h, x, y, k, kept) else { return v };
    let one = own.len() == 1;
    for (u, name, b) in own {
        let f = if one { both(&pic, &b) } else { b };
        let tall = b.bottom - b.top > (30.0 * k) as i32;
        let at = if tall {
            (b.left + ((8.0 * k) as i32).min((b.right - b.left) / 2), b.bottom - (9.0 * k) as i32)
        } else {
            ((b.left + b.right) / 2, (b.top + b.bottom) / 2)
        };
        // Something can lie over the title. Then the picture itself is the place to ask.
        let at = if unsafe { GetAncestor(WindowFromPoint(POINT { x: at.0, y: at.1 }), GA_ROOT) } == h || !one {
            at
        } else {
            ((pic.left + pic.right) / 2, (pic.top + pic.bottom) / 2)
        };
        v.retain(|s| s["url"] != u.as_str());
        v.insert(
            0,
            json!({
                "kind": "link",
                "url": u,
                "name": tidy(&name, 120),
                "box": [f.left - area.x, f.top - area.y, f.right - f.left, f.bottom - f.top],
                "at": [at.0 - area.x, at.1 - area.y],
                "card": true
            }),
        )
    }
    v
}

/// Links and files around a place, so that the aim can hold on to one of them. The whole page or folder is never asked
/// for: only places close by, the nearest first, none twice inside something already found, and only for as long as it
/// stays unnoticed. What is missing then comes with the next question. With `all` somebody looks at a still picture of
/// that part and waits for everything in it, so it may take a second.
pub fn near(v: &Value) -> Result<Value> {
    let (x, y, area) = spot(v)?;
    com(move || unsafe {
        let _s = Unsee;
        let start = std::time::Instant::now();
        let h = under(x, y);
        let exe = h.map(|h| front::app(h).0).unwrap_or("explorer".into());
        let files = exe == "explorer";
        let web = BROWSERS.contains(&exe.as_str());
        // What a grab takes here when it is none of the small things, so that the phone can say so beforehand.
        let title = h.map(shot::title).unwrap_or_default();
        let (base, name) = match h {
            None => ("desktop", String::new()),
            Some(h) if shot::shut(h) => ("shut", front::app(h).1),
            Some(_) if web => ("page", page_name(&title)),
            Some(_) if files => ("folder", title.strip_suffix(" - File Explorer").unwrap_or(&title).to_string()),
            Some(h) => ("window", front::app(h).1),
        };
        let base = json!({
            "kind": base,
            "name": name.chars().take(120).collect::<String>(),
            "window": h.map(|h| h.0 as isize)
        });
        let none = |b: Value| Ok(json!({"spots": [], "base": b}));
        if h.is_some_and(shot::shut) || EDITORS.contains(&exe.as_str()) {
            return none(base);
        }
        if h.is_some_and(|h| GetAncestor(WindowFromPoint(POINT { x, y }), GA_ROOT) != h) {
            return none(base);
        }
        let a = quick()?;
        let is = |t: UIA_CONTROLTYPE_ID| a.CreatePropertyCondition(UIA_ControlTypePropertyId, &VARIANT::from(t.0));
        let stop = is(UIA_DocumentControlTypeId)?;
        let what = if files {
            a.CreateOrCondition(&is(UIA_ListItemControlTypeId)?, &is(UIA_DataItemControlTypeId)?)?
        } else {
            a.CreateOrCondition(&is(UIA_HyperlinkControlTypeId)?, &stop)?
        };
        let up = a.CreateTreeWalker(&what)?;
        let k = shot::dpi(&area);
        let every = v["all"] == true;
        let r = v["r"].as_f64().unwrap_or(90.0).clamp(30.0, if every { 900.0 } else { 260.0 });
        let (sx, sy) = if every {
            ((56.0 * k).max(r / 12.0), (13.0 * k).max(r / 40.0))
        } else {
            ((22.0 * k).max(r / 3.0), (9.0 * k).max(r / 9.0))
        };
        let (most, time) = if every { (300, 1500) } else { (40, 260) };
        let maybe = |v: &[Value]| {
            web && !every
                && !v.iter().any(|s| {
                    let n = |i: usize| s["box"][i].as_i64().unwrap_or(0) as i32;
                    let (ax, ay) = (x - area.x, y - area.y);
                    ax >= n(0) - 3 && ax < n(0) + n(2) + 3 && ay >= n(1) - 3 && ay < n(1) + n(3) + 3
                })
                && h.is_some_and(|h| drawn(h, x, y, k))
        };
        // Still on the thumbnail of a moment ago: nothing has to be asked.
        if let (true, false, Some(h)) = (web, every, h) {
            let v = on_thumb(&a, h, x, y, k, &area, vec![], true);
            if v.len() == 1 {
                return Ok(json!({"spots": v, "base": base, "ms": start.elapsed().as_millis() as u64, "how": "kept"}));
            }
        }
        if h.is_some_and(|h| chromy(h, x, y)) {
            let h = h.unwrap();
            let l = inside(&a, h, x, y, r, time, every);
            let v: Vec<Value> = l
                .into_iter()
                .take(most)
                .filter_map(|(_, u, n, b)| {
                    // A link over two lines has a hole in its box at the start of the first one, but never at the start
                    // of the last.
                    let tall = b.bottom - b.top > (30.0 * k) as i32;
                    let (ax, ay) = if tall {
                        (b.left + ((8.0 * k) as i32).min((b.right - b.left) / 2), b.bottom - (9.0 * k) as i32)
                    } else {
                        ((b.left + b.right) / 2, (b.top + b.bottom) / 2)
                    };
                    // something lies over it
                    if GetAncestor(WindowFromPoint(POINT { x: ax, y: ay }), GA_ROOT) != h {
                        return None;
                    }
                    Some(json!({
                        "kind": "link",
                        "url": u,
                        "name": n.split_whitespace().collect::<Vec<_>>().join(" ").chars().take(120).collect::<String>(),
                        "box": [b.left - area.x, b.top - area.y, b.right - b.left, b.bottom - b.top],
                        "at": [ax - area.x, ay - area.y]
                    }))
                })
                .collect();
            let how = HOW.with(|w| w.take());
            let v = if web && !every { on_thumb(&a, h, x, y, k, &area, v, false) } else { v };
            let maybe = maybe(&v);
            return Ok(json!({
                "spots": v,
                "maybe": maybe,
                "base": base,
                "ms": start.elapsed().as_millis() as u64,
                "how": how
            }));
        }
        let mut at: Vec<(f64, i32, i32)> = vec![];
        let (ni, nj) = if every { ((r / sy) as i32, (r / sx) as i32) } else { (9, 3) };
        for i in -ni..=ni {
            for j in -nj..=nj {
                let (dx, dy) = (j as f64 * sx, i as f64 * sy);
                let d = dx.hypot(dy);
                if every || d <= r * 1.05 {
                    at.push((d, x + dx as i32, y + dy as i32))
                }
            }
        }
        at.sort_by(|a, b| a.0.total_cmp(&b.0));
        let (mut out, mut boxes, mut asked): (Vec<Value>, Vec<RECT>, i32) = (vec![], vec![], 0);
        for (_, px, py) in at {
            if start.elapsed() > Duration::from_millis(time) {
                break;
            }
            if px < area.x
                || py < area.y
                || px >= area.x + area.w
                || py >= area.y + area.h
                || boxes.iter().any(|b| px >= b.left && px < b.right && py >= b.top && py < b.bottom)
            {
                continue;
            }
            // Another window can lie over a part of it.
            let p = POINT { x: px, y: py };
            if h.is_some_and(|h| GetAncestor(WindowFromPoint(p), GA_ROOT) != h) {
                continue;
            }
            asked += 1;
            let Ok(e) = a.ElementFromPoint(p).and_then(|e| up.NormalizeElement(&e)) else { continue };
            if !files && e.CurrentControlType().is_ok_and(|t| t == UIA_DocumentControlTypeId) {
                continue;
            }
            let mut b = e.CurrentBoundingRectangle().unwrap_or_default();
            if b.right <= b.left || b.bottom <= b.top {
                continue;
            }
            // Firefox gives a picture that is a link only the line under it as its box.
            if !files {
                let q = (6.0 * k) as i32;
                if px < b.left || px >= b.right || py < b.top || py >= b.bottom {
                    b = RECT {
                        left: b.left.min(px - q),
                        top: b.top.min(py - q),
                        right: b.right.max(px + q),
                        bottom: b.bottom.max(py + q),
                    }
                }
            }
            let name = e
                .CurrentName()
                .map(|n| n.to_string())
                .unwrap_or_default()
                .split_whitespace()
                .collect::<Vec<_>>()
                .join(" ");
            let mut o = json!({
                "kind": "file",
                "name": name.chars().take(120).collect::<String>(),
                "box": [b.left - area.x, b.top - area.y, b.right - b.left, b.bottom - b.top],
                "at": [px - area.x, py - area.y]
            });
            if files {
                if name.is_empty() {
                    continue;
                }
            } else {
                let u = e
                    .GetCurrentPatternAs::<IUIAutomationValuePattern>(UIA_ValuePatternId)
                    .and_then(|p| p.CurrentValue())
                    .map(|v| v.to_string())
                    .unwrap_or_default();
                if !linkwand_core::engine::web(&u) {
                    continue;
                }
                o["kind"] = json!("link");
                o["url"] = json!(u)
            }
            // A link over two lines has a box with a hole in it, where others can lie.
            if !(b.bottom - b.top > (30.0 * k) as i32 && !files) {
                boxes.push(b)
            } else if out.iter().any(|q: &Value| q["url"] == o["url"] && q["name"] == o["name"]) {
                continue;
            }
            out.push(o);
            if out.len() >= most {
                break;
            }
        }
        if let (true, false, Some(h)) = (web, every, h) {
            out = on_thumb(&a, h, x, y, k, &area, out, false)
        }
        let maybe = maybe(&out);
        Ok(json!({
            "spots": out,
            "maybe": maybe,
            "base": base,
            "ms": start.elapsed().as_millis() as u64,
            "asked": asked
        }))
    })
}

/// Where a thrown file should land: the Explorer window or the desktop at that place.
pub fn folder_at(v: &Value) -> Option<PathBuf> {
    let (x, y, _) = spot(v).ok()?;
    com(move || {
        Ok(match under(x, y) {
            Some(h) if front::app(h).0 == "explorer" => open_tab(h).and_then(|t| t.folder()),
            Some(_) => None,
            None => shell::known("desktop"),
        })
    })
    .ok()?
}

/// Where something let go at this pixel lands: in the folder whose icon is there, else in the one the window shows, or
/// on the desktop.
pub fn drop_at(x: i32, y: i32) -> Option<PathBuf> {
    com(move || {
        Ok((|| {
            let mut n = [0u16; 32];
            let bar = unsafe {
                let l = GetClassNameW(GetAncestor(WindowFromPoint(POINT { x, y }), GA_ROOT), &mut n);
                String::from_utf16_lossy(&n[..l.max(0) as usize])
            };
            if bar.starts_with("Shell_") {
                return None;
            }
            let (tab, base) = match under(x, y) {
                Some(h) if front::app(h).0 == "explorer" => {
                    let t = open_tab(h)?;
                    let f = t.folder();
                    (Some(t), f)
                }
                Some(_) => return None,
                None => (desktop_view(), shell::known("desktop")),
            };
            item_at(x, y).and_then(|i| tab?.file(&i)).filter(|p| p.is_dir()).or(base)
        })())
    })
    .ok()?
}

/// The picture of one window from the list, or of a part of a monitor.
pub fn portrait(v: &Value) -> Result<(Value, Vec<u8>)> {
    let i = match v["window"].as_i64() {
        Some(h) => {
            let h = HWND(h as _);
            if !shot::windows().contains(&h) {
                bail!("That window is gone")
            }
            shot::window(h)?
        }
        None => {
            let m = shot::monitors();
            let a = m.get(v["m"].as_u64().unwrap_or(0) as usize).context("No such monitor")?;
            shot::screen(*a)?
        }
    };
    Ok((json!({"w": i.width(), "h": i.height()}), shot::jpeg(&i, v["max"].as_u64().unwrap_or(4000) as u32, 90)?))
}

/// For tests: every sign that could tell the open tab apart.
#[cfg(feature = "lab")]
pub fn tell(v: &Value) -> Value {
    com(move || {
        Ok(Value::Array(
            shot::windows()
                .into_iter()
                .filter(|h| front::app(*h).0 == "explorer")
                .map(|h| unsafe {
                    let l: Vec<Value> = tabs(h)
                        .iter()
                        .map(|t| {
                            json!({
                                "own": t.own.0 as isize,
                                "class": shot::class(t.own),
                                "own_seen": IsWindowVisible(t.own).as_bool(),
                                "view_seen": t
                                    .view
                                    .cast::<IShellView>()
                                    .and_then(|w| w.GetWindow())
                                    .map(|w| IsWindowVisible(w).as_bool())
                                    .unwrap_or(false),
                                "folder": t.folder(),
                                "selected": t.selected().len(),
                                "count": t.view.ItemCount(SVGIO_ALLVIEW).ok()
                            })
                        })
                        .collect();
                    let (mut all, n): (Vec<Value>, _) = (
                        vec![],
                        CoCreateInstance::<_, IShellWindows>(&ShellWindows, None, CLSCTX_ALL)
                            .and_then(|w| Ok((w.Count()?, w))),
                    );
                    if let Ok((n, w)) = n {
                        for i in 0..n {
                            if let Ok(d) = w.Item(&VARIANT::from(i)) {
                                all.push(json!(d.cast::<IWebBrowserApp>().and_then(|b| b.HWND()).map(|x| x.0).ok()))
                            }
                        }
                    }
                    json!({
                        "id": h.0 as isize,
                        "title": shot::title(h),
                        "holders": holders(h)
                            .iter()
                            .map(|w| json!([w.0 as isize, IsWindowVisible(*w).as_bool()]))
                            .collect::<Vec<_>>(),
                        "tabs": l,
                        "listed": all,
                        "open": open_tab(h).map(|t| t.folder())
                    })
                })
                .chain([v["x"]
                    .as_i64()
                    .zip(v["y"].as_i64())
                    .and_then(|(x, y)| item_at(x as i32, y as i32))
                    .map(|i| json!({"name": i.name, "id": i.id}))
                    .unwrap_or(Value::Null)])
                .collect(),
        ))
    })
    .unwrap_or(Value::Null)
}

/// For tests: where something with this name is inside a window.
#[cfg(feature = "lab")]
pub fn find(v: &Value) -> Value {
    com(move || unsafe {
        let a = uia()?;
        let c = a.CreatePropertyConditionEx(
            UIA_NamePropertyId,
            &VARIANT::from(v["name"].as_str().unwrap_or("")),
            if v["part"] == true {
                PropertyConditionFlags(PropertyConditionFlags_IgnoreCase.0 | PropertyConditionFlags_MatchSubstring.0)
            } else {
                PropertyConditionFlags_IgnoreCase
            },
        )?;
        let l = a
            .ElementFromHandle(
                Some(HWND(v["id"].as_i64().unwrap_or(0) as _))
                    .filter(|h| !h.is_invalid())
                    .unwrap_or(GetDesktopWindow()),
            )?
            .FindAll(TreeScope_Descendants, &c)?;
        Ok(Value::Array(
            (0..l.Length()?.min(20))
                .filter_map(|i| {
                    let e = l.GetElement(i).ok()?;
                    let r = e.CurrentBoundingRectangle().ok()?;
                    Some(json!({
                        "name": e.CurrentName().unwrap_or_default().to_string(),
                        "kind": e.CurrentControlType().ok()?.0,
                        "x": r.left,
                        "y": r.top,
                        "w": r.right - r.left,
                        "h": r.bottom - r.top,
                        "auto": e.CurrentAutomationId().ok()?.to_string()
                    }))
                })
                .collect(),
        ))
    })
    .unwrap_or_else(|e| json!(e.to_string()))
}

/// For tests: puts a window somewhere, in front of the others.
#[cfg(feature = "lab")]
pub fn put(v: &Value) -> Value {
    let n = |k: &str| v[k].as_i64().unwrap_or(0) as i32;
    unsafe {
        let h = HWND(v["id"].as_i64().unwrap_or(0) as _);
        let _ = ShowWindow(h, SW_RESTORE);
        let r = SetWindowPos(h, Some(HWND_TOP), n("x"), n("y"), n("w"), n("h"), SWP_SHOWWINDOW);
        json!([r.is_ok(), SetForegroundWindow(h).as_bool()])
    }
}

#[cfg(test)]
#[test]
fn documents_that_are_open() {
    let p = std::env::temp_dir().join("linkwand open document.txt");
    std::fs::write(&p, "x").unwrap();
    let q = p.clone();
    com(move || unsafe {
        let m = CreateFileMoniker(&windows::core::HSTRING::from(q.as_os_str()))?;
        let t = GetRunningObjectTable(0)?;
        let k = t.Register(ROTFLAGS_REGISTRATIONKEEPSALIVE, &m.cast::<windows::core::IUnknown>()?, &m)?;
        let l = running();
        t.Revoke(k)?;
        assert!(l.iter().any(|x| same(x, &q)), "{l:?}");
        Ok(())
    })
    .unwrap();
    let _ = std::fs::remove_file(p);
}

/// For tests: what lies at a point, from the smallest thing to the window.
#[cfg(feature = "lab")]
pub fn chain(v: &Value) -> Value {
    let p = POINT { x: v["x"].as_i64().unwrap_or(0) as i32, y: v["y"].as_i64().unwrap_or(0) as i32 };
    com(move || unsafe {
        let a = uia()?;
        let up = a.ControlViewWalker()?;
        let mut e = a.ElementFromPoint(p).ok();
        let mut o = vec![];
        while let Some(x) = e {
            if o.len() > 20 {
                break;
            }
            o.push(format!(
                "{} {} {:?} {}",
                x.CurrentControlType().map(|t| t.0).unwrap_or(0),
                x.CurrentClassName().map(|t| t.to_string()).unwrap_or_default(),
                x.CurrentName().map(|t| t.to_string().chars().take(30).collect::<String>()).unwrap_or_default(),
                if x.GetCurrentPatternAs::<IUIAutomationTextPattern>(UIA_TextPatternId).is_ok() { "text" } else { "" }
            ));
            e = up.GetParentElement(&x).ok()
        }
        Ok(json!(o))
    })
    .unwrap_or(Value::Null)
}
