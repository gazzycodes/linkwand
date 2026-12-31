//! Thumbnails in web pages. Many sites give the picture of a video or a product a link of its own and hide it from
//! everything that reads pages for people, because the title beside it leads to the same place. For someone who aims at
//! the picture there is then no link. So the picture is looked for on the screen, and the title that belongs to it is
//! found by how the two lie to each other. Never a neighbour's: when it could be two, both are named.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Rect {
    pub l: i32,
    pub t: i32,
    pub r: i32,
    pub b: i32,
}

impl Rect {
    pub fn w(&self) -> i32 {
        self.r - self.l
    }

    pub fn h(&self) -> i32 {
        self.b - self.t
    }

    pub fn has(&self, x: i32, y: i32) -> bool {
        x >= self.l && x < self.r && y >= self.t && y < self.b
    }

    pub fn with(&self, o: &Rect) -> Rect {
        Rect { l: self.l.min(o.l), t: self.t.min(o.t), r: self.r.max(o.r), b: self.b.max(o.b) }
    }

    fn over(a0: i32, a1: i32, b0: i32, b1: i32) -> i32 {
        a1.min(b1) - a0.max(b0)
    }
}

/// A part of the screen, four bytes a pixel, and which of its pixels differ from what lies behind everything.
pub struct Look {
    w: i32,
    h: i32,
    sum: Vec<u32>,
    /// Our own markers lie there, so nobody knows what is below.
    blind: Vec<Rect>,
}

impl Look {
    fn new(px: &[u8], w: i32, h: i32, bg: [u8; 3], blind: &[Rect]) -> Look {
        let n = (w + 1) as usize;
        let mut sum = vec![0u32; n * (h + 1) as usize];
        for y in 0..h as usize {
            let mut row = 0;
            for x in 0..w as usize {
                let p = &px[(y * w as usize + x) * 4..];
                if !blind.iter().any(|b| b.has(x as i32, y as i32)) && (0..3).any(|c| p[c].abs_diff(bg[c]) > 4) {
                    row += 1
                }
                sum[(y + 1) * n + x + 1] = sum[y * n + x + 1] + row
            }
        }
        Look { w, h, sum, blind: blind.to_vec() }
    }

    /// The same for a page that has no single colour behind everything: what hangs together there and changes only bit
    /// by bit from one pixel to the next.
    fn soft(px: &[u8], w: i32, h: i32, blind: &[Rect]) -> Option<Look> {
        let (w, h) = (w as usize, h as usize);
        let mut up: Vec<u32> = (0..(w * h) as u32).collect();
        fn root(up: &mut [u32], mut i: u32) -> u32 {
            while up[i as usize] != i {
                let n = up[up[i as usize] as usize];
                up[i as usize] = n;
                i = n
            }
            i
        }
        let near = |a: usize, b: usize| (0..3).all(|c| px[a * 4 + c].abs_diff(px[b * 4 + c]) <= 2);
        for y in 0..h {
            for x in 0..w {
                let i = y * w + x;
                if x > 0 && near(i, i - 1) {
                    let (a, b) = (root(&mut up, i as u32), root(&mut up, i as u32 - 1));
                    if a != b {
                        up[a.max(b) as usize] = a.min(b)
                    }
                }
                if y > 0 && near(i, i - w) {
                    let (a, b) = (root(&mut up, i as u32), root(&mut up, (i - w) as u32));
                    if a != b {
                        up[a.max(b) as usize] = a.min(b)
                    }
                }
            }
        }
        let mut size = std::collections::HashMap::<u32, u32>::new();
        for y in (0..h).step_by(3) {
            for x in (0..w).step_by(3) {
                let r = root(&mut up, (y * w + x) as u32);
                *size.entry(r).or_default() += 1
            }
        }
        let (page, n) = size.into_iter().max_by_key(|(r, n)| (*n, std::cmp::Reverse(*r)))?;
        if (n as usize) * 9 * 10 < w * h {
            return None;
        }
        let blind: Vec<Rect> = blind.to_vec();
        let n = w + 1;
        let mut sum = vec![0u32; n * (h + 1)];
        for y in 0..h {
            let mut row = 0;
            for x in 0..w {
                if root(&mut up, (y * w + x) as u32) != page && !blind.iter().any(|b| b.has(x as i32, y as i32)) {
                    row += 1
                }
                sum[(y + 1) * n + x + 1] = sum[y * n + x + 1] + row
            }
        }
        Some(Look { w: w as i32, h: h as i32, sum, blind })
    }

