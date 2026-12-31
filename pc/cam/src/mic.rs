//! The phone's sound on its way to other programs: kept in step with the picture, steady in spite of a restless
//! network, and never later than it has to be.
//!
//! Both clocks count milliseconds, but from different beginnings. What matters is the distance between them, which is
//! how much later something is heard here than it happened at the phone.
use std::collections::VecDeque;

/// Samples a second, one channel.
pub const RATE: usize = 48_000;
const PER_MS: f64 = RATE as f64 / 1000.0;
/// So much sound waits at least: a piece from the phone is 20 ms, an output takes 10 ms at once, and a little more.
const SPARE: f64 = 35.0;
/// Further off than this it jumps. Below, it plays a little faster or slower, and nobody hears that.
const JUMP: f64 = 140.0;
/// Off by more than this it uses quiet moments, between two words, until it is near again. Nobody hears that either.
const FAR: f64 = 40.0;
const NEAR: f64 = 8.0;
/// So little is quiet, and so many samples of it are worth using: 5 ms.
const QUIET: f32 = 0.01;
const MOMENT: usize = 240;
/// A picture may hold the sound back this much, and no more.
const MOST: f64 = 400.0;
/// The middle one of so many pictures tells how late they are.
const PICTURES: usize = 9;
/// How long sound fades at a gap, in samples. Without that every gap would click.
const FADE: usize = 240;

#[derive(Default)]
pub struct Stream {
    waiting: VecDeque<f32>,
    /// When the first of the waiting samples was taken, by the phone's clock.
    first: f64,
    /// How much later the pieces arrive than they were taken: the usual, and the worst of late.
    arrives: Option<(f64, f64)>,
    /// An output takes sound this much before it's heard. So long before it has to be here.
    ahead: f64,
    /// How much later a picture is shown than it was taken.
    shown: Option<f64>,
    /// The same for each of the last pictures. One that took long to draw is no reason to hold back the sound.
    pictures: VecDeque<f64>,
    /// The part of a sample that was already played.
    part: f64,
    /// 0 when silent, 1 when playing, in between while fading.
    loud: f32,
    last: f32,
    /// It is too far from where it should be, and uses quiet moments.
    comes_closer: bool,
    /// What is left of the sound before a jump. It dies away under the new one, because a sudden end would click.
    left: f32,
    level: f32,
    /// How often it had to leave out sound that could be heard, and how often there was none left to play.
    pub jumps: u32,
    pub dry: u32,
    /// How often it used a quiet moment to come closer.
    pub moments: u32,
    /// How often the output ran out, because this computer was too busy to fill it in time.
    pub busy: u32,
}

impl Stream {
    /// A piece of sound. `taken` is when its first sample was taken, `now` is this computer's clock.
    pub fn push(&mut self, samples: &[u8], taken: f64, now: f64) {
        let count = samples.len() / 2;
        if count == 0 {
            return;
        }
        let end = self.first + self.waiting.len() as f64 / PER_MS;
        if self.waiting.is_empty() || (taken - end).abs() > 60.0 {
            // The beginning, or something went missing on the way.
            self.waiting.clear();
            self.first = taken;
            self.begin_anew()
        }
        let values = samples.chunks_exact(2).map(|b| i16::from_le_bytes([b[0], b[1]]) as f32 / 32768.0);
        let mut most = 0.0f32;
        self.waiting.extend(values.inspect(|v| most = most.max(v.abs())));
        self.level = most.max(self.level * 0.8);
        let late = now - (taken + count as f64 / PER_MS);
        let (usual, worst) = self.arrives.unwrap_or((late, late));
        self.arrives = Some((usual + (late - usual) * 0.02, late.max(worst - (worst - usual) * 0.01)));
        // Nobody plays it. Then only the newest is worth keeping.
        while self.waiting.len() > RATE {
            self.waiting.pop_front();
            self.first += 1.0 / PER_MS
        }
    }

    /// A picture taken then is shown now.
    pub fn picture(&mut self, taken: f64, now: f64) {
        if self.pictures.len() == PICTURES {
            self.pictures.pop_front();
        }
        self.pictures.push_back(now - taken);
        let mut sorted: Vec<f64> = self.pictures.iter().copied().collect();
        sorted.sort_by(f64::total_cmp);
        self.shown = Some(sorted[sorted.len() / 2])
    }

