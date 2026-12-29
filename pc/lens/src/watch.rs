//! Hands out pictures at the pace a program asked for, whatever LinkWand is doing.
use crate::idle;
use crate::picture::Nv12;
use crate::share::Reader;
use std::time::{Duration, Instant};

/// After this long without a new picture, LinkWand counts as gone.
const GONE: Duration = Duration::from_secs(4);

pub struct Watch {
    kind: u32,
    size: (u32, u32),
    every: Duration,
    reader: Option<Reader>,
    tried: Option<Instant>,
    /// When something new last came from LinkWand.
    fresh: Option<Instant>,
    given: Option<Instant>,
    raw: Nv12,
    now: Nv12,
    card: bool,
}

impl Watch {
    pub fn new(kind: u32, width: u32, height: u32, every: Duration) -> Watch {
        Watch {
            kind,
            size: (width, height),
            every,
            reader: None,
            tried: None,
            fresh: None,
            given: None,
            raw: Nv12::default(),
            now: idle::card(width, height),
            card: true,
        }
    }

    /// Waits for the next picture and gives it. When nothing new comes in time, it's the last one again.
    pub fn next(&mut self) -> &Nv12 {
        self.keep_pace();
        self.look_for_linkwand();
        let patience = self.patience();
        match &mut self.reader {
            Some(reader) => {
                reader.here(self.kind, self.size.0, self.size.1);
                if reader.wait(patience.as_millis() as u32) && reader.take(&mut self.raw).is_some() {
                    self.fresh = Some(Instant::now());
                    self.card = false;
                    if (self.raw.width, self.raw.height) == self.size {
                        std::mem::swap(&mut self.raw, &mut self.now)
                    } else {
                        self.now = self.raw.fit(self.size.0, self.size.1)
                    }
                }
            }
            None => std::thread::sleep(patience),
        }
        if !self.card && self.fresh.is_none_or(|t| t.elapsed() > GONE) {
            self.now = idle::card(self.size.0, self.size.1);
            self.card = true;
            // A new start of LinkWand may have made new memory.
            self.reader = None;
        }
        self.given = Some(Instant::now());
        &self.now
    }

    /// LinkWand may draw more often than this program wants.
    fn keep_pace(&self) {
        let Some(given) = self.given else { return };
        let soonest = self.every.mul_f64(0.8);
        if let Some(rest) = soonest.checked_sub(given.elapsed()) {
            std::thread::sleep(rest)
        }
    }

    /// How long a new picture may take before the last one goes out again.
    fn patience(&self) -> Duration {
        let limit = self.every.mul_f64(if self.card { 1.0 } else { 1.5 });
        self.given.map_or(Duration::from_millis(5), |g| limit.saturating_sub(g.elapsed()))
    }

    fn look_for_linkwand(&mut self) {
        if self.reader.is_some() || self.tried.is_some_and(|t| t.elapsed() < Duration::from_millis(700)) {
            return;
        }
        self.tried = Some(Instant::now());
        self.reader = Reader::open();
    }
}
