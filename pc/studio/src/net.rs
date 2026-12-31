//! Runs the small networks that find people and faces. It knows only the kinds of steps they are made of, so it needs
//! no library, and each takes a few milliseconds on one processor core. `models/pack.py` makes the files it reads.
use anyhow::{bail, ensure, Context, Result};

/// Numbers in rows, columns and channels, channels next to each other.
#[derive(Clone, Copy, Default, Debug)]
struct Shape {
    height: usize,
    width: usize,
    depth: usize,
}

impl Shape {
    fn len(self) -> usize {
        self.height * self.width * self.depth
    }
}

enum Kind {
    /// Weights are ordered by input channel first, then output channel, because that is the order they're used in.
    Conv {
        kernel: (usize, usize),
        stride: usize,
        weights: Vec<f32>,
        bias: Vec<f32>,
    },
    Depthwise {
        kernel: (usize, usize),
        stride: usize,
        weights: Vec<f32>,
        bias: Vec<f32>,
    },
    /// Doubles both sides, with four new pixels from each old one.
    UpConv {
        weights: Vec<f32>,
        bias: Vec<f32>,
    },
    Relu,
    HardSwish,
    Logistic,
    Add,
    Mul,
    Mean,
    Grow {
        corners: bool,
        half: bool,
    },
    /// More channels, and the new ones are empty.
    Deepen,
    /// Half of both sides, keeping the largest of every four.
    Largest,
}

struct Step {
    kind: Kind,
    out: usize,
    a: usize,
    b: usize,
    shape: Shape,
}

pub struct Net {
    pub height: usize,
    pub width: usize,
    steps: Vec<Step>,
    shapes: Vec<Shape>,
    values: Vec<Vec<f32>>,
}

struct Bytes<'a>(&'a [u8]);

impl Bytes<'_> {
    fn number(&mut self) -> Result<usize> {
        let (two, rest) = self.0.split_first_chunk::<2>().context("the network file is cut off")?;
        self.0 = rest;
        Ok(u16::from_le_bytes(*two) as usize)
    }

    fn numbers<const N: usize>(&mut self) -> Result<[usize; N]> {
        let mut out = [0; N];
        for v in &mut out {
            *v = self.number()?
        }
        Ok(out)
    }

    fn weights(&mut self, count: usize) -> Result<Vec<f32>> {
        (0..count).map(|_| Ok(half(self.number()? as u16))).collect()
    }
}

/// Half precision, as graphics cards use it.
fn half(bits: u16) -> f32 {
    let sign = if bits >> 15 == 1 { -1.0 } else { 1.0 };
    let (exponent, fraction) = ((bits >> 10 & 31) as i32, (bits & 1023) as f32);
    match exponent {
        0 => sign * fraction * 2f32.powi(-24),
        31 => sign * f32::INFINITY,
        e => sign * (1.0 + fraction / 1024.0) * 2f32.powi(e - 15),
    }
}

/// From one row per output channel to one row per input channel.
fn turn(weights: Vec<f32>, outs: usize, places: usize, ins: usize) -> Vec<f32> {
    let mut turned = vec![0.0; weights.len()];
    for o in 0..outs {
        for p in 0..places {
            for i in 0..ins {
                turned[(p * ins + i) * outs + o] = weights[(o * places + p) * ins + i];
            }
        }
    }
    turned
}

impl Net {
    pub fn load(file: &[u8]) -> Result<Net> {
        let mut file = Bytes(file.strip_prefix(b"SKN1").context("not a network file")?);
        let [height, width, count, tensors] = file.numbers()?;
        let mut shapes = vec![Shape::default(); tensors];
        shapes[0] = Shape { height, width, depth: 3 };
        let mut steps = Vec::with_capacity(count);
        for _ in 0..count {
            let [kind, out, a, b] = file.numbers()?;
            ensure!(out < tensors && a < tensors && b < tensors, "the network file is damaged");
            let from = shapes[a];
            let (kind, shape) = read_step(kind, from, &mut file)?;
            shapes[out] = shape;
            steps.push(Step { kind, out, a, b, shape });
        }
        let values = shapes.iter().map(|s| vec![0.0; s.len()]).collect();
        Ok(Net { height, width, steps, shapes, values })
    }