    /// Outwards from a place on each side until there are a few empty lines in a row.
    fn around(&self, x: i32, y: i32, k: f64) -> Option<Rect> {
        let u = |v: f64| (v * k).round() as i32;
        let (w, h) = (self.w, self.h);
        let s = u(8.0);
        let mut r = Rect { l: (x - s).max(0), t: (y - s).max(0), r: (x + s).min(w), b: (y + s).min(h) };
        if self.full(r) < 0.15 {
            return None;
        }
        let gap = u(4.0).max(3);
        let (most_w, most_h) = (u(640.0), u(500.0));
        let line = |r: Rect| self.full(r) * (r.w().max(r.h()) as f64) > (r.w().max(r.h()) as f64 * 0.03).max(1.5);
        loop {
            let old = r;
            for o in 1..=gap {
                if r.l >= o && line(Rect { l: r.l - o, r: r.l - o + 1, ..r }) {
                    r.l -= o;
                    break;
                }
            }
            for o in 1..=gap {
                if r.r + o <= w && line(Rect { l: r.r + o - 1, r: r.r + o, ..r }) {
                    r.r += o;
                    break;
                }
            }
            for o in 1..=gap {
                if r.t >= o && line(Rect { t: r.t - o, b: r.t - o + 1, ..r }) {
                    r.t -= o;
                    break;
                }
            }
            for o in 1..=gap {
                if r.b + o <= h && line(Rect { t: r.b + o - 1, b: r.b + o, ..r }) {
                    r.b += o;
                    break;
                }
            }
            if r == old || r.w() > most_w || r.h() > most_h {
                break;
            }
        }
        // What the first small square held beyond the edge doesn't belong to it.
        while r.t < r.b && !line(Rect { b: r.t + 1, ..r }) {
            r.t += 1
        }
        while r.b > r.t && !line(Rect { t: r.b - 1, ..r }) {
            r.b -= 1
        }
        while r.l < r.r && !line(Rect { r: r.l + 1, ..r }) {
            r.l += 1
        }
        while r.r > r.l && !line(Rect { l: r.r - 1, ..r }) {
            r.r -= 1
        }
        // From a place close to its edge two pictures of the same size are taken for one. Then the empty strip between
        // them says which is meant.
        for up in [true, false] {
            let (a, b, at) = if up { (r.t, r.b, y) } else { (r.l, r.r, x) };
            let part = |i: i32| if up { Rect { t: i, b: i + 1, ..r } } else { Rect { l: i, r: i + 1, ..r } };
            let mid = (a + b) / 2;
            if b - a < u(90.0) || self.full(part(mid)) > 0.02 {
                continue;
            }
            let (mut i, mut j) = (mid, mid);
            while i > a && self.full(part(i - 1)) <= 0.02 {
                i -= 1
            }
            while j < b && self.full(part(j)) <= 0.02 {
                j += 1
            }
            if j - i < 3 || j - i > u(40.0) || ((i - a) - (b - j)).abs() > 4 {
                continue;
            }
            let (n, m) = if at < mid { (a, i) } else { (j, b) };
            if up {
                r.t = n;
                r.b = m
            } else {
                r.l = n;
                r.r = m
            }
        }
        if r.l <= gap || r.t <= gap || r.r >= w - gap || r.b >= h - gap {
            return None;
        } // it goes on where nobody looked
        let a = r.w() as f64 / r.h().max(1) as f64;
        if r.w() < u(56.0)
            || r.h() < u(40.0)
            || r.w() > most_w
            || r.h() > most_h
            || !(0.35..=3.4).contains(&a)
            || self.full(r) < 0.55
        {
            return None;
        }
        Some(r)
    }