    /// How much later than it was taken the sound is to be heard.
    fn late(&self) -> Option<f64> {
        let (usual, worst) = self.arrives?;
        let least = worst.max(usual) + self.ahead + SPARE;
        Some(self.shown.map_or(least, |s| s.clamp(least, least + MOST)))
    }

    /// Fills the next piece, which is heard so many milliseconds after `now`.
    pub fn pull(&mut self, out: &mut [f32], now: f64, ahead: f64) {
        self.ahead = ahead.max(self.ahead * 0.999);
        let now = now + ahead;
        let Some(late) = self.late() else { return out.fill(0.0) };
        // Where the sound should be, and how far it is from there.
        let mut behind = now - late - self.first;
        self.comes_closer = behind.abs() > if self.comes_closer { NEAR } else { FAR };
        while self.comes_closer && behind > 0.0 && self.is_quiet_for(MOMENT) {
            self.waiting.drain(..MOMENT);
            self.moments += 1;
            self.first += MOMENT as f64 / PER_MS;
            behind -= MOMENT as f64 / PER_MS
        }
        if behind > JUMP {
            self.jumps += (self.loud > 0.0) as u32;
            let skip = ((behind * PER_MS) as usize).min(self.waiting.len());
            self.waiting.drain(..skip);
            self.first += skip as f64 / PER_MS;
            self.begin_anew()
        }
        let early = behind < -JUMP
            || self.loud == 0.0 && behind < 0.0
            || self.comes_closer && behind < 0.0 && self.is_quiet_for(out.len());
        let pace = 1.0 + (behind / 1000.0 * 0.4).clamp(-0.008, 0.008);
        for v in out {
            let there = !early && self.waiting.len() > 1;
            self.dry += (!early && !there && self.loud == 1.0) as u32;
            self.loud = (self.loud + if there { 1.0 } else { -1.0 } / FADE as f32).clamp(0.0, 1.0);
            if there {
                let part = self.part as f32;
                self.last = self.waiting[0] * (1.0 - part) + self.waiting[1] * part;
                self.part += pace;
                while self.part >= 1.0 && !self.waiting.is_empty() {
                    self.waiting.pop_front();
                    self.first += 1.0 / PER_MS;
                    self.part -= 1.0
                }
            }
            self.left *= 1.0 - 8.0 / FADE as f32;
            *v = self.last * self.loud + self.left
        }
    }

    fn is_quiet_for(&self, samples: usize) -> bool {
        self.waiting.len() > samples && self.waiting.iter().take(samples).all(|v| v.abs() < QUIET)
    }

    /// The next sample has nothing to do with the last one.
    fn begin_anew(&mut self) {
        self.left += self.last * self.loud;
        self.loud = 0.0
    }

    /// The loudest moment of late, from 0 to 1, for a meter.
    pub fn level(&self) -> f32 {
        self.level
    }

    /// The microphone is off. The next sound starts anew.
    pub fn stop(&mut self) {
        *self = Stream {
            shown: self.shown,
            pictures: std::mem::take(&mut self.pictures),
            jumps: self.jumps,
            dry: self.dry,
            moments: self.moments,
            busy: self.busy,
            ..Stream::default()
        }
    }
}

/// How a test tone sounds: how loud, its largest step, how many silences of 10 ms, and how many waves a second.
pub fn measure(sound: &[f32]) -> serde_json::Value {
    let loud = sound.iter().fold(0.0f32, |m, v| m.max(v.abs()));
    let rough = sound.windows(2).map(|w| (w[1] - w[0]).abs()).fold(0.0f32, f32::max);
    let gaps = sound.chunks(RATE / 100).filter(|c| c.iter().all(|v| v.abs() < loud * 0.1)).count();
    let waves = sound.windows(2).filter(|w| w[0] < 0.0 && w[1] >= 0.0).count() as f32;
    let seconds = sound.len() as f32 / RATE as f32;
    serde_json::json!({
        "loud": loud,
        "rough": rough,
        "gaps": gaps,
        "waves": waves / seconds.max(0.01),
        "seconds": seconds
    })
}

