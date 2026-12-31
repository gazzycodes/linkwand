//! Pictures in the NV12 layout: a plane of brightness, then a plane of colour at half the size in both directions.

#[derive(Clone, Default, PartialEq, Debug)]
pub struct Nv12 {
    pub width: u32,
    pub height: u32,
    /// `width * height` bytes of brightness, then half as many of colour.
    pub bytes: Vec<u8>,
}

/// How many bytes a picture of this size takes.
pub const fn size(width: u32, height: u32) -> usize {
    width as usize * height as usize * 3 / 2
}

impl Nv12 {
    pub fn new(width: u32, height: u32) -> Nv12 {
        let mut bytes = vec![16; size(width, height)];
        bytes[(width * height) as usize..].fill(128);
        Nv12 { width, height, bytes }
    }

    fn luma(&self) -> &[u8] {
        &self.bytes[..(self.width * self.height) as usize]
    }

    fn chroma(&self) -> &[u8] {
        &self.bytes[(self.width * self.height) as usize..]
    }

    /// This picture in another size. It keeps its shape, and bars fill what is left over.
    pub fn fit(&self, width: u32, height: u32) -> Nv12 {
        if (self.width, self.height) == (width, height) {
            return self.clone();
        }
        let mut out = Nv12::new(width, height);
        if self.width < 2 || self.height < 2 {
            return out;
        }
        let scale = (width as f64 / self.width as f64).min(height as f64 / self.height as f64);
        let inner_w = ((self.width as f64 * scale / 2.0).round() as usize * 2).clamp(2, width as usize);
        let inner_h = ((self.height as f64 * scale / 2.0).round() as usize * 2).clamp(2, height as usize);
        let left = (width as usize - inner_w) / 4 * 2;
        let top = (height as usize - inner_h) / 4 * 2;
        let (w, h) = (self.width as usize, self.height as usize);
        let split = (width * height) as usize;
        let (luma, chroma) = out.bytes.split_at_mut(split);
        let stride = width as usize;
        shrink::<1>(self.luma(), w, h, &mut luma[top * stride + left..], stride, inner_w, inner_h);
        shrink::<2>(
            self.chroma(),
            w / 2,
            h / 2,
            &mut chroma[top / 2 * stride + left..],
            stride,
            inner_w / 2,
            inner_h / 2,
        );
        out
    }

    /// The same picture as packed YUY2, which older programs prefer.
    pub fn to_yuy2(&self, out: &mut [u8], stride: usize) {
        let (w, h) = (self.width as usize, self.height as usize);
        for y in 0..h {
            let light = &self.luma()[y * w..][..w];
            let tint = &self.chroma()[y / 2 * w..][..w];
            for (x, four) in out[y * stride..][..w * 2].chunks_exact_mut(4).enumerate() {
                four.copy_from_slice(&[light[x * 2], tint[x * 2], light[x * 2 + 1], tint[x * 2 + 1]]);
            }
        }
    }

    /// Copies the picture into a buffer whose rows may be longer than the picture is wide.
    pub fn to_nv12(&self, out: &mut [u8], stride: usize) {
        let w = self.width as usize;
        for (y, row) in self.bytes.chunks_exact(w).enumerate() {
            out[y * stride..][..w].copy_from_slice(row);
        }
    }
}

/// Scales one plane of `N` interleaved channels. Every new pixel is the average of the area it covers, so shrinking
/// doesn't flicker, and growing blends between neighbours. Rows come first, because processors add whole rows quickly.
fn shrink<const N: usize>(from: &[u8], fw: usize, fh: usize, to: &mut [u8], stride: usize, tw: usize, th: usize) {
    let columns = spans(fw, tw);
    let most = columns.iter().map(|c| c.weights.len()).max().unwrap_or(0);
    let mut sums = vec![0u32; fw * N];
    for (y, row) in spans(fh, th).iter().enumerate() {
        sums.fill(0);
        for (i, weight) in row.weights.iter().enumerate() {
            let line = &from[(row.first + i) * fw * N..][..fw * N];
            for (sum, v) in sums.iter_mut().zip(line) {
                *sum += *v as u32 * weight;
            }
        }
        sums.iter_mut().for_each(|s| *s >>= 4);
        let out = &mut to[y * stride..][..tw * N];
        match most {
            2 => across::<N, 2>(&sums, &columns, out),
            3 => across::<N, 3>(&sums, &columns, out),
            4 => across::<N, 4>(&sums, &columns, out),
            _ => across::<N, 0>(&sums, &columns, out),
        }
    }
}

