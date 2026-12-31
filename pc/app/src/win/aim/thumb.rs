//! A thumbnail whose own link nobody can read, as on YouTube: finds the picture on the screen, and the title that
//! belongs to it.
use super::*;
use std::rc::Rc;
use std::time::Instant;

/// What the screen showed in one part of it.
#[derive(Clone)]
struct Shot {
    left: i32,
    top: i32,
    right: i32,
    bottom: i32,
    px: Rc<Vec<u8>>,
}

thread_local! {
    /// The look before this one, within the same question: taking it again would cost a whole frame.
    static SEEN: std::cell::RefCell<Option<Shot>> = const { std::cell::RefCell::new(None) };
}

/// Lets go of that picture when the question is answered.
pub(super) struct Unsee;

impl Drop for Unsee {
    fn drop(&mut self) {
        SEEN.with(|s| s.take());
    }
}

/// For tests: what a look at a thumbnail stumbled over.
pub(super) static WHY: Mutex<String> = Mutex::new(String::new());

pub(super) fn why(t: &str) {
    if cfg!(feature = "lab") {
        WHY.lock().unwrap().push_str(&format!("{t}; "))
    }
}

impl Shot {
    /// The part of the window around a place, as far as it is on that monitor. None if that is less than `least`.
    fn part(at: At, reach: (f64, f64), least: (i32, i32)) -> Option<Shot> {
        let m = *shot::monitors().iter().find(|m| m.has(at.x, at.y))?;
        let b = shot::bounds(at.h);
        let (w, h) = (at.px(reach.0), at.px(reach.1));
        let s = Shot {
            left: (at.x - w).max(b.x).max(m.x),
            top: (at.y - h).max(b.y).max(m.y),
            right: (at.x + w).min(b.x + b.w).min(m.x + m.w),
            bottom: (at.y + h).min(b.y + b.h).min(m.y + m.h),
            px: Rc::default(),
        };
        (s.width() >= least.0 && s.height() >= least.1).then_some(s)
    }

    fn taken(mut self) -> Option<Shot> {
        let area = Area { x: self.left, y: self.top, w: self.width(), h: self.height() };
        self.px = Rc::new(shot::glance(area).ok()?);
        Some(self)
    }

    fn width(&self) -> i32 {
        self.right - self.left
    }

    fn height(&self) -> i32 {
        self.bottom - self.top
    }

    fn covers(&self, o: &Shot) -> bool {
        self.left <= o.left && self.top <= o.top && self.right >= o.right && self.bottom >= o.bottom
    }

    /// From the desktop's pixels to this picture's.
    fn inner(&self, r: &RECT) -> card::Rect {
        card::Rect { l: r.left - self.left, t: r.top - self.top, r: r.right - self.left, b: r.bottom - self.top }
    }

    fn outer(&self, r: card::Rect) -> RECT {
        RECT { left: r.l + self.left, top: r.t + self.top, right: r.r + self.left, bottom: r.b + self.top }
    }

    /// Where the markers for the phone and the lock lie over the page. What is below them can't be seen, so it counts
    /// for nothing.
    fn blind(&self) -> Vec<card::Rect> {
        let (mut v, mut last) = (vec![], None);
        unsafe {
            while let Ok(s) = FindWindowExW(None, last, w!("LinkWandLight"), None) {
                if s.is_invalid() || v.len() > 60 {
                    break;
                }
                last = Some(s);
                let mut r = RECT::default();
                if IsWindowVisible(s).as_bool() && GetWindowRect(s, &mut r).is_ok() {
                    v.push(self.inner(&r))
                }
            }
        }
        v
    }
}

/// The last thumbnail that found its title.
struct Kept {
    h: isize,
    pic: [i32; 4],
    print: Vec<Option<[u8; 3]>>,
    own: Vec<(String, String, [i32; 4])>,
    since: Instant,
}

static LAST: Mutex<Option<Kept>> = Mutex::new(None);

fn numbers(r: &RECT) -> [i32; 4] {
    [r.left, r.top, r.right, r.bottom]
}

impl Kept {
    /// The same place and the same picture there: then it is the same thing. After scrolling another picture can lie in
    /// the very same place.
    fn is(&self, h: HWND, pic: &RECT, print: &[Option<[u8; 3]>]) -> bool {
        self.h == h.0 as isize
            && numbers(pic).iter().zip(&self.pic).all(|(a, b)| (a - b).abs() <= 3)
            && card::alike(&self.print, print)
    }