    /// Where the picture goes: red, green and blue from 0 to 1, row by row.
    pub fn picture(&mut self) -> &mut [f32] {
        &mut self.values[0]
    }

    /// How much of each pixel is a person, from 0 to 1.
    pub fn run(&mut self) -> &[f32] {
        for step in &self.steps {
            let mut out = std::mem::take(&mut self.values[step.out]);
            let a = &self.values[step.a];
            work(step, a, self.shapes[step.a], &self.values[step.b], self.shapes[step.b], &mut out);
            self.values[step.out] = out;
        }
        self.answer(0)
    }

    /// What the last steps found: 0 is the very last one, 1 the one before.
    pub fn answer(&self, from_the_end: usize) -> &[f32] {
        &self.values[self.steps.iter().rev().nth(from_the_end).map_or(0, |s| s.out)]
    }
}

fn read_step(kind: usize, from: Shape, file: &mut Bytes) -> Result<(Kind, Shape)> {
    Ok(match kind {
        1 => {
            let [outs, ins, kh, kw, stride] = file.numbers()?;
            ensure!(ins == from.depth && stride > 0, "the network file is damaged");
            let weights = turn(file.weights(outs * kh * kw * ins)?, outs, kh * kw, ins);
            let bias = file.weights(outs)?;
            let shape = Shape { height: from.height.div_ceil(stride), width: from.width.div_ceil(stride), depth: outs };
            (Kind::Conv { kernel: (kh, kw), stride, weights, bias }, shape)
        }
        2 => {
            let [depth, kh, kw, stride] = file.numbers()?;
            ensure!(depth == from.depth && stride > 0, "the network file is damaged");
            let weights = file.weights(kh * kw * depth)?;
            let bias = file.weights(depth)?;
            let shape = Shape { height: from.height.div_ceil(stride), width: from.width.div_ceil(stride), depth };
            (Kind::Depthwise { kernel: (kh, kw), stride, weights, bias }, shape)
        }
        3 => (Kind::Relu, from),
        4 => (Kind::HardSwish, from),
        5 => (Kind::Logistic, from),
        6 => (Kind::Add, from),
        7 => (Kind::Mul, from),
        8 => (Kind::Mean, Shape { height: 1, width: 1, depth: from.depth }),
        9 => {
            let [height, width, corners, half] = file.numbers()?;
            (Kind::Grow { corners: corners == 1, half: half == 1 }, Shape { height, width, depth: from.depth })
        }
        10 => {
            let [outs, ins] = file.numbers()?;
            ensure!(ins == from.depth, "the network file is damaged");
            let weights = file.weights(outs * 4 * ins)?;
            let bias = file.weights(outs)?;
            (Kind::UpConv { weights, bias }, Shape { height: from.height * 2, width: from.width * 2, depth: outs })
        }
        11 => {
            let depth = file.number()?;
            ensure!(depth >= from.depth, "the network file is damaged");
            (Kind::Deepen, Shape { depth, ..from })
        }
        12 => (Kind::Largest, Shape { height: from.height / 2, width: from.width / 2, depth: from.depth }),
        k => bail!("unknown step {k}"),
    })
}

/// Does one step, with the wider instructions of newer processors where there are any.
fn work(step: &Step, a: &[f32], from: Shape, b: &[f32], second: Shape, out: &mut [f32]) {
    #[cfg(target_arch = "x86_64")]
    {
        #[target_feature(enable = "avx2,fma")]
        unsafe fn wide(step: &Step, a: &[f32], from: Shape, b: &[f32], second: Shape, out: &mut [f32]) {
            compute::<true>(step, a, from, b, second, out)
        }
        if is_x86_feature_detected!("avx2") && is_x86_feature_detected!("fma") {
            return unsafe { wide(step, a, from, b, second, out) };
        }
    }
    compute::<{ cfg!(target_arch = "aarch64") }>(step, a, from, b, second, out)
}

