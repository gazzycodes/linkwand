//! `follow <folder>`: a drawn person moves in front of a camera that stands upright or lies on its side. Measured is
//! where the head lands on the way out, which way the picture goes, and how long it trails. Pictures go to the folder.
//! The head is looked for in the finished picture itself, so nothing here believes what the studio says of itself.
use linkwand_studio::face::FaceFinder;
use linkwand_studio::figure::{Figure, Stance};
use linkwand_studio::frame::{Colours, Frame};
use linkwand_studio::look::{ready_made, Framing, Scene, Settings};
use linkwand_studio::out::Out;
use linkwand_studio::person::Face;
use linkwand_studio::studio::{Source, Studio};
use std::path::Path;

const EACH: f32 = 1.0 / 30.0;

struct Room {
    studio: Studio,
    judge: FaceFinder,
    out: Out,
    size: (usize, usize),
    failed: usize,
}

impl Room {
    fn new(folder: &Path, size: (usize, usize), look: &str, framing: Framing) -> anyhow::Result<Room> {
        let look = ready_made().into_iter().find(|n| n.id == look).unwrap().look;
        let mut studio = Studio::new(folder, Settings { look, framing, lines: 720, ..Default::default() }, false)?;
        studio.patient();
        studio.paced(EACH);
        studio.go(Scene::Face);
        Ok(Room { studio, judge: FaceFinder::new()?, out: Out::default(), size, failed: 0 })
    }

    fn show(&mut self, s: Stance) -> anyhow::Result<()> {
        let figure = Figure::posed(self.size.0, self.size.1, s);
        self.studio.picture(Source::Camera(&figure.frame()), &mut self.out)
    }

    /// The same picture for so many seconds.
    fn stay(&mut self, s: Stance, seconds: f32) -> anyhow::Result<()> {
        let figure = Figure::posed(self.size.0, self.size.1, s);
        for _ in 0..(seconds / EACH) as usize {
            self.studio.picture(Source::Camera(&figure.frame()), &mut self.out)?
        }
        Ok(())
    }

    /// Where the head is in the finished picture.
    fn head(&mut self) -> Option<Face> {
        let (w, h) = (self.out.width as usize, self.out.height as usize);
        let (light, tint) = self.out.bytes.split_at(w * h);
        let colours = Colours { hd: true, full: false };
        let frame = Frame { width: w, height: h, stride: w, light, tint, turn: 0, colours };
        (0..12).find_map(|_| self.judge.find(&frame, None, None))
    }

    fn check(&mut self, fine: bool, what: String) {
        println!("  {}  {what}", if fine { "ok  " } else { "FAIL" });
        self.failed += !fine as usize
    }

    fn save(&self, to: &Path) -> anyhow::Result<()> {
        Ok(self.out.to_rgb(self.out.width).save(to)?)
    }
}

fn still(folder: &Path) -> anyhow::Result<usize> {
    let up = Stance { size: 0.24, y: 0.4, ..Default::default() };
    let wide = Stance { size: 0.4, y: 0.45, ..Default::default() };
    let all = [
        ("usual", up),
        ("far", Stance { size: 0.13, ..up }),
        ("near", Stance { size: 0.4, y: 0.42, ..up }),
        ("left", Stance { x: 0.32, ..up }),
        ("low", Stance { y: 0.62, ..up }),
        ("tall-hair", Stance { tall_hair: true, ..up }),
        ("chair", Stance { chair: true, ..up }),
        ("dim", Stance { dim: true, chair: true, ..up }),
        ("wide", wide),
        ("wide-dim", Stance { dim: true, ..wide }),
    ];
    let mut failed = 0;
    for (name, s) in all {
        let size = if name.starts_with("wide") { (960, 720) } else { (720, 960) };
        for look in ["natural", "soft", "studio"] {
            let mut room = Room::new(folder, size, look, Framing::default())?;
            room.stay(s, 0.7)?;
            room.save(&folder.join(format!("still-{name}-{look}.jpg")))?;
            let Some(f) = room.head() else {
                room.check(false, format!("{name}, {look}: no face in the finished picture"));
                failed += 1;
                continue;
            };
            // Lying on its side the camera shows all there is, so somebody close is large.
            let most = if name.starts_with("wide") { 0.66 } else { 0.52 };
            let fine =
                f.size < most && f.y - f.size / 2.0 > 0.02 && f.y + f.size / 2.0 < 0.85 && (f.x - 0.5).abs() < 0.2;
            room.check(fine, format!("{name}, {look}: head at {:.2} {:.2}, {:.2} high", f.x, f.y, f.size));
            failed += room.failed
        }
    }
    Ok(failed)
}

