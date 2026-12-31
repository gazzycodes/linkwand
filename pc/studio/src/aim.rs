//! Which part of the phone's picture is shown. An upright phone gives a high, narrow picture: there the person stays as
//! large as in a wide one, and what is missing at the sides is filled by the look. Everything is measured in parts of
//! the upright picture, from 0 to 1, and `half` is half the height of what is shown.
use crate::person::Face;

/// How high the head is on the way out when nothing else is asked for, and how far below it the middle lies.
const HEAD: f32 = 0.33;
const BELOW: f32 = 0.22;
/// What an upright picture shows before anybody is found, and where.
const UNKNOWN: [f32; 2] = [0.4, 0.45];
/// With following on there must be room to move, so a wide picture is never shown whole.
const MARGIN: f32 = 0.86;
/// Zoomed in all the way, a head fills this much of the height, so that it's still whole. The zoom that gets there.
const WHOLE: f32 = 0.95;
pub const NEAREST: f32 = 4.0;

/// What is asked for.
#[derive(Clone, Copy, Debug)]
pub struct Wish {
    /// Width divided by height: of the upright picture, and of what goes out.
    pub shape: f32,
    pub canvas: f32,
    pub follow: bool,
    pub close: f32,
    /// The zoom, 1 for none. It counts on top of how close it is already.
    pub near: f32,
    pub shift: [f32; 2],
    pub desk: bool,
}

/// The middle and half the height of what is shown.
type View = [f32; 3];

#[derive(Default)]
pub struct Aim {
    view: Option<View>,
    speed: View,
    /// Whether it's on its way to the face. Small movements don't start that.
    moving: bool,
    /// Without following: where the person was when it was last set up, and for which wish.
    placed: Option<(Face, [f32; 4])>,
    /// How long the person has been out of sight or cut off, and how long this picture has been there.
    amiss: f32,
    age: f32,
}

impl Wish {
    fn across(&self) -> f32 {
        self.canvas / self.shape
    }

    /// Where any of this changes, the place is set up anew.
    fn asked(&self) -> [f32; 4] {
        [self.close, self.shape, self.near, if self.desk { 1.0 } else { 0.0 }]
    }

    /// Half the height at which the picture just fills the way out.
    fn filled(&self) -> f32 {
        0.5 * (self.shape / self.canvas).min(1.0)
    }

    /// Clearly not a wide picture. A picture of 4:3 lying on its side only loses a little above and below.
    fn narrow(&self) -> bool {
        self.shape < 1.2
    }

    fn goal(&self, face: Option<Face>) -> View {
        let filled = self.filled();
        let natural = face.map(|f| f.size / (2.0 * HEAD));
        let base = match natural {
            _ if self.desk => 0.5f32.max(filled).min(if self.narrow() { 0.5 } else { filled }),
            _ if self.narrow() => natural.unwrap_or(UNKNOWN[0]).clamp(filled, 0.5),
            Some(n) if self.follow => n.clamp(filled * 0.45, filled * MARGIN),
            _ => filled,
        };
        let half = (base / (1.0 + self.close * 2.0)).max(filled * 0.2);
        let (half, below) = self.nearer(half, face);
        let middle = match face {
            Some(f) if !self.desk => [f.x, f.y + half * below],
            _ if self.narrow() && !self.desk => [0.5, UNKNOWN[1]],
            _ => [0.5, 0.5],
        };
        self.inside([middle[0] + self.shift[0] * 0.5, middle[1] + self.shift[1] * 0.5, half])
    }

    /// How much is shown when zoomed in, and how far below the head its middle lies. The whole way of the slider brings
    /// the person closer, and its end is where the head would no longer fit.
    fn nearer(&self, half: f32, face: Option<Face>) -> (f32, f32) {
        let Some(f) = face.filter(|_| self.near > 1.0 && !self.desk) else { return (half / self.near.max(1.0), BELOW) };
        // Somebody who is that close already still comes a little closer.
        let end = (f.size / 2.0 / WHOLE).min(half * 0.75).max(half / NEAREST);
        let half_now = half * (end / half).powf(self.near.min(NEAREST).ln() / NEAREST.ln());
        // A head that fills the picture has to be in its middle.
        let room = |half: f32| (0.98 - f.size / 2.0 / half).clamp(0.0, BELOW);
        (half_now, room(half_now) + BELOW - room(half))
    }

    /// Nothing beyond the picture is shown that needn't be. A picture that is too narrow stays whole.
    fn inside(&self, [x, y, half]: View) -> View {
        let keep = |v: f32, half: f32| v.clamp(half.min(1.0 - half), half.max(1.0 - half));
        [keep(x, half * self.across()), keep(y, half), half]
    }

