//! Point to grab, on the PC's side: shows the markers for the phone's camera, and finds out what is at the place it
//! points to.
mod around;
mod document;
mod explorer;
#[cfg(feature = "lab")]
mod lab;
mod links;
mod near;
mod page;
mod sprite;
mod thumb;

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

use around::*;
use document::*;
use explorer::*;
#[cfg(feature = "lab")]
pub use lab::*;
use links::links;
pub use near::near;
use page::*;
pub use sprite::Sprite;
use sprite::*;
use thumb::*;

// ---- the markers ----

enum Do {
    Show(bool),
    Quit,
}
static TX: OnceLock<Mutex<mpsc::Sender<Do>>> = OnceLock::new();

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

/// The place the aim is at, in which window, and who can be asked about it.
#[derive(Clone, Copy)]
struct At<'a> {
    a: &'a IUIAutomation,
    h: HWND,
    x: i32,
    y: i32,
    /// How much the monitor enlarges everything.
    k: f64,
}

impl At<'_> {
    fn px(&self, v: f64) -> i32 {
        (v * self.k) as i32
    }

    fn to(self, x: i32, y: i32) -> Self {
        At { x, y, ..self }
    }
}

#[derive(Clone)]
struct Link {
    /// From the aim, in pixels.
    far: i32,
    url: String,
    name: String,
    rect: RECT,
}

/// Whether this window is what one sees at that place.
fn shows(h: HWND, x: i32, y: i32) -> bool {
    unsafe { GetAncestor(WindowFromPoint(POINT { x, y }), GA_ROOT) == h }
}

fn has(b: &RECT, x: i32, y: i32) -> bool {
    x >= b.left && x < b.right && y >= b.top && y < b.bottom
}

fn both(a: &RECT, b: &RECT) -> RECT {
    RECT {
        left: a.left.min(b.left),
        top: a.top.min(b.top),
        right: a.right.max(b.right),
        bottom: a.bottom.max(b.bottom),
    }
}

fn nap(milliseconds: u64) {
    std::thread::sleep(Duration::from_millis(milliseconds))
}

fn tidy(n: &str, most: usize) -> String {
    n.split_whitespace().collect::<Vec<_>>().join(" ").chars().take(most).collect()
}

fn is(a: &IUIAutomation, kind: UIA_CONTROLTYPE_ID) -> windows::core::Result<IUIAutomationCondition> {
    unsafe { a.CreatePropertyCondition(UIA_ControlTypePropertyId, &VARIANT::from(kind.0)) }
}

fn either(
    a: &IUIAutomation,
    one: UIA_CONTROLTYPE_ID,
    other: UIA_CONTROLTYPE_ID,
) -> windows::core::Result<IUIAutomationCondition> {
    unsafe { a.CreateOrCondition(&is(a, one)?, &is(a, other)?) }
}

/// Goes up to a link, or to the page itself: whatever is above the page is never a link, and each step costs a question
/// to the browser.
fn up_to_link(a: &IUIAutomation) -> windows::core::Result<IUIAutomationTreeWalker> {
    unsafe { a.CreateTreeWalker(&either(a, UIA_HyperlinkControlTypeId, UIA_DocumentControlTypeId)?) }
}

fn link_above(up: &IUIAutomationTreeWalker, e: &IUIAutomationElement) -> Option<IUIAutomationElement> {
    let l = unsafe { up.NormalizeElement(e) }.ok()?;
    unsafe { l.CurrentControlType() }.is_ok_and(|t| t == UIA_HyperlinkControlTypeId).then_some(l)
}

fn link_at(a: &IUIAutomation, up: &IUIAutomationTreeWalker, x: i32, y: i32) -> Option<IUIAutomationElement> {
    link_above(up, &unsafe { a.ElementFromPoint(POINT { x, y }) }.ok()?)
}