#[inline(always)]
fn mul_add<const FUSED: bool>(a: f32, b: f32, c: f32) -> f32 {
    if FUSED {
        a.mul_add(b, c)
    } else {
        a * b + c
    }
}

#[inline(always)]
fn compute<const F: bool>(step: &Step, a: &[f32], from: Shape, b: &[f32], second: Shape, out: &mut [f32]) {
    let to = step.shape;
    match &step.kind {
        Kind::Conv { kernel, stride, weights, bias } => conv::<F>(a, from, out, to, *kernel, *stride, weights, bias),
        Kind::Depthwise { kernel, stride, weights, bias } => {
            depthwise::<F>(a, from, out, to, *kernel, *stride, weights, bias)
        }
        Kind::UpConv { weights, bias } => up_conv(a, from, out, to, weights, bias),
        Kind::Relu => each(a, out, |v| v.max(0.0)),
        Kind::HardSwish => each(a, out, |v| v * (v + 3.0).clamp(0.0, 6.0) / 6.0),
        Kind::Logistic => each(a, out, |v| 1.0 / (1.0 + (-v).exp())),
        Kind::Add => both(a, b, second, out, |x, y| x + y),
        Kind::Mul => both(a, b, second, out, |x, y| x * y),
        Kind::Mean => {
            out.fill(0.0);
            for pixel in a.chunks_exact(from.depth) {
                for (sum, v) in out.iter_mut().zip(pixel) {
                    *sum += v
                }
            }
            let count = (from.height * from.width) as f32;
            out.iter_mut().for_each(|v| *v /= count)
        }
        Kind::Grow { corners, half } => grow(a, from, out, to, *corners, *half),
        Kind::Deepen => {
            for (o, v) in out.chunks_exact_mut(to.depth).zip(a.chunks_exact(from.depth)) {
                o[..from.depth].copy_from_slice(v);
                o[from.depth..].fill(0.0)
            }
        }
        Kind::Largest => largest(a, from, out, to),
    }
}

#[inline(always)]
fn largest(a: &[f32], from: Shape, out: &mut [f32], to: Shape) {
    for (i, pixel) in out.chunks_exact_mut(to.depth).enumerate() {
        let (x, y) = (i % to.width * 2, i / to.width * 2);
        let corner = |dx: usize, dy: usize| &a[((y + dy) * from.width + x + dx) * from.depth..][..from.depth];
        pixel.copy_from_slice(corner(0, 0));
        for other in [corner(1, 0), corner(0, 1), corner(1, 1)] {
            for (o, v) in pixel.iter_mut().zip(other) {
                *o = o.max(*v)
            }
        }
    }
}

#[inline(always)]
fn each(a: &[f32], out: &mut [f32], f: impl Fn(f32) -> f32) {
    for (o, v) in out.iter_mut().zip(a) {
        *o = f(*v)
    }
}

/// The second one may be a single pixel, which then counts for all of them.
#[inline(always)]
fn both(a: &[f32], b: &[f32], second: Shape, out: &mut [f32], f: impl Fn(f32, f32) -> f32) {
    if b.len() == a.len() {
        for ((o, x), y) in out.iter_mut().zip(a).zip(b) {
            *o = f(*x, *y)
        }
        return;
    }
    for (o, x) in out.chunks_exact_mut(second.depth).zip(a.chunks_exact(second.depth)) {
        for ((o, x), y) in o.iter_mut().zip(x).zip(b) {
            *o = f(*x, *y)
        }
    }
}

/// How many rows or columns are missing before the first one, so that the result has the right size.
fn before(from: usize, to: usize, kernel: usize, stride: usize) -> isize {
    (((to - 1) * stride + kernel).saturating_sub(from) / 2) as isize
}

