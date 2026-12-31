//! One picture from the phone, still lying the way its sensor lies in the phone.

/// Brightness first, then blue and red differences side by side at half the size, as video decoders give them.
#[derive(Clone, Copy)]
pub struct Frame<'a> {
    pub width: usize,
    pub height: usize,
    pub stride: usize,
    pub light: &'a [u8],
    pub tint: &'a [u8],
    /// Quarter turns clockwise that make it upright.
    pub turn: u8,
    pub colours: Colours,
}

/// Which numbers mean which colour. The video stream says so.
#[derive(Clone, Copy, Debug, PartialEq, Default)]
pub struct Colours {
    /// The rules of high definition television, rather than of the older one.
    pub hd: bool,
    /// Black is 0 and white is 255, rather than 16 and 235.
    pub full: bool,
}

impl Colours {
    fn rgb(self, y: f32, cb: f32, cr: f32) -> [f32; 3] {
        let (y, cb, cr) = if self.full {
            (y, cb - 128.0, cr - 128.0)
        } else {
            ((y - 16.0) * 1.1644, (cb - 128.0) * 1.1384, (cr - 128.0) * 1.1384)
        };
        if self.hd {
            [y + 1.5748 * cr, y - 0.1873 * cb - 0.4681 * cr, y + 1.8556 * cb]
        } else {
            [y + 1.402 * cr, y - 0.3441 * cb - 0.7141 * cr, y + 1.772 * cb]
        }
    }
}

impl Frame<'_> {
    /// Width and height once it's upright.
    pub fn upright(&self) -> (usize, usize) {
        if self.turn % 2 == 1 {
            (self.height, self.width)
        } else {
            (self.width, self.height)
        }
    }

    /// How dark it is, from 0 by day to 1 where a camera sees little but grain. A look at some of the pixels is enough.
    pub fn darkness(&self) -> f32 {
        let rows = (0..self.height).step_by(self.height.div_ceil(40));
        let some =
            rows.flat_map(|y| self.light[y * self.stride..][..self.width].iter().step_by(self.width.div_ceil(60)));
        let (sum, count) = some.fold((0usize, 0usize), |(sum, count), v| (sum + *v as usize, count + 1));
        let mean = sum as f32 / count.max(1) as f32 / 255.0;
        ((0.36 - mean) / 0.16).clamp(0.0, 1.0)
    }

    /// Draws the upright picture small into the given place of a red, green, blue and unused image.
    pub fn shrink(&self, out: &mut [u8], out_width: usize, inside: [usize; 4]) {
        let (w, h) = self.upright();
        self.shrink_part([0, 0, w, h], out, out_width, inside)
    }

    /// The same with only a part of the upright picture: left, top, width and height in pixels.
    pub fn shrink_part(&self, part: [usize; 4], out: &mut [u8], out_width: usize, inside: [usize; 4]) {
        let [left, top, width, height] = inside;
        let [from_left, from_top, w, h] = part;
        // A few samples spread over the area of each new pixel are enough here.
        const SPREAD: usize = 4;
        for y in 0..height {
            for x in 0..width {
                let (mut light, mut blue, mut red) = (0u32, 0u32, 0u32);
                for i in 0..SPREAD * SPREAD {
                    let fx = (x * SPREAD + i % SPREAD) * 2 + 1;
                    let fy = (y * SPREAD + i / SPREAD) * 2 + 1;
                    let ux = from_left + fx * w / (width * SPREAD * 2);
                    let uy = from_top + fy * h / (height * SPREAD * 2);
                    let (sx, sy) = match self.turn % 4 {
                        1 => (uy, self.height - 1 - ux),
                        2 => (self.width - 1 - ux, self.height - 1 - uy),
                        3 => (self.width - 1 - uy, ux),
                        _ => (ux, uy),
                    };
                    light += self.light[sy * self.stride + sx] as u32;
                    if i % 5 == 0 {
                        let at = sy / 2 * self.stride + sx / 2 * 2;
                        blue += self.tint[at] as u32;
                        red += self.tint[at + 1] as u32;
                    }
                }
                let many = (SPREAD * SPREAD) as f32;
                let few = many.sqrt();
                let rgb = self.colours.rgb(light as f32 / many, blue as f32 / few, red as f32 / few);
                let pixel = &mut out[((top + y) * out_width + left + x) * 4..][..4];
                for i in 0..3 {
                    pixel[i] = rgb[i].clamp(0.0, 255.0) as u8
                }
            }
        }
    }
}