/// Adds up one finished row. `MOST` is how many old pixels a new one covers at most, or 0 when that varies too much.
fn across<const N: usize, const MOST: usize>(sums: &[u32], columns: &[Span], out: &mut [u8]) {
    for (pixel, column) in out.chunks_exact_mut(N).zip(columns) {
        let part = &sums[column.first * N..];
        let count = if MOST > 0 { MOST.min(column.weights.len()) } else { column.weights.len() };
        for (n, v) in pixel.iter_mut().enumerate() {
            let sum: u32 = column.weights[..count].iter().enumerate().map(|(j, k)| part[j * N + n] * k).sum();
            *v = ((sum + (1 << 19)) >> 20).min(255) as u8;
        }
    }
}

/// Which old pixels make up a new one. The weights add up to 4096.
struct Span {
    first: usize,
    weights: Vec<u32>,
}

fn spans(from: usize, to: usize) -> Vec<Span> {
    let step = from as f64 / to as f64;
    let reach = step.max(1.0);
    (0..to)
        .map(|i| {
            let middle = (i as f64 + 0.5) * step;
            let (start, end) = (middle - reach / 2.0, middle + reach / 2.0);
            let first = start.floor().max(0.0) as usize;
            let last = (end.ceil() as usize).min(from).max(first + 1);
            let covered = |p: usize| ((p + 1) as f64).min(end) - (p as f64).max(start);
            let mut parts: Vec<f64> = (first..last).map(|p| covered(p).max(0.0)).collect();
            // Past the edge the outermost pixel counts for more.
            let count = parts.len();
            parts[0] += (0.0 - start).max(0.0);
            parts[count - 1] += (end - from as f64).max(0.0);
            let total: f64 = parts.iter().sum();
            let mut weights: Vec<u32> = parts.iter().map(|p| (p / total * 4096.0) as u32).collect();
            let missing = 4096 - weights.iter().sum::<u32>();
            weights[count / 2] += missing;
            Span { first, weights }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_flat_picture_stays_flat() {
        for (w, h) in [(1280, 720), (640, 480), (1920, 1080), (322, 178)] {
            let mut p = Nv12::new(1920, 1080);
            p.bytes[..1920 * 1080].fill(200);
            p.bytes[1920 * 1080..].fill(90);
            let q = p.fit(w, h);
            assert_eq!(q.bytes.len(), size(w, h));
            let middle = (h / 2 * w + w / 2) as usize;
            assert_eq!(q.bytes[middle], 200, "{w}x{h}");
            let tint = (w * h + h / 4 * w + w / 2) as usize;
            assert_eq!(q.bytes[tint], 90, "{w}x{h}");
        }
    }

    #[test]
    fn another_shape_gets_bars() {
        let mut p = Nv12::new(1280, 720);
        p.bytes[..1280 * 720].fill(180);
        let q = p.fit(640, 480);
        assert_eq!(q.bytes[320], 16, "bar above");
        assert_eq!(q.bytes[240 * 640 + 320], 180, "picture");
        assert_eq!(q.bytes[479 * 640 + 320], 16, "bar below");
    }

    #[test]
    fn averages_what_it_covers() {
        let mut p = Nv12::new(1280, 720);
        for (i, b) in p.bytes[..1280 * 720].iter_mut().enumerate() {
            *b = if i % 1280 % 2 == 0 { 100 } else { 200 };
        }
        let q = p.fit(640, 360);
        assert!(q.bytes[..640 * 360].iter().all(|b| b.abs_diff(150) <= 1));
    }

    /// `cargo test --release -p linkwand-lens -- --ignored --nocapture` says how long scaling takes.
    #[test]
    #[ignore]
    fn how_fast() {
        let p = Nv12::new(1920, 1080);
        for (w, h) in [(1280, 720), (640, 480), (640, 360)] {
            let began = std::time::Instant::now();
            for _ in 0..20 {
                std::hint::black_box(p.fit(w, h));
            }
            println!("{w}x{h}: {:.1} ms", began.elapsed().as_secs_f64() * 50.0);
        }
    }

    #[test]
    fn packed_like_older_programs_want_it() {
        let mut p = Nv12::new(4, 2);
        p.bytes = vec![1, 2, 3, 4, 5, 6, 7, 8, 20, 30, 40, 50];
        let mut out = vec![0; 16];
        p.to_yuy2(&mut out, 8);
        assert_eq!(out, [1, 20, 2, 30, 3, 40, 4, 50, 5, 20, 6, 30, 7, 40, 8, 50]);
    }
}