    /// The place of a picture nobody can see the edges of, from two or more of the same size that stand in one line
    /// with it at even distances.
    fn gap_between(&self, x: i32, y: i32, k: f64, real: &dyn Fn(&Rect) -> bool) -> Option<Rect> {
        let mut all: Vec<Rect> = vec![];
        let step = (32.0 * k) as i32;
        let near = |a: i32, b: i32| (a - b).abs() <= 3;
        let has = |all: &[Rect], x: i32, y: i32| all.iter().any(|r| r.has(x, y));
        for up in [true, false] {
            let mut found: Vec<Rect> = vec![];
            for n in 1..=14 {
                for sign in [-1, 1] {
                    let (px, py) = if up { (x, y + n * sign * step) } else { (x + n * sign * step, y) };
                    if px < 0 || py < 0 || px >= self.w || py >= self.h || has(&found, px, py) {
                        continue;
                    }
                    // Even from its corner a picture fills a part of this. Lines of words don't, and are left out here
                    // because they take long to follow.
                    let (hw, hh) = ((28.0 * k) as i32, (20.0 * k) as i32);
                    if self.full(Rect { l: px - hw, t: py - hh, r: px + hw, b: py + hh }) < 0.13 {
                        continue;
                    }
                    if let Some(r) = self.around(px, py, k).filter(|r| real(r)) {
                        found.push(r)
                    }
                }
            }
            for a in &found {
                let same: Vec<&Rect> = found
                    .iter()
                    .filter(|b| {
                        near(a.w(), b.w()) && near(a.h(), b.h()) && if up { near(a.l, b.l) } else { near(a.t, b.t) }
                    })
                    .collect();
                if same.len() < 2 {
                    continue;
                }
                let mut at: Vec<i32> = same.iter().map(|r| if up { r.t } else { r.l }).collect();
                at.sort();
                at.dedup();
                let long = if up { a.h() } else { a.w() };
                let Some(pitch) = (1..=4).find_map(|n| {
                    at.windows(2).map(|p| p[1] - p[0]).min().map(|d| d / n).filter(|d| {
                        *d >= long + 3
                            && *d <= long * 2 + (90.0 * k) as i32
                            && at.windows(2).all(|p| {
                                let q = (p[1] - p[0]) as f64 / *d as f64;
                                (q - q.round()).abs() * *d as f64 <= 4.0
                            })
                    })
                }) else {
                    continue;
                };
                let p = if up { y } else { x };
                let first = at.iter().min_by_key(|t| (p - *t - long / 2).abs())?;
                let n = ((p - first) as f64 / pitch as f64).floor() as i32;
                if n.abs() > 2 {
                    continue;
                }
                let t = first + n * pitch;
                if p < t || p >= t + long {
                    continue;
                }
                let r = if up {
                    Rect { l: a.l, r: a.r, t, b: t + long }
                } else {
                    Rect { t: a.t, b: a.b, l: t, r: t + long }
                };
                if found.iter().any(|f| Rect::over(f.l, f.r, r.l, r.r) > 3 && Rect::over(f.t, f.b, r.t, r.b) > 3) {
                    continue;
                }
                // Something is drawn there, and nothing runs across its edges.
                if self.full(r) < 0.004 {
                    continue;
                }
                let edge = |e: Rect| self.full(e) < 0.03;
                if [Rect { t: r.t - 3, b: r.t - 1, ..r }, Rect { t: r.b + 1, b: r.b + 3, ..r }]
                    .into_iter()
                    .all(|e| e.t < 0 || e.b > self.h || edge(e))
                    && !all.iter().any(|o| near(o.l, r.l) && near(o.t, r.t) && near(o.r, r.r) && near(o.b, r.b))
                {
                    all.push(r)
                }
            }
        }
        if all.len() == 1 {
            all.pop()
        } else {
            None
        }
    }

    /// How much of this place can be seen, from 0 to 1.
    pub fn seen(&self, r: Rect) -> f64 {
        let all = r.w() as f64 * r.h() as f64;
        if all <= 0.0 {
            return 0.0;
        }
        1.0 - self
            .blind
            .iter()
            .map(|b| Rect::over(b.l, b.r, r.l, r.r).max(0) as f64 * Rect::over(b.t, b.b, r.t, r.b).max(0) as f64)
            .sum::<f64>()
            / all
    }

