//! Tells the person from the room, picture after picture, and says where the face is.
use crate::frame::Frame;
use crate::net::Net;
use anyhow::Result;

/// How much of each pixel is the person. The picture may fill only a part of it.
pub struct Mask {
    pub width: usize,
    pub height: usize,
    pub bytes: Vec<u8>,
    /// The picture at the same size, in red, green, blue and one unused byte.
    pub small: Vec<u8>,
    /// Where the upright picture lies in it, in pixels: left, top, width, height.
    pub inside: [usize; 4],
}

/// Where the face is in the upright picture, from 0 to 1, and how sure that is.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Face {
    pub x: f32,
    pub y: f32,
    /// The height of the head.
    pub size: f32,
    pub sure: f32,
}

pub struct Finder {
    wide: Net,
    square: Net,
    before: Vec<f32>,
    mask: Mask,
    face: Face,
}

impl Finder {
    pub fn new() -> Result<Finder> {
        let mask = Mask { width: 0, height: 0, bytes: vec![], small: vec![], inside: [0; 4] };
        Ok(Finder {
            wide: Net::load(include_bytes!("../models/wide.net"))?,
            square: Net::load(include_bytes!("../models/square.net"))?,
            before: vec![],
            mask,
            face: Face::default(),
        })
    }

    pub fn find(&mut self, frame: &Frame) -> (&Mask, Face) {
        let (w, h) = frame.upright();
        // One network knows pictures that are clearly wider than high, the other one all the rest.
        let net = if w * 2 > h * 3 { &mut self.wide } else { &mut self.square };
        let (nw, nh) = (net.width, net.height);
        let scale = (nw as f32 / w as f32).min(nh as f32 / h as f32);
        let iw = ((w as f32 * scale).round() as usize).clamp(1, nw);
        let ih = ((h as f32 * scale).round() as usize).clamp(1, nh);
        let inside = [(nw - iw) / 2, (nh - ih) / 2, iw, ih];
        let mask = &mut self.mask;
        let moved = (mask.width, mask.height, mask.inside) != (nw, nh, inside);
        (mask.width, mask.height, mask.inside) = (nw, nh, inside);
        mask.bytes.resize(nw * nh, 0);
        mask.small.clear();
        mask.small.resize(nw * nh * 4, 128);
        frame.shrink(&mut mask.small, nw, inside);
        for (to, from) in net.picture().chunks_exact_mut(3).zip(mask.small.chunks_exact(4)) {
            for i in 0..3 {
                to[i] = from[i] as f32 / 255.0
            }
        }
        let found = net.run();
        if moved || self.before.len() != found.len() {
            self.before = found.to_vec();
        }
        for ((old, new), byte) in self.before.iter_mut().zip(found).zip(&mut mask.bytes) {
            // Small changes are mostly trembling and come slowly. Large ones are movement and count at once.
            let change = (new - *old).abs();
            *old += (new - *old) * (0.3 + change * 1.4).min(1.0);
            *byte = (old.clamp(0.0, 1.0) * 255.0) as u8;
        }
        self.face = follow(self.face, face(mask));
        (&self.mask, self.face)
    }

    pub fn mask(&self) -> Option<&Mask> {
        (self.mask.width > 0).then_some(&self.mask)
    }

    pub fn forget(&mut self) {
        self.face = Face::default();
        self.before.clear()
    }
}

/// The new place, reached smoothly.
fn follow(old: Face, new: Option<Face>) -> Face {
    match new {
        None => Face { sure: (old.sure - 0.05).max(0.0), ..old },
        Some(new) if old.sure < 0.05 => Face { sure: 0.15, ..new },
        Some(new) => {
            let step = |a: f32, b: f32| a + (b - a) * 0.22;
            Face {
                x: step(old.x, new.x),
                y: step(old.y, new.y),
                size: step(old.size, new.size),
                sure: (old.sure + 0.08).min(1.0),
            }
        }
    }
}

/// The head is the top of the person: as high as it is wide, more or less.
fn face(mask: &Mask) -> Option<Face> {
    let [left, top, width, height] = mask.inside;
    let row = |y: usize| &mask.bytes[(top + y) * mask.width + left..][..width];
    let filled = |y: usize| row(y).iter().filter(|b| **b > 128).count();
    let least = (width / 40).max(3);
    let first = (0..height.saturating_sub(3)).find(|y| (0..3).all(|i| filled(y + i) >= least))?;
    let all: usize = (first..height).map(filled).sum();
    if all * 60 < width * height {
        return None;
    }
    // Grows down from the top until the part seen is as high as it is wide. Shoulders come later and are wider.
    let (mut sum, mut weight, mut widest, mut end) = (0usize, 0usize, 0usize, first);
    for y in first..height {
        let count = filled(y);
        widest = widest.max(count);
        let line = row(y).iter().enumerate().filter(|(_, b)| **b > 128);
        sum += line.map(|(x, _)| x).sum::<usize>();
        weight += count;
        end = y + 1;
        if end - first >= (widest * 5 / 4).min(height / 2) {
            break;
        }
    }
    let size = (end - first) as f32 / height as f32;
    Some(Face {
        x: (sum as f32 / weight.max(1) as f32 + 0.5) / width as f32,
        y: first as f32 / height as f32 + size * 0.5,
        size,
        sure: 1.0,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_head_on_shoulders() {
        let (width, height) = (256, 144);
        let mut bytes = vec![0; width * height];
        for y in 0..height {
            for x in 0..width {
                let head = ((x as f32 - 160.0) / 16.0).powi(2) + ((y as f32 - 50.0) / 20.0).powi(2) < 1.0;
                let body = y > 72 && x > 110 && x < 210;
                bytes[y * width + x] = if head || body { 255 } else { 0 };
            }
        }
        let mask = Mask { width, height, bytes, small: vec![], inside: [0, 0, width, height] };
        let f = face(&mask).unwrap();
        assert!((f.x - 160.0 / 256.0).abs() < 0.02 && (f.y - 50.0 / 144.0).abs() < 0.04, "{f:?}");
        assert!(f.size > 0.2 && f.size < 0.36, "{f:?}");
    }

    #[test]
    fn an_empty_room() {
        let mask = Mask { width: 256, height: 144, bytes: vec![0; 256 * 144], small: vec![], inside: [0, 0, 256, 144] };
        assert_eq!(face(&mask), None);
    }
}