/// A link's address, or what is written in a field.
fn value(e: &IUIAutomationElement) -> String {
    unsafe { e.GetCurrentPatternAs::<IUIAutomationValuePattern>(UIA_ValuePatternId).and_then(|p| p.CurrentValue()) }
        .map(|v| v.to_string().trim().to_string())
        .unwrap_or_default()
}

fn title(e: &IUIAutomationElement) -> String {
    unsafe { e.CurrentName() }.map(|n| n.to_string()).unwrap_or_default()
}

fn rect(e: &IUIAutomationElement) -> RECT {
    unsafe { e.CurrentBoundingRectangle() }.unwrap_or_default()
}

pub fn grab(v: &Value) -> Result<Value> {
    let (x, y, area) = spot(v)?;
    com(move || {
        let _s = Unsee;
        let Some(h) = under(x, y) else { return Ok(on_desktop(v, x, y, &area)) };
        let (exe, app) = front::app(h);
        let name = shot::title(h);
        let web = BROWSERS.contains(&exe.as_str());
        let a = quick();
        let at = a.as_ref().ok().map(|a| At { a, h, x, y, k: shot::dpi(&area) });
        let mut items: Vec<Value> = vec![];
        if exe == "explorer" {
            items = in_explorer(h, x, y)
        } else if web {
            items.extend(at.into_iter().flat_map(|at| links(at, true)).map(|l| on_monitor(l, &area)));
            if let Some(u) = address(h, x, y) {
                items.push(json!({"kind": "page", "url": u, "name": page_name(&name)}))
            }
        } else {
            // Many other apps show links too, in mails, chats and documents. There only the one right under the aim
            // counts, or else the document itself would be pushed aside.
            if let Some(at) = at.filter(|_| !shot::shut(h) && !EDITORS.contains(&exe.as_str())) {
                items.extend(links(at, false).into_iter().find(right_there).map(|l| on_monitor(l, &area)))
            }
            items.extend(document(h, &name).map(|p| file(&p)))
        }
        let nothing = !items.iter().any(|i| i["kind"] == "link" && right_there(i));
        let maybe = web && nothing && at.is_some_and(drawn);
        Ok(json!({
            "title": name,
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

/// So close that it is what somebody points at.
fn right_there(link: &Value) -> bool {
    link["far"].as_i64().unwrap_or(99) <= 3
}

/// Moves a box from the whole desktop's pixels to those of one monitor.
fn on_monitor(mut link: Value, area: &Area) -> Value {
    for (i, by) in [area.x, area.y].into_iter().enumerate() {
        link["box"][i] = json!(link["box"][i].as_i64().unwrap_or(0) - by as i64)
    }
    link
}

/// Nothing but the desktop there: an icon, or the wallpaper.
fn on_desktop(v: &Value, x: i32, y: i32, area: &Area) -> Value {
    let icon = item_at(x, y).and_then(|n| match desktop_view() {
        Some(d) => d.file(&n),
        None => named(&shell::desktops(), &n.name),
    });
    match icon {
        Some(p) => json!({
            "title": p.file_name().map(|n| n.to_string_lossy()),
            "app": "Desktop",
            "items": [file(&p)]
        }),
        None => json!({
            "title": "Desktop",
            "app": "Desktop",
            "items": [],
            "shot": {"m": v["m"], "x": 0, "y": 0, "w": area.w, "h": area.h}
        }),
    }
}

/// The file there, or what is selected, or else the folder.
fn in_explorer(h: HWND, x: i32, y: i32) -> Vec<Value> {
    let Some(tab) = open_tab(h) else { return vec![] };
    let selected = tab.selected();
    let files = match item_at(x, y) {
        Some(n) => match tab.file(&n) {
            // Pointing at one of several selected files means all of them.
            Some(p) if selected.len() > 1 && selected.contains(&p) => selected,
            p => p.into_iter().collect(),
        },
        None if !selected.is_empty() => selected,
        None => tab.folder().into_iter().collect(),
    };
    files.iter().map(|p| file(p)).collect()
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
