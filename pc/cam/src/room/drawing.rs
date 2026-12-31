//! The one thread that owns the graphics card: it unpacks the phone's pictures, draws them with the look that is chosen,
//! and hands them to the camera and to the page.
use super::*;

/// The drawing thread and what only it touches.
pub(super) struct Drawing {
    room: Arc<Room>,
    studio: Option<Studio>,
    eyes: Option<Box<dyn Eyes>>,
    picture: Picture,
    figure: Option<Figure>,
    out: Out,
    small: Out,
    last_drawn: Option<Instant>,
    last_peek: Option<Instant>,
    last_told: Option<Instant>,
    idle: Option<Instant>,
    /// A picture went missing, so nothing can be read until one comes that stands for itself.
    wants_key: bool,
    turn: u8,
    /// When the newest picture was taken, as the phone says it.
    taken: u16,
    /// More turns, for the desk.
    over: u8,
    chooser: Chooser,
    /// Has the graphics card failed before? Then the slow stand-in is used.
    pretend: bool,
}

impl Drawing {
    pub(super) fn new(room: Arc<Room>) -> Drawing {
        Drawing {
            chooser: Chooser::default(),
            room,
            studio: None,
            eyes: None,
            picture: Picture::default(),
            figure: None,
            out: Out::default(),
            small: Out::default(),
            last_drawn: None,
            last_peek: None,
            last_told: None,
            idle: None,
            wants_key: true,
            turn: 0,
            taken: 0,
            over: 0,
            pretend: false,
        }
    }

    pub(super) fn run(mut self) {
        loop {
            let work = self.room.next(self.idle, self.last_drawn);
            // Even a fault nobody thought of may only cost a picture. A camera that is stuck would be far worse.
            match catch_unwind(AssertUnwindSafe(|| self.work(&work))) {
                Ok(Ok(())) => (),
                Ok(Err(e)) => self.fail(&format!("{e:#}")),
                Err(_) => {
                    (self.eyes, self.wants_key) = (None, true);
                    self.fail("Something went wrong while drawing. It starts again by itself.")
                }
            }
            // The phone hears that its pictures arrived, drawn or not, or it would take the line for dead.
            self.count(&work);
            if work.save {
                if let Err(e) = work.book.save(&self.room.parts.folder) {
                    self.fail(&format!("Couldn't save the webcam's settings: {e:#}"))
                }
            }
            if work.rest {
                (self.studio, self.eyes, self.figure, self.idle) = (None, None, None, None);
                self.wants_key = true;
                self.chooser = Chooser::default()
            }
            self.tell(work.news);
        }
    }

    fn fail(&mut self, why: &str) {
        self.studio = None;
        self.room.change(|i| {
            i.news = i.problem.as_deref() != Some(why);
            i.problem = Some(why.into())
        });
        // Whatever it is, trying again thirty times a second won't help.
        std::thread::sleep(Duration::from_millis(500))
    }

    fn work(&mut self, work: &Work) -> Result<()> {
        let began = Instant::now();
        for job in &work.jobs {
            self.job(job, work)
        }
        let read = self.read(&work.coded)?;
        if read || work.draw {
            self.draw(read, work)?;
            self.choose(began, work)?
        }
        Ok(())
    }

    fn job(&mut self, job: &Job, work: &Work) {
        match (job, &mut self.studio) {
            (Job::Settings, Some(s)) => s.set(work.book.studio.clone()),
            (Job::React(kind), Some(s)) => s.react(kind),
            (Job::Forget, s) => {
                if let Some(s) = s {
                    s.forget()
                }
                self.eyes = None;
                self.wants_key = true
            }
            _ => {}
        }
    }

    /// Reads what came from the phone. All of it, because each picture builds on the one before. True for a new one.
    fn read(&mut self, coded: &VecDeque<Coded>) -> Result<bool> {
        let mut new = false;
        for c in coded {
            if self.wants_key && !c.head.key {
                continue;
            }
            if self.eyes.is_none() {
                self.eyes = Some((self.room.parts.eyes)()?)
            }
            let eyes = self.eyes.as_mut().expect("just made");
            match eyes.read(&c.bytes, &mut self.picture) {
                Ok(true) => {
                    new = true;
                    self.wants_key = false;
                    (self.turn, self.taken) = (c.head.turn, c.head.taken)
                }
                Ok(false) => self.wants_key = false,
                Err(_) => {
                    self.eyes = None;
                    self.wants_key = true
                }
            }
        }
        if self.wants_key && !coded.is_empty() {
            self.back(json!({"t": "key"}))
        }
        Ok(new)
    }