    /// How much of what can be seen of this place isn't background, from 0 to 1.
    pub fn full(&self, r: Rect) -> f64 {
        let s = self.seen(r);
        if s < 0.02 {
            0.0
        } else {
            (self.ink(r) / s).min(1.0)
        }
    }

    fn ink(&self, r: Rect) -> f64 {
        let r =
            Rect { l: r.l.clamp(0, self.w), t: r.t.clamp(0, self.h), r: r.r.clamp(0, self.w), b: r.b.clamp(0, self.h) };
        if r.w() <= 0 || r.h() <= 0 {
            return 0.0;
        }
        let n = (self.w + 1) as usize;
        let at = |x: i32, y: i32| self.sum[y as usize * n + x as usize] as f64;
        (at(r.r, r.b) - at(r.l, r.b) - at(r.r, r.t) + at(r.l, r.t)) / (r.w() as f64 * r.h() as f64)
    }
}

/// From which share of one colour around a place on (in percent) nothing soft is looked for there.
const LOCAL: i32 = 72;

/// The picture at a place, with clear space on all four sides, or nothing. `k` is how many pixels a unit of the page
/// takes.
pub fn picture(px: &[u8], w: i32, h: i32, x: i32, y: i32, k: f64, blind: &[Rect]) -> Option<(Rect, Look)> {
    if w < 8 || h < 8 || px.len() < (w * h * 4) as usize {
        return None;
    }
    // Right below a marker it could be either of two pictures.
    if blind.iter().any(|b| b.has(x, y)) {
        return None;
    }
    let mut many = std::collections::HashMap::<[u8; 3], u32>::new();
    let mut all = 0;
    for j in (0..h).step_by(3) {
        for i in (0..w).step_by(3) {
            if blind.iter().any(|b| b.has(i, j)) {
                continue;
            }
            let p = &px[((j * w + i) * 4) as usize..];
            *many.entry([p[0], p[1], p[2]]).or_default() += 1;
            all += 1
        }
    }
    let mut top: Vec<_> = many.into_iter().filter(|(_, n)| *n * 20 > all).collect();
    top.sort_by_key(|(c, n)| (std::cmp::Reverse(*n), *c));
    top.truncate(3);
    let mut first = None;
    for (bg, _) in &top {
        let l = Look::new(px, w, h, *bg, blind);
        if let Some(r) = l.around(x, y, k).filter(|r| sharp(px, w, h, r, k, blind)) {
            return Some((r, l));
        }
        first.get_or_insert(l);
    }
    // A film that is playing can throw its colours softly over the page around it. Then what lies behind everything has
    // no single colour, but it still changes only bit by bit. There every box with a line around it stands out as well.
    // Only one with a picture in it counts, and nothing has to be looked for on an empty page.
    let real = |r: &Rect| drawn(px, w, h, r);
    if first.as_ref().is_some_and(|l| {
        let s = (40.0 * k) as i32;
        l.full(Rect { l: x - s, t: y - s, r: x + s, b: y + s }) < 0.01
    }) {
        return None;
    }
    // Where one colour lies behind nearly everything around, there is no such light, and a plain page stays quick.
    let one = top.first().is_some_and(|(bg, n)| {
        *n as i64 * 100 > all as i64 * 90 || {
            let (sx, sy) = ((200.0 * k) as i32, (150.0 * k) as i32);
            let (mut a, mut b) = (0, 0);
            for j in ((y - sy).max(0)..(y + sy).min(h)).step_by(7) {
                for i in ((x - sx).max(0)..(x + sx).min(w)).step_by(5) {
                    if blind.iter().any(|b| b.has(i, j)) {
                        continue;
                    }
                    a += 1;
                    if px[((j * w + i) * 4) as usize..][..3] == *bg {
                        b += 1
                    }
                }
            }
            b * 100 > a * LOCAL
        }
    });
    let soft = if one { None } else { Look::soft(px, w, h, blind) };
    if let Some(l) = &soft {
        if let Some(r) = l.around(x, y, k).filter(real) {
            return Some((r, soft?));
        }
    }
    // A picture as dark as the page has no edge anybody could see. Its neighbours in the same row or column say where
    // it lies.
    for l in [first, soft].into_iter().flatten() {
        if let Some(r) = l.gap_between(x, y, k, &real) {
            return Some((r, l));
        }
    }
    None
}

