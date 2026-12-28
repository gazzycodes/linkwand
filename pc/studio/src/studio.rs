//! Puts it all together: a picture from the phone goes in, the finished one comes out.
use crate::figure::Figure;
use crate::flight::Flight;
use crate::frame::{Colours, Frame, Smaller};
use crate::gpu::{Behind, For, Gpu, Plan, Told};
use crate::person::Mask;
use crate::look::{colour, number, Backdrop, Look, Scene, Settings, AIR, EDGES, FRAMES, MADE, STYLES};
use crate::out::Out;
use crate::person::{Face, Finder};
use anyhow::Result;
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

/// How long one scene takes to sweep over the other.
const SWEEP: Duration = Duration::from_millis(620);

pub struct Studio {
    gpu: Gpu,
    finder: Finder,
    folder: PathBuf,
    settings: Settings,
    scene: Scene,
    started: Instant,
    changed: Option<Instant>,
    flight: Flight,
    face: Face,
    /// The part of the picture that is shown, moving towards where it should be: middle x and y, half the height.
    view: Option<[f32; 3]>,
    last: Option<Instant>,
    latest: Option<Kind>,
    /// Counts pictures, because on slow PCs the person is looked for only every other time.
    count: u64,
    every: u64,
    /// Somebody is choosing a look, so the person is needed even when the current look leaves the room alone.
    pub choosing: bool,
    pub took: Took,
    slow: bool,
    smaller: Smaller,
    /// Stands in for the camera's picture while a look is chosen.
    pose: Option<Pose>,
}

/// The drawn person, already on the graphics card.
#[derive(Clone, Copy)]
struct Pose {
    kind: Kind,
    face: Face,
    mask: [f32; 4],
}

/// The size of a small picture to choose a look by, and how many of them stand side by side on a sheet.
pub const SMALL: (u32, u32) = (320, 180);
pub const ABREAST: u32 = 4;

/// The shape of the latest picture. Its pixels are on the graphics card already.
#[derive(Clone, Copy)]
struct Kind {
    width: usize,
    height: usize,
    turn: u8,
    colours: Colours,
}

impl Kind {
    fn of(f: &Frame) -> Kind {
        Kind { width: f.width, height: f.height, turn: f.turn, colours: f.colours }
    }

    fn frame(self) -> Frame<'static> {
        let Kind { width, height, turn, colours } = self;
        Frame { width, height, stride: width, light: &[], tint: &[], turn, colours }
    }
}

/// What the last picture cost, in milliseconds.
#[derive(Clone, Copy, Default, Debug)]
pub struct Took {
    pub find: f32,
    pub draw: f32,
}

/// What the next picture is made of.
#[derive(Clone, Copy)]
pub enum Source<'a> {
    Camera(&'a Frame<'a>),
    /// The drawn person, while there is no camera.
    Drawn(&'a Figure),
    /// Nobody. It becomes the away card.
    Nothing,
}

/// Whether drawing without a graphics card is slow here. Windows' own way of it is, others aren't. Tests can say it.
fn slow() -> bool {
    std::env::var("SIDEKICK_SLOW").map_or(cfg!(windows), |v| v != "0")
}

impl Studio {
    /// `folder` holds own pictures and the drawn words.
    pub fn new(folder: &Path, settings: Settings, pretend: bool) -> Result<Studio> {
        let gpu = Gpu::new(pretend)?;
        let mut studio = Studio {
            slow: gpu.pretend && slow(),
            smaller: Smaller::default(),
            pose: None,
            gpu,
            finder: Finder::new()?,
            folder: folder.into(),
            settings: Settings::default(),
            scene: Scene::Away,
            started: Instant::now(),
            changed: None,
            flight: Flight::default(),
            face: Face::default(),
            view: None,
            last: None,
            latest: None,
            count: 0,
            every: 1,
            choosing: false,
            took: Took::default(),
        };
        studio.set(settings);
        Ok(studio)
    }

    /// Waits until each look is complete before drawing it, for pictures that are kept.
    pub fn patient(&mut self) {
        self.gpu.patient(true)
    }

    pub fn card(&self) -> &str {
        &self.gpu.name
    }

    /// True without a usable graphics card. The picture is much smaller then, so that it still moves. Test machines never
    /// have a card, and the ones that aren't Windows leave the size alone, so that it can be tried.
    pub fn slow(&self) -> bool {
        self.slow
    }

    pub fn lost(&self) -> bool {
        self.gpu.lost()
    }

    pub fn scene(&self) -> Scene {
        self.scene
    }

