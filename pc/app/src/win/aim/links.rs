//! What a grab takes from a page: the links at a place, the nearest first. Only what lies under the aim or a finger's
//! width beside it is asked for, never the whole page.
use super::*;
use std::time::Instant;

/// `web`: a browser. In other programs only the place itself is asked.
pub(super) fn links(at: At, web: bool) -> Vec<Value> {
    if !shows(at.h, at.x, at.y) {
        return vec![];
    }
    let mut out = Links { at, v: vec![] };
    let chrome = chromy(at.h, at.x, at.y);
    if out.asked(web, chrome).is_err() {
        return vec![];
    }
    // With a link right under the aim the others are only an extra. Without one, a grab is worth the long way.
    if web && chrome {
        let how = Around { reach: 34.0 * at.k, time: 500, most: 60, sure: out.v.is_empty() };
        for l in around(at, how) {
            if !out.v.iter().any(|o| o.1["url"] == l.url.as_str()) {
                let far = out.plain(l.far);
                out.add(Link { far: l.far.max(1), ..l }, far, false)
            }
        }
    }
    // On a thumbnail whose own link nobody can read, its title's counts.
    if web && !out.v.iter().any(|o| o.0 == 0) {
        out.title()
    }
    out.v.sort_by_key(|l| l.0);
    out.v.into_iter().take(3).map(|l| l.1).collect()
}

struct Links<'a> {
    at: At<'a>,
    /// How far each is, and what the phone gets of it.
    v: Vec<(i32, Value)>,
}

impl Links<'_> {
    /// `far`: in pixels of a screen without scaling.
    fn add(&mut self, l: Link, far: i32, card: bool) {
        let b = l.rect;
        let mut o = json!({
            "kind": "link",
            "url": l.url,
            "name": tidy(&l.name, 160),
            "box": [b.left, b.top, b.right - b.left, b.bottom - b.top],
            "far": far
        });
        if card {
            o["card"] = json!(true)
        }
        self.v.push((l.far, o))
    }

    fn plain(&self, far: i32) -> i32 {
        (far as f64 / self.at.k) as i32
    }

    /// Asks for single places: the aim itself, and in browsers that answer nothing else quickly also those around it.
    fn asked(&mut self, web: bool, chrome: bool) -> windows::core::Result<()> {
        let at = self.at;
        let At { a, x, y, .. } = at;
        let start = Instant::now();
        let up = up_to_link(a)?;
        awake(
            self.at,
            &up,
            Duration::from_millis(if web {
                1200
            } else if chrome {
                700
            } else {
                0
            }),
        )?;
        if chrome {
            let _ = unsafe { a.ElementFromPoint(POINT { x, y }) };
            nap(12)
        }
        let rings = [9.0, 20.0, 34.0].into_iter().flat_map(|q| {
            (0..8).map(move |n| {
                let t = n as f64 * std::f64::consts::FRAC_PI_4;
                (at.px(q * t.cos()), at.px(q * t.sin()))
            })
        });
        let places: Vec<(i32, i32)> = [(0, 0)].into_iter().chain(rings).collect();
        for &(dx, dy) in places.iter().take(if web && !chrome { 25 } else { 1 }) {
            // A browser that is busy answers late. Waiting a little longer is better than saying that there is nothing.
            if start.elapsed() > Duration::from_millis(if self.v.is_empty() { 2600 } else { 1200 }) {
                break;
            }
            let Some(e) = link_at(a, &up, x + dx, y + dy) else { continue };
            let url = value(&e);
            if !linkwand_core::engine::web(&url) || self.v.iter().any(|o| o.1["url"] == url.as_str()) {
                continue;
            }
            let b = rect(&e);
            // A link that runs over two lines has a hole in its box, so the point that found it counts too.
            let far = if (dx, dy) == (0, 0) {
                0
            } else {
                let beside =
                    ((b.left - x).max(x - b.right).max(0) as f64).hypot((b.top - y).max(y - b.bottom).max(0) as f64);
                beside.max((dx as f64).hypot(dy as f64) * 0.5) as i32
            };
            self.add(Link { far, url, name: title(&e), rect: b }, self.plain(far), false)
        }
        Ok(())
    }

    fn title(&mut self) {
        let look = || thumb(self.at, false);
        // The page can be drawn anew just then. A second look costs little, and only where there was nothing.
        let found = look().or_else(|| {
            nap(90);
            look().inspect(|_| why("found with the second look"))
        });
        let Some((pic, own)) = found else { return };
        let one = own.len() == 1;
        for l in own {
            self.v.retain(|o| o.1["url"] != l.url.as_str());
            let (far, rect) = if one { (0, both(&pic, &l.rect)) } else { (1, l.rect) };
            self.add(Link { far, rect, ..l }, far, true)
        }
    }
}

/// A browser gets its page ready for reading only once someone asks. Until then the page looks empty.
fn awake(at: At, up: &IUIAutomationTreeWalker, most: Duration) -> windows::core::Result<()> {
    let start = Instant::now();
    unsafe {
        let page = at.a.CreateTreeWalker(&is(at.a, UIA_DocumentControlTypeId)?)?;
        let all = at.a.ControlViewWalker()?;
        while !most.is_zero() {
            let ready = at.a.ElementFromPoint(POINT { x: at.x, y: at.y }).is_ok_and(|e| {
                link_above(up, &e).is_some()
                    || page.NormalizeElement(&e).is_ok_and(|p| all.GetFirstChildElement(&p).is_ok())
            });
            if ready || start.elapsed() > most {
                break;
            }
            nap(60)
        }
    }
    Ok(())
}
