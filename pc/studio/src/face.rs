//! Finds the face in a picture: where its eyes, nose and mouth are, not only where the person's outline begins.
use crate::frame::Frame;
use crate::net::Net;
use crate::person::Face;
use anyhow::Result;

/// Both sides of the picture the network looks at.
const SIDE: usize = 128;
/// The network's box goes from the brows to the chin. A head with its hair is this much higher.
const HEAD: f32 = 1.72;
/// How far above the middle of that box the middle of the head is, in boxes.
const RISE: f32 = 0.2;
/// How sure the network must be: to begin with, and to stay with a face it has.
const SURE: [f32; 2] = [0.62, 0.4];
/// How many heads fit into the square around a face that is looked at closely.
const AROUND: f32 = 2.8;

pub struct FaceFinder {
    net: Net,
    small: Vec<u8>,
    /// Which part of the picture comes next while no face is known.
    turn: usize,
}

/// A square of the upright picture, in pixels. It may reach beyond the picture.
#[derive(Clone, Copy, Debug, PartialEq)]
struct Square {
    left: f32,
    top: f32,
    side: f32,
}

impl FaceFinder {
    pub fn new() -> Result<FaceFinder> {
        let net = Net::load(include_bytes!("../models/face.net"))?;
        Ok(FaceFinder { net, small: vec![], turn: 0 })
    }

    /// `known` is where the face was a moment ago, `hint` where the person's outline has something like a head.
    pub fn find(&mut self, frame: &Frame, known: Option<Face>, hint: Option<Face>) -> Option<Face> {
        let (w, h) = frame.upright();
        let (w, h) = (w as f32, h as f32);
        let around = |f: Face| {
            let side = f.size * h * AROUND;
            Square { left: f.x * w - side / 2.0, top: f.y * h - side / 2.0, side }
        };
        let near = known.and_then(|f| self.look(frame, around(f), SURE[1]));
        if near.is_some() {
            return near;
        }
        self.turn += 1;
        match hint {
            Some(f) if self.turn % 2 == 0 => self.look(frame, around(f), SURE[0]),
            _ => self.look(frame, searched(w, h, self.turn), SURE[0]),
        }
    }

    fn look(&mut self, frame: &Frame, square: Square, sure: f32) -> Option<Face> {
        self.show(frame, square);
        self.net.run();
        let (at, score) = best(self.net.answer(3), self.net.answer(2))?;
        if score < sure {
            return None;
        }
        // Each answer belongs to a place in a grid, and says how far the face is from there.
        let (boxes, at) = if at < 512 { (self.net.answer(1), at) } else { (self.net.answer(0), at - 512) };
        let (cells, each) = if std::ptr::eq(boxes, self.net.answer(1)) { (16, 2) } else { (8, 6) };
        let place = at / each;
        let middle = |i: usize| (i as f32 + 0.5) / cells as f32;
        let (cx, cy) = (middle(place % cells), middle(place / cells));
        let raw = &boxes[at * 16..][..16];
        let part = |i: usize| raw[i] / SIDE as f32;
        let (w, h) = frame.upright();
        let tall = part(3) * square.side / h as f32;
        Some(Face {
            x: (square.left + (part(0) + cx) * square.side) / w as f32,
            y: (square.top + (part(1) + cy) * square.side) / h as f32 - tall * RISE,
            size: tall * HEAD,
            sure: score,
        })
    }

    /// Draws the part of the square that is picture. The rest stays grey.
    fn show(&mut self, frame: &Frame, square: Square) {
        let (w, h) = frame.upright();
        let scale = SIDE as f32 / square.side;
        let clip = |from: f32, size: usize| {
            let low = from.max(0.0);
            let high = (from + square.side).min(size as f32).max(low + 1.0);
            let start = ((low - from) * scale).round() as usize;
            let end = (((high - from) * scale).round() as usize).clamp(start + 1, SIDE);
            let low = (low as usize).min(size - 1);
            (low, ((high - low as f32) as usize).clamp(1, size - low), start.min(SIDE - 1), end)
        };
        let (left, width, to_left, right) = clip(square.left, w);
        let (top, height, to_top, foot) = clip(square.top, h);
        let inside = [to_left, to_top, right - to_left, foot - to_top];
        self.small.clear();
        self.small.resize(SIDE * SIDE * 4, 128);
        frame.shrink_part([left, top, width, height], &mut self.small, SIDE, inside);
        let lift = lift(&self.small, SIDE, inside);
        for (to, from) in self.net.picture().chunks_exact_mut(3).zip(self.small.chunks_exact(4)) {
            for i in 0..3 {
                to[i] = lift.of(from[i], i) * 2.0 - 1.0
            }
        }
    }
}

