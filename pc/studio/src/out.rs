//! The finished picture, and the same as a small JPEG for the window.
use anyhow::Result;

/// In the layout that camera programs use: brightness, then colour at half the size.
#[derive(Default, Clone)]
pub struct Out {
    pub width: u32,
    pub height: u32,
    pub bytes: Vec<u8>,
}

impl Out {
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
