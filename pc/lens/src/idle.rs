//! What others see while Sidekick isn't running: a dark card with a small phone and a lens on it.
use crate::picture::Nv12;

/// Draws the card. It holds no words, because some programs mirror the picture.
pub fn card(width: u32, height: u32) -> Nv12 {
    let mut out = Nv12::new(width, height);
    let (w, h) = (width as usize, height as usize);
    let unit = h as f32 / 100.0;
    let at = |x: usize, y: usize| ((x as f32 + 0.5 - w as f32 / 2.0) / unit, (y as f32 + 0.5 - h as f32 / 2.0) / unit);
    for y in 0..h {
        for x in 0..w {
            let (dx, dy) = at(x, y);
            let glow = 30.0 * (1.0 - (dx * dx + dy * dy).sqrt() / 75.0).max(0.0);
            out.bytes[y * w + x] = (24.0 + glow + 150.0 * mark(dx, dy)) as u8;
        }
    }
    let tint = w * h;
    for y in 0..h / 2 {
        for x in 0..w / 2 {
            let (dx, dy) = at(x * 2, y * 2);
            let glow = (1.0 - (dx * dx + dy * dy).sqrt() / 75.0).max(0.0);
            let strength = 10.0 * glow + 22.0 * mark(dx, dy);
            out.bytes[tint + y * w + x * 2] = (134.0 + strength * 0.2) as u8;
            out.bytes[tint + y * w + x * 2 + 1] = (122.0 - strength) as u8;
        }
    }
    out
}

/// How much of the drawing covers this place, from 0 to 1. The unit is a hundredth of the picture's height.
fn mark(x: f32, y: f32) -> f32 {
    let line = |distance: f32| (1.0 - (distance.abs() - 0.7).max(0.0) * 2.0).clamp(0.0, 1.0);
    let (qx, qy) = (x.abs() - 9.0, y.abs() - 18.0);
    let outside = (qx.max(0.0).powi(2) + qy.max(0.0).powi(2)).sqrt() + qx.max(qy).min(0.0) - 4.0;
    let lens = (x * x + y * y).sqrt();
    let pupil = (1.0 - (lens - 1.8).max(0.0) * 2.0).clamp(0.0, 1.0);
    line(outside).max(line(lens - 6.5)).max(pupil)
}

#[cfg(test)]
mod tests {
    #[test]
    fn the_card_has_something_on_it() {
        let c = super::card(640, 360);
        assert!(c.bytes[180 * 640 + 320] > 150);
        assert!(c.bytes[5 * 640 + 5] < 40);
    }
}
