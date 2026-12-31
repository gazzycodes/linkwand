//! Reads the part of an H.264 stream that says how large its pictures are and what its colours mean. Decoders keep some
//! of it to themselves, and phones differ in which colours they send.
use linkwand_studio::frame::Colours;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct About {
    pub width: usize,
    pub height: usize,
    pub colours: Colours,
}

/// Finds the description in a piece of the stream, if it is there.
pub fn about(stream: &[u8]) -> Option<About> {
    units(stream).find(|u| u.first().is_some_and(|b| b & 31 == 7)).and_then(read)
}

/// The pieces between the start codes `0 0 1`.
fn units(stream: &[u8]) -> impl Iterator<Item = &[u8]> {
    let starts: Vec<usize> =
        stream.windows(3).enumerate().filter(|(_, w)| *w == [0, 0, 1]).map(|(i, _)| i + 3).collect();
    let ends: Vec<usize> = starts.iter().skip(1).map(|s| s - 3).chain([stream.len()]).collect();
    starts.into_iter().zip(ends).map(move |(from, to)| &stream[from..to.max(from)])
}

struct Bits {
    bytes: Vec<u8>,
    at: usize,
}

impl Bits {
    /// Inside a unit, `0 0 3` stands for `0 0`.
    fn new(unit: &[u8]) -> Bits {
        let mut bytes = vec![];
        let mut zeros = 0;
        for &b in unit {
            if zeros >= 2 && b == 3 {
                zeros = 0;
                continue;
            }
            zeros = if b == 0 { zeros + 1 } else { 0 };
            bytes.push(b)
        }
        Bits { bytes, at: 0 }
    }

    fn bit(&mut self) -> Option<u32> {
        let byte = *self.bytes.get(self.at / 8)?;
        let bit = byte >> (7 - self.at % 8) & 1;
        self.at += 1;
        Some(bit as u32)
    }

    fn flag(&mut self) -> Option<bool> {
        Some(self.bit()? == 1)
    }

    fn take(&mut self, count: usize) -> Option<u32> {
        (0..count).try_fold(0u32, |v, _| Some(v << 1 | self.bit()?))
    }

    /// A number whose length is written as zeros in front of it.
    fn number(&mut self) -> Option<u32> {
        let mut zeros = 0;
        while !self.flag()? {
            zeros += 1;
            if zeros > 31 {
                return None;
            }
        }
        Some((1u32 << zeros) - 1 + self.take(zeros)?)
    }

    fn signed(&mut self) -> Option<i32> {
        let n = self.number()? as i64;
        Some(if n % 2 == 1 { (n + 1) / 2 } else { -(n / 2) } as i32)
    }
}

fn read(unit: &[u8]) -> Option<About> {
    let mut b = Bits::new(unit);
    b.take(8)?;
    let profile = b.take(8)?;
    b.take(16)?;
    b.number()?;
    let mut chroma = 1;
    if [100, 110, 122, 244, 44, 83, 86, 118, 128].contains(&profile) {
        chroma = b.number()?;
        if chroma == 3 {
            b.bit()?;
        }
        b.number()?;
        b.number()?;
        b.bit()?;
        if b.flag()? {
            for i in 0..if chroma == 3 { 12 } else { 8 } {
                if b.flag()? {
                    skip_scaling(&mut b, if i < 6 { 16 } else { 64 })?
                }
            }
        }
    }
    b.number()?;
    match b.number()? {
        0 => drop(b.number()?),
        1 => {
            b.bit()?;
            b.signed()?;
            b.signed()?;
            for _ in 0..b.number()?.min(255) {
                b.signed()?;
            }
        }
        _ => {}
    }
    b.number()?;
    b.bit()?;
    let across = b.number()? as usize + 1;
    let down = b.number()? as usize + 1;
    let whole = b.flag()?;
    if !whole {
        b.bit()?;
    }
    b.bit()?;
    let fields = if whole { 1 } else { 2 };
    let (mut width, mut height) = (across.checked_mul(16)?, down.checked_mul(16 * fields)?);
    if b.flag()? {
        let cut = [b.number()?, b.number()?, b.number()?, b.number()?].map(|n| n as usize);
        let (x, y) = (if chroma == 3 { 1 } else { 2 }, if chroma == 1 { 2 * fields } else { fields });
        width = width.checked_sub(cut[0].checked_add(cut[1])?.checked_mul(x)?)?;
        height = height.checked_sub(cut[2].checked_add(cut[3])?.checked_mul(y)?)?;
    }
    if width == 0 || height == 0 || width > 8192 || height > 8192 {
        return None;
    }
    // Without a word about colours, small pictures use the older rules and large ones the newer.
    let guess = Colours { hd: height.min(width) >= 720, full: false };
    let colours = colours(&mut b, guess).unwrap_or(guess);
    Some(About { width, height, colours })
}

fn skip_scaling(b: &mut Bits, size: usize) -> Option<()> {
    let (mut last, mut next) = (8i32, 8i32);
    for _ in 0..size {
        if next != 0 {
            next = (last + b.signed()? + 256) % 256
        }
        if next != 0 {
            last = next
        }
    }
    Some(())
}

fn colours(b: &mut Bits, guess: Colours) -> Option<Colours> {
    if !b.flag()? {
        return Some(guess);
    }
    if b.flag()? && b.take(8)? == 255 {
        b.take(32)?;
    }
    if b.flag()? {
        b.bit()?;
    }
    if !b.flag()? {
        return Some(guess);
    }
    b.take(3)?;
    let full = b.flag()?;
    let mut hd = guess.hd;
    if b.flag()? {
        b.take(16)?;
        hd = match b.take(8)? {
            1 => true,
            5 | 6 => false,
            _ => hd,
        }
    }
    Some(Colours { hd, full })
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Streams made by a well known encoder, up to the end of the description.
    fn made(hex: &str) -> Vec<u8> {
        (0..hex.len() / 2).map(|i| u8::from_str_radix(&hex[i * 2..i * 2 + 2], 16).unwrap()).collect()
    }

    #[test]
    fn reads_size_and_colours() {
        for (hex, width, height, hd, full) in include_str!("sps.txt").lines().map(|l| {
            let p: Vec<&str> = l.split(' ').collect();
            (p[0], p[1].parse().unwrap(), p[2].parse().unwrap(), p[3] == "hd", p[4] == "full")
        }) {
            let colours = Colours { hd, full };
            assert_eq!(about(&made(hex)), Some(About { width, height, colours }), "{hex}");
        }
    }

    #[test]
    fn rubbish_is_refused() {
        let mut seed = 5u32;
        for size in 0..400 {
            let mut bytes = vec![0, 0, 1, 0x67];
            bytes.extend((0..size % 60).map(|_| {
                seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
                (seed >> 24) as u8
            }));
            about(&bytes);
        }
        assert_eq!(about(&[]), None);
        assert_eq!(about(&[0, 0, 1]), None);
    }
}