    /// Whether the whole head is in this view, with a little air around it.
    fn holds(&self, view: View, f: Face) -> bool {
        let head = f.size * 0.5;
        let wide = head * 0.8 / self.shape;
        let (half, across) = (view[2], view[2] * self.across());
        let above = f.y - head * 1.05 >= view[1] - half || view[1] - half < 0.01;
        above
            && f.y + head * 1.1 <= view[1] + half
            && (f.x - wide >= view[0] - across && f.x + wide <= view[0] + across)
            && f.size / (2.0 * half) < HEAD * 1.6
    }
}

impl Aim {
    /// Middle x and y, half the width and half the height of what is shown now.
    pub fn step(&mut self, wish: &Wish, face: Face, passed: f32, jump: bool) -> [f32; 4] {
        let known = (face.sure > 0.3 && !wish.desk).then_some(face);
        self.age += passed;
        let goal = if wish.follow { self.following(wish, known, passed) } else { self.standing(wish, known, passed) };
        let view = match self.view {
            Some(v) if !jump && passed < 0.5 => self.glide(v, goal, wish, known, passed),
            _ => {
                self.speed = [0.0; 3];
                goal
            }
        };
        let view = wish.inside(view);
        self.view = Some(view);
        [view[0], view[1], view[2] * wish.across(), view[2]]
    }

    /// On its way after somebody, so it's worth looking for them in every picture.
    pub fn is_moving(&self) -> bool {
        self.moving
    }

    /// Another lens, or the phone was turned.
    pub fn forget(&mut self) {
        *self = Aim::default()
    }

    /// Set up once, by where the person is. After that it stays, unless they are cut off for a while.
    fn standing(&mut self, wish: &Wish, known: Option<Face>, passed: f32) -> View {
        let asked = wish.asked();
        let Some(f) = known else {
            self.amiss = 0.0;
            return wish.goal(self.placed.map(|p| p.0).filter(|_| !wish.desk));
        };
        let old = self.placed.filter(|p| p.1 == asked);
        let fine = |p: &(Face, [f32; 4])| wish.holds(wish.goal(Some(p.0)), f);
        self.amiss = if old.as_ref().is_some_and(fine) { 0.0 } else { self.amiss + passed };
        // Where even a new place couldn't show the whole head, there is no point in moving.
        if old.is_none() || self.amiss > 1.5 && differs(wish.goal(Some(f)), wish.goal(old.map(|p| p.0))) {
            self.placed = Some((f, asked));
            self.amiss = 0.0;
            if self.age < 1.2 {
                self.view = None
            }
        }
        wish.goal(self.placed.map(|p| p.0))
    }

    fn following(&mut self, wish: &Wish, known: Option<Face>, passed: f32) -> View {
        self.placed = known.map(|f| (f, wish.asked())).or(self.placed);
        self.amiss = if known.is_some() { 0.0 } else { self.amiss + passed };
        if known.is_some() && self.age < 0.6 {
            self.view = None
        }
        // Somebody who only looked away is back in a moment.
        let face = if self.amiss < 2.0 { self.placed.map(|p| p.0) } else { None };
        wish.goal(face)
    }

    fn glide(&mut self, old: View, goal: View, wish: &Wish, known: Option<Face>, passed: f32) -> View {
        let off = |i: usize| (goal[i] - old[i]) / old[2];
        let far = (off(0) / wish.across()).abs().max(off(1).abs());
        let zoom = off(2).abs();
        // It starts when it is worth it, and then goes all the way.
        let (start, stop) = if wish.follow { ([0.09, 0.14], [0.012, 0.02]) } else { ([0.002, 0.002], [0.001, 0.001]) };
        self.moving = if self.moving { far > stop[0] || zoom > stop[1] } else { far > start[0] || zoom > start[1] };
        let goal = if self.moving { goal } else { old };
        let quick = match known {
            None if wish.follow => 2.0,
            _ if !wish.follow => 5.0,
            _ => 9.0 + 26.0 * far.min(0.6),
        };
        std::array::from_fn(|i| {
            // Like a door closer: quick, and never past the goal and back.
            let w = if i == 2 { quick * 0.7 } else { quick };
            let gone = old[i] - goal[i];
            let pull = self.speed[i] + w * gone;
            let left = (-w * passed).exp();
            self.speed[i] = (self.speed[i] - w * pull * passed) * left;
            goal[i] + (gone + pull * passed) * left
        })
    }
}

