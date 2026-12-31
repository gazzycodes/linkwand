//! Hearts, confetti and the rest: where each piece is at any moment.
use crate::gpu::{Flying, MOST_FLYING};
use crate::look::{colour, Look};
use crate::person::Face;
use std::time::Instant;

struct Piece {
    /// Seconds after the start.
    born: f32,
    lives: f32,
    from: [f32; 2],
    speed: [f32; 2],
    falls: f32,
    size: f32,
    spin: f32,
    tint: [f32; 3],
    kind: f32,
}

#[derive(Default)]
pub struct Flight {
    started: Option<Instant>,
    pieces: Vec<Piece>,
}

const HEART: f32 = 1.0;
const PAPER: f32 = 2.0;
const STAR: f32 = 3.0;
const SPARK: f32 = 4.0;

impl Flight {
    /// One reaction at a time. A new one replaces what is left of the last.
    pub fn start(&mut self, kind: &str, face: Face, look: &Look) {
        let mut dice = Dice(self.started.map_or(7, |t| t.elapsed().as_nanos() as u64 | 1));
        let mine = [colour(&look.first), colour(&look.second)];
        let mut made = vec![];
        for i in 0..MOST_FLYING {
            let k = i as f32 / MOST_FLYING as f32;
            made.push(match kind {
                "confetti" => confetti(k, &mut dice),
                "stars" => rising(STAR, k, &mut dice, [[1.0, 0.82, 0.3], [1.0, 0.95, 0.7]]),
                "fireworks" => firework(i, &mut dice, &mine),
                _ => rising(HEART, k, &mut dice, [[1.0, 0.24, 0.42], [1.0, 0.45, 0.62]]),
            });
        }
        let _ = face;
        self.pieces = made;
        self.started = Some(Instant::now())
    }

    pub fn now(&mut self, wide: f32) -> Vec<Flying> {
        let Some(started) = self.started else { return vec![] };
        let t = started.elapsed().as_secs_f32();
        self.pieces.retain(|p| t < p.born + p.lives);
        self.pieces.iter().filter(|p| t >= p.born).map(|p| p.at(t - p.born, wide)).collect()
    }
}

impl Piece {
    fn at(&self, t: f32, wide: f32) -> Flying {
        // Air slows everything down, and what falls ends up falling evenly.
        let drag = (1.0 - (-t * 1.6).exp()) / 1.6;
        let x = self.from[0] + (self.speed[0] * drag + (t * 3.0 + self.spin * 5.0).sin() * 0.012) / wide;
        let y = self.from[1] + self.speed[1] * drag + self.falls * (t - drag);
        let age = t / self.lives;
        let faint = ((age - 0.7) / 0.3).clamp(0.0, 0.99);
        let grown = (t * 7.0).min(1.0);
        let flat = if self.kind == PAPER { 0.35 + 0.65 * (t * (3.0 + self.spin)).cos().abs() } else { 1.0 };
        let turned = if self.kind == PAPER { t * self.spin * 3.0 } else { (t * 2.4 + self.spin).sin() * 0.22 };
        let [r, g, b] = self.tint;
        Flying { place: [x, y, self.size * grown * flat, turned], tint: [r, g, b, self.kind + faint] }
    }
}

fn rising(kind: f32, k: f32, dice: &mut Dice, tints: [[f32; 3]; 2]) -> Piece {
    let mix = dice.roll();
    Piece {
        born: k * 1.6,
        lives: 1.9 + dice.roll() * 0.9,
        from: [0.06 + dice.roll() * 0.88, 1.06],
        speed: [(dice.roll() - 0.5) * 0.25, -1.0 - dice.roll() * 0.7],
        falls: -0.12,
        size: 0.022 + dice.roll().powi(2) * 0.05,
        spin: dice.roll() * 6.0,
        tint: std::array::from_fn(|i| tints[0][i] + (tints[1][i] - tints[0][i]) * mix),
        kind,
    }
}

fn confetti(k: f32, dice: &mut Dice) -> Piece {
    const TINTS: [[f32; 3]; 6] =
        [[1.0, 0.3, 0.4], [1.0, 0.8, 0.25], [0.3, 0.85, 0.55], [0.3, 0.65, 1.0], [0.7, 0.45, 1.0], [1.0, 1.0, 1.0]];
    let left = dice.roll() < 0.5;
    let inward = if left { 1.0 } else { -1.0 };
    Piece {
        born: k * 0.25,
        lives: 2.6 + dice.roll() * 1.0,
        from: [if left { -0.02 } else { 1.02 }, 0.85 + dice.roll() * 0.1],
        speed: [inward * (0.5 + dice.roll() * 2.1), -1.1 - dice.roll() * 1.5],
        falls: 0.42,
        size: 0.012 + dice.roll() * 0.012,
        spin: dice.roll() * 4.0 - 2.0,
        tint: TINTS[(dice.roll() * 5.99) as usize],
        kind: PAPER,
    }
}

fn firework(i: usize, dice: &mut Dice, mine: &[[f32; 4]; 2]) -> Piece {
    let burst = i % 4;
    let middle = [[0.2, 0.28], [0.8, 0.22], [0.38, 0.14], [0.67, 0.36]][burst];
    let (turn, reach) = (dice.roll() * std::f32::consts::TAU, 0.35 + dice.roll() * 0.45);
    let tint = mine[burst % 2];
    Piece {
        born: burst as f32 * 0.38,
        lives: 1.2 + dice.roll() * 0.6,
        from: middle,
        speed: [turn.cos() * reach, turn.sin() * reach],
        falls: 0.2,
        size: 0.02 + dice.roll() * 0.02,
        spin: 0.0,
        tint: [tint[0] * 1.3, tint[1] * 1.3, tint[2] * 1.3],
        kind: SPARK,
    }
}

/// Good enough for confetti.
struct Dice(u64);

impl Dice {
    fn roll(&mut self) -> f32 {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 7;
        self.0 ^= self.0 << 17;
        (self.0 >> 40) as f32 / (1u64 << 24) as f32
    }
}