#[allow(clippy::too_many_arguments)]
#[inline(always)]
fn conv<const F: bool>(
    a: &[f32],
    from: Shape,
    out: &mut [f32],
    to: Shape,
    kernel: (usize, usize),
    stride: usize,
    weights: &[f32],
    bias: &[f32],
) {
    let (top, left) =
        (before(from.height, to.height, kernel.0, stride), before(from.width, to.width, kernel.1, stride));
    for y in 0..to.height {
        for x in 0..to.width {
            let pixel = &mut out[(y * to.width + x) * to.depth..][..to.depth];
            pixel.copy_from_slice(bias);
            for ky in 0..kernel.0 {
                let row = (y * stride + ky) as isize - top;
                if row < 0 || row >= from.height as isize {
                    continue;
                }
                // Neighbours in a row lie next to each other, and so do their weights: they count as one long input.
                let first = (x * stride) as isize - left;
                let (start, end) = ((-first).max(0), (from.width as isize - first).min(kernel.1 as isize));
                let many = (end - start).max(0) as usize * from.depth;
                let input = &a[(row as usize * from.width + (first + start) as usize) * from.depth..][..many];
                let place = (ky * kernel.1 + start as usize) * from.depth * to.depth;
                add_weighted::<F>(pixel, input, &weights[place..][..many * to.depth]);
            }
        }
    }
}

/// Adds every input times its row of weights, four inputs at a time.
#[inline(always)]
fn add_weighted<const F: bool>(pixel: &mut [f32], input: &[f32], weights: &[f32]) {
    let depth = pixel.len();
    let mut fours = input.chunks_exact(4);
    let mut rows = weights.chunks_exact(depth * 4);
    for (four, rows) in (&mut fours).zip(&mut rows) {
        let (w0, rest) = rows.split_at(depth);
        let (w1, rest) = rest.split_at(depth);
        let (w2, w3) = rest.split_at(depth);
        for (i, p) in pixel.iter_mut().enumerate() {
            let sum = mul_add::<F>(four[1], w1[i], mul_add::<F>(four[0], w0[i], *p));
            *p = mul_add::<F>(four[3], w3[i], mul_add::<F>(four[2], w2[i], sum));
        }
    }
    for (v, row) in fours.remainder().iter().zip(rows.remainder().chunks_exact(depth)) {
        for (p, w) in pixel.iter_mut().zip(row) {
            *p = mul_add::<F>(*v, *w, *p)
        }
    }
}

/// Adds neighbour after neighbour, each times its own weights, three neighbours at a time.
#[inline(always)]
fn add_each<const F: bool>(pixel: &mut [f32], input: &[f32], weights: &[f32]) {
    let depth = pixel.len();
    let mut threes = input.chunks_exact(depth * 3);
    let mut theirs = weights.chunks_exact(depth * 3);
    for (three, weights) in (&mut threes).zip(&mut theirs) {
        let ((v0, rest), (w0, others)) = (three.split_at(depth), weights.split_at(depth));
        let ((v1, v2), (w1, w2)) = (rest.split_at(depth), others.split_at(depth));
        for (i, p) in pixel.iter_mut().enumerate() {
            let sum = mul_add::<F>(v1[i], w1[i], mul_add::<F>(v0[i], w0[i], *p));
            *p = mul_add::<F>(v2[i], w2[i], sum)
        }
    }
    for (one, weights) in threes.remainder().chunks_exact(depth).zip(theirs.remainder().chunks_exact(depth)) {
        for ((p, v), w) in pixel.iter_mut().zip(one).zip(weights) {
            *p = mul_add::<F>(*v, *w, *p)
        }
    }
}

