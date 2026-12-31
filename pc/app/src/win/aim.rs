//! Point to grab, on the PC's side: shows the markers for the phone's camera, and finds out what is at the place it
//! points to.
mod document;
mod explorer;
#[cfg(feature = "lab")]
mod lab;
mod page;
mod sprite;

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

use document::*;
use explorer::*;
#[cfg(feature = "lab")]
pub use lab::*;
use page::*;
pub use sprite::Sprite;
use sprite::*;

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
