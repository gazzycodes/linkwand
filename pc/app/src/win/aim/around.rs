//! The links in a circle around a place in Chrome, Edge and everything built from them.
//!
//! These answer "what is at this place" from memory. After an empty place they go on saying "only the page" for every
//! place, until they had a moment without a question. So one place is asked, then it goes up to the part that holds the
//! whole circle, and from there down again through everything that reaches into the circle. Every link counts by its own
//! box, never by an answer from memory.
use super::*;
use std::collections::{HashSet, VecDeque};
use std::time::Instant;

thread_local! {
    /// How the last look went, for tests.
    pub(super) static HOW: std::cell::RefCell<String> = const { std::cell::RefCell::new(String::new()) };
}

/// A window whose page has so many pieces that listing them took long, and until when that counts.
static LONG: Mutex<Option<(isize, Instant, Duration)>> = Mutex::new(None);

/// A window whose page was listed in no time just now.
static SHORT: Mutex<Option<(isize, Instant)>> = Mutex::new(None);

pub(super) fn crowded(h: HWND) -> bool {
    LONG.lock().unwrap().is_some_and(|(w, t, took)| w == h.0 as isize && t.elapsed() < took * 8)
}

fn small(h: HWND) -> bool {
    SHORT.lock().unwrap().is_some_and(|(w, t)| w == h.0 as isize && t.elapsed() < Duration::from_secs(3))
}

pub(super) struct Around {
    /// In pixels.
    pub reach: f64,
    /// Milliseconds. What is missing by then stays missing.
    pub time: u64,
    pub most: usize,
    /// Always the thorough way: for a grab that found nothing right under the aim.
    pub sure: bool,
}

/// The nearest first.
pub(super) fn around(at: At, how: Around) -> Vec<Link> {
    let mut look = match Look::new(at, &how) {
        Ok(l) => l,
        Err(_) => return vec![],
    };
    let complete = (how.sure || !crowded(at.h)) && look.whole();
    if look.links.is_empty() && !complete {
        look.seen.clear();
        look.neighbours(how.reach)
    }
    look.links.sort_by_key(|l| l.far);
    look.links
}

struct Look<'a> {
    at: At<'a>,
    reach: i32,
    most: usize,
    start: Instant,
    end: Duration,
    /// Every piece, and only those that can be seen without scrolling.
    all: IUIAutomationCondition,
    in_sight: IUIAutomationCondition,
    walk: IUIAutomationTreeWalker,
    /// What comes along with every piece, so that nothing has to be asked twice.
    along: IUIAutomationCacheRequest,
    seen: HashSet<(i32, [i32; 4], String)>,
    links: Vec<Link>,
    /// What the slowest list took.
    longest: Duration,
}

fn kind(e: &IUIAutomationElement) -> UIA_CONTROLTYPE_ID {
    unsafe { e.CachedControlType() }.unwrap_or_default()
}

fn place(e: &IUIAutomationElement) -> RECT {
    unsafe { e.CachedBoundingRectangle() }.unwrap_or_default()
}

fn name(e: &IUIAutomationElement) -> String {
    unsafe { e.CachedName() }.map(|n| n.to_string()).unwrap_or_default()
}

fn target(e: &IUIAutomationElement) -> String {
    unsafe { e.GetCachedPropertyValue(UIA_ValueValuePropertyId) }
        .ok()
        .and_then(|v| BSTR::try_from(&v).ok())
        .map(|v| v.to_string())
        .unwrap_or_default()
}