    pub fn set(&mut self, settings: Settings) {
        let picture = settings.look.backdrop == Backdrop::Picture;
        if picture && (settings.look.picture != self.settings.look.picture || self.gpu.own.is_none()) {
            self.load_picture(&settings.look.picture)
        }
        self.settings = settings;
        self.load_words();
    }

    /// Changes the scene. The old one goes with a sweep.
    pub fn go(&mut self, scene: Scene) {
        if scene != self.scene {
            self.gpu.remember();
            self.scene = scene;
            self.changed = Some(Instant::now());
            self.load_words();
        }
    }

    pub fn react(&mut self, kind: &str) {
        self.flight.start(kind, self.face, &self.settings.look)
    }

    fn load_picture(&mut self, name: &str) {
        let file = Path::new(name).file_name().map(|n| self.folder.join(n));
        let image = file.and_then(|f| image::open(f).ok()).map(|i| i.thumbnail(2560, 2560).to_rgba8());
        self.gpu.own_picture(image.as_ref())
    }

    /// The words the window has drawn: a name tag over the face, a sentence over the away card.
    fn load_words(&mut self) {
        let name = match self.scene {
            Scene::Away => Some("away.png"),
            Scene::Face if self.settings.tag.on => Some("tag.png"),
            _ => None,
        };
        let image = name.and_then(|n| image::open(self.folder.join(n)).ok()).map(|i| i.to_rgba8());
        self.gpu.overlay(image.as_ref())
    }

    /// Whether there is a picture of the camera to choose looks by.
    pub fn has_picture(&self) -> bool {
        self.latest.is_some()
    }

    /// Draws the next picture.
    pub fn picture(&mut self, source: Source, out: &mut Out) -> Result<()> {
        let size = if self.slow { (640, 360) } else { self.settings.canvas() };
        let began = Instant::now();
        let look = self.settings.look.clone();
        let drawn = match source {
            Source::Drawn(figure) => Some(figure),
            _ => None,
        };
        let mut smaller = std::mem::take(&mut self.smaller);
        let frame = match source {
            Source::Camera(frame) => Some(*frame),
            _ => drawn.map(|d| d.frame()),
        };
        let frame = frame.map(|f| if self.slow { smaller.of(&f) } else { f });
        let frame = frame.as_ref();
        let live = frame.filter(|_| self.scene != Scene::Away);
        let cut = self.scene == Scene::Face && look.cuts();
        let mut mask = None;
        // Looks can be chosen during a break, too, and only the window sees them.
        if let Some(f) = live.or(frame.filter(|_| self.choosing)) {
            let wanted = cut || self.choosing || self.settings.framing.follow && self.scene == Scene::Face;
            if let Some(d) = drawn {
                self.face = d.face;
                mask = Some(&d.mask)
            } else if wanted && self.count % self.every == 0 {
                let (m, face) = self.finder.find(f);
                self.face = face;
                mask = Some(m)
            }
            self.gpu.take(f, mask);
            // The drawn person isn't worth choosing looks by a second time: `pose` brings its own.
            self.latest = drawn.is_none().then(|| Kind::of(f))
        }
        self.took.find = began.elapsed().as_secs_f32() * 1000.0;
        let view = self.view(live, size);
        let mut told = self.told(live, &look, size, cut, view);
        if let Some(d) = drawn {
            told.mask = place(&d.mask)
        }
        let plan = plan(&told, &look);
        let flying = self.flight.now(size.0 as f32 / size.1 as f32);
        self.gpu.draw(For::Out, &told, &plan, &flying);
        self.gpu.fetch(For::Out, &mut out.bytes)?;
        (out.width, out.height) = size;
        self.smaller = smaller;
        self.took.draw = began.elapsed().as_secs_f32() * 1000.0 - self.took.find;
        self.count += 1;
        // Leaves the processor some air: with less than a third of the time left, the person is found every other time.
        // Where drawing alone already takes longer than that, it wouldn't help, and the edge would trail behind.
        let room = 1000.0 / self.settings.rate as f32;
        if drawn.is_none() && self.took.find > 0.05 && self.count % 30 == 0 {
            self.every = if self.took.find > room * 0.6 && self.took.draw < room { 2 } else { 1 };
        }
        Ok(())
    }

    /// What the small pictures show from now on: this drawn person, or the camera's latest picture.
    pub fn pose(&mut self, figure: Option<&Figure>) {
        self.pose = figure.map(|f| {
            self.gpu.take(&f.frame(), Some(&f.mask));
            self.latest = None;
            Pose { kind: Kind::of(&f.frame()), face: f.face, mask: place(&f.mask) }
        })
    }

