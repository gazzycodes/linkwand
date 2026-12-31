//! A drawn person in a drawn room. Looks are shown on it while no camera is on, and tests and pictures use it too, so
//! nobody's face is needed for them.
use crate::frame::{Colours, Frame};
use crate::person::{Face, Mask};

pub struct Figure {
    pub width: usize,
    pub height: usize,
    light: Vec<u8>,
    tint: Vec<u8>,
    pub mask: Mask,
    pub face: Face,
}

type Colour = [f32; 3];

/// Where the drawn person is, and what makes them harder to find.
#[derive(Clone, Copy, Debug)]
pub struct Stance {
    /// The middle of the head, from 0 to 1 in the picture.
    pub x: f32,
    pub y: f32,
    /// The height of the head, as a part of the picture's height.
    pub size: f32,
    pub tall_hair: bool,
    /// A high chair stands behind them.
    pub chair: bool,
    /// Late in the evening, with a blue lamp.
    pub dim: bool,
    /// Another number is another moment, with other grain.
    pub moment: u32,
    pub nobody: bool,
}

impl Default for Stance {
    fn default() -> Stance {
        Stance { x: 0.5, y: 0.36, size: 0.36, tall_hair: false, chair: false, dim: false, moment: 0, nobody: false }
    }
}

impl Stance {
    /// From a place in the picture to the place in the drawing of the person.
    fn own(&self, x: f32, y: f32, shape: f32) -> (f32, f32) {
        let k = 0.36 / self.size;
        (0.89 + (x - self.x) * shape * k, 0.36 + (y - self.y) * k)
    }

    fn person(&self, x: f32, y: f32) -> (Colour, f32) {
        let (c, all) = person(x, y);
        if !self.tall_hair {
            return (c, all);
        }
        let hair = cover(ellipse(x, y, 0.89, 0.16, 0.12, 0.13)) * (1.0 - all);
        (mix(c, [0.16, 0.1, 0.1], hair), all.max(hair))
    }

    /// The light of the evening, with the grain that a camera has then.
    fn lit(&self, c: Colour, x: f32, y: f32) -> Colour {
        if !self.dim {
            return c;
        }
        // Coarse, because the phone's own smoothing and the compression leave blotches rather than dots.
        let (gx, gy) = ((x * 260.0) as u32, (y * 260.0) as u32);
        let mut n =
            gx.wrapping_mul(374_761_393) ^ gy.wrapping_mul(668_265_263) ^ self.moment.wrapping_mul(2_246_822_519);
        n = (n ^ n >> 13).wrapping_mul(1_274_126_177);
        let grain = ((n ^ n >> 16) & 1023) as f32 / 1023.0 * 0.07;
        [c[0] * 0.16 + grain, c[1] * 0.21 + grain, c[2] * 0.42 + grain]
    }
}

fn mix(a: Colour, b: Colour, k: f32) -> Colour {
    let k = k.clamp(0.0, 1.0);
    std::array::from_fn(|i| a[i] + (b[i] - a[i]) * k)
}

fn ellipse(x: f32, y: f32, cx: f32, cy: f32, rx: f32, ry: f32) -> f32 {
    let (dx, dy) = ((x - cx) / rx, (y - cy) / ry);
    ((dx * dx + dy * dy).sqrt() - 1.0) * rx.min(ry)
}

fn block(x: f32, y: f32, left: f32, top: f32, right: f32, bottom: f32, round: f32) -> f32 {
    let qx = (x - (left + right) / 2.0).abs() - (right - left) / 2.0 + round;
    let qy = (y - (top + bottom) / 2.0).abs() - (bottom - top) / 2.0 + round;
    (qx.max(0.0).powi(2) + qy.max(0.0).powi(2)).sqrt() + qx.max(qy).min(0.0) - round
}

/// 1 inside, 0 outside, soft over about a pixel.
fn cover(distance: f32) -> f32 {
    (0.5 - distance / 0.004).clamp(0.0, 1.0)
}

