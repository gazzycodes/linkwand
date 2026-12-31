//! Tells the person from the room, picture after picture, and says where the face is.
use crate::face::{lift, FaceFinder};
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
    /// Where the picture lies in it, in pixels: left, top, width, height.
    pub inside: [usize; 4],
    /// Which part of the upright picture that is, from 0 to 1: left, top, width, height.
    pub part: [f32; 4],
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
    faces: FaceFinder,
    before: Vec<f32>,
    mask: Mask,
    face: Face,
    /// Only the network that takes half as long is used, on computers without a graphics card.
    quick: bool,
}

/// How much further than what is shown the network looks, so that it knows what it sees at the edges.
const ROOM: f32 = 0.12;

impl Finder {
    pub fn new(quick: bool) -> Result<Finder> {
        let mask = Mask { width: 0, height: 0, bytes: vec![], small: vec![], inside: [0; 4], part: [0.0; 4] };
        Ok(Finder {
            wide: Net::load(include_bytes!("../models/wide.net"))?,
            square: Net::load(include_bytes!("../models/square.net"))?,
            faces: FaceFinder::new()?,
            before: vec![],
            mask,
            face: Face::default(),
            quick,
        })
    }

    /// Only where the face is. That costs less than telling the person from the room.
    pub fn face(&mut self, frame: &Frame) -> Face {
        let known = (self.face.sure > 0.0).then_some(self.face);
        let hint = self.mask().and_then(head);
        self.face = follow(self.face, self.faces.find(frame, known, hint));
        self.face
    }

    /// `shown` is the part of the picture that can be seen, from 0 to 1: left, top, width, height. The finer the
    /// network sees that part, the better the edge.
    pub fn find(&mut self, frame: &Frame, shown: [f32; 4]) -> &Mask {
        let (w, h) = frame.upright();
        let part = part_for(self.mask.part, shown);
        let pixels = [part[0] * w as f32, part[1] * h as f32, part[2] * w as f32, part[3] * h as f32]
            .map(|v| v.round() as usize);
        let from = [pixels[0].min(w - 1), pixels[1].min(h - 1), pixels[2].clamp(1, w), pixels[3].clamp(1, h)];
        let from = [from[0], from[1], from[2].min(w - from[0]), from[3].min(h - from[1])];
        // One network knows pictures that are clearly wider than high, the other one all the rest.
        let net = if self.quick || from[2] * 2 > from[3] * 3 { &mut self.wide } else { &mut self.square };
        let (nw, nh) = (net.width, net.height);
        let scale = (nw as f32 / from[2] as f32).min(nh as f32 / from[3] as f32);
        let iw = ((from[2] as f32 * scale).round() as usize).clamp(1, nw);
        let ih = ((from[3] as f32 * scale).round() as usize).clamp(1, nh);
        let inside = [(nw - iw) / 2, (nh - ih) / 2, iw, ih];
        let mask = &mut self.mask;
        let old = (mask.width, mask.height, mask.inside, mask.part);
        let new = (nw, nh, inside, part);
        (mask.width, mask.height, mask.inside, mask.part) = new;
        mask.bytes.resize(nw * nh, 0);
        mask.small.clear();
        mask.small.resize(nw * nh * 4, 128);
        frame.shrink_part(from, &mut mask.small, nw, inside);
        let lift = lift(&mask.small, nw, inside);
        for (to, from) in net.picture().chunks_exact_mut(3).zip(mask.small.chunks_exact(4)) {
            for i in 0..3 {
                to[i] = lift.of(from[i], i)
            }
        }
        let found = net.run();
        if self.before.is_empty() {
            self.before = found.to_vec()
        } else if old != new {
            self.before = moved(&self.before, old, new)
        }
        for ((old, new), byte) in self.before.iter_mut().zip(found).zip(&mut mask.bytes) {
            // Small changes are mostly trembling and come slowly. Large ones are movement and count at once.
            let change = (new - *old).abs();
            *old += (new - *old) * (0.3 + change * 1.4).min(1.0);
            *byte = (old.clamp(0.0, 1.0) * 255.0) as u8;
        }
        if self.face.sure > 0.5 {
            keep_face(mask, self.face)
        }
        &self.mask
    }

    pub fn mask(&self) -> Option<&Mask> {
        (self.mask.width > 0).then_some(&self.mask)
    }

    pub fn forget(&mut self) {
        self.face = Face::default();
        self.before.clear();
        self.mask.part = [0.0; 4]
    }
}

/// Where a face was found there is a person, whatever the outline says. So no hole ever opens in it.
fn keep_face(mask: &mut Mask, f: Face) {
    let [left, top, width, height] = mask.inside.map(|v| v as f32);
    let place = |v: f32, axis: usize, low: f32, size: f32| (v - mask.part[axis]) / mask.part[axis + 2] * size + low;
    let (cx, cy) = (place(f.x, 0, left, width), place(f.y + f.size * 0.06, 1, top, height));
    // The mask has the same scale both ways, so the height serves for both.
    let each = f.size / mask.part[3] * height;
    let (rx, ry) = (each * 0.27, each * 0.38);
    for y in (cy - ry).max(0.0) as usize..((cy + ry).max(0.0) as usize).min(mask.height) {
        for x in (cx - rx).max(0.0) as usize..((cx + rx).max(0.0) as usize).min(mask.width) {
            let far = ((x as f32 + 0.5 - cx) / rx).powi(2) + ((y as f32 + 0.5 - cy) / ry).powi(2);
            let byte = &mut mask.bytes[y * mask.width + x];
            *byte = (*byte).max(((1.0 - far) * 3.0).clamp(0.0, 1.0).mul_add(255.0, 0.0) as u8)
        }
    }
}