impl<'a> Look<'a> {
    fn new(at: At<'a>, how: &Around) -> windows::core::Result<Look<'a>> {
        HOW.with(|w| w.take());
        unsafe {
            let all = at.a.ControlViewCondition()?;
            let shown = at.a.CreatePropertyCondition(UIA_IsOffscreenPropertyId, &VARIANT::from(false))?;
            let along = at.a.CreateCacheRequest()?;
            for p in [
                UIA_ControlTypePropertyId,
                UIA_BoundingRectanglePropertyId,
                UIA_NamePropertyId,
                UIA_ValueValuePropertyId,
                UIA_NativeWindowHandlePropertyId,
            ] {
                along.AddProperty(p)?
            }
            Ok(Look {
                at,
                reach: how.reach as i32,
                most: how.most,
                start: Instant::now(),
                end: Duration::from_millis(how.time),
                in_sight: at.a.CreateAndCondition(&all, &shown)?,
                all,
                walk: at.a.ControlViewWalker()?,
                along,
                seen: HashSet::new(),
                links: vec![],
                longest: Duration::ZERO,
            })
        }
    }

    fn late(&self) -> bool {
        self.start.elapsed() > self.end
    }

    fn note(&self, text: impl FnOnce() -> String) {
        if cfg!(feature = "lab") {
            HOW.with(|w| {
                let mut w = w.borrow_mut();
                if w.len() < 1500 {
                    w.push_str(&format!("{} {}; ", self.start.elapsed().as_millis(), text()))
                }
            })
        }
    }

    /// From the aim to this box. One without a size may still hold others that have one.
    fn far(&self, b: &RECT) -> i32 {
        if b.right <= b.left || b.bottom <= b.top {
            return self.reach;
        }
        let dx = (b.left - self.at.x).max(self.at.x - b.right).max(0);
        let dy = (b.top - self.at.y).max(self.at.y - b.bottom).max(0);
        (dx as f64).hypot(dy as f64) as i32
    }

    fn near(&self, e: &IUIAutomationElement) -> bool {
        self.far(&place(e)) <= self.reach
    }

    fn holds_all(&self, b: &RECT) -> bool {
        let (x, y, q) = (self.at.x, self.at.y, self.reach);
        b.left <= x - q && b.right >= x + q && b.top <= y - q && b.bottom >= y + q
    }

    fn page(&self, e: &IUIAutomationElement) -> bool {
        kind(e) == UIA_DocumentControlTypeId
            || kind(e) == UIA_WindowControlTypeId
            || unsafe { e.CachedNativeWindowHandle() }.is_ok_and(|w| w == self.at.h)
    }

    /// Nothing above this one can bring more.
    fn top(&self, e: &IUIAutomationElement) -> bool {
        self.page(e) || kind(e) != UIA_HyperlinkControlTypeId && self.holds_all(&place(e))
    }

    fn ask(&self, dx: f64, dy: f64) -> Option<IUIAutomationElement> {
        let (x, y) = (self.at.x + dx as i32, self.at.y + dy as i32);
        if !shows(self.at.h, x, y) {
            return None;
        }
        let e = unsafe { self.at.a.ElementFromPointBuildCache(POINT { x, y }, &self.along) }.ok()?;
        self.note(|| format!("{x},{y} is {} {}", kind(&e).0, name(&e).chars().take(9).collect::<String>()));
        Some(e)
    }

    fn above(&self, e: &IUIAutomationElement) -> Option<IUIAutomationElement> {
        unsafe { self.walk.GetParentElementBuildCache(e, &self.along) }.ok()
    }

    fn beside(&self, e: &IUIAutomationElement, back: bool) -> Option<IUIAutomationElement> {
        unsafe {
            if back {
                self.walk.GetPreviousSiblingElementBuildCache(e, &self.along)
            } else {
                self.walk.GetNextSiblingElementBuildCache(e, &self.along)
            }
        }
        .ok()
    }

    /// False when this one was already there.
    fn first_time(&mut self, e: &IUIAutomationElement) -> bool {
        let b = place(e);
        self.seen.insert((kind(e).0, [b.left, b.top, b.right, b.bottom], name(e)))
    }

    fn keep(&mut self, e: &IUIAutomationElement) {
        let (rect, url) = (place(e), target(e));
        if rect.right > rect.left
            && rect.bottom > rect.top
            && linkwand_core::engine::web(&url)
            && !self.links.iter().any(|o| o.url == url && o.rect == rect)
        {
            self.links.push(Link { far: self.far(&rect), url, name: name(e), rect })
        }
    }

    /// What is directly inside this one and reaches into the circle, the nearest first.
    fn children(&mut self, e: &IUIAutomationElement, all: bool) -> Vec<IUIAutomationElement> {
        let began = Instant::now();
        let which = if all { &self.all } else { &self.in_sight };
        let Ok(l) = (unsafe { e.FindAllBuildCache(TreeScope_Children, which, &self.along) }) else {
            return vec![];
        };
        let n = unsafe { l.Length() }.unwrap_or(0);
        let mut v: Vec<IUIAutomationElement> = (0..n.min(4000))
            .filter_map(|i| unsafe { l.GetElement(i) }.ok())
            .filter(|k| self.near(k) && self.first_time(k))
            .collect();
        v.sort_by_key(|k| self.far(&place(k)));
        // That was too much to do it again soon, but what it brought is still looked through.
        let took = began.elapsed();
        self.longest = self.longest.max(took);
        if took > Duration::from_millis(60) {
            self.note(|| format!("{n} pieces in {} ms", took.as_millis()));
            *LONG.lock().unwrap() = Some((self.at.h.0 as isize, Instant::now(), took));
            self.end = self.end.max(self.start.elapsed() + Duration::from_millis(120))
        }
        v
    }

    /// Goes into everything given and keeps the links.
    fn dig(&mut self, first: Vec<IUIAutomationElement>, all: bool) {
        let mut todo: VecDeque<_> = first.into();
        while let Some(e) = todo.pop_front() {
            if self.late() || self.links.len() >= self.most {
                break;
            }
            if kind(&e) == UIA_HyperlinkControlTypeId {
                self.keep(&e)
            } else {
                todo.extend(self.children(&e, all))
            }
        }
    }

    /// Up to the part that holds the circle, and down through all of it. False if something may be missing.
    fn whole(&mut self) -> bool {
        let Some(mut e) = self.ask(0.0, 0.0) else { return true };
        if !self.page(&e) {
            nap(8);
            e = self.ask(0.0, 0.0).unwrap_or(e)
        }
        for _ in 0..40 {
            if self.top(&e) || self.late() {
                break;
            }
            let Some(p) = self.above(&e) else { break };
            e = p
        }
        // A page can have thousands of pieces side by side, and each one that comes along costs. So a page nobody knows
        // yet is asked for what can be seen, which takes a tenth of the time. Where even that takes a while, it has to
        // do. Everywhere else all pieces are asked, because one without a height can hold links and counts as out of
        // sight itself.
        if !small(self.at.h) {
            self.dig(vec![e.clone()], false);
            if self.longest > Duration::from_millis(25) {
                self.note(|| format!("only what can be seen, {} ms", self.longest.as_millis()));
                return false;
            }
            self.seen.clear();
            self.links.clear()
        }
        self.dig(vec![e], true);
        if self.longest < Duration::from_millis(60) {
            *SHORT.lock().unwrap() = Some((self.at.h.0 as isize, Instant::now()))
        }
        true
    }

    /// Where a page has so many pieces side by side that listing them takes long, only the neighbours of what is found
    /// are asked. The thorough way comes only now and then, so that it stays a small part of the time.
    fn neighbours(&mut self, r: f64) {
        // The aim can lie in the gap between two of them, so a few places around it are tried too.
        const PLACES: [(f64, f64); 7] =
            [(0.0, 0.0), (0.0, 0.16), (0.0, -0.16), (0.45, 0.0), (-0.45, 0.0), (0.0, 0.6), (0.0, -0.6)];
        for (n, (kx, ky)) in PLACES.into_iter().enumerate() {
            if self.late() || !self.links.is_empty() {
                break;
            }
            let Some(mut e) = self.ask(kx * r, ky * r) else { continue };
            for wait in [14, 24, 30].into_iter().take(if n == 0 { 3 } else { 1 }) {
                if n > 0 && !self.page(&e) {
                    break;
                }
                nap(wait);
                e = self.ask(kx * r, ky * r).unwrap_or(e);
                if !self.page(&e) {
                    break;
                }
            }
            let mut found = vec![];
            for _ in 0..40 {
                if self.top(&e) || !self.first_time(&e) || self.late() {
                    break;
                }
                if self.near(&e) {
                    found.push(e.clone())
                }
                self.row(&e, false, &mut found);
                self.row(&e, true, &mut found);
                let Some(p) = self.above(&e) else { break };
                e = p
            }
            found.sort_by_key(|e| self.far(&place(e)));
            self.dig(found, true)
        }
    }

    /// The next ones to one side, for as long as they reach into the circle.
    fn row(&mut self, from: &IUIAutomationElement, back: bool, found: &mut Vec<IUIAutomationElement>) {
        let (mut e, mut outside) = (from.clone(), 0);
        for _ in 0..60 {
            let Some(next) = self.beside(&e, back) else { return };
            if self.late() {
                return;
            }
            if self.near(&next) {
                outside = 0;
                if !self.first_time(&next) {
                    return;
                }
                found.push(next.clone())
            } else {
                outside += 1;
                if outside > 3 {
                    return;
                }
            }
            e = next
        }
    }
}