    /// Draws a small picture in another look onto the sheet, as number `at` of `all`. False when the graphics card is
    /// still getting ready for this look.
    pub fn sample(&mut self, look: &Look, at: u32, all: u32) -> bool {
        let (scene, face, view) = (self.scene, self.face, self.view);
        let changed = self.changed.take();
        self.scene = Scene::Face;
        if let Some(p) = &self.pose {
            self.face = p.face
        }
        let frame = self.pose.map(|p| p.kind).or(self.latest).map(|k| k.frame());
        let shown = view.filter(|_| self.pose.is_none()).unwrap_or([0.5, 0.5, 0.5]);
        let shape = frame.map_or(16.0 / 9.0, |f| f.upright().0 as f32 / f.upright().1 as f32);
        let across = 16.0 / 9.0 / shape;
        let view_now = [shown[0], shown[1], shown[2] * across, shown[2]];
        let mut told = self.told(frame.as_ref(), look, SMALL, look.cuts(), view_now);
        // It is drawn from a picture of half the size.
        told.source = [told.source[0] / 2.0, told.source[1] / 2.0, told.source[2] * 2.0, told.source[3] * 2.0];
        if let Some(p) = &self.pose {
            told.mask = p.mask
        }
        let plan = plan(&told, look);
        // The words on top would only be in the way.
        let words = self.gpu.overlay.take();
        let drawn = self.gpu.draw(For::Choosing, &told, &plan, &[]);
        self.gpu.overlay = words;
        (self.scene, self.face, self.view, self.changed) = (scene, face, view, changed);
        if drawn {
            let abreast = all.min(ABREAST);
            let sheet = (SMALL.0 * abreast, SMALL.1 * all.div_ceil(ABREAST));
            self.gpu.lay((at % ABREAST * SMALL.0, at / ABREAST * SMALL.1), sheet)
        }
        drawn
    }

    /// Brings the sheet back with everything drawn onto it so far.
    pub fn sheet(&mut self, out: &mut Out) -> Result<()> {
        (out.width, out.height) = self.gpu.fetch(For::Choosing, &mut out.bytes)?;
        Ok(())
    }

    fn told(&mut self, live: Option<&Frame>, look: &Look, size: (u32, u32), cut: bool, view: [f32; 4]) -> Told {
        let pair = |w: f32, h: f32| [w, h, 1.0 / w, 1.0 / h];
        let (w, h) = live.map_or((16, 9), |f| f.upright());
        let (w, h) = (w as f32, h as f32);
        let turned = live.map_or(0, |f| f.turn);
        let colours = live.map(|f| f.colours).unwrap_or_default();
        let desk = self.scene == Scene::Desk;
        let away = self.scene == Scene::Away || live.is_none();
        let fade = match self.changed {
            Some(t) if t.elapsed() < SWEEP => t.elapsed().as_secs_f32() / SWEEP.as_secs_f32(),
            _ => 1.0,
        };
        let plain = Look { sharp: 0.35, ..Look::default() };
        let l = if desk { &plain } else { look };
        let kind = match look.backdrop {
            _ if desk => 0.0,
            Backdrop::Real => 0.0,
            Backdrop::Blur => 1.0,
            Backdrop::Picture if self.gpu.own.is_some() => 2.0,
            // A picture that is gone. The colours of the look are better than a black hole.
            Backdrop::Picture => 3.0,
            Backdrop::Made => 3.0,
        };
        let made = if look.backdrop == Backdrop::Picture { 8.0 } else { number(&MADE, &look.made) };
        // The away card needs something behind the words that isn't plain green.
        let made = if away && (made == 7.0 || look.backdrop != Backdrop::Made) { 0.0 } else { made };
        let front = if look.air_front { 1.0 } else { 0.0 };
        let face = if cut { self.face } else { Face::default() };
        Told {
            canvas: pair(size.0 as f32, size.1 as f32),
            source: pair(w, h),
            view,
            colour: [flag(colours.hd), flag(colours.full), turned as f32, flag(!desk && self.settings.framing.mirror)],
            mask: self.finder.mask().map_or([1.0, 1.0, 0.0, 0.0], place),
            head: [face.x, face.y, face.size, face.sure],
            clock: [self.started.elapsed().as_secs_f32() % 3600.0, fade, flag(cut), flag(away)],
            back: [kind, look.blur, made, self.gpu.own_shape()],
            tone: [l.exposure, l.contrast, l.colour, l.warmth],
            light: [l.lamp, l.side, l.skin, l.sharp],
            style: [number(&STYLES, &l.style), l.strength, l.corners, l.grain],
            edge: [number(&EDGES, &l.edge), l.edge_size, 0.0, 0.0],
            air: [number(&AIR, &l.air), l.air_size, if l.air == "none" { 0.0 } else { front }, 0.0],
            frame: [number(&FRAMES, &l.frame), 0.0, 0.0, 0.0],
            first: colour(&look.first),
            second: colour(&look.second),
        }
    }