/// A wall with a window, a lamp, a shelf and a plant. x goes from 0 to 1.78, y from 0 to 1.
fn room(x: f32, y: f32) -> Colour {
    let glow = (-((x - 1.45).powi(2) + (y - 0.32).powi(2)) * 5.0).exp();
    let mut c = mix([0.55, 0.47, 0.42], [0.36, 0.3, 0.3], y);
    c = mix(c, [1.0, 0.8, 0.52], glow * 0.55);
    let pane = block(x, y, 0.1, 0.1, 0.5, 0.62, 0.012);
    let sky = mix([0.55, 0.75, 0.95], [0.97, 0.86, 0.75], (y - 0.1) / 0.5);
    c = mix(c, [0.93, 0.9, 0.86], cover(pane - 0.016));
    c = mix(c, sky, cover(pane));
    c = mix(c, [0.93, 0.9, 0.86], cover((x - 0.3).abs() - 0.007) * cover(pane));
    c = mix(c, [0.93, 0.9, 0.86], cover((y - 0.36).abs() - 0.007) * cover(pane));
    // Shelf and books.
    c = mix(c, [0.3, 0.2, 0.16], cover(block(x, y, 1.18, 0.58, 1.7, 0.6, 0.002)));
    let books =
        [([0.8, 0.35, 0.3], 0.13), ([0.25, 0.45, 0.6], 0.16), ([0.9, 0.75, 0.4], 0.12), ([0.35, 0.55, 0.45], 0.15)];
    for (i, (tint, tall)) in books.iter().cycle().take(7).enumerate() {
        let left = 1.21 + i as f32 * 0.036;
        c = mix(c, *tint, cover(block(x, y, left, 0.58 - tall, left + 0.03, 0.58, 0.003)));
    }
    // A lamp on the shelf.
    c = mix(c, [0.25, 0.2, 0.2], cover(block(x, y, 1.575, 0.42, 1.585, 0.58, 0.002)));
    let shade = block(x, y, 1.5 - (y - 0.36) * 0.25, 0.27, 1.66 + (y - 0.36) * 0.25, 0.43, 0.01);
    c = mix(c, mix([1.0, 0.93, 0.75], [1.0, 0.8, 0.5], (y - 0.27) * 6.0), cover(shade));
    // A plant under the window.
    for i in 0..9 {
        let turn = (i as f32 - 4.0) * 0.34;
        let (dx, dy) = (x - 0.2, y - 0.86);
        let (u, v) = (dx * turn.cos() + dy * turn.sin(), -dx * turn.sin() + dy * turn.cos());
        let leaf = ellipse(u, v, 0.0, -0.13, 0.024, 0.12);
        c = mix(c, mix([0.16, 0.4, 0.28], [0.32, 0.6, 0.38], i as f32 / 8.0), cover(leaf));
    }
    mix(c, [0.86, 0.82, 0.78], cover(block(x, y, 0.13, 0.84, 0.27, 1.1, 0.02)))
}

/// The person: the colour here, and how much of this place it covers.
fn person(x: f32, y: f32) -> (Colour, f32) {
    let x = x - 0.89;
    let side = 0.5 + x * 2.4;
    let (skin, dark) = ([0.8, 0.58, 0.45], [0.55, 0.36, 0.28]);
    let (hair, shine) = ([0.13, 0.09, 0.1], [0.3, 0.21, 0.2]);
    let (cloth, fold) = ([0.13, 0.46, 0.5], [0.07, 0.27, 0.33]);
    let mut c = [0.0; 3];
    let mut all = 0.0f32;
    let mut put = |colour: Colour, distance: f32| {
        let k = cover(distance);
        c = mix(c, colour, if all <= 0.0 { 1.0 } else { k });
        all = all.max(k)
    };
    // Hair behind, then shoulders, neck, face, hair in front.
    put(mix(hair, shine, side - 0.45), ellipse(x, y, 0.0, 0.36, 0.158, 0.19));
    let slope = 0.635 + (x.abs() * 1.9).powi(2) * 0.42;
    let body = (slope - y).max(x.abs() - 0.42);
    put(mix(cloth, fold, (x.abs() * 1.5 + (y - 0.65)) + (x * 40.0).sin() * 0.03), body);
    put(mix(skin, dark, 0.5 + (0.6 - y) * 3.0), block(x, y, -0.056, 0.48, 0.056, 0.68, 0.03));
    put(mix(cloth, fold, 0.35), ellipse(x, y, 0.0, 0.665, 0.105, 0.045).abs() - 0.012);
    put(mix(skin, dark, (0.62 - side) * 0.75), ellipse(x, y, 0.0, 0.385, 0.114, 0.158));
    for ear in [-0.114, 0.114] {
        put(mix(skin, dark, 0.35), ellipse(x, y, ear, 0.4, 0.018, 0.034));
    }
    let fringe = ellipse(x, y, 0.035, 0.235, 0.15, 0.088).max(-ellipse(x, y, 0.09, 0.36, 0.13, 0.1));
    put(mix(hair, shine, side - 0.35 + (x * 90.0).sin() * 0.05), fringe);
    for eye in [-0.044, 0.044] {
        put([0.97, 0.95, 0.93], ellipse(x, y, eye, 0.385, 0.018, 0.0105));
        put([0.2, 0.13, 0.1], ellipse(x, y, eye + 0.002, 0.385, 0.0085, 0.0095));
        put([1.0; 3], ellipse(x, y, eye + 0.005, 0.381, 0.0026, 0.0026));
        let brow = (y - 0.35 - (x - eye).powi(2) * 6.0).abs() - 0.0045;
        put(hair, brow.max((x - eye).abs() - 0.024));
    }
    put(mix(skin, dark, 0.5), ellipse(x, y, 0.004, 0.435, 0.011, 0.007));
    let smile = (y - 0.476 + x * x * 7.0).abs() - 0.0042;
    put([0.62, 0.27, 0.27], smile.max(x.abs() - 0.034));
    (c, all)
}