/// How much something is like a recording, piece by piece.
pub struct Likeness {
    pub pieces: usize,
    /// 19 of 20 pieces are at least this much like it: 1 is the same, 0 nothing like it.
    pub least: f32,
    /// Half of the pieces are at least this much like it.
    pub half: f32,
    /// The worst piece: how much like it, how loud it is, and where in the sound, in seconds.
    pub worst: (f32, f32, f32),
    /// Up to eight bad pieces: when, how much like it, and for each half where in the recording it fits best and how
    /// well. It tells whether something is missing, or sounds different.
    pub bad: Vec<[f32; 6]>,
}

/// Compares what was heard with a recording that went round and round, in pieces of 62.5 ms. Silent ones don't count.
/// To stay in step with the picture the sound may play a little faster or slower, so each piece is tried that way too.
/// It may also leave out or add some silence. So where a piece is quiet, what comes before and after may lie up to
/// 60 ms closer together or further apart than in the recording. Audible sound left out still counts as different.
pub fn alike(heard: &[f32], recording: &[f32]) -> Likeness {
    // Every sixth sample is enough to go through, once everything above some 900 Hz is gone. Higher sounds would seem
    // different when they come only a tenth of a millisecond later.
    let duller = |all: &[f32]| all.windows(26).map(|w| w.iter().sum::<f32>() / 26.0).collect::<Vec<_>>();
    let fewer = |all: &[f32]| duller(&duller(all)).into_iter().step_by(6).collect::<Vec<_>>();
    let (heard, mut source) = (fewer(heard), fewer(recording));
    let piece = RATE / 6 / 16;
    source.extend_from_within(..piece.min(source.len()));
    let at_pace = |pace: f32| {
        let place = |i: usize| (i as f32 * pace, (i as f32 * pace) as usize);
        let between = |(at, i): (f32, usize)| source[i] + (source[i + 1] - source[i]) * (at - i as f32);
        (0..).map(place).take_while(|p| p.1 + 1 < source.len()).map(between).collect::<Vec<f32>>()
    };
    let sources = [at_pace(0.994), at_pace(1.0), at_pace(1.006)];
    let energy = |all: &[f32]| all.iter().map(|v| v * v).sum::<f32>();
    let like = |a: &[f32], b: &[f32]| {
        a.iter().zip(b).map(|(a, b)| a * b).sum::<f32>() / (energy(a) * energy(b)).sqrt().max(1e-6)
    };
    let straight = |p: &[f32]| sources.iter().flat_map(|s| s.windows(p.len())).map(|s| like(p, s)).fold(0.0, f32::max);
    // Cut at `at`: the best of all places where the first part fits well, with the second one near to where it belongs.
    let apart = 60 * RATE / 6 / 1000;
    let in_two = |p: &[f32], at: usize| {
        let (a, b) = p.split_at(at);
        let (of_a, of_b) = (energy(a), energy(b));
        let fits = source.windows(at).enumerate().map(|(i, s)| (i, like(a, s))).filter(|f| f.1 > 0.9);
        let both = |(i, first): (usize, f32)| {
            let near =
                &source[(i + at).saturating_sub(apart).min(source.len())..(i + at + apart + b.len()).min(source.len())];
            let second = near.windows(b.len()).map(|s| like(b, s)).fold(0.0, f32::max);
            (first * of_a + second * of_b) / (of_a + of_b)
        };
        fits.map(both).fold(0.0, f32::max)
    };
    // The middle of each quiet moment of 3 ms, away from the ends.
    let moments = |p: &[f32]| {
        let quiet = |i: &usize| p[i - 12..i + 12].iter().all(|v| v.abs() < QUIET);
        (piece / 5..piece * 4 / 5).step_by(12).filter(quiet).collect::<Vec<_>>()
    };
    let best = |p: &[f32]| {
        let whole = straight(p);
        if whole > 0.95 {
            return whole;
        }
        moments(p).into_iter().map(|at| in_two(p, at)).fold(whole, f32::max)
    };
    let loud_enough = |p: &(usize, &[f32])| energy(p.1) > piece as f32 * 1e-4;
    let told = |(n, p): (usize, &[f32])| (best(p), (energy(p) / piece as f32).sqrt(), n as f32 * 0.0625);
    let mut all: Vec<_> = heard.chunks_exact(piece).enumerate().filter(loud_enough).map(told).collect();
    all.sort_by(|a, b| a.0.total_cmp(&b.0));
    let at = |i: usize| all.get(i).copied().unwrap_or_default();
    let fits = |p: &[f32]| {
        let all = source.windows(p.len()).enumerate().map(|(i, s)| (i as f32 * 6.0 / RATE as f32, like(p, s)));
        all.max_by(|a, b| a.1.total_cmp(&b.1)).unwrap_or_default()
    };
    let explain = |t: &(f32, f32, f32)| {
        let from = (t.2 / 0.0625).round() as usize * piece;
        let (a, b) = heard[from..from + piece].split_at(piece / 2);
        let (a, b) = (fits(a), fits(b));
        [t.2, t.0, a.0, a.1, b.0, b.1]
    };
    let bad = all.iter().take_while(|t| t.0 < 0.9).take(8).map(explain).collect();
    Likeness { bad, pieces: all.len(), least: at(all.len() / 20).0, half: at(all.len() / 2).0, worst: at(0) }
}