    fn fresh(&self) -> bool {
        self.since.elapsed() < Duration::from_millis(if self.own.len() == 1 { 6000 } else { 1800 })
    }

    /// A browser that is busy for a moment says nothing. That is no reason to let go of what is still there.
    fn spare(&self) -> bool {
        self.own.len() == 1 && self.since.elapsed() < Duration::from_secs(25)
    }

    fn links(&self) -> Vec<Link> {
        let one = |(url, name, b): &(String, String, [i32; 4])| Link {
            far: 0,
            url: url.clone(),
            name: name.clone(),
            rect: RECT { left: b[0], top: b[1], right: b[2], bottom: b[3] },
        };
        self.own.iter().map(one).collect()
    }
}

/// A thumbnail at this place that has no link anybody could read, and the title it belongs to: one, or a few when that
/// isn't clear. With `kept` only what is known from a moment ago counts, which takes no question to the browser.
pub(super) fn thumb(at: At, kept: bool) -> Option<(RECT, Vec<Link>)> {
    if kept && LAST.lock().unwrap().as_ref().is_none_or(|o| o.h != at.h.0 as isize) {
        return None;
    }
    let Some(shot) = Shot::part(at, (670.0, 530.0), (80, 60))?.taken() else {
        why("no shot");
        return None;
    };
    SEEN.with(|s| s.replace(Some(shot.clone())));
    let blind = shot.blind();
    let (w, h, x, y) = (shot.width(), shot.height(), at.x - shot.left, at.y - shot.top);
    let Some((p, look)) = card::picture(&shot.px, w, h, x, y, at.k, &blind) else {
        why("no picture there");
        return None;
    };
    let pic = shot.outer(p);
    let print = card::print(&shot.px, w, p, &blind);
    let mut spare = None;
    if let Some(o) = LAST.lock().unwrap().as_ref().filter(|o| o.is(at.h, &pic, &print)) {
        if o.fresh() {
            return Some((pic, o.links()));
        }
        spare = o.spare().then(|| (pic, o.links()))
    }
    if kept {
        return None;
    }
    let mut near = titles(at, &pic, &shot, &look);
    near.retain(|l| l.name.chars().any(char::is_alphanumeric));
    let boxes: Vec<card::Rect> = near.iter().map(|l| shot.inner(&l.rect)).collect();
    let frame = frame(at, &pic).map(|f| shot.inner(&f));
    let mut own: Vec<Link> = vec![];
    for i in card::owner(p, &boxes, &look, frame, at.k) {
        if !own.iter().any(|o| o.url == near[i].url) {
            own.push(near[i].clone())
        }
    }
    if own.is_empty() {
        why(&format!("{} links near, none fits", near.len()));
        return spare;
    }
    *LAST.lock().unwrap() = Some(Kept {
        h: at.h.0 as isize,
        pic: numbers(&pic),
        print,
        own: own.iter().map(|l| (l.url.clone(), l.name.clone(), numbers(&l.rect))).collect(),
        since: Instant::now(),
    });
    Some((pic, own))
}

fn add(all: &mut Vec<Link>, l: Link) {
    if !all.iter().any(|o| o.url == l.url && o.rect == l.rect) {
        all.push(l)
    }
}

/// Every link close to the picture that could be its title.
fn titles(at: At, pic: &RECT, shot: &Shot, look: &card::Look) -> Vec<Link> {
    let mut all = vec![];
    let chrome = chromy(at.h, at.x, at.y);
    if chrome && !crowded(at.h) {
        let q = ((pic.right - pic.left).max(pic.bottom - pic.top) / 2) as f64 + 60.0 * at.k;
        let middle = at.to((pic.left + pic.right) / 2, (pic.top + pic.bottom) / 2);
        for l in around(middle, Around { reach: q, time: 240, most: 60, sure: false }) {
            add(&mut all, l)
        }
        // A title far to the left of its picture, as in lists of results.
        for f in [130.0, 300.0] {
            let side = at.to(pic.left - at.px(f), pic.top + at.px(14.0));
            if side.x > shot::bounds(at.h).x && shows(at.h, side.x, side.y) {
                for l in around(side, Around { reach: 70.0 * at.k, time: 90, most: 60, sure: false }) {
                    add(&mut all, l)
                }
            }
        }
    }
    // Firefox answers for a place, and nothing else quickly. On a very full page that is the only quick way in the
    // others too: right where the title is written.
    if !chrome || all.is_empty() || crowded(at.h) {
        written(at, pic, shot, look, chrome, &mut all)
    }
    all
}

