//! What the aim can hold on to while the phone still moves: links and files around a place.
use super::*;
use std::time::Instant;

/// Links and files around a place. The whole page or folder is never asked for: only places close by, the nearest first,
/// none twice inside something already found, and only for as long as it stays unnoticed. What is missing then comes with
/// the next question. With `all` somebody looks at a still picture of that part and waits for everything in it, so it
/// may take a second.
pub fn near(v: &Value) -> Result<Value> {
    let (x, y, area) = spot(v)?;
    let all = v["all"] == true;
    let reach = v["r"].as_f64().unwrap_or(90.0).clamp(30.0, if all { 900.0 } else { 260.0 });
    com(move || {
        let _s = Unsee;
        let start = Instant::now();
        let h = under(x, y);
        let exe = h.map(|h| front::app(h).0).unwrap_or("explorer".into());
        let base = base(h, &exe);
        if h.is_some_and(|h| shot::shut(h) || !shows(h, x, y)) || EDITORS.contains(&exe.as_str()) {
            return Ok(json!({"spots": [], "base": base}));
        }
        let a = &quick()?;
        let k = shot::dpi(&area);
        let at = h.map(|h| At { a, h, x, y, k });
        // Only a browser has thumbnails, and only a moving aim has to choose between one and its title.
        let aimed = at.filter(|_| !all && BROWSERS.contains(&exe.as_str()));
        // Still on the thumbnail of a moment ago: nothing has to be asked.
        if let Some(at) = aimed {
            let v = on_thumb(at, &area, vec![], true);
            if v.len() == 1 {
                return Ok(json!({"spots": v, "base": base, "ms": start.elapsed().as_millis() as u64, "how": "kept"}));
            }
        }
        let (mut spots, how) = match at.filter(|at| chromy(at.h, x, y)) {
            Some(at) => (in_page(at, &area, reach, all), HOW.with(|w| w.take())),
            None => {
                let field = Field { a, h, area, x, y, k, reach, files: exe == "explorer", all };
                let (spots, asked) = field.ask()?;
                (spots, format!("{asked} places asked"))
            }
        };
        if let Some(at) = aimed {
            spots = on_thumb(at, &area, spots, false)
        }
        let on_one = spots.iter().any(|s| has(&grown(&boxed(s), 3), x - area.x, y - area.y));
        let maybe = aimed.is_some_and(|at| !on_one && drawn(at));
        Ok(json!({
            "spots": spots,
            "maybe": maybe,
            "base": base,
            "ms": start.elapsed().as_millis() as u64,
            "how": how
        }))
    })
}

/// What a grab takes here when it is none of the small things, so that the phone can say so beforehand.
fn base(h: Option<HWND>, exe: &str) -> Value {
    let title = h.map(shot::title).unwrap_or_default();
    let (kind, name) = match h {
        None => ("desktop", String::new()),
        Some(h) if shot::shut(h) => ("shut", front::app(h).1),
        Some(_) if BROWSERS.contains(&exe) => ("page", page_name(&title)),
        Some(_) if exe == "explorer" => {
            ("folder", title.strip_suffix(" - File Explorer").unwrap_or(&title).to_string())
        }
        Some(h) => ("window", front::app(h).1),
    };
    json!({
        "kind": kind,
        "name": name.chars().take(120).collect::<String>(),
        "window": h.map(|h| h.0 as isize)
    })
}

/// What the phone gets of one: its frame and the place to ask at, both in the monitor's pixels.
fn told(area: &Area, name: &str, url: Option<&str>, b: &RECT, at: (i32, i32)) -> Value {
    let mut o = json!({
        "kind": if url.is_some() { "link" } else { "file" },
        "name": tidy(name, 120),
        "box": [b.left - area.x, b.top - area.y, b.right - b.left, b.bottom - b.top],
        "at": [at.0 - area.x, at.1 - area.y]
    });
    if let Some(u) = url {
        o["url"] = json!(u)
    }
    o
}

fn boxed(spot: &Value) -> RECT {
    let n = |i: usize| spot["box"][i].as_i64().unwrap_or(0) as i32;
    RECT { left: n(0), top: n(1), right: n(0) + n(2), bottom: n(1) + n(3) }
}

fn grown(b: &RECT, by: i32) -> RECT {
    RECT { left: b.left - by, top: b.top - by, right: b.right + by, bottom: b.bottom + by }
}

fn two_lines(b: &RECT, k: f64) -> bool {
    b.bottom - b.top > (30.0 * k) as i32
}

/// Where this link surely is. One over two lines has a hole in its box at the start of the first, but never at the start
/// of the last.
fn inside(b: &RECT, k: f64) -> (i32, i32) {
    if two_lines(b, k) {
        (b.left + ((8.0 * k) as i32).min((b.right - b.left) / 2), b.bottom - (9.0 * k) as i32)
    } else {
        middle(b)
    }
}

fn middle(b: &RECT) -> (i32, i32) {
    ((b.left + b.right) / 2, (b.top + b.bottom) / 2)
}