    /// The part of the upright picture that is shown. It glides, so following somebody doesn't make others seasick.
    fn view(&mut self, live: Option<&Frame>, size: (u32, u32)) -> [f32; 4] {
        let (w, h) = live.map_or((16, 9), |f| f.upright());
        let (shape, desk) = (w as f32 / h as f32, self.scene == Scene::Desk);
        let canvas = size.0 as f32 / size.1 as f32;
        let framing = &self.settings.framing;
        let most = if shape > canvas { 0.5 } else { 0.5 * shape / canvas };
        let across = canvas / shape;
        let known = self.face.sure > 0.3 && !desk;
        let close = if desk { self.settings.desk.close } else { framing.close };
        let mut half = most / (1.0 + close * 2.0);
        let mut middle = if desk { [0.5, 0.5] } else { [0.5 + framing.x * 0.5, 0.5 + framing.y * 0.5] };
        if framing.follow && known {
            half = (self.face.size * (2.7 - 1.5 * close)).clamp(most * 0.36, most);
            middle = [self.face.x, self.face.y + half * 0.24];
        } else if shape < canvas && framing.y == 0.0 && !desk {
            // Of an upright picture only a slice fits. The face is rarely in the middle of it.
            middle[1] = if known { self.face.y + half * 0.2 } else { 0.42 };
        }
        let now = Instant::now();
        let passed = self.last.replace(now).map_or(1.0, |t| (now - t).as_secs_f32());
        let inside = |v: f32, half: f32| v.clamp(half.min(0.5), 1.0 - half.min(0.5));
        let goal = [inside(middle[0], half * across), inside(middle[1], half), half];
        let old = match self.view {
            Some(v) if fresh(self.changed) || passed > 0.5 => return self.jump(goal, across, v),
            Some(v) => v,
            None => return self.jump(goal, across, goal),
        };
        // Small movements of the head leave the picture where it is.
        let far = ((goal[0] - old[0]) / across).abs().max((goal[1] - old[1]).abs()) / half;
        let zoomed = (goal[2] - old[2]).abs() / half;
        let calm = framing.follow && far < 0.05 && zoomed < 0.06;
        let step = if calm { 0.0 } else { 1.0 - (-passed * 3.2).exp() };
        let glide = |i: usize| old[i] + (goal[i] - old[i]) * step;
        let half = glide(2);
        let view = [inside(glide(0), half * across), inside(glide(1), half), half];
        self.view = Some(view);
        [view[0], view[1], half * across, half]
    }

    fn jump(&mut self, goal: [f32; 3], across: f32, _: [f32; 3]) -> [f32; 4] {
        self.view = Some(goal);
        [goal[0], goal[1], goal[2] * across, goal[2]]
    }

    /// The phone went away, or another lens took over.
    pub fn forget(&mut self) {
        self.finder.forget();
        self.face = Face::default();
        self.view = None;
        self.latest = None
    }
}

/// What has to be drawn, going by the numbers for the graphics card.
fn plan(told: &Told, look: &Look) -> Plan {
    let (away, cut) = (told.clock[3] > 0.5, told.clock[2] > 0.5);
    let behind = match told.back[0] as u32 {
        _ if !cut => Behind::Room,
        0 => Behind::Room,
        1 => Behind::Blur,
        2 => Behind::Own,
        _ => Behind::Scene,
    };
    let framed = matches!(told.frame[0] as u32, 1 | 2);
    let scene = away || framed || behind == Behind::Scene;
    let (kind, edge) = (told.style[0] as usize, told.edge[0] as usize);
    Plan {
        away,
        cut,
        behind,
        scene: scene.then(|| MADE[told.back[2] as usize].into()),
        edge: EDGES[edge].into(),
        style: if look.strength > 0.0 { STYLES[kind].into() } else { "none".into() },
        air: told.air[0] as usize,
        front: told.air[2] > 0.5,
    }
}

fn flag(on: bool) -> f32 {
    if on {
        1.0
    } else {
        0.0
    }
}

/// Where the upright picture lies in the mask, as a scale and a shift.
fn place(mask: &Mask) -> [f32; 4] {
    let size = [mask.width as f32, mask.height as f32];
    let inside = mask.inside.map(|v| v as f32);
    [inside[2] / size[0], inside[3] / size[1], inside[0] / size[0], inside[1] / size[1]]
}

/// Right after a change of scene everything may jump, because the sweep hides it.
fn fresh(changed: Option<Instant>) -> bool {
    changed.is_some_and(|t| t.elapsed() < Duration::from_millis(60))
}
