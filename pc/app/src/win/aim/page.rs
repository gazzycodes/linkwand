//! Browsers: the page's address and the links near the light, read the way a screen reader does.
use super::*;

thread_local! {
    /// How the last look went, for tests.
    pub(super) static HOW: std::cell::RefCell<String> = const { std::cell::RefCell::new(String::new()) };
    /// What the screen showed at the look before this one, within the same question: taking it again would cost a whole
    /// frame.
    static SEEN: std::cell::RefCell<Option<(i32, i32, i32, i32, std::rc::Rc<Vec<u8>>)>> =
        const { std::cell::RefCell::new(None) };
}

pub(super) const BROWSERS: [&str; 9] =
    ["chrome", "msedge", "firefox", "brave", "opera", "vivaldi", "arc", "zen", "chromium"];

/// These take anyone who asks what they show for a screen reader, and offer to change how they work. So they are never
/// asked.
pub(super) const EDITORS: [&str; 7] =
    ["code", "code - insiders", "vscodium", "cursor", "windsurf", "azuredatastudio", "positron"];

/// The address of the page at a place, read the way a screen reader would. Two pages can stand side by side, and what
/// is in the address bar may be half typed, so the page itself is asked first.
pub(super) fn address(h: HWND, x: i32, y: i32) -> Option<String> {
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
pub(super) fn chromy(h: HWND, x: i32, y: i32) -> bool {
    shot::class(h).starts_with("Chrome_WidgetWin")
        || shot::class(unsafe { WindowFromPoint(POINT { x, y }) }).starts_with("Chrome_")
}

/// A window whose page has so many pieces that listing them took long, and until when that counts.
pub(super) static LONG: Mutex<Option<(isize, std::time::Instant, Duration)>> = Mutex::new(None);

pub(super) fn full(h: HWND) -> bool {
    LONG.lock().unwrap().is_some_and(|(w, t, d)| w == h.0 as isize && t.elapsed() < d * 8)
}

/// Chrome, Edge and all apps built from them answer "what is at this place" from memory. After an empty place they go
/// on saying "only the page" for every place, until they had a moment without a question. So one place is asked, then
/// it goes up to the part that holds the whole circle, and from there down again through everything that reaches into
/// the circle. Where a page has so many pieces side by side that listing them takes long, only the neighbours of what
/// is found are asked, to both sides for as long as they reach into the circle, and the long way only now and then, so
/// that it stays a small part of the time. `sure` always takes the long way: for a grab that found nothing right under
/// the aim. Every link counts by its own box, never by an answer from memory.
pub(super) fn inside(
    a: &IUIAutomation,
    h: HWND,
    x: i32,
    y: i32,
    r: f64,
    ms: u64,
    sure: bool,
) -> Vec<(i32, String, String, RECT)> {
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

pub(super) type Found = (String, String, RECT);

/// For tests: what a look at a thumbnail stumbled over.
pub(super) fn why(t: &str) {
    if cfg!(feature = "lab") {
        WHY.lock().unwrap().push_str(&format!("{t}; "))
    }
}

pub(super) static WHY: Mutex<String> = Mutex::new(String::new());

pub(super) struct Kept {
    h: isize,
    pic: [i32; 4],
    print: Vec<Option<[u8; 3]>>,
    own: Vec<(String, String, [i32; 4])>,
    at: std::time::Instant,
}

/// A thumbnail at this place that has no link anybody could read, and the title it belongs to: one, or a few when that
/// isn't clear. With `kept` only what is known from a moment ago counts, which takes no question to the browser.
pub(super) fn thumb(a: &IUIAutomation, h: HWND, x: i32, y: i32, k: f64, kept: bool) -> Option<(RECT, Vec<Found>)> {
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

/// Lets go of that picture when the question is answered.
pub(super) struct Unsee;

impl Drop for Unsee {
    fn drop(&mut self) {
        SEEN.with(|s| s.take());
    }
}

/// Whether a picture is drawn at this place that isn't most of what is seen there, like a film that plays. When nothing
/// else is known of it, the phone lets its owner choose.
pub(super) fn drawn(h: HWND, x: i32, y: i32, k: f64) -> bool {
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

pub(super) fn both(a: &RECT, b: &RECT) -> RECT {
    RECT {
        left: a.left.min(b.left),
        top: a.top.min(b.top),
        right: a.right.max(b.right),
        bottom: a.bottom.max(b.bottom),
    }
}

pub(super) fn tidy(n: &str, most: usize) -> String {
    n.split_whitespace().collect::<Vec<_>>().join(" ").chars().take(most).collect()
}

/// Links at a place in a page, the nearest first. Only what lies under the aim or a finger's width beside it is asked
/// for, never the whole page.
pub(super) fn links(h: HWND, x: i32, y: i32, scale: f64, web: bool) -> Vec<Value> {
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

/// The page's own title, without the browser's name and, in Edge, without the profile and the count of other tabs.
pub(super) fn page_name(t: &str) -> String {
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