/// The picture as a camera program wants it: brightness, then the two colour differences side by side at half the size.
fn planes(width: usize, height: usize, seen: impl Fn(f32, f32) -> Colour) -> (Vec<u8>, Vec<u8>) {
    let (mut light, mut tint) = (vec![0; width * height], vec![0; width * height / 2]);
    for y in 0..height {
        for x in 0..width {
            let c = seen((x as f32 + 0.5) / width as f32, (y as f32 + 0.5) / height as f32);
            let bright = 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
            light[y * width + x] = (bright.clamp(0.0, 1.0) * 255.0) as u8;
            if x % 2 == 0 && y % 2 == 0 {
                let at = y / 2 * width + x;
                tint[at] = (128.0 + 255.0 * (c[2] - bright) / 1.8556).clamp(0.0, 255.0) as u8;
                tint[at + 1] = (128.0 + 255.0 * (c[0] - bright) / 1.5748).clamp(0.0, 255.0) as u8;
            }
        }
    }
    (light, tint)
}

impl Figure {
    pub fn new(width: usize, height: usize) -> Figure {
        Figure::posed(width, height, Stance::default())
    }

    pub fn posed(width: usize, height: usize, stance: Stance) -> Figure {
        let shape = width as f32 / height as f32;
        let person = |x: f32, y: f32| match stance.nobody {
            true => ([0.0; 3], 0.0),
            false => {
                let (x, y) = stance.own(x, y, shape);
                stance.person(x, y)
            }
        };
        let seen = |x: f32, y: f32| {
            let mut c = room(0.89 + (x - 0.5) * shape, y);
            if stance.chair {
                let (px, py) = stance.own(x, y, shape);
                c = mix(c, [0.1, 0.1, 0.12], cover(block(px, py, 0.67, 0.2, 1.11, 1.4, 0.08)))
            }
            let (p, k) = person(x, y);
            stance.lit(mix(c, p, k), x, y)
        };
        let (light, tint) = planes(width, height, seen);
        let (mw, mh) = if width > height { (256, 144) } else { (144, 256) };
        let (mut bytes, mut small) = (vec![], vec![]);
        for i in 0..mw * mh {
            let (x, y) = ((i % mw) as f32 + 0.5, (i / mw) as f32 + 0.5);
            let (x, y) = (x / mw as f32, y / mh as f32);
            bytes.push((person(x, y).1 * 255.0) as u8);
            small.extend(seen(x, y).map(|v| (v.clamp(0.0, 1.0) * 255.0) as u8));
            small.push(255);
        }
        let mask = Mask { width: mw, height: mh, bytes, small, inside: [0, 0, mw, mh], part: [0.0, 0.0, 1.0, 1.0] };
        let sure = if stance.nobody { 0.0 } else { 1.0 };
        let face = Face { x: stance.x, y: stance.y, size: stance.size, sure };
        Figure { width, height, light, tint, mask, face }
    }

    /// How much of this place in the picture the person covers.
    pub fn covers(stance: &Stance, x: f32, y: f32, shape: f32) -> f32 {
        let (x, y) = stance.own(x, y, shape);
        stance.person(x, y).1
    }

    pub fn frame(&self) -> Frame<'_> {
        let colours = Colours { hd: true, full: true };
        let (light, tint) = (&self.light, &self.tint);
        Frame { width: self.width, height: self.height, stride: self.width, light, tint, turn: 0, colours }
    }
}