/// The links around the aim in Chrome and everything built from it.
fn in_page(at: At, area: &Area, reach: f64, all: bool) -> Vec<Value> {
    let (most, time) = if all { (300, 1500) } else { (60, 260) };
    around(at, Around { reach, time, most, sure: all })
        .into_iter()
        .take(if all { 300 } else { 40 })
        .filter_map(|l| {
            let p = inside(&l.rect, at.k);
            // Something can lie over it.
            shows(at.h, p.0, p.1).then(|| told(area, &l.name, Some(&l.url), &l.rect, p))
        })
        .collect()
}

/// On a thumbnail without a link of its own the aim holds its title's, and the frame goes round both. A grab then asks
/// at the title itself.
fn on_thumb(at: At, area: &Area, mut v: Vec<Value>, kept: bool) -> Vec<Value> {
    if v.iter().any(|s| has(&boxed(s), at.x - area.x, at.y - area.y)) {
        return v;
    }
    let Some((pic, own)) = thumb(at, kept) else { return v };
    let one = own.len() == 1;
    for l in own {
        let p = inside(&l.rect, at.k);
        // Something can lie over the title. Then the picture itself is the place to ask.
        let p = if one && !shows(at.h, p.0, p.1) { middle(&pic) } else { p };
        let frame = if one { both(&pic, &l.rect) } else { l.rect };
        let mut o = told(area, &l.name, Some(&l.url), &frame, p);
        o["card"] = json!(true);
        v.retain(|s| s["url"] != l.url.as_str());
        v.insert(0, o)
    }
    v
}

/// The part of the screen around the aim, for programs that only answer what is at a single place: Explorer, Firefox and
/// all others.
struct Field<'a> {
    a: &'a IUIAutomation,
    /// None on the desktop.
    h: Option<HWND>,
    area: Area,
    x: i32,
    y: i32,
    k: f64,
    reach: f64,
    /// Files are looked for, not links.
    files: bool,
    all: bool,
}

impl Field<'_> {
    /// The places to ask at, the nearest first.
    fn places(&self) -> Vec<(i32, i32)> {
        let (k, r) = (self.k, self.reach);
        let (w, h, across, down) = if self.all {
            let (w, h) = ((56.0 * k).max(r / 12.0), (13.0 * k).max(r / 40.0));
            (w, h, (r / w) as i32, (r / h) as i32)
        } else {
            ((22.0 * k).max(r / 3.0), (9.0 * k).max(r / 9.0), 3, 9)
        };
        let mut v: Vec<(f64, i32, i32)> = vec![];
        for i in -down..=down {
            for j in -across..=across {
                let (dx, dy) = (j as f64 * w, i as f64 * h);
                let far = dx.hypot(dy);
                if self.all || far <= r * 1.05 {
                    v.push((far, self.x + dx as i32, self.y + dy as i32))
                }
            }
        }
        v.sort_by(|a, b| a.0.total_cmp(&b.0));
        v.into_iter().map(|p| (p.1, p.2)).filter(|p| self.area.has(p.0, p.1)).collect()
    }

    /// What is there, and how many places it took.
    fn ask(&self) -> Result<(Vec<Value>, i32)> {
        let (most, time) = if self.all { (300, 1500) } else { (40, 260) };
        let start = Instant::now();
        let what = if self.files {
            either(self.a, UIA_ListItemControlTypeId, UIA_DataItemControlTypeId)?
        } else {
            either(self.a, UIA_HyperlinkControlTypeId, UIA_DocumentControlTypeId)?
        };
        let up = unsafe { self.a.CreateTreeWalker(&what)? };
        let (mut out, mut boxes, mut asked): (Vec<Value>, Vec<RECT>, i32) = (vec![], vec![], 0);
        for (x, y) in self.places() {
            if out.len() >= most || start.elapsed() > Duration::from_millis(time) {
                break;
            }
            // Another window can lie over a part of it.
            if boxes.iter().any(|b| has(b, x, y)) || self.h.is_some_and(|h| !shows(h, x, y)) {
                continue;
            }
            asked += 1;
            let Ok(e) = (unsafe { self.a.ElementFromPoint(POINT { x, y }).and_then(|e| up.NormalizeElement(&e)) })
            else {
                continue;
            };
            let Some((b, o)) = self.one(&e, x, y) else { continue };
            // A link over two lines has a box with a hole in it, where others can lie.
            if self.files || !two_lines(&b, self.k) {
                boxes.push(b)
            } else if out.iter().any(|q| q["url"] == o["url"] && q["name"] == o["name"]) {
                continue;
            }
            out.push(o)
        }
        Ok((out, asked))
    }

    fn one(&self, e: &IUIAutomationElement, x: i32, y: i32) -> Option<(RECT, Value)> {
        let mut b = rect(e);
        if b.right <= b.left || b.bottom <= b.top {
            return None;
        }
        if self.files {
            let name = title(e);
            return (!name.trim().is_empty()).then(|| (b, told(&self.area, &name, None, &b, (x, y))));
        }
        if unsafe { e.CurrentControlType() }.is_ok_and(|t| t == UIA_DocumentControlTypeId) {
            return None;
        }
        // Firefox gives a picture that is a link only the line under it as its box.
        if !has(&b, x, y) {
            let q = (6.0 * self.k) as i32;
            b = both(&b, &RECT { left: x - q, top: y - q, right: x + q, bottom: y + q })
        }
        let url = value(e);
        linkwand_core::engine::web(&url).then(|| (b, told(&self.area, &title(e), Some(&url), &b, (x, y))))
    }
}