/// Whether a box holds a picture, not just words on a plain ground: a good part of it has other colours than the one it
/// has most of.
fn drawn(px: &[u8], w: i32, h: i32, r: &Rect) -> bool {
    let mut many = std::collections::HashMap::<[u8; 3], i32>::new();
    let mut all = 0;
    let (sx, sy) = ((r.w() / 60).max(1), (r.h() / 40).max(1));
    let mut y = r.t.max(0) + 2;
    while y < r.b.min(h) - 2 {
        let mut x = r.l.max(0) + 2;
        while x < r.r.min(w) - 2 {
            let p = &px[((y * w + x) * 4) as usize..];
            *many.entry([p[0] / 12, p[1] / 12, p[2] / 12]).or_default() += 1;
            all += 1;
            x += sx
        }
        y += sy
    }
    many.values().max().is_some_and(|n| (all - n) * 4 > all)
}

/// A picture ends from one pixel to the next. A soft light on the page doesn't, however large the part is that it
/// lights up.
fn sharp(px: &[u8], w: i32, h: i32, r: &Rect, k: f64, blind: &[Rect]) -> bool {
    let at = |x: i32, y: i32| {
        (x >= 0 && y >= 0 && x < w && y < h && !blind.iter().any(|b| b.has(x, y))).then(|| {
            let i = ((y * w + x) * 4) as usize;
            [px[i], px[i + 1], px[i + 2]]
        })
    };
    let d = (3.0 * k).round() as i32;
    let (mut all, mut hard) = (0, 0);
    for i in 1..40 {
        let (x, y) = (r.l + r.w() * i / 40, r.t + r.h() * i / 40);
        for (o, n) in [
            ((r.l - d, y), (r.l + d, y)),
            ((r.r - 1 + d, y), (r.r - 1 - d, y)),
            ((x, r.t - d), (x, r.t + d)),
            ((x, r.b - 1 + d), (x, r.b - 1 - d)),
        ] {
            if let (Some(a), Some(b)) = (at(o.0, o.1), at(n.0, n.1)) {
                all += 1;
                if (0..3).any(|c| a[c].abs_diff(b[c]) > 10) {
                    hard += 1
                }
            }
        }
    }
    all < 20 || hard * 4 >= all
}

/// Something other than words is drawn around this place: most of it differs from the colour that it has most of.
pub fn busy(px: &[u8], w: i32, h: i32, x: i32, y: i32, s: i32) -> bool {
    if x - s < 0 || y - s < 0 || x + s > w || y + s > h || s < 3 {
        return false;
    }
    let mut many = std::collections::HashMap::<[u8; 3], i32>::new();
    let mut all = 0;
    for j in (y - s..y + s).step_by(2) {
        for i in (x - s..x + s).step_by(2) {
            let p = &px[((j * w + i) * 4) as usize..];
            *many.entry([p[0] / 12, p[1] / 12, p[2] / 12]).or_default() += 1;
            all += 1
        }
    }
    many.values().max().is_some_and(|n| n * 2 < all)
}

/// A few points of the picture, to know it again a moment later. Those below a marker say nothing.
pub fn print(px: &[u8], w: i32, p: Rect, blind: &[Rect]) -> Vec<Option<[u8; 3]>> {
    let (nx, ny) = (14, 10);
    (0..nx * ny)
        .map(|i| {
            let (x, y) =
                (p.l + (p.r - p.l) * (2 * (i % nx) + 1) / (2 * nx), p.t + (p.b - p.t) * (2 * (i / nx) + 1) / (2 * ny));
            if blind.iter().any(|b| b.has(x, y)) {
                return None;
            }
            px.get(((y * w + x) * 4) as usize..)?.get(..3).map(|c| [c[0], c[1], c[2]])
        })
        .collect()
}