/// The part to look at for what is shown. It stays as long as it still fits, because each change costs a little calm.
fn part_for(now: [f32; 4], shown: [f32; 4]) -> [f32; 4] {
    let cut = |low: f32, size: f32, more: f32| {
        let (a, b) = ((low - size * more).clamp(0.0, 0.99), (low + size * (1.0 + more)).clamp(0.0, 1.0));
        (a, (b - a).max(0.01))
    };
    let ((left, width), (top, height)) = (cut(shown[0], shown[2], ROOM), cut(shown[1], shown[3], ROOM));
    let ((l, w), (t, h)) = (cut(shown[0], shown[2], 0.02), cut(shown[1], shown[3], 0.02));
    let holds = now[0] <= l + 0.001
        && now[1] <= t + 0.001
        && now[0] + now[2] >= l + w - 0.001
        && now[1] + now[3] >= t + h - 0.001;
    if holds && now[2] * now[3] < width * height * 1.35 {
        return now;
    }
    [left, top, width, height]
}

type Laid = (usize, usize, [usize; 4], [f32; 4]);

/// What was found before, laid out for another part of the picture.
fn moved(before: &[f32], old: Laid, new: Laid) -> Vec<f32> {
    let (nw, nh, inside, part) = new;
    let (ow, oh, was, had) = old;
    let along = |i: usize, axis: usize, most: usize| {
        let at = (i as f32 + 0.5 - inside[axis] as f32) / inside[axis + 2] as f32 * part[axis + 2] + part[axis];
        let there = (at - had[axis]) / had[axis + 2] * was[axis + 2] as f32 + was[axis] as f32;
        (there.max(0.0) as usize).min(most - 1)
    };
    (0..nw * nh).map(|i| before[along(i / nw, 1, oh) * ow + along(i % nw, 0, ow)]).collect()
}

/// The new place. Trembling is smoothed away, and a real movement counts almost at once.
fn follow(old: Face, new: Option<Face>) -> Face {
    let Some(new) = new else { return Face { sure: (old.sure - 0.04).max(0.0), ..old } };
    if old.sure < 0.05 {
        return Face { sure: 0.35, ..new };
    }
    let step = |a: f32, b: f32, least: f32| {
        let far = (b - a).abs() / old.size.max(0.02);
        a + (b - a) * (least + far * 3.0).min(0.85)
    };
    Face {
        x: step(old.x, new.x, 0.25),
        y: step(old.y, new.y, 0.25),
        size: step(old.size, new.size, 0.12),
        sure: (old.sure + 0.1).min(1.0),
    }
}

/// A guess from the outline alone. The head is the top of the person: as high as it is wide, more or less.
fn head(mask: &Mask) -> Option<Face> {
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
    let (x, y) = ((sum as f32 / weight.max(1) as f32 + 0.5) / width as f32, first as f32 / height as f32 + size * 0.5);
    let part = mask.part;
    Some(Face { x: part[0] + x * part[2], y: part[1] + y * part[3], size: size * part[3], sure: 1.0 })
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
        let mask =
            Mask { width, height, bytes, small: vec![], inside: [0, 0, width, height], part: [0.0, 0.0, 1.0, 1.0] };
        let f = head(&mask).unwrap();
        assert!((f.x - 160.0 / 256.0).abs() < 0.02 && (f.y - 50.0 / 144.0).abs() < 0.04, "{f:?}");
        assert!(f.size > 0.2 && f.size < 0.36, "{f:?}");
    }

    #[test]
    fn an_empty_room() {
        let mask = Mask {
            width: 256,
            height: 144,
            bytes: vec![0; 256 * 144],
            small: vec![],
            inside: [0, 0, 256, 144],
            part: [0.0, 0.0, 1.0, 1.0],
        };
        assert_eq!(head(&mask), None);
    }

    #[test]
    fn the_part_looked_at_stays_while_it_fits() {
        let all = part_for([0.0; 4], [0.0, 0.0, 1.0, 1.0]);
        assert_eq!(all, [0.0, 0.0, 1.0, 1.0]);
        let first = part_for(all, [0.3, 0.3, 0.4, 0.4]);
        assert!(first[2] < 0.55 && first[0] < 0.3 && first[0] + first[2] > 0.7, "{first:?}");
        assert_eq!(part_for(first, [0.31, 0.29, 0.4, 0.4]), first);
        let away = part_for(first, [0.5, 0.3, 0.4, 0.4]);
        assert!(away[0] + away[2] >= 0.9, "{away:?}");
    }

    #[test]
    fn what_was_found_moves_along_with_the_part() {
        let old: Laid = (100, 100, [0, 0, 100, 100], [0.0, 0.0, 1.0, 1.0]);
        let new: Laid = (100, 100, [0, 0, 100, 100], [0.5, 0.0, 0.5, 1.0]);
        let before: Vec<f32> = (0..10000).map(|i| if i % 100 >= 75 { 1.0 } else { 0.0 }).collect();
        let after = moved(&before, old, new);
        assert_eq!((after[5020], after[5070]), (0.0, 1.0));
    }

    #[test]
    fn a_still_face_stays_and_a_moving_one_is_there_soon() {
        let still = Face { x: 0.5, y: 0.4, size: 0.3, sure: 1.0 };
        let tremble = follow(still, Some(Face { x: 0.503, ..still }));
        assert!((tremble.x - 0.5) < 0.0012, "{tremble:?}");
        let mut f = still;
        for _ in 0..3 {
            f = follow(f, Some(Face { x: 0.7, ..still }));
        }
        assert!((f.x - 0.7).abs() < 0.02, "{f:?}");
        let gone = follow(f, None);
        assert!(gone.x == f.x && gone.sure < f.sure);
    }
}