/// Something that sound can be played into.
#[derive(Clone, Debug, PartialEq)]
pub struct Outlet {
    pub id: String,
    pub name: String,
    /// What is played into it comes out as a microphone for other programs.
    pub cable: bool,
}

/// The names of cables that people use, in small letters.
const CABLES: [&str; 6] = ["cable input", "cable in ", "voicemeeter", "virtual audio cable", "line 1 (virtual", "vac "];

impl Outlet {
    pub fn new(id: String, name: String) -> Outlet {
        let small = name.to_lowercase();
        Outlet { cable: CABLES.iter().any(|c| small.contains(c)), id, name }
    }

    /// The microphone a call has to use, as far as the name tells.
    pub fn microphone(&self) -> String {
        if self.name.contains("CABLE") {
            self.name.replacen("Input", "Output", 1).replacen("CABLE In ", "CABLE Output ", 1)
        } else if self.name.to_lowercase().contains("voicemeeter") {
            self.name.replacen("Input", "Output", 1)
        } else {
            self.name.clone()
        }
    }
}

/// The one to use: what somebody chose, or else the first cable. Loudspeakers are never chosen by themselves, because
/// a call would hear itself.
pub fn best<'a>(all: &'a [Outlet], chosen: &str) -> Option<&'a Outlet> {
    all.iter().find(|o| o.id == chosen).or(all.iter().find(|o| o.cable))
}

#[cfg(test)]
mod tests {
    use super::*;

    const PIECE: usize = 960;

    /// A tone, as the phone would send it. Its clock began a while ago.
    fn piece(n: usize) -> (Vec<u8>, f64) {
        let tone = |i: usize| ((i as f64 / 48.0 * std::f64::consts::TAU / 2.0).sin() * 12000.0) as i16;
        let bytes = (0..PIECE).flat_map(|i| tone(n * PIECE + i).to_le_bytes()).collect();
        (bytes, 5_000_000.0 + n as f64 * 20.0)
    }

    /// Plays so many seconds with this much delay for each piece, and gives back everything that was heard.
    fn play(seconds: usize, drift: f64, delay: impl Fn(usize) -> f64, pictures: Option<f64>) -> (Stream, Vec<f32>) {
        let mut s = Stream::default();
        let mut heard = vec![];
        let mut next = 0;
        for tick in 0..seconds * 100 {
            let now = tick as f64 * 10.0;
            // The end of a piece is when it leaves.
            while (next + 1) as f64 * 20.0 * drift + delay(next) <= now {
                let (bytes, taken) = piece(next);
                s.push(&bytes, taken, now);
                next += 1
            }
            if let Some(late) = pictures {
                s.picture(5_000_000.0 + now / drift - late, now)
            }
            let mut out = [0.0; 480];
            s.pull(&mut out, now, 0.0);
            heard.extend(out)
        }
        (s, heard)
    }

    /// The largest step from one sample to the next. A tone of 500 Hz has small ones only, a click a large one.
    fn roughest(heard: &[f32]) -> f32 {
        heard.windows(2).map(|w| (w[1] - w[0]).abs()).fold(0.0, f32::max)
    }

