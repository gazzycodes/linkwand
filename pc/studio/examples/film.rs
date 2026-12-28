//! `film <file>`: three seconds of the drawn person, who sways a little, as raw pictures for a video encoder. Along the
//! top each picture carries its own number as black and white blocks, so tests can tell how old it is at the other end.
use sidekick_studio::figure::Figure;
use std::io::Write;

const PICTURES: usize = 90;
const BLOCKS: usize = 40;

fn main() -> anyhow::Result<()> {
    let to = std::env::args().nth(1).expect("a file to write");
    let mut out = std::io::BufWriter::new(std::fs::File::create(to)?);
    let (w, h) = (1920, 1080);
    let figure = Figure::new(w, h);
    let frame = figure.frame();
    for number in 0..PICTURES {
        let turn = number as f32 / PICTURES as f32 * std::f32::consts::TAU;
        let sway = (turn.sin() * 20.0).round() as i32 * 2;
        let from = |x: usize| (x as i32 + sway).clamp(0, w as i32 - 2) as usize;
        let mut light: Vec<u8> = (0..w * h).map(|i| frame.light[i / w * w + from(i % w)]).collect();
        for (i, v) in light[..w * h / 12].iter_mut().enumerate() {
            let bit = i % w * BLOCKS / w;
            *v = if bit < 32 && number >> bit & 1 == 1 { 235 } else { 16 }
        }
        out.write_all(&light)?;
        for part in 0..2 {
            let plane = (0..w * h / 4).map(|i| {
                let (x, y) = (i % (w / 2), i / (w / 2));
                if y < h / 24 {
                    128
                } else {
                    frame.tint[y * w + from(x * 2) / 2 * 2 + part]
                }
            });
            out.write_all(&plane.collect::<Vec<u8>>())?;
        }
    }
    Ok(())
}