/// The places around a picture where titles usually are, only those where something is written, the closest first: each
/// question costs the browser several milliseconds.
fn places(at: At, pic: &RECT, shot: &Shot, look: &card::Look) -> Vec<(i32, i32)> {
    let u = |v: f64| at.px(v);
    let mut v = vec![];
    for f in [10.0, 22.0, 38.0] {
        for g in [14.0, 30.0] {
            v.push((pic.right + u(g), pic.top + u(f)))
        }
        v.push((pic.left - u(26.0), pic.top + u(f)));
        v.push((pic.left - u(200.0), pic.top + u(f)))
    }
    for f in [12.0, 24.0, 38.0] {
        for g in [12.0, 62.0] {
            v.push((pic.left + u(g), pic.bottom + u(f)));
            v.push((pic.left + u(g), pic.top - u(f)))
        }
        v.push(((pic.left + pic.right) / 2, pic.bottom + u(f)))
    }
    v.retain(|&(x, y)| {
        let (w, h) = (u(13.0), u(7.0));
        let c = shot.inner(&RECT { left: x - w, top: y - h, right: x + w, bottom: y + h });
        look.full(c) > 0.02 || look.seen(c) < 0.6
    });
    v.sort_by_key(|&(x, y)| {
        (pic.left - x).max(x - pic.right).max(0)
            + (pic.top - y).max(y - pic.bottom).max(0)
            + if x < pic.left || y < pic.top { u(24.0) } else { 0 }
    });
    v
}

/// The links right at those places.
fn written(at: At, pic: &RECT, shot: &Shot, look: &card::Look, chrome: bool, all: &mut Vec<Link>) {
    let Ok(up) = up_to_link(at.a) else { return };
    let began = Instant::now();
    let mut empty = chrome;
    for (x, y) in places(at, pic, shot, look) {
        if began.elapsed() > Duration::from_millis(if all.is_empty() { 900 } else { 420 }) {
            break;
        }
        if !shows(at.h, x, y) || all.iter().any(|o| has(&o.rect, x, y)) {
            continue;
        }
        // After an empty place Chrome needs a moment, or it says the same for every other place.
        if chrome && empty {
            nap(18)
        }
        let link = link_at(at.a, &up, x, y);
        empty = link.is_none();
        let Some(e) = link else { continue };
        let (url, rect) = (value(&e), rect(&e));
        if linkwand_core::engine::web(&url) && rect.right > rect.left {
            add(all, Link { far: 0, url, name: title(&e), rect })
        }
    }
}

/// A part of the page around the picture that isn't much larger says where the card ends.
fn frame(at: At, pic: &RECT) -> Option<RECT> {
    let size = |b: &RECT| (b.right - b.left) as i64 * (b.bottom - b.top) as i64;
    let around = |b: &RECT| {
        b.left <= pic.left + 3 && b.top <= pic.top + 3 && b.right >= pic.right - 3 && b.bottom >= pic.bottom - 3
    };
    unsafe {
        let walk = at.a.ControlViewWalker().ok()?;
        let middle = POINT { x: (pic.left + pic.right) / 2, y: (pic.top + pic.bottom) / 2 };
        let mut e = at.a.ElementFromPoint(middle).ok()?;
        for _ in 0..12 {
            if e.CurrentControlType().is_ok_and(|t| t == UIA_DocumentControlTypeId || t == UIA_WindowControlTypeId) {
                return None;
            }
            let b = e.CurrentBoundingRectangle().ok()?;
            if around(&b) && size(&b) > size(pic) * 5 / 4 {
                return (size(&b) < size(pic) * 6).then_some(b);
            }
            e = walk.GetParentElement(&e).ok()?
        }
    }
    None
}

/// Whether a picture is drawn at this place that isn't most of what is seen there, like a film that plays. When nothing
/// else is known of it, the phone lets its owner choose.
pub(super) fn drawn(at: At) -> bool {
    let Some(part) = Shot::part(at, (230.0, 180.0), (60, 60)) else { return false };
    let seen = SEEN.with(|s| s.take()).filter(|s| s.covers(&part));
    let Some(s) = seen.or_else(|| part.taken()) else { return false };
    let busy = |dx: f64, dy: f64| {
        let (x, y) = (at.x - s.left + at.px(dx), at.y - s.top + at.px(dy));
        card::busy(&s.px, s.width(), s.height(), x, y, at.px(18.0))
    };
    busy(0.0, 0.0) && !(busy(-200.0, 0.0) && busy(200.0, 0.0) && busy(0.0, -150.0) && busy(0.0, 150.0))
}
