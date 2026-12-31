use super::*;

struct Page {
    w: i32,
    h: i32,
    px: Vec<u8>,
    bg: [u8; 3],
    links: Vec<(Rect, String)>,
    seed: u32,
    over: Vec<Rect>,
}

impl Page {
    fn new(w: i32, h: i32, bg: [u8; 3]) -> Page {
        Page {
            w,
            h,
            px: (0..w * h).flat_map(|_| [bg[0], bg[1], bg[2], 255]).collect(),
            bg,
            links: vec![],
            seed: 7,
            over: vec![],
        }
    }

    fn dot(&mut self, x: i32, y: i32, c: [u8; 3]) {
        if x >= 0 && y >= 0 && x < self.w && y < self.h {
            let i = ((y * self.w + x) * 4) as usize;
            self.px[i..i + 3].copy_from_slice(&c)
        }
    }

    fn rand(&mut self) -> u32 {
        self.seed = self.seed.wrapping_mul(1664525).wrapping_add(1013904223);
        self.seed >> 8
    }

    /// A photo with round corners, large plain parts, and a dark half that is close to a dark page.
    fn photo(&mut self, l: i32, t: i32, w: i32, h: i32) {
        let base = [(self.rand() % 200) as u8, (self.rand() % 200) as u8, (self.rand() % 200) as u8];
        for y in 0..h {
            for x in 0..w {
                let (cx, cy) = ((8 - x).max(x - w + 9).max(0), (8 - y).max(y - h + 9).max(0));
                if cx * cx + cy * cy > 64 {
                    continue;
                }
                let c = if x < w / 3 {
                    [0, 0, 0]
                } else if (x / 12 + y / 9) % 5 == 0 {
                    [230, 225, 240]
                } else {
                    [base[0].wrapping_add((x / 3) as u8), base[1].wrapping_add((y / 2) as u8), base[2]]
                };
                self.dot(l + x, t + y, c)
            }
        }
    }

    fn words(&mut self, l: i32, t: i32, w: i32, h: i32) {
        let ink = if self.bg[0] > 128 { [20, 20, 20] } else { [240, 240, 240] };
        for y in 3..h - 4 {
            for x in 0..w {
                if (x * 7 + y * 3) % 11 < 4 && x % 9 < 6 {
                    self.dot(l + x, t + y, ink)
                }
            }
        }
    }

    fn link(&mut self, l: i32, t: i32, w: i32, h: i32, n: &str) {
        self.words(l, t, w, h);
        self.links.push((Rect { l, t, r: l + w, b: t + h }, n.into()))
    }

    fn at(&self, x: i32, y: i32) -> Vec<String> {
        let Some((p, look)) = picture(&self.px, self.w, self.h, x, y, 1.0, &self.over) else {
            return vec!["no picture".into()];
        };
        let b: Vec<Rect> = self.links.iter().map(|l| l.0).collect();
        owner(p, &b, &look, None, 1.0).into_iter().map(|i| self.links[i].1.clone()).collect()
    }

    fn all(&self, l: i32, t: i32, w: i32, h: i32, n: &str) {
        for (fx, fy) in [(0.5, 0.5), (0.08, 0.1), (0.9, 0.1), (0.1, 0.9), (0.92, 0.88), (0.3, 0.6)] {
            let (x, y) = (l + (w as f64 * fx) as i32, t + (h as f64 * fy) as i32);
            assert_eq!(self.at(x, y), [n], "at {x},{y} of the picture at {l},{t}")
        }
    }
}
const DARK: [u8; 3] = [15, 15, 15];
const WHITE: [u8; 3] = [255, 255, 255];

#[test]
fn a_list_at_the_side() {
    for bg in [DARK, WHITE] {
        let mut p = Page::new(1000, 900, bg);
        for i in 0..7 {
            let t = 40 + i * 104;
            p.photo(300, t, 168, 94);
            p.link(476, t, 220, 40, &format!("video {i}"));
            p.words(476, t + 44, 90, 16);
            p.words(476, t + 62, 120, 16)
        }
        for i in 0..7 {
            p.all(300, 40 + i * 104, 168, 94, &format!("video {i}"))
        }
    }
}