    #[test]
    fn a_recording_is_known_again() {
        let mut dice = 1u32;
        let mut wave = 0.0;
        let recording: Vec<f32> = (0..RATE * 2)
            .map(|_| {
                dice = dice.wrapping_mul(1664525).wrapping_add(1013904223);
                wave += ((dice >> 16) as f32 / 65536.0 - 0.5 - wave) * 0.05;
                wave
            })
            .collect();
        let heard: Vec<f32> = recording[30_000..].iter().map(|v| v * 0.5).collect();
        assert!(alike(&heard, &recording).least > 0.98);
        let other: Vec<f32> = heard.iter().rev().copied().collect();
        assert!(alike(&other, &recording).least < 0.5)
    }

    #[test]
    fn only_silence_may_be_left_out() {
        let mut dice = 1u32;
        let mut wave = 0.0;
        let recording: Vec<f32> = (0..RATE * 3)
            .map(|i| {
                dice = dice.wrapping_mul(1664525).wrapping_add(1013904223);
                wave += ((dice >> 16) as f32 / 65536.0 - 0.5 - wave) * 0.05;
                if i % 4800 < 3600 {
                    wave
                } else {
                    0.0
                }
            })
            .collect();
        let without = |from: usize| {
            let words = recording.chunks(4800).flat_map(move |w| w[..from].iter().chain(&w[from + 700..]).copied());
            alike(&words.collect::<Vec<f32>>(), &recording).least
        };
        assert!(without(3800) > 0.95, "{}", without(3800));
        assert!(without(1500) < 0.9, "{}", without(1500))
    }

    #[test]
    fn a_voice_comes_out_as_it_went_in() {
        let mut dice = 1u32;
        let mut wave = 0.0;
        let recording: Vec<f32> = (0..RATE * 4)
            .map(|i| {
                dice = dice.wrapping_mul(1664525).wrapping_add(1013904223);
                let hiss = (dice >> 16) as f32 / 65536.0 - 0.5;
                wave += (hiss - wave) * 0.08;
                // Now dull as an O, now sharp as an S.
                wave * (i as f32 / 9000.0).sin() + hiss * 0.15 * (i as f32 / 7000.0).cos().max(0.0)
            })
            .collect();
        let bytes: Vec<u8> = recording.iter().flat_map(|v| ((v * 32767.0) as i16).to_le_bytes()).collect();
        let mut s = Stream::default();
        let mut heard = vec![];
        let mut next = 0;
        for tick in 0..900 {
            let now = tick as f64 * 10.0;
            while (next + 1) as f64 * 20.0 + if next % 7 == 6 { 25.0 } else { 0.0 } <= now {
                let at = next * PIECE * 2 % bytes.len();
                s.push(&bytes[at..at + PIECE * 2], 5_000.0 + next as f64 * 20.0, now);
                if next % 2 == 0 {
                    s.picture(5_000.0 + next as f64 * 20.0 - (next % 5) as f64 * 9.0, now)
                }
                next += 1
            }
            let mut out = [0.0; 480];
            s.pull(&mut out, now, (tick % 3) as f64 * 4.0);
            heard.extend(out)
        }
        let Likeness { least, pieces, .. } = alike(&heard[RATE * 2..], &recording);
        assert!(pieces > 50 && least > 0.9, "{least} of {pieces}")
    }

    /// Windows takes sound a while before it's heard, and a quick PC shows its pictures soon.
    #[test]
    fn an_output_that_takes_it_early_never_runs_dry() {
        let (mut s, mut next, mut heard) = (Stream::default(), 0, vec![]);
        for tick in 0..1000 {
            let now = tick as f64 * 10.0;
            while (next + 1) as f64 * 20.0 + (next * 7 % 5) as f64 * 4.0 <= now {
                let (bytes, taken) = piece(next);
                s.push(&bytes, taken, now);
                s.picture(taken, now + 15.0);
                next += 1
            }
            let mut out = [0.0; 480];
            s.pull(&mut out, now, 30.0);
            heard.extend(out)
        }
        let told = measure(&heard[RATE * 3..]);
        assert_eq!(s.dry, 0);
        assert!((told["waves"].as_f64().unwrap() - 500.0).abs() < 5.0, "{told}")
    }