/// The person goes somewhere within 0.4 seconds and stays there.
fn moves(folder: &Path) -> anyhow::Result<usize> {
    let from = Stance { size: 0.22, y: 0.45, ..Default::default() };
    let ways = [("up", 0.0, -0.14), ("down", 0.0, 0.14), ("left", -0.14, 0.0), ("right", 0.14, 0.0)];
    let mut failed = 0;
    for (held, size, close) in [("upright", (540, 720), 0.0), ("on its side", (960, 540), 0.4)] {
        for (way, dx, dy) in ways {
            let mut room = Room::new(folder, size, "natural", Framing { follow: true, close, ..Default::default() })?;
            room.stay(from, 2.0)?;
            let start = room.head().unwrap_or_default();
            let before = room.studio.aims();
            let mut path = vec![];
            for i in 1..=60 {
                let k = (i as f32 / 12.0).min(1.0);
                room.show(Stance { x: from.x + dx * k, y: from.y + dy * k, ..from })?;
                path.push(room.head())
            }
            let after = room.studio.aims();
            let end = path.last().copied().flatten().unwrap_or_default();
            let went = [after[0] - before[0], after[1] - before[1]];
            let right = went[0] * dx >= 0.0 && went[1] * dy >= 0.0 && (went[0] * dx + went[1] * dy) > 0.0;
            let far = |f: &Face| (f.x - end.x).hypot(f.y - end.y);
            // How long after the person stopped the head was where it stays.
            let late = path.iter().rposition(|f| f.is_none_or(|f| far(&f) > 0.03)).map_or(0, |i| i + 1);
            let trail = (late as f32 - 12.0) * EACH;
            let most = path.iter().flatten().map(far).fold(0.0, f32::max);
            // While somebody jumps up, a few pictures may cut into the hair.
            let cut =
                path.iter().flatten().filter(|f| f.y - f.size / 2.0 < -0.02 || f.y + f.size / 2.0 > 1.02).count() > 4;
            let home = (end.x - start.x).hypot(end.y - start.y);
            room.check(right, format!("{held}, {way}: the picture goes the same way"));
            room.check(
                trail < 0.6 && !cut,
                format!("{held}, {way}: there {trail:.2} s after the person, {most:.2} away at most, whole head in view: {}", !cut),
            );
            room.check(home < 0.13, format!("{held}, {way}: the head ends {home:.2} from where it was"));
            failed += room.failed
        }
    }
    Ok(failed)
}

/// Somebody who doesn't sit in the middle, with the zoom pulled out slowly: they come closer and stay in the picture.
fn zooms(folder: &Path) -> anyhow::Result<usize> {
    let mut failed = 0;
    for (name, size, s) in [
        ("upright, to the left", (720, 960), Stance { x: 0.3, y: 0.42, size: 0.2, ..Default::default() }),
        ("on its side, to the right", (960, 540), Stance { x: 0.72, y: 0.4, size: 0.25, ..Default::default() }),
        ("on its side, low", (960, 540), Stance { x: 0.35, y: 0.6, size: 0.25, ..Default::default() }),
    ] {
        for follow in [false, true] {
            let mut room = Room::new(folder, size, "natural", Framing { follow, ..Default::default() })?;
            room.stay(s, 1.5)?;
            let before = room.head().unwrap_or_default();
            let mut lost = 0;
            for i in 0..=45 {
                room.studio.near = 1.0 + i as f32 / 15.0;
                room.show(s)?;
                if i % 5 == 0 {
                    lost += room.head().is_none_or(|f| {
                        f.y - f.size / 2.0 < -0.06 || f.y + f.size / 2.0 > 1.06 || !(0.1..0.9).contains(&f.x)
                    }) as usize
                }
            }
            room.stay(s, 0.7)?;
            let after = room.head().unwrap_or_default();
            room.save(&folder.join(format!("zoom-{}-{follow}.jpg", name.replace([',', ' '], "-"))))?;
            let closer = after.size / before.size.max(0.01);
            room.check(
                lost == 0 && closer > 1.3,
                format!(
                    "zoom, {name}, follow {follow}: the head is {closer:.1} times as large, at {:.2} {:.2}, and cut {lost} times on the way",
                    after.x, after.y
                ),
            );
            failed += room.failed
        }
    }
    Ok(failed)
}