#[test]
fn two_lists_side_by_side() {
    let mut p = Page::new(1200, 700, DARK);
    for i in 0..5 {
        for c in 0..2 {
            let (l, t) = (100 + c * 420, 80 + i * 104);
            p.photo(l, t, 168, 94);
            p.link(l + 176, t, 220, 40, &format!("video {c} {i}"))
        }
    }
    for i in 0..5 {
        for c in 0..2 {
            p.all(100 + c * 420, 80 + i * 104, 168, 94, &format!("video {c} {i}"))
        }
    }
}

#[test]
fn a_grid() {
    for bg in [DARK, WHITE] {
        let mut p = Page::new(1300, 900, bg);
        for i in 0..2 {
            for c in 0..3 {
                let (l, t) = (100 + c * 376, 60 + i * 330);
                p.photo(l, t, 360, 202);
                p.photo(l, t + 214, 36, 36);
                p.links.push((Rect { l, t: t + 214, r: l + 36, b: t + 250 }, "a face".into()));
                p.link(l + 48, t + 214, 290, 44, &format!("video {c} {i}"));
                p.link(l + 48, t + 262, 110, 18, "a channel");
                p.words(l + 48, t + 282, 160, 18)
            }
        }
        for i in 0..2 {
            for c in 0..3 {
                p.all(100 + c * 376, 60 + i * 330, 360, 202, &format!("video {c} {i}"))
            }
        }
    }
}

#[test]
fn tall_ones() {
    let mut p = Page::new(1300, 700, DARK);
    for c in 0..5 {
        let l = 100 + c * 218;
        p.photo(l, 80, 210, 373);
        p.link(l, 463, 190, 40, &format!("short {c}"));
        p.words(l, 506, 80, 16)
    }
    for c in 0..5 {
        p.all(100 + c * 218, 80, 210, 373, &format!("short {c}"))
    }
}

#[test]
fn a_shop() {
    let mut p = Page::new(1200, 900, WHITE);
    for i in 0..2 {
        for c in 0..4 {
            let (l, t) = (80 + c * 260, 50 + i * 400);
            p.photo(l, t, 240, 240);
            p.link(l, t + 252, 220, 20, &format!("thing {c} {i}"));
            p.words(l, t + 276, 60, 18);
            p.link(l, t + 300, 90, 18, "reviews")
        }
    }
    for i in 0..2 {
        for c in 0..4 {
            p.all(80 + c * 260, 50 + i * 400, 240, 240, &format!("thing {c} {i}"))
        }
    }
}

#[test]
fn results_of_a_search() {
    // The picture under its title with words beside it, the next result's title not far below: the nearer one is
    // meant.
    let mut p = Page::new(1000, 900, WHITE);
    for i in 0..3 {
        let t = 60 + i * 230;
        p.words(150, t, 200, 16);
        p.link(150, t + 20, 330, 26, &format!("result {i}"));
        p.photo(150, t + 56, 120, 90);
        p.words(290, t + 58, 400, 60)
    }
    for i in 0..3 {
        p.all(150, 60 + i * 230 + 56, 120, 90, &format!("result {i}"))
    }
    // The picture at the right, far from a short title.
    let mut p = Page::new(1000, 900, WHITE);
    for i in 0..4 {
        let t = 60 + i * 150;
        p.link(150, t, 260, 26, &format!("result {i}"));
        p.words(150, t + 32, 480, 50);
        p.photo(700, t, 120, 90)
    }
    for i in 0..4 {
        p.all(700, 60 + i * 150, 120, 90, &format!("result {i}"))
    }
}