    #[test]
    fn a_jump_is_not_a_click() {
        let mut s = Stream::default();
        let mut heard = vec![];
        for tick in 0..600 {
            let now = tick as f64 * 10.0;
            if tick % 2 == 1 {
                let (bytes, taken) = piece(tick / 2);
                s.push(&bytes, taken, now + 10.0)
            }
            // The pictures are slow for a while, and then quick again.
            s.picture(5_000_000.0 + now - if tick < 300 { 330.0 } else { 40.0 }, now);
            let mut out = [0.0; 480];
            s.pull(&mut out, now, 0.0);
            heard.extend(out)
        }
        assert!(roughest(&heard) < 0.05, "{}", roughest(&heard));
        assert!(6_000.0 - (s.first - 5_000_000.0) < 120.0, "it caught up")
    }

    /// Words with short pauses, over a network that holds everything back for 0.3 seconds every eight seconds.
    #[test]
    fn a_stumbling_network_costs_little() {
        let word = |i: usize| {
            if i % 24_000 < 19_000 {
                (i as f64 / 48.0 * std::f64::consts::TAU / 5.0).sin() * 9000.0
            } else {
                0.0
            }
        };
        let (mut s, mut next) = (Stream::default(), 0);
        for tick in 0..6400 {
            let now = tick as f64 * 10.0;
            let held = |n: usize| if n % 400 > 384 { (400 - n % 400) as f64 * 20.0 } else { 0.0 };
            while (next + 1) as f64 * 20.0 + held(next) <= now {
                let bytes: Vec<u8> = (0..PIECE).flat_map(|i| (word(next * PIECE + i) as i16).to_le_bytes()).collect();
                s.push(&bytes, 5_000.0 + next as f64 * 20.0, now);
                next += 1
            }
            s.pull(&mut [0.0; 480], now, 0.0)
        }
        assert_eq!(s.jumps, 0, "it only leaves out silence");
        assert!(s.dry <= 8, "{} times without sound in 8 stumbles", s.dry)
    }

    #[test]
    fn a_restless_network_is_not_heard() {
        let (_, heard) = play(6, 1.0, |n| 5.0 + (n * 7 % 5) as f64 * 5.0, None);
        assert!(roughest(&heard) < 0.03, "{}", roughest(&heard));
        let quiet = heard[RATE..].chunks(480).filter(|c| c.iter().all(|v| v.abs() < 0.05)).count();
        assert_eq!(quiet, 0);
    }

    #[test]
    fn clocks_that_run_apart_are_not_heard() {
        for drift in [0.9997, 1.0003] {
            let (s, heard) = play(60, drift, |_| 8.0, None);
            assert!(roughest(&heard) < 0.03, "{drift}: {}", roughest(&heard));
            assert!((s.waiting.len() as f64 / PER_MS) < 90.0, "{drift}: {} waiting", s.waiting.len());
        }
    }

    #[test]
    fn sound_waits_for_the_picture() {
        let (s, _) = play(12, 1.0, |_| 5.0, Some(160.0));
        let heard = 12_000.0 - (s.first - 5_000_000.0);
        assert!((heard - 160.0).abs() < 25.0, "heard {heard} ms late");
        let (s, _) = play(6, 1.0, |_| 5.0, None);
        let heard = 6_000.0 - (s.first - 5_000_000.0);
        assert!(heard < 75.0, "without a picture it is quick: {heard}");
    }

    #[test]
    fn a_gap_fades_and_it_goes_on() {
        let (_, heard) = play(6, 1.0, |n| if n >= 100 { 700.0 } else { 5.0 }, None);
        assert!(roughest(&heard) < 0.05, "{}", roughest(&heard));
        assert!(heard[RATE * 5..].iter().any(|v| v.abs() > 0.3));
    }

    #[test]
    fn cables_are_known_by_name() {
        let all = [
            Outlet::new("a".into(), "Speakers (Realtek(R) Audio)".into()),
            Outlet::new("b".into(), "CABLE Input (VB-Audio Virtual Cable)".into()),
            Outlet::new("c".into(), "VoiceMeeter Input (VB-Audio VoiceMeeter VAIO)".into()),
        ];
        assert_eq!(best(&all, "").map(|o| o.id.as_str()), Some("b"));
        assert_eq!(best(&all, "c").map(|o| o.id.as_str()), Some("c"));
        assert_eq!(best(&all[..1], ""), None);
        assert_eq!(all[1].microphone(), "CABLE Output (VB-Audio Virtual Cable)");
    }
}
