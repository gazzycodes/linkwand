//! `looks <picture or "figure"> <folder> [look]`: every ready made look on one picture, and how long each takes.
//! `looks speed <folder>`: only how long, on the drawn person, in both sizes.
use linkwand_studio::figure::Figure;
use linkwand_studio::frame::{Colours, Frame};
use linkwand_studio::look::{ready_made, Scene, Settings};
use linkwand_studio::out::Out;
use linkwand_studio::studio::{Source, Studio};
use std::path::Path;

fn main() -> anyhow::Result<()> {
    let args: Vec<String> = std::env::args().collect();
    let folder = Path::new(&args[2]);
    let only = args.get(3);
    std::fs::create_dir_all(folder)?;
    if args[1] == "figure" {
        return figure(folder);
    }
    if args[1] == "speed" {
        return speed(folder);
    }
    let picture = image::open(&args[1])?.to_rgb8();
    let (w, h) = (picture.width() as usize / 2 * 2, picture.height() as usize / 2 * 2);
    let (light, tint) = planes(&picture, w, h);
    let frame = Frame {
        width: w,
        height: h,
        stride: w,
        light: &light,
        tint: &tint,
        turn: 0,
        colours: Colours { hd: true, full: false },
    };
    let began = std::time::Instant::now();
    let mut studio = Studio::new(folder, Settings::default(), false)?;
    studio.patient();
    println!("{}, ready after {} ms", studio.card(), began.elapsed().as_millis());
    let mut out = Out::default();
    for named in ready_made() {
        if only.is_some_and(|o| *o != named.id) {
            continue;
        }
        studio.set(Settings { look: named.look, lines: 720, ..Default::default() });
        studio.go(Scene::Face);
        for _ in 0..12 {
            studio.picture(Source::Camera(&frame), &mut out)?;
        }
        std::thread::sleep(std::time::Duration::from_millis(620));
        studio.picture(Source::Camera(&frame), &mut out)?;
        println!("{:10} find {:.1} ms, draw {:.1} ms", named.id, studio.took.find, studio.took.draw);
        save(&out, &folder.join(format!("{}.jpg", named.id)))?;
    }
    if only.is_none() {
        for kind in ["hearts", "confetti", "stars", "fireworks"] {
            studio.react(kind);
            std::thread::sleep(std::time::Duration::from_millis(1300));
            studio.picture(Source::Camera(&frame), &mut out)?;
            save(&out, &folder.join(format!("react-{kind}.jpg")))?;
        }
        studio.go(Scene::Away);
        std::thread::sleep(std::time::Duration::from_millis(330));
        studio.picture(Source::Nothing, &mut out)?;
        save(&out, &folder.join("sweep.jpg"))?;
    }
    Ok(())
}

fn planes(picture: &image::RgbImage, w: usize, h: usize) -> (Vec<u8>, Vec<u8>) {
    let at = |x: usize, y: usize| picture.get_pixel(x as u32, y as u32).0.map(|v| v as f32 / 255.0);
    let bright = |c: [f32; 3]| 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    let light = (0..w * h).map(|i| (16.5 + 219.0 * bright(at(i % w, i / w))) as u8).collect();
    let tint = (0..w * h / 4).flat_map(|i| {
        let c = at(i % (w / 2) * 2, i / (w / 2) * 2);
        let y = bright(c);
        [(128.5 + 224.0 * (c[2] - y) / 1.8556) as u8, (128.5 + 224.0 * (c[0] - y) / 1.5748) as u8]
    });
    (light, tint.collect())
}

fn save(out: &Out, to: &Path) -> anyhow::Result<()> {
    Ok(out.to_rgb(out.width).save(to)?)
}

/// The same on the drawn person, small, the way the window shows them before a camera is on.
fn figure(folder: &Path) -> anyhow::Result<()> {
    let figure = Figure::new(1280, 720);
    let mut studio = Studio::new(folder, Settings::default(), false)?;
    studio.patient();
    let mut out = Out::default();
    studio.pose(Some(&figure));
    for named in ready_made() {
        studio.sample(&named.look, 0, 1);
        studio.sheet(&mut out)?;
        save(&out, &folder.join(format!("{}.jpg", named.id)))?;
    }
    // Once more as large as programs get it, which takes other parts of the drawing.
    studio.go(Scene::Face);
    std::thread::sleep(std::time::Duration::from_millis(900));
    for named in ready_made() {
        studio.set(Settings { look: named.look, lines: 1080, ..Default::default() });
        for _ in 0..2 {
            studio.picture(Source::Drawn(&figure), &mut out)?;
        }
        save(&out, &folder.join(format!("large-{}.jpg", named.id)))?;
        println!("  ok    {}, {:.0} ms", named.id, studio.took.draw);
    }
    Ok(())
}

fn speed(folder: &Path) -> anyhow::Result<()> {
    let figure = Figure::new(1920, 1080);
    let mut out = Out::default();
    let mut studio = Studio::new(folder, Settings::default(), false)?;
    studio.patient();
    println!("{}", studio.card());
    studio.go(Scene::Face);
    for named in ready_made() {
        let times = [1080, 720].map(|lines| {
            studio.set(Settings { look: named.look.clone(), lines, ..Default::default() });
            let _ = studio.picture(Source::Drawn(&figure), &mut out);
            let began = std::time::Instant::now();
            let went = (0..5).filter(|_| studio.picture(Source::Drawn(&figure), &mut out).is_ok()).count();
            format!("{:.0} ms ({went} of 5)", began.elapsed().as_secs_f32() * 200.0)
        });
        println!("{:10} 1080: {}, 720: {}", named.id, times[0], times[1])
    }
    Ok(())
}