#[test]
fn our_own_markers_lie_over_it() {
    // One marker at a time, on each edge and corner of a picture, in the middle of it, and over the gap to the
    // next.
    for (dx, dy) in
        [(-30, -30), (52, -30), (130, -30), (-30, 20), (52, 15), (130, 20), (-30, 60), (52, 66), (130, 60), (150, 40)]
    {
        let mut p = Page::new(1000, 900, DARK);
        for i in 0..5 {
            let t = 40 + i * 104;
            p.photo(300, t, 168, 94);
            p.link(476, t, 220, 40, &format!("video {i}"));
            p.words(476, t + 44, 90, 16)
        }
        let m = Rect { l: 300 + dx, t: 248 + dy, r: 364 + dx, b: 312 + dy };
        for y in m.t..m.b {
            for x in m.l..m.r {
                p.dot(x, y, if (x / 8 + y / 8) % 2 == 0 { [255, 248, 226] } else { [38, 14, 6] })
            }
        }
        p.over.push(m);
        for i in 0..5 {
            for (fx, fy) in [(0.5, 0.5), (0.1, 0.12), (0.9, 0.12), (0.1, 0.88), (0.9, 0.88)] {
                let (x, y) = (300 + (168.0 * fx) as i32, 40 + i * 104 + (94.0 * fy) as i32);
                // Right below the marker nothing can be known, but a neighbour's is wrong even there.
                let v = p.at(x, y);
                assert!(
                    v == [format!("video {i}")] || p.over[0].has(x, y) && v.first().is_none_or(|f| f == "no picture"),
                    "marker {dx},{dy}: at {x},{y} of picture {i}: {v:?}"
                )
            }
        }
    }
}

/// The colours of a film that is playing, thrown softly over the page around it: every place has another colour
/// behind it.
#[test]
fn a_page_that_glows() {
    for top in [0, 300] {
        let mut p = Page::new(1000, 900, DARK);
        for y in 0..900 {
            for x in 0..1000 {
                let d = (((x - 100) as f64 / 420.0).powi(2) + ((y - top) as f64 / 500.0).powi(2)).sqrt();
                let g = (1.0 - d / 1.6).max(0.0);
                let g = g * g * (3.0 - 2.0 * g);
                p.dot(x, y, [15 + (90.0 * g) as u8, 15 + (150.0 * g) as u8, 15 + (60.0 * g) as u8])
            }
        }
        for i in 0..7 {
            let t = 40 + i * 104;
            p.photo(300, t, 168, 94);
            p.link(476, t, 220, 40, &format!("video {i}"));
            p.words(476, t + 44, 90, 16)
        }
        for i in 0..7 {
            p.all(300, 40 + i * 104, 168, 94, &format!("video {i}"))
        }
    }
}

/// Pictures of a night, as dark as the page: only a few words in them can be seen, and at the lower end the window
/// cuts one off.
#[test]
fn pictures_as_dark_as_the_page() {
    let mut p = Page::new(1000, 640, DARK);
    for i in 0..6 {
        let t = 40 + i * 104;
        if i == 3 {
            p.words(340, t + 38, 90, 20)
        } else {
            p.photo(300, t, 168, 94)
        }
        p.link(476, t, 220, 40, &format!("video {i}"))
    }
    for i in 0..6 {
        for (x, y) in [(384, 87), (310, 80), (455, 40)] {
            let v = p.at(x, 40 + i * 104 + y.min(70));
            assert_eq!(v, [format!("video {i}")], "{i} at {x},{y}")
        }
    }
    // An empty place in such a list stays empty.
    let mut p = Page::new(1000, 640, DARK);
    for i in 0..5 {
        let t = 40 + i * 104;
        if i != 3 {
            p.photo(300, t, 168, 94)
        }
        p.link(476, t, 220, 40, &format!("video {i}"))
    }
    assert_eq!(p.at(384, 399), ["no picture"]);
}

/// Boxes with a line around them and words in them, side by side and below each other, are no pictures.
#[test]
fn boxes_with_words() {
    let mut p = Page::new(1000, 700, WHITE);
    for i in 0..3 {
        for c in 0..3 {
            let (l, t) = (30 + c * 312, 30 + i * 182);
            for x in 0..300 {
                for y in 0..170 {
                    if x == 0 || y == 0 || x == 299 || y == 169 {
                        p.dot(l + x, t + y, [204, 204, 204])
                    }
                }
            }
            p.link(l + 8, t + 8, 120, 18, "a title");
            p.words(l + 8, t + 40, 260, 18);
            p.words(l + 8, t + 62, 200, 18)
        }
    }
    for (x, y) in [(492, 297), (400, 330), (500, 262), (620, 370), (200, 300)] {
        assert_eq!(p.at(x, y), ["no picture"], "at {x},{y}")
    }
}

