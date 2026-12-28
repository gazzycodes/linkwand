//! The finished picture, and the same smaller for the window and as a JPEG for the phone.
use anyhow::Result;

/// In the layout that camera programs use: brightness, then colour at half the size.
#[derive(Default, Clone)]
pub struct Out {
    pub width: u32,
    pub height: u32,
    pub bytes: Vec<u8>,
}

impl Out {
    /// The same picture with only every `by`th pixel each way, up to 4, each the mean of those around it.
    pub fn smaller(&self, by: u32) -> Out {
        let by = by.clamp(1, 4) as usize;
        if by == 1 {
            return self.clone();
        }
        let (w, h) = (self.width as usize, self.height as usize);
        let (width, height) = (w / by / 2 * 2, h / by / 2 * 2);
        let mut bytes = Vec::with_capacity(width * height * 3 / 2);
        let (light, tint) = self.bytes.split_at(w * h);
        shrink::<1>(light, w, by, (width, height), &mut bytes);
        shrink::<2>(tint, w, by, (width / 2, height / 2), &mut bytes);
        Out { width: width as u32, height: height as u32, bytes }
    }

    pub fn to_rgb(&self, width: u32) -> image::RgbImage {
        let step = (self.width as f32 / width as f32).max(1.0);
        let height = (self.height as f32 / step).round() as u32;
        let (w, h) = (self.width as usize, self.height as usize);
        // Two samples each way keep thin lines from breaking up.
        let spread = if step > 1.4 { 2 } else { 1 };
        image::RgbImage::from_fn((w as f32 / step).round() as u32, height, |x, y| {
            let mut light = 0;
            for i in 0..spread * spread {
                let shift = |n: u32| (n as f32 + 0.5) / spread as f32;
                let sx = ((x as f32 + shift(i % spread)) * step) as usize;
                let sy = ((y as f32 + shift(i / spread)) * step) as usize;
                light += self.bytes[sy.min(h - 1) * w + sx.min(w - 1)] as u32;
            }
            let light = (light as f32 / (spread * spread) as f32 - 16.0) * 1.1644;
            let (cx, cy) = (((x as f32 + 0.5) * step) as usize / 2, ((y as f32 + 0.5) * step) as usize / 2);
            let at = w * h + cy.min(h / 2 - 1) * w + cx.min(w / 2 - 1) * 2;
            let blue = (self.bytes[at] as f32 - 128.0) * 1.1384;
            let red = (self.bytes[at + 1] as f32 - 128.0) * 1.1384;
            let rgb = [light + 1.5748 * red, light - 0.1873 * blue - 0.4681 * red, light + 1.8556 * blue];
            image::Rgb(rgb.map(|v| v.clamp(0.0, 255.0) as u8))
        })
    }

    pub fn to_jpeg(&self, width: u32, quality: u8) -> Result<Vec<u8>> {
        let mut out = std::io::Cursor::new(vec![]);
        let small = self.to_rgb(width);
        small.write_with_encoder(image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, quality))?;
        Ok(out.into_inner())
    }
}

/// Appends the plane `from` in the smaller size. Each of its pixels has `N` values.
fn shrink<const N: usize>(from: &[u8], stride: usize, by: usize, size: (usize, usize), to: &mut Vec<u8>) {
    // With the number known beforehand it's several times as quick, and these are the ones that happen.
    match by {
        2 => shrink_by::<N, 2>(from, stride, size, to),
        3 => shrink_by::<N, 3>(from, stride, size, to),
        _ => shrink_by::<N, 4>(from, stride, size, to),
    }
}

fn shrink_by<const N: usize, const BY: usize>(from: &[u8], stride: usize, size: (usize, usize), to: &mut Vec<u8>) {
    let mut sums = vec![0u16; size.0 * N];
    for rows in from.chunks_exact(stride * BY).take(size.1) {
        sums.fill((BY * BY / 2) as u16);
        for row in rows.chunks_exact(stride) {
            for (sum, cell) in sums.chunks_exact_mut(N).zip(row.chunks_exact(BY * N)) {
                for i in 0..N {
                    for k in 0..BY {
                        sum[i] += cell[k * N + i] as u16
                    }
                }
            }
        }
        to.extend(sums.iter().map(|s| (s / (BY * BY) as u16) as u8))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_smaller_picture_keeps_its_colours_in_place() {
        // Dark on the left and bright on the right, blue above and red below.
        let (w, h) = (16, 8);
        let mut bytes: Vec<u8> = (0..w * h).map(|i| if i % w < w / 2 { 40 } else { 200 }).collect();
        bytes.extend((0..w * h / 4).flat_map(|i| if i / (w / 2) < h / 4 { [180, 100] } else { [90, 190] }));
        let out = Out { width: w as u32, height: h as u32, bytes };
        let small = out.smaller(2);
        assert_eq!((small.width, small.height, small.bytes.len()), (8, 4, 48));
        assert_eq!(small.bytes[..8], [40, 40, 40, 40, 200, 200, 200, 200]);
        assert_eq!(small.bytes[32..], [[180, 100].repeat(4), [90, 190].repeat(4)].concat());
        assert_eq!(out.smaller(1).bytes, out.bytes);
        let odd = Out { width: 1920, height: 1080, bytes: vec![7; 1920 * 1080 * 3 / 2] }.smaller(3);
        assert_eq!((odd.width, odd.height, odd.bytes.len()), (640, 360, 640 * 360 * 3 / 2));
    }

    #[test]
    #[ignore = "only says how long it takes"]
    fn time() {
        let out = Out { width: 1920, height: 1080, bytes: vec![7; 1920 * 1080 * 3 / 2] };
        let t = std::time::Instant::now();
        (0..50).for_each(|_| drop(std::hint::black_box(out.smaller(2))));
        println!("smaller takes {:.2} ms", t.elapsed().as_secs_f32() * 20.0)
    }
}