pub fn alike(a: &[Option<[u8; 3]>], b: &[Option<[u8; 3]>]) -> bool {
    let both: Vec<_> = a.iter().zip(b).filter_map(|(a, b)| Some((a.as_ref()?, b.as_ref()?))).collect();
    let same = both.iter().filter(|(a, b)| a.iter().zip(b.iter()).all(|(p, q)| p.abs_diff(*q) <= 24)).count();
    a.len() == b.len() && both.len() * 3 > a.len() && same * 10 >= both.len() * 9
}

/// Which of these links belongs to the picture: one, or a few when it isn't clear, or none. `inside` is a frame of the
/// page's own around the picture, if it has one: what lies outside of it belongs to something else. The links are given
/// as places, in the same pixels as the picture.
pub fn owner(p: Rect, links: &[Rect], look: &Look, inside: Option<Rect>, k: f64) -> Vec<usize> {
    let u = |v: f64| (v * k).round() as i32;
    let near = u(48.0);
    let mut best: Vec<(f64, usize)> = vec![];
    // Round faces of channels and little signs are links too, but no titles.
    let title = |b: &Rect| b.w() > 0 && b.h() > 0 && !(b.w() < u(64.0) && b.h() >= u(20.0) && b.w() * 2 < b.h() * 3);
    let ok = |b: &Rect| {
        title(b)
            && inside.is_none_or(|f| {
                b.l >= f.l - u(4.0) && b.r <= f.r + u(4.0) && b.t >= f.t - u(4.0) && b.b <= f.b + u(4.0)
            })
    };
    let tall = |b: &Rect| b.t >= p.t - u(14.0) && b.t < p.b && b.b > p.t;
    let wide = |b: &Rect| Rect::over(b.l, b.r, p.l, p.r) * 2 >= b.w().min(p.w());
    let mut take = |l: Vec<(usize, i32)>, first: &dyn Fn(&Rect) -> i32, weight: f64| {
        if let Some(top) = l.iter().map(|(i, _)| first(&links[*i])).min() {
            // The title is the first line, and the longest one there.
            let (i, g) = l
                .into_iter()
                .filter(|(i, _)| first(&links[*i]) <= top + u(8.0))
                .max_by_key(|(i, _)| links[*i].w())
                .unwrap();
            best.push((g.max(0) as f64 * weight + 8.0 * k, i))
        }
    };
    let pick = |f: &dyn Fn(&Rect) -> Option<i32>| {
        links.iter().enumerate().filter(|(_, b)| ok(b)).filter_map(|(i, b)| f(b).map(|g| (i, g))).collect::<Vec<_>>()
    };
    take(pick(&|b| (b.l >= p.r - 3 && b.l - p.r <= near && tall(b)).then(|| b.l - p.r)), &|b| b.t, 1.0);
    take(pick(&|b| (b.t >= p.b - 3 && b.t - p.b <= near && wide(b)).then(|| b.t - p.b)), &|b| b.t, 1.0);
    // To the left or above it can well be the title of the picture before this one. Then that picture lies right beside
    // it.
    take(
        pick(&|b| {
            (b.r <= p.l + 3
                && p.l - b.r <= u(420.0)
                && tall(b)
                && look.full(Rect { l: b.l - u(60.0), r: b.l - u(12.0), t: b.t, b: b.t + u(20.0) }) < 0.5
                && b.l > u(60.0)
                && look.full(Rect { l: b.r + 1, r: p.l - 1, t: b.t, b: b.b }) < 0.05)
                .then(|| (p.l - b.r).min(u(20.0)))
        }),
        &|b| b.t,
        1.5,
    );
    take(
        pick(&|b| {
            (b.b <= p.t + 3
                && p.t - b.b <= near
                && wide(b)
                && look.full(Rect { l: b.l, r: b.l + u(40.0), t: b.t - u(60.0), b: b.t - u(14.0) }) < 0.5)
                .then(|| p.t - b.b)
        }),
        &|b| -b.b,
        1.3,
    );
    best.sort_by(|a, b| a.0.total_cmp(&b.0));
    let Some(first) = best.first().copied() else { return vec![] };
    let mut out = vec![first.1];
    for (c, i) in best.into_iter().skip(1) {
        if c < first.0 * 1.8 && !out.contains(&i) {
            out.push(i)
        }
    }
    out
}

#[cfg(test)]
mod tests;