fn differs(a: View, b: View) -> bool {
    (0..3).any(|i| (a[i] - b[i]).abs() > 0.02)
}

#[cfg(test)]
mod tests {
    use super::*;

    const UPRIGHT: Wish =
        Wish { shape: 0.75, canvas: 16.0 / 9.0, follow: false, close: 0.0, near: 1.0, shift: [0.0; 2], desk: false };
    const WIDE: Wish = Wish { shape: 16.0 / 9.0, ..UPRIGHT };

    fn face(x: f32, y: f32, size: f32) -> Face {
        Face { x, y, size, sure: 1.0 }
    }

    /// Where the head is on the way out: its middle and its height, from 0 to 1.
    fn lands(view: [f32; 4], f: Face) -> [f32; 3] {
        [(f.x - view[0]) / view[2] * 0.5 + 0.5, (f.y - view[1]) / view[3] * 0.5 + 0.5, f.size / (2.0 * view[3])]
    }

    fn settle(aim: &mut Aim, wish: &Wish, f: Face, seconds: f32) -> [f32; 4] {
        let mut view = [0.0; 4];
        for _ in 0..(seconds * 30.0) as usize {
            view = aim.step(wish, f, 1.0 / 30.0, false)
        }
        view
    }

    #[test]
    fn upright_shows_head_and_shoulders() {
        for shape in [0.5625, 0.75] {
            for f in [face(0.5, 0.4, 0.25), face(0.4, 0.3, 0.2), face(0.55, 0.5, 0.32), face(0.5, 0.35, 0.12)] {
                let wish = Wish { shape, ..UPRIGHT };
                let at = lands(settle(&mut Aim::default(), &wish, f, 1.0), f);
                assert!(at[2] > 0.18 && at[2] < 0.36, "{shape} {f:?}: {at:?}");
                assert!(at[1] - at[2] / 2.0 > 0.04 && at[1] < 0.6, "{shape} {f:?}: {at:?}");
                assert!((at[0] - 0.5).abs() < 0.16, "{shape} {f:?}: {at:?}");
            }
        }
    }

    #[test]
    fn a_wide_picture_is_shown_whole_unless_asked() {
        let f = face(0.3, 0.4, 0.3);
        assert_eq!(settle(&mut Aim::default(), &WIDE, f, 1.0), [0.5, 0.5, 0.5, 0.5]);
        let close = settle(&mut Aim::default(), &Wish { close: 0.5, ..WIDE }, f, 2.0);
        assert!(close[3] < 0.3 && (lands(close, f)[0] - 0.5).abs() < 0.1, "{close:?}");
    }

    #[test]
    fn zoom_comes_closer_to_the_person_and_not_to_the_middle() {
        for shape in [0.5625, 0.75, 16.0 / 9.0] {
            for follow in [false, true] {
                for f in [face(0.25, 0.3, 0.2), face(0.75, 0.55, 0.2), face(0.5, 0.4, 0.14)] {
                    let wish = Wish { shape, follow, ..UPRIGHT };
                    let before = lands(settle(&mut Aim::default(), &wish, f, 2.0), f);
                    let view = settle(&mut Aim::default(), &Wish { near: 2.0, ..wish }, f, 2.0);
                    let after = lands(view, f);
                    assert!((1.3..2.02).contains(&(after[2] / before[2])), "{wish:?} {f:?}: {before:?} {after:?}");
                    // In the middle, or as far there as the picture goes. Beyond it there is nothing to show.
                    let ends = |middle: f32, half: f32| middle - half < 0.001 || middle + half > 0.999;
                    assert!((after[0] - 0.5).abs() < 0.05 || ends(view[0], view[2]), "{wish:?} {f:?}: {after:?}");
                    assert!((after[1] - 0.4).abs() < 0.12 || ends(view[1], view[3]), "{wish:?} {f:?}: {after:?}");
                    assert!(after[0] > 0.2 && after[0] < 0.8, "{wish:?} {f:?}: {after:?}");
                    // All the way in, the head is as large as it can be and still whole.
                    let most = lands(settle(&mut Aim::default(), &Wish { near: NEAREST, ..wish }, f, 2.0), f);
                    assert!(most[2] > after[2] && most[2] <= WHOLE + 0.01, "{wish:?} {f:?}: {most:?}");
                    assert!(
                        most[1] - most[2] / 2.0 > -0.01 && most[1] + most[2] / 2.0 < 1.01,
                        "{wish:?} {f:?}: {most:?}"
                    );
                }
            }
        }
    }