fn calm(folder: &Path) -> anyhow::Result<usize> {
    let base = Stance { size: 0.22, y: 0.45, ..Default::default() };
    let mut failed = 0;
    for follow in [true, false] {
        let mut room = Room::new(folder, (540, 720), "natural", Framing { follow, ..Default::default() })?;
        room.stay(base, 2.0)?;
        let view = room.studio.aims();
        let reach = if follow { 0.004 } else { 0.05 };
        let mut most = 0.0f32;
        for i in 0..90 {
            let t = i as f32 * 0.7;
            room.show(Stance { x: base.x + reach * t.sin(), y: base.y + reach * (t * 1.3).cos(), ..base })?;
            let now = room.studio.aims();
            most = (0..4).map(|i| (now[i] - view[i]).abs()).fold(most, f32::max)
        }
        let what = if follow { "a person who sits still" } else { "following off, and the person moves" };
        room.check(most < 0.002, format!("{what}: the picture moves by {most:.4}"));
        failed += room.failed
    }
    let mut room = Room::new(folder, (540, 720), "natural", Framing { follow: true, ..Default::default() })?;
    room.stay(base, 2.0)?;
    let view = room.studio.aims();
    let nobody = Stance { nobody: true, ..base };
    room.stay(nobody, 1.0)?;
    let soon = room.studio.aims();
    room.stay(nobody, 6.0)?;
    let later = room.studio.aims();
    room.check(soon == view, "the person leaves: the picture waits for a second".into());
    room.check(later[3] >= view[3], format!("and then opens up slowly: {:.2} to {:.2}", view[3], later[3]));
    Ok(failed + room.failed)
}

/// The edge around the person and the grain, by day and in a dim blue room. The backdrop is plain green, so what is
/// the person and what isn't can be read from the picture.
fn edges(folder: &Path) -> anyhow::Result<usize> {
    let mut failed = 0;
    for (name, dim, size, stance) in [
        ("day", false, (720, 960), Stance { size: 0.24, y: 0.42, ..Default::default() }),
        ("dim", true, (720, 960), Stance { size: 0.24, y: 0.42, dim: true, ..Default::default() }),
        ("dim, chair", true, (720, 960), Stance { size: 0.24, y: 0.42, dim: true, chair: true, ..Default::default() }),
        ("dim, on its side", true, (960, 540), Stance { size: 0.45, y: 0.45, dim: true, ..Default::default() }),
    ] {
        let figures: Vec<Figure> =
            (0..5).map(|moment| Figure::posed(size.0, size.1, Stance { moment, ..stance })).collect();
        let shape = size.0 as f32 / size.1 as f32;
        let mut look = ready_made().into_iter().find(|n| n.id == "studio").unwrap().look;
        (look.made, look.lamp, look.skin, look.sharp) = ("green".into(), 0.0, 0.0, 0.0);
        let mut room = Room::new(folder, size, "natural", Framing::default())?;
        room.studio.set(Settings { look, lines: 720, ..Default::default() });
        let mut before: Vec<bool> = vec![];
        let (mut wrong, mut edge, mut flicker) = (0, 0, 0);
        for i in 0..24 {
            room.studio.picture(Source::Camera(&figures[i % figures.len()].frame()), &mut room.out)?;
            let (w, h) = (room.out.width as usize, room.out.height as usize);
            let is_person: Vec<bool> = room.out.bytes[w * h..]
                .chunks_exact(2)
                .map(|c| c[0].abs_diff(96) as u32 + c[1].abs_diff(55) as u32 > 30)
                .collect();
            if i >= 18 {
                let [cx, cy, across, half] = room.studio.aims();
                for (at, person) in is_person.iter().enumerate() {
                    let (x, y) = (
                        (at % (w / 2)) as f32 * 2.0 / w as f32 * 2.0 - 1.0,
                        (at / (w / 2)) as f32 * 2.0 / h as f32 * 2.0 - 1.0,
                    );
                    let (sx, sy) = (cx + x * across, cy + y * half);
                    let true_one = (0.06..0.94).contains(&sx) && Figure::covers(&stance, sx, sy, shape) > 0.5;
                    wrong += (true_one != *person) as usize;
                    edge += true_one as usize;
                    flicker += (before[at] != *person) as usize
                }
            }
            before = is_person
        }
        let (wrong, flicker) = (wrong as f32 / edge as f32, flicker as f32 / edge as f32);
        room.save(&folder.join(format!("edge-{}.png", name.replace([',', ' '], "-"))))?;
        // A black chair behind black hair in the dark can't be told apart by anybody.
        room.check(
            wrong
                < if stance.chair {
                    0.3
                } else if dim {
                    0.09
                } else {
                    0.06
                },
            format!("{name}: {:.1}% of the person is cut wrong, {:.1}% flickers", wrong * 100.0, flicker * 100.0),
        );

        // The grain of the wall, once with the room itself in view.
        room.studio.set(Settings { lines: 720, ..Default::default() });
        let mut seen: Vec<Vec<f32>> = vec![vec![]; 64];
        for i in 0..36 {
            room.studio.picture(Source::Camera(&figures[i * 3 % figures.len()].frame()), &mut room.out)?;
            let (w, h) = (room.out.width as usize, room.out.height as usize);
            if i >= 20 {
                for (k, s) in seen.iter_mut().enumerate() {
                    s.push(room.out.bytes[(h / 5 + k / 8 * h / 60) * w + w / 2 + w / 7 + k % 8 * w / 100] as f32)
                }
            }
        }
        let spread = |s: &Vec<f32>| {
            let mean = s.iter().sum::<f32>() / s.len() as f32;
            (s.iter().map(|v| (v - mean).powi(2)).sum::<f32>() / s.len() as f32).sqrt()
        };
        let grain = seen.iter().map(spread).sum::<f32>() / seen.len() as f32;
        room.save(&folder.join(format!("grain-{}.png", name.replace([',', ' '], "-"))))?;
        room.check(grain < 1.6, format!("{name}: the wall trembles by {grain:.2} of 255"));
        failed += room.failed
    }
    Ok(failed)
}