    fn back(&self, v: Value) {
        if let Some(l) = &self.room.lock().live {
            (l.back)(v, vec![])
        }
    }

    fn studio(&mut self, work: &Work) -> Result<&mut Studio> {
        if self.studio.as_ref().is_some_and(|s| s.lost()) {
            self.studio = None
        }
        if self.studio.is_none() {
            let settings = work.book.studio.clone();
            let folder = &self.room.parts.folder;
            let made = Studio::new(folder, settings.clone(), self.pretend);
            let studio = made.or_else(|_| {
                self.pretend = true;
                Studio::new(folder, settings, true)
            })?;
            let mut i = self.room.lock();
            (i.card, i.slow, i.news) = (studio.card().into(), studio.slow(), true);
            drop(i);
            self.studio = Some(studio);
            self.chooser = Chooser::default()
        }
        Ok(self.studio.as_mut().expect("just made"))
    }

    fn draw(&mut self, new: bool, work: &Work) -> Result<()> {
        let dark = new && self.picture.is_dark();
        let (scene, flows, watched, page, peeks, choosing, near, wonders) = {
            let mut i = self.room.lock();
            if new {
                let before = i.scene();
                i.director.saw(dark, Instant::now());
                i.news |= i.scene() != before
            }
            i.settle_zoom();
            let peeks = i.live.as_ref().is_some_and(|l| l.peeks);
            // Standing across the desk and leaning over it, the phone sees everything upside down.
            let over = i.scene() == Scene::Desk && i.director.looks_down();
            self.over = if over { i.book.studio.desk.turn } else { 0 };
            let near = i.zoom.near(i.scene() == Scene::Desk);
            (
                i.scene(),
                i.flows(),
                !i.watching.is_empty(),
                i.page_is_open(),
                peeks,
                i.sheet.is_open(),
                near,
                i.zoom.wonders(),
            )
        };
        if watched || page || peeks {
            let stand_in = !flows && !watched && scene != Scene::Away;
            if stand_in && self.figure.is_none() {
                self.figure = Some(Figure::new(1280, 720))
            }
            let (picture, turn) = (std::mem::take(&mut self.picture), (self.turn + self.over) % 4);
            let figure = self.figure.take();
            let mut out = std::mem::take(&mut self.out);
            let studio = self.studio(work)?;
            studio.go(if stand_in { Scene::Face } else { scene });
            studio.choosing = choosing;
            studio.near = if stand_in { 1.0 } else { near };
            studio.wonders = wonders;
            let frame = picture.frame(turn);
            let source = match &figure {
                Some(f) if stand_in => Source::Drawn(f),
                _ if flows && picture.width > 0 => Source::Camera(&frame),
                _ => Source::Nothing,
            };
            let drawn = studio.picture(source, &mut out);
            let seen = flows && studio.sees_somebody();
            (self.picture, self.figure, self.out) = (picture, figure, out);
            drawn?;
            {
                let mut i = self.room.lock();
                i.seen = seen;
                if seen && i.zoom.sees() {
                    i.settle_zoom();
                    i.news = true
                }
            }
            if watched {
                self.room.parts.show.show(&self.out)
            }
            if new {
                self.room.sound().shown(self.taken, self.room.parts.speakers.now())
            }
            self.outline(scene);
            self.preview(page, peeks)?;
            self.idle = Some(Instant::now());
            self.room.lock().problem = None
        }
        self.last_drawn = Some(Instant::now());
        Ok(())
    }

    /// Tells the phone which part of its picture others see, as the middle and half the width and height. While it
    /// moves that is ten times a second at most, and nothing at all while it stands still.
    fn outline(&self, scene: Scene) {
        let aims = self.studio.as_ref().map(|s| s.aims()).filter(|_| scene != Scene::Away);
        let mut i = self.room.lock();
        let flows = i.flows();
        let Some(l) = i.live.as_mut().filter(|l| l.outlines && flows) else { return };
        let news = match l.outline {
            None => true,
            Some((t, _)) if t.elapsed() < Duration::from_millis(95) => false,
            Some((_, old)) => match (old, aims) {
                (Some(a), Some(b)) => (0..4).any(|i| (a[i] - b[i]).abs() > 0.002),
                (a, b) => a != b,
            },
        };
        if news {
            l.outline = Some((Instant::now(), aims));
            (l.back)(json!({"t": "outline", "at": aims}), vec![])
        }
    }