#[test]
fn close_to_an_edge() {
    let mut p = Page::new(1000, 700, DARK);
    for i in 0..6 {
        let t = 40 + i * 102;
        p.photo(300, t, 168, 94);
        p.link(476, t, 220, 40, &format!("video {i}"))
    }
    for i in 0..5 {
        let t = 40 + i * 102;
        for y in [t + 2, t + 5, t + 88, t + 92] {
            assert_eq!(p.at(410, y), [format!("video {i}")], "picture {i} at {y}")
        }
    }
}

#[test]
fn nothing_is_guessed() {
    // A title above and one below, equally near: both.
    let mut p = Page::new(900, 700, WHITE);
    p.link(200, 170, 200, 20, "above");
    p.photo(200, 202, 200, 120);
    p.link(200, 336, 200, 20, "below");
    let mut v = p.at(300, 260);
    v.sort();
    assert_eq!(v, ["above", "below"]);
    // Words, an empty place, a small face, a film that fills most of the page, a picture that is cut off: no
    // picture with a title.
    let mut p = Page::new(1200, 900, DARK);
    p.words(100, 100, 500, 20);
    p.words(100, 124, 500, 20);
    p.photo(100, 200, 40, 36);
    assert_eq!(p.at(300, 110), ["no picture"]);
    assert_eq!(p.at(700, 500), ["no picture"]);
    assert_eq!(p.at(118, 215), ["no picture"]);
    p.photo(150, 260, 900, 560);
    assert_eq!(p.at(600, 500), ["no picture"]);
    let mut p = Page::new(400, 300, DARK);
    p.photo(-40, 60, 200, 120);
    assert_eq!(p.at(60, 100), ["no picture"]);
    // The same picture is known again, also with a marker over its corner. Another one in the same place isn't.
    let mut a = Page::new(600, 400, [255, 255, 255]);
    a.photo(40, 40, 300, 168);
    let mut b = Page::new(600, 400, [255, 255, 255]);
    b.seed = 99;
    b.photo(40, 40, 300, 168);
    let p = Rect { l: 40, t: 40, r: 340, b: 208 };
    let m = [Rect { l: 0, t: 0, r: 120, b: 100 }];
    assert!(alike(&print(&a.px, 600, p, &[]), &print(&a.px, 600, p, &m)));
    assert!(!alike(&print(&a.px, 600, p, &[]), &print(&b.px, 600, p, &[])));
    assert!(!alike(&print(&a.px, 600, p, &[]), &print(&a.px, 600, p, &[p])));
    // A picture with no title near it. Something is drawn there, though, and words are not.
    let mut p = Page::new(900, 700, DARK);
    p.photo(300, 200, 240, 135);
    p.words(100, 500, 400, 20);
    p.words(100, 524, 400, 20);
    assert!(busy(&p.px, 900, 700, 460, 270, 18));
    assert!(!busy(&p.px, 900, 700, 250, 522, 18) && !busy(&p.px, 900, 700, 700, 600, 18));
    p.link(300, 420, 200, 20, "far below");
    assert!(p.at(400, 260).is_empty());
    // The page says where a card ends: what lies outside is left out.
    let mut p = Page::new(900, 700, WHITE);
    p.link(200, 170, 200, 20, "the card before");
    p.photo(200, 202, 200, 120);
    p.link(200, 336, 200, 20, "mine");
    let (r, look) = picture(&p.px, p.w, p.h, 300, 260, 1.0, &[]).unwrap();
    let b: Vec<Rect> = p.links.iter().map(|l| l.0).collect();
    assert_eq!(owner(r, &b, &look, Some(Rect { l: 196, t: 198, r: 420, b: 380 }), 1.0), [1]);
}