#[allow(clippy::too_many_arguments)]
#[inline(always)]
fn depthwise<const F: bool>(
    a: &[f32],
    from: Shape,
    out: &mut [f32],
    to: Shape,
    kernel: (usize, usize),
    stride: usize,
    weights: &[f32],
    bias: &[f32],
) {
    let depth = to.depth;
    let (top, left) =
        (before(from.height, to.height, kernel.0, stride), before(from.width, to.width, kernel.1, stride));
    for y in 0..to.height {
        for x in 0..to.width {
            let pixel = &mut out[(y * to.width + x) * depth..][..depth];
            pixel.copy_from_slice(bias);
            for ky in 0..kernel.0 {
                let row = (y * stride + ky) as isize - top;
                if row < 0 || row >= from.height as isize {
                    continue;
                }
                let first = (x * stride) as isize - left;
                let (start, end) = ((-first).max(0), (from.width as isize - first).min(kernel.1 as isize));
                let many = (end - start).max(0) as usize * depth;
                let input = &a[(row as usize * from.width + (first + start) as usize) * depth..][..many];
                add_each::<F>(pixel, input, &weights[(ky * kernel.1 + start as usize) * depth..][..many]);
            }
        }
    }
}

#[inline(always)]
fn up_conv(a: &[f32], from: Shape, out: &mut [f32], to: Shape, weights: &[f32], bias: &[f32]) {
    for y in 0..to.height {
        for x in 0..to.width {
            let input = &a[(y / 2 * from.width + x / 2) * from.depth..][..from.depth];
            for o in 0..to.depth {
                let place = (o * 4 + y % 2 * 2 + x % 2) * from.depth;
                let sum: f32 = input.iter().zip(&weights[place..][..from.depth]).map(|(v, w)| v * w).sum();
                out[(y * to.width + x) * to.depth + o] = sum + bias[o];
            }
        }
    }
}

#[inline(always)]
fn grow(a: &[f32], from: Shape, out: &mut [f32], to: Shape, corners: bool, half: bool) {
    let place = |i: usize, from: usize, to: usize| -> (usize, usize, f32) {
        let at = if corners && to > 1 {
            i as f32 * (from - 1) as f32 / (to - 1) as f32
        } else if half {
            ((i as f32 + 0.5) * from as f32 / to as f32 - 0.5).max(0.0)
        } else {
            i as f32 * from as f32 / to as f32
        };
        let first = (at as usize).min(from - 1);
        (first, (first + 1).min(from - 1), at - first as f32)
    };
    let depth = to.depth;
    for y in 0..to.height {
        let (y0, y1, fy) = place(y, from.height, to.height);
        for x in 0..to.width {
            let (x0, x1, fx) = place(x, from.width, to.width);
            let pixel = |y: usize, x: usize| &a[(y * from.width + x) * depth..][..depth];
            let (p, q, r, s) = (pixel(y0, x0), pixel(y0, x1), pixel(y1, x0), pixel(y1, x1));
            let (wp, wq, wr, ws) = ((1.0 - fy) * (1.0 - fx), (1.0 - fy) * fx, fy * (1.0 - fx), fy * fx);
            for (i, o) in out[(y * to.width + x) * depth..][..depth].iter_mut().enumerate() {
                *o = p[i] * wp + q[i] * wq + r[i] * wr + s[i] * ws
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn half_floats() {
        for (bits, value) in [(0x3c00, 1.0), (0xc000, -2.0), (0x3555, 0.333_251_95), (0x0001, 5.960_464_5e-8), (0, 0.0)]
        {
            assert_eq!(half(bits), value);
        }
    }

    #[test]
    fn a_cut_off_file_is_refused() {
        let good = include_bytes!("../models/wide.net");
        assert!(Net::load(good).is_ok());
        for end in [0, 3, 12, 100, good.len() - 1] {
            assert!(Net::load(&good[..end]).is_err(), "{end}");
        }
    }

    #[test]
    fn an_empty_wall_has_nobody() {
        let mut net = Net::load(include_bytes!("../models/wide.net")).unwrap();
        net.picture().fill(0.6);
        let sum: f32 = net.run().iter().sum();
        assert!(sum / (144.0 * 256.0) < 0.05, "{sum}");
    }
}
