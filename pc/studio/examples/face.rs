//! `face [picture]`: where the face is found, in a picture or in the drawn person, and how long that takes.
use linkwand_studio::face::FaceFinder;
use linkwand_studio::figure::{Figure, Stance};
use linkwand_studio::frame::{Colours, Frame};
use linkwand_studio::person::Face;

fn main() -> anyhow::Result<()> {
    let mut finder = FaceFinder::new()?;
    for path in std::env::args().skip(1) {
        let p = image::open(&path)?.to_rgb8();
        let (w, h) = (p.width() as usize / 2 * 2, p.height() as usize / 2 * 2);
        let mut light = vec![0; w * h];
        let mut tint = vec![0; w * h / 2];
        for (x, y, c) in p.enumerate_pixels().filter(|(x, y, _)| (*x as usize) < w && (*y as usize) < h) {
            let (x, y) = (x as usize, y as usize);
            let [r, g, b] = [c[0], c[1], c[2]].map(|v| v as f32);
            let l = 0.2126 * r + 0.7152 * g + 0.0722 * b;
            light[y * w + x] = l as u8;
            if x % 2 == 0 && y % 2 == 0 {
                tint[y / 2 * w + x] = (128.0 + (b - l) / 1.8556) as u8;
                tint[y / 2 * w + x + 1] = (128.0 + (r - l) / 1.5748) as u8;
            }
        }
        let f = Frame {
            width: w,
            height: h,
            stride: w,
            light: &light,
            tint: &tint,
            turn: 0,
            colours: Colours { hd: true, full: true },
        };
        let first = finder.find(&f, None, None);
        println!("{path} {w}x{h}: {first:?}, then {:?}", finder.find(&f, first, None));
    }
    let base = Stance::default();
    let up = Stance { size: 0.24, y: 0.4, ..base };
    let all = [
        ("wide", 1280, 720, base),
        ("upright", 720, 1280, up),
        ("upright, far", 720, 1280, Stance { size: 0.09, ..up }),
        ("upright, near", 720, 1280, Stance { size: 0.45, y: 0.45, ..up }),
        ("upright, corner", 720, 1280, Stance { x: 0.25, y: 0.2, ..up }),
        ("tall hair", 720, 1280, Stance { tall_hair: true, ..up }),
        ("chair", 720, 1280, Stance { chair: true, ..up }),
        ("dim", 720, 1280, Stance { dim: true, ..up }),
        ("dim and wide", 1280, 720, Stance { dim: true, ..base }),
        ("nobody", 720, 1280, Stance { nobody: true, ..up }),
    ];
    for (name, w, h, stance) in all {
        let figure = Figure::posed(w, h, stance);
        let mut known = None;
        let began = std::time::Instant::now();
        let mut first = 0;
        for i in 1..=20 {
            known =
                finder.find(&figure.frame(), known, Some(Face { sure: 1.0, size: stance.size * 1.2, ..figure.face }));
            if known.is_some() && first == 0 {
                first = i
            }
        }
        let each = began.elapsed().as_secs_f32() * 50.0;
        println!(
            "{name}: {:.2} {:.2} {:.2}, found at picture {first}: {known:.2?}, {each:.1} ms each",
            stance.x, stance.y, stance.size
        );
    }
    Ok(())
}