/// A smaller copy of a picture, for PCs that have to draw without a graphics card.
#[derive(Default)]
pub struct Smaller {
    light: Vec<u8>,
    tint: Vec<u8>,
}

impl Smaller {
    /// Averages squares of pixels until the shorter side is about 360 lines.
    pub fn of<'a>(&'a mut self, f: &Frame<'a>) -> Frame<'a> {
        let by = (f.width.min(f.height) / 360).max(1);
        if by == 1 {
            return *f;
        }
        let (width, height) = (f.width / by / 2 * 2, f.height / by / 2 * 2);
        average(f.light, f.stride, [width, height], by, 1, &mut self.light);
        average(f.tint, f.stride, [width / 2, height / 2], by, 2, &mut self.tint);
        Frame { width, height, stride: width, light: &self.light, tint: &self.tint, ..*f }
    }
}

/// `each`: how many bytes stand side by side for one pixel.
fn average(from: &[u8], stride: usize, [width, height]: [usize; 2], by: usize, each: usize, to: &mut Vec<u8>) {
    to.clear();
    for y in 0..height {
        for i in 0..width * each {
            let left = i / each * by * each + i % each;
            let row = |r: usize| (0..by).map(move |c| from[(y * by + r) * stride + left + c * each] as usize);
            to.push(((0..by).flat_map(row).sum::<usize>() / (by * by)) as u8)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn turning_puts_each_corner_where_it_belongs() {
        // Bright in the sensor's top left corner only.
        let mut light = vec![20u8; 64 * 32];
        for y in 0..8 {
            light[y * 64..][..8].fill(250);
        }
        let tint = vec![128u8; 64 * 16];
        for (turn, corner) in [(0, (0, 0)), (1, (1, 0)), (2, (1, 1)), (3, (0, 1))] {
            let f = Frame {
                width: 64,
                height: 32,
                stride: 64,
                light: &light,
                tint: &tint,
                turn,
                colours: Colours { hd: true, full: true },
            };
            let (w, h) = f.upright();
            let mut out = vec![0; w * h / 16 * 4];
            f.shrink(&mut out, w / 4, [0, 0, w / 4, h / 4]);
            let at = |x: usize, y: usize| out[(y * (h / 4 - 1) * (w / 4) + x * (w / 4 - 1)) * 4];
            for (x, y) in [(0, 0), (1, 0), (0, 1), (1, 1)] {
                assert_eq!(at(x, y) > 200, (x, y) == corner, "turn {turn}, corner {x} {y}");
            }
        }
    }

    #[test]
    fn a_smaller_picture_keeps_its_place_and_colours() {
        let light: Vec<u8> = (0..1920 * 1080).map(|i| if i % 1920 < 960 { 40 } else { 200 }).collect();
        let tint: Vec<u8> = (0..1920 * 540).map(|i| if i % 2 == 0 { 90 } else { 150 }).collect();
        let f = Frame {
            width: 1920,
            height: 1080,
            stride: 1920,
            light: &light,
            tint: &tint,
            turn: 1,
            colours: Colours::default(),
        };
        let mut small = Smaller::default();
        let s = small.of(&f);
        assert_eq!((s.width, s.height, s.stride, s.turn), (640, 360, 640, 1));
        assert_eq!((s.light[0], s.light[639], s.light.len()), (40, 200, 640 * 360));
        assert_eq!((s.tint[0], s.tint[1], s.tint.len()), (90, 150, 640 * 180));
    }
}