    #[test]
    fn framing_stays_as_it_was_without_a_zoom() {
        for close in [0.0, 0.7, 1.0] {
            let f = face(0.5, 0.5, 0.2);
            let goal = |near: f32| Wish { close, near, ..UPRIGHT }.goal(Some(f));
            let (without, hardly) = (goal(1.0), goal(1.001));
            assert!((without[1] - f.y - without[2] * BELOW).abs() < 0.001, "{close}: {without:?}");
            assert!((0..3).all(|i| (without[i] - hardly[i]).abs() < 0.002), "{close}: {without:?} {hardly:?}");
        }
    }

    #[test]
    fn a_zoom_that_is_dragged_glides_and_never_loses_the_person() {
        let (mut aim, f) = (Aim::default(), face(0.3, 0.35, 0.2));
        let mut last = settle(&mut aim, &WIDE, f, 2.0);
        for i in 0..=90 {
            let near = 1.0 + i as f32 / 30.0;
            let view = aim.step(&Wish { near, ..WIDE }, f, 1.0 / 30.0, false);
            let at = lands(view, f);
            assert!(at[0] > 0.1 && at[0] < 0.9 && at[1] > 0.1 && at[1] < 0.9, "{near}: {at:?}");
            assert!(view[3] <= last[3] + 0.001 && last[3] - view[3] < 0.05, "{near}: {last:?} {view:?}");
            last = view
        }
    }

    #[test]
    fn without_following_it_stands_still() {
        let mut aim = Aim::default();
        let first = settle(&mut aim, &UPRIGHT, face(0.5, 0.4, 0.22), 2.0);
        for (x, y) in [(0.45, 0.42), (0.55, 0.36), (0.5, 0.41)] {
            assert_eq!(settle(&mut aim, &UPRIGHT, face(x, y, 0.23), 3.0), first);
        }
        // Somebody who sits down lower for good is brought back into the picture.
        let low = face(0.5, 0.72, 0.22);
        let later = settle(&mut aim, &UPRIGHT, low, 5.0);
        assert!(UPRIGHT.holds([later[0], later[1], later[3]], low), "{later:?}");
    }

    #[test]
    fn following_goes_the_right_way_and_is_there_soon() {
        for wish in [Wish { follow: true, ..UPRIGHT }, Wish { follow: true, close: 0.4, ..WIDE }] {
            for (dx, dy) in [(0.0, 0.12), (0.0, -0.12), (0.1, 0.0), (-0.1, 0.0)] {
                let mut aim = Aim::default();
                let from = settle(&mut aim, &wish, face(0.5, 0.45, 0.2), 2.0);
                let to = face(0.5 + dx, 0.45 + dy, 0.2);
                let soon = settle(&mut aim, &wish, to, 0.5);
                let end = settle(&mut aim, &wish, to, 2.0);
                for (i, d) in [dx, dy].into_iter().enumerate().filter(|(_, d)| *d != 0.0) {
                    assert!((end[i] - from[i]) * d >= 0.0, "wrong way: {wish:?} {d}");
                    let done = (soon[i] - from[i]) / (end[i] - from[i]);
                    assert!(end[i] == from[i] || done > 0.8, "slow: {done} {wish:?} {d}");
                }
            }
        }
    }

    #[test]
    fn following_is_calm_and_waits_for_a_lost_face() {
        let wish = Wish { follow: true, ..UPRIGHT };
        let mut aim = Aim::default();
        let first = settle(&mut aim, &wish, face(0.5, 0.4, 0.22), 3.0);
        for i in 0..60 {
            let shake = if i % 2 == 0 { 0.004 } else { -0.004 };
            assert_eq!(aim.step(&wish, face(0.5 + shake, 0.4 - shake, 0.222), 1.0 / 30.0, false), first);
        }
        let gone = Face { sure: 0.0, ..face(0.5, 0.4, 0.22) };
        assert_eq!(settle(&mut aim, &wish, gone, 1.5), first);
        assert_ne!(settle(&mut aim, &wish, gone, 5.0), first);
    }

    #[test]
    fn the_desk_is_shown_whole() {
        let desk = |shape| Wish { shape, desk: true, ..UPRIGHT };
        assert_eq!(settle(&mut Aim::default(), &desk(0.75), Face::default(), 1.0)[3], 0.5);
        assert_eq!(settle(&mut Aim::default(), &desk(16.0 / 9.0), Face::default(), 1.0), [0.5, 0.5, 0.5, 0.5]);
        let less = settle(&mut Aim::default(), &desk(4.0 / 3.0), Face::default(), 1.0);
        assert!((less[2] - 0.5).abs() < 0.001 && less[3] < 0.4, "{less:?}");
    }
}
