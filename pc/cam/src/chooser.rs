//! Which of the small looks are drawn next. A picture for the call always comes first: the looks only get a part of the
//! time that is left until the next one, and how much fits into that is measured.
use std::time::{Duration, Instant};

/// The part of the spare time that may go to the looks.
const SHARE: f32 = 0.5;
/// When not even one fits, they become stills: after each there is a pause this many times as long, up to a limit.
const PAUSE: f32 = 7.0;
const LONGEST: f32 = 400.0;

#[derive(Default)]
pub struct Chooser {
    pub names: Vec<String>,
    /// Which of them are on the sheet already.
    pub drawn: Vec<bool>,
    next: usize,
    /// What one look costs, in milliseconds. Unknown at first.
    cost: Option<f32>,
    last: Option<Instant>,
    /// With room for only one at a time, the one under the pointer gets every other turn.
    favoured: bool,
    since: Option<Instant>,
    count: usize,
    /// How often each look is drawn anew, per second.
    pub rate: f32,
}

impl Chooser {
    /// The numbers of the looks to draw now. `first` is the one somebody points at.
    pub fn turn(&mut self, names: &[String], first: Option<usize>, spare: Duration) -> Vec<usize> {
        if self.names != names {
            self.names = names.to_vec();
            self.drawn = vec![false; names.len()];
            self.next = 0
        }
        if names.is_empty() {
            return vec![];
        }
        let many = match self.cost {
            Some(cost) => (spare.as_secs_f32() * 1000.0 * SHARE / cost) as usize,
            None => 1,
        };
        // An empty place is worse than an old picture, so until all have been drawn once the pauses are short.
        let patience = if self.drawn.contains(&false) { 1.0 } else { PAUSE };
        let pause = Duration::from_secs_f32((self.cost.unwrap_or(0.0) * patience).min(LONGEST) / 1000.0);
        if many == 0 && self.last.is_some_and(|t| t.elapsed() < pause) {
            return vec![];
        }
        self.pick(many.clamp(1, names.len()), first.filter(|f| *f < names.len()))
    }

    fn pick(&mut self, many: usize, first: Option<usize>) -> Vec<usize> {
        self.favoured = !self.favoured;
        let mut picked: Vec<usize> = first.filter(|_| many > 1 || self.favoured).into_iter().collect();
        while picked.len() < many {
            let at = self.next % self.names.len();
            self.next = at + 1;
            let has_its_own_turns = many == 1 && first == Some(at) && self.names.len() > 1;
            if !picked.contains(&at) && !has_its_own_turns {
                picked.push(at)
            }
        }
        picked
    }

    /// Learns from how long `many` of them took.
    pub fn took(&mut self, many: usize, time: Duration) {
        let one = time.as_secs_f32() * 1000.0 / many as f32;
        self.cost = Some(self.cost.map_or(one, |c| c * 0.7 + one * 0.3).max(0.01));
        self.last = Some(Instant::now());
        self.count += many;
        let passed = self.since.get_or_insert_with(Instant::now).elapsed().as_secs_f32();
        if passed >= 1.0 {
            self.rate = self.count as f32 / self.names.len() as f32 / passed;
            (self.since, self.count) = (Some(Instant::now()), 0)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const MS: Duration = Duration::from_millis(1);

    fn names(n: usize) -> Vec<String> {
        (0..n).map(|i| i.to_string()).collect()
    }

    #[test]
    fn a_quick_card_draws_all_of_them_every_time() {
        let mut c = Chooser::default();
        let all = names(8);
        assert_eq!(c.turn(&all, None, 20 * MS), [0], "one to begin with, to see what it costs");
        c.took(1, MS);
        assert_eq!(c.turn(&all, None, 20 * MS).len(), 8);
        c.took(8, 4 * MS);
        assert_eq!(c.turn(&all, Some(3), 20 * MS)[0], 3);
    }

    #[test]
    fn a_middling_one_takes_turns_and_favours_the_pointer() {
        let mut c = Chooser { cost: Some(4.0), ..Chooser::default() };
        let all = names(5);
        assert_eq!(c.turn(&all, None, 20 * MS), [0, 1]);
        assert_eq!(c.turn(&all, Some(4), 20 * MS), [4, 2]);
        assert_eq!(c.turn(&all, Some(4), 20 * MS), [4, 3]);
        let one: Vec<_> = (0..4).flat_map(|_| c.turn(&all, Some(0), 9 * MS)).collect();
        assert_eq!(one.iter().filter(|i| **i == 0).count(), 2, "{one:?}");
    }

    #[test]
    fn without_time_to_spare_they_are_stills() {
        let mut c = Chooser::default();
        let all = names(8);
        c.turn(&all, None, Duration::ZERO);
        c.took(1, 20 * MS);
        assert!(c.turn(&all, Some(2), Duration::ZERO).is_empty(), "the call comes first");
        std::thread::sleep(30 * MS);
        assert_eq!(c.turn(&all, None, Duration::ZERO), [1], "empty places don't wait for long");
        c.took(1, 20 * MS);
        c.drawn.fill(true);
        std::thread::sleep(30 * MS);
        assert!(c.turn(&all, None, Duration::ZERO).is_empty(), "old ones do");
        std::thread::sleep(170 * MS);
        assert_eq!(c.turn(&all, None, Duration::ZERO).len(), 1, "but they don't stop");
    }

    #[test]
    fn other_looks_start_from_nothing() {
        let mut c = Chooser::default();
        c.turn(&names(3), None, 20 * MS);
        c.drawn[0] = true;
        assert_eq!(c.turn(&["x".into()], Some(7), 20 * MS), [0]);
        assert_eq!(c.drawn, [false]);
        assert!(c.turn(&[], None, 20 * MS).is_empty());
    }
}