/// What a picture costs this computer, for each way to stand the phone.
fn cost(folder: &Path) -> anyhow::Result<usize> {
    let framing = Framing { follow: true, ..Default::default() };
    for (name, size) in [("on its side", (1920, 1080)), ("upright", (1080, 1440))] {
        for (who, look, nobody, dim) in [
            ("somebody", "natural", false, false),
            ("in the dark", "natural", false, true),
            ("nobody", "natural", true, false),
            ("with a blur", "soft", false, false),
            ("with a scene", "aurora", false, false),
        ] {
            let mut room = Room::new(folder, size, look, framing.clone())?;
            let figure = Figure::posed(size.0, size.1, Stance { nobody, dim, ..Default::default() });
            for _ in 0..40 {
                room.studio.picture(Source::Camera(&figure.frame()), &mut room.out)?
            }
            let began = std::time::Instant::now();
            let (mut find, mut draw) = (0.0, 0.0);
            for _ in 0..60 {
                room.studio.picture(Source::Camera(&figure.frame()), &mut room.out)?;
                find += room.studio.took.find / 60.0;
                draw += room.studio.took.draw / 60.0
            }
            println!(
                "  {name}, {who}: {:.1} ms, {find:.1} to look and {draw:.1} to draw",
                began.elapsed().as_secs_f32() * 1000.0 / 60.0
            )
        }
    }
    Ok(0)
}

fn main() -> anyhow::Result<()> {
    let folder = std::env::args().nth(1).unwrap_or("/tmp/follow".into());
    let folder = Path::new(&folder);
    std::fs::create_dir_all(folder)?;
    let only = std::env::args().nth(2).unwrap_or_default();
    let mut failed = 0;
    for (name, part) in [
        ("still", still as fn(&Path) -> anyhow::Result<usize>),
        ("moves", moves),
        ("zooms", zooms),
        ("calm", calm),
        ("edges", edges),
        ("cost", cost),
    ] {
        if only.is_empty() || only == name {
            println!("{name}");
            failed += part(folder)?
        }
    }
    println!("{failed} failed");
    std::process::exit(failed.min(1) as i32)
}