/// Where to look for a face nobody knows yet: at everything first, then at one part after the other, larger.
fn searched(w: f32, h: f32, turn: usize) -> Square {
    let (long, short) = (w.max(h), w.min(h));
    if turn % 3 == 1 {
        return Square { left: (w - long) / 2.0, top: (h - long) / 2.0, side: long };
    }
    let side = short * 0.8;
    let step = |room: f32, i: usize, of: usize| room * i as f32 / (of - 1) as f32;
    let place = turn / 3 % 6;
    let (along, across) = (step(long - side, place % 3, 3), step(short - side, place / 3, 2));
    let (left, top) = if w >= h { (along, across) } else { (across, along) };
    Square { left, top, side }
}

fn best(fine: &[f32], coarse: &[f32]) -> Option<(usize, f32)> {
    let all = fine.iter().chain(coarse).enumerate();
    let (at, raw) = all.max_by(|a, b| a.1.total_cmp(b.1))?;
    Some((at, 1.0 / (1.0 + (-raw).exp())))
}

/// Makes a dark or coloured picture look like daylight to the networks, because that is how they have seen people.
#[derive(Clone, Copy, Debug)]
pub struct Lift {
    gain: [f32; 3],
}

impl Lift {
    /// Red, green or blue.
    pub fn of(self, v: u8, colour: usize) -> f32 {
        (v as f32 / 255.0 * self.gain[colour]).min(1.0)
    }
}

/// Goes by the lighter tenth of each colour, so one lamp doesn't count.
pub fn lift(small: &[u8], width: usize, inside: [usize; 4]) -> Lift {
    let mut counts = [[0usize; 256]; 3];
    let [left, top, w, h] = inside;
    for y in top..top + h {
        for pixel in small[(y * width + left) * 4..][..w * 4].chunks_exact(4) {
            for (count, v) in counts.iter_mut().zip(pixel) {
                count[*v as usize] += 1
            }
        }
    }
    let light = counts.map(|count| {
        let mut rest = w * h / 10;
        let found = (0..256).rev().find(|i| {
            let enough = count[*i] > rest;
            rest = rest.saturating_sub(count[*i]);
            enough
        });
        found.unwrap_or(255).max(1) as f32 / 255.0
    });
    let most = light.into_iter().fold(0.0, f32::max);
    let gain = (0.75 / most).clamp(1.0, 5.0);
    // By daylight the colours stay as they are. The darker it is, the more a coloured lamp is taken out.
    let even = ((gain - 1.0) / 1.5).clamp(0.0, 0.8);
    Lift { gain: light.map(|l| gain * (most / l).min(3.0).powf(even)) }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_dark_picture_is_lifted_and_a_light_one_is_not() {
        let dark = lift(&[30u8; 16 * 16 * 4], 16, [0, 0, 16, 16]);
        let light = lift(&[200u8; 16 * 16 * 4], 16, [0, 0, 16, 16]);
        assert!(dark.of(30, 0) > 0.4 && dark.of(30, 0) < 0.8, "{dark:?}");
        assert_eq!(light.gain, [1.0; 3]);
        let blue: Vec<u8> = [20, 26, 60, 255].repeat(16 * 16);
        let even = lift(&blue, 16, [0, 0, 16, 16]);
        assert!(even.of(60, 2) / even.of(20, 0) < 1.8, "{even:?}");
    }

    #[test]
    fn every_corner_is_searched() {
        for (w, h) in [(1080.0, 1920.0), (1920.0, 1080.0), (1080.0, 1440.0)] {
            for corner in [(0.05, 0.05), (0.95, 0.05), (0.05, 0.95), (0.95, 0.95), (0.5, 0.5)] {
                let (x, y) = (corner.0 * w, corner.1 * h);
                let seen = (0..18).step_by(3).map(|t| searched(w, h, t));
                let inside = |s: Square| x >= s.left && y >= s.top && x <= s.left + s.side && y <= s.top + s.side;
                assert!(seen.into_iter().any(inside), "{w} {h} {corner:?}");
            }
        }
    }
}