    /// The window sees every picture. The phone gets fewer and smaller ones, because they go over the Wi-Fi.
    fn preview(&mut self, page: bool, peeks: bool) -> Result<()> {
        if page {
            let raw = raw(&self.out.smaller(self.out.width / PREVIEW), &[]);
            self.room.lock().preview = Some(raw)
        }
        if peeks && self.last_peek.is_none_or(|t| t.elapsed() > Duration::from_millis(45)) {
            self.last_peek = Some(Instant::now());
            let jpeg = self.out.to_jpeg(PEEK, 70)?;
            if let Some(l) = &self.room.lock().live {
                (l.back)(json!({"t": "peek"}), jpeg)
            }
        }
        Ok(())
    }

    /// Tells the phone which pictures are through, and keeps the numbers.
    fn count(&mut self, work: &Work) {
        let Some(last) = work.coded.back() else { return };
        let late = last.at.elapsed();
        let mut i = self.room.lock();
        let bytes = work.coded.iter().map(|c| c.bytes.len()).sum();
        i.numbers.count(bytes, 1, late);
        if let Some(l) = &i.live {
            (l.back)(json!({"t": "got", "n": last.head.number}), vec![])
        }
    }

    /// Draws some of the small looks that the window shows, in the time that is left until the next picture.
    fn choose(&mut self, began: Instant, work: &Work) -> Result<()> {
        let (names, first, camera) = {
            let i = self.room.lock();
            if !i.sheet.is_open() || i.sheet.ready.is_some() {
                return Ok(());
            }
            (i.sheet.names.clone(), i.sheet.first, i.flows())
        };
        let room = if camera { Duration::from_secs_f32(1.0 / work.book.studio.rate as f32) } else { SLOW };
        let turn = self.chooser.turn(&names, first, room.saturating_sub(began.elapsed()));
        if turn.is_empty() {
            return Ok(());
        }
        let started = Instant::now();
        let camera = camera && self.studio.as_ref().is_some_and(|s| s.has_picture());
        if !camera && self.figure.is_none() {
            self.figure = Some(Figure::new(1280, 720))
        }
        let (figure, mut small) = (self.figure.take(), std::mem::take(&mut self.small));
        let studio = self.studio(work)?;
        studio.pose(figure.as_ref().filter(|_| !camera));
        let mut done = vec![];
        for at in &turn {
            // A look that isn't ready on the graphics card yet has its turn again soon.
            let look = work.book.look_for_sample(&names[*at]);
            if look.is_some_and(|l| studio.sample(&l, *at as u32, names.len() as u32)) {
                done.push(*at)
            }
        }
        let brought = if done.is_empty() { Ok(()) } else { studio.sheet(&mut small) };
        self.figure = figure;
        self.idle = Some(Instant::now());
        brought?;
        if !done.is_empty() {
            done.iter().for_each(|at| self.chooser.drawn[*at] = true);
            self.chooser.took(done.len(), started.elapsed());
            let mut i = self.room.lock();
            i.numbers.looks = self.chooser.rate;
            if i.sheet.names == names {
                i.sheet.ready = Some(raw(&small, &self.chooser.drawn))
            }
        }
        self.small = small;
        Ok(())
    }

    /// Tells the window and the phone what is new. While the window shows, also the numbers, once a second.
    fn tell(&mut self, news: bool) {
        let page = self.room.lock().page_is_open();
        let due = self.last_told.is_none_or(|t| t.elapsed() > Duration::from_secs(1));
        if !news && !(page && due) {
            return;
        }
        self.last_told = Some(Instant::now());
        let state = self.room.state();
        (self.room.parts.window)(json!({"t": "cam", "cam": state}));
        if news {
            let i = self.room.lock();
            if let Some(l) = &i.live {
                (l.back)(self.room.for_phone(&i), vec![])
            }
        }
    }
}

/// A picture as the window reads it: width, height and how many marks as two bytes each, the marks, and then the
/// picture as it is. Making a JPEG of each would cost more than all the drawing.
fn raw(out: &Out, marks: &[bool]) -> Vec<u8> {
    let mut all = Vec::with_capacity(6 + marks.len() + out.bytes.len());
    for number in [out.width, out.height, marks.len() as u32] {
        all.extend((number as u16).to_le_bytes())
    }
    all.extend(marks.iter().map(|m| *m as u8));
    all.extend(&out.bytes);
    all
}
