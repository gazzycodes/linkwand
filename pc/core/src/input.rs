//! Mouse and keyboard events from the phone, packed small.
use anyhow::{bail, Result};

#[derive(Debug, Clone, PartialEq)]
pub enum Input {
    /// Pointer movement in eighths of a pixel.
    Move(i16, i16),
    /// 0 left, 1 right, 2 middle, 3 back, 4 forward
    Button(u8, bool),
    /// Up/down and left/right in 1/120 of a notch.
    Wheel(i16, i16),
    /// A Windows virtual key.
    Key(u16, bool),
    Text(String),
    /// A place on one monitor, each side counted 0..=65535.
    Place(u8, u16, u16),
}

pub fn unpack(b: &[u8]) -> Result<Vec<Input>> {
    let mut r = b;
    let mut out = Vec::new();
    fn take<'a>(r: &mut &'a [u8], n: usize) -> Result<&'a [u8]> {
        if r.len() < n {
            bail!("cut short")
        }
        let (a, b) = r.split_at(n);
        *r = b;
        Ok(a)
    }

    fn two(r: &mut &[u8]) -> Result<u16> {
        let a = take(r, 2)?;
        Ok(u16::from_be_bytes([a[0], a[1]]))
    }
    while !r.is_empty() {
        out.push(match take(&mut r, 1)?[0] {
            1 => Input::Move(two(&mut r)? as i16, two(&mut r)? as i16),
            2 => {
                let a = take(&mut r, 2)?;
                if a[0] > 4 {
                    bail!("no such button")
                }
                Input::Button(a[0], a[1] != 0)
            }
            3 => Input::Wheel(two(&mut r)? as i16, two(&mut r)? as i16),
            4 => {
                let k = two(&mut r)?;
                if k == 0 || k > 254 {
                    bail!("no such key")
                }
                Input::Key(k, take(&mut r, 1)?[0] != 0)
            }
            5 => {
                let n = two(&mut r)? as usize;
                Input::Text(std::str::from_utf8(take(&mut r, n)?)?.to_string())
            }
            6 => {
                let m = take(&mut r, 1)?[0];
                Input::Place(m, two(&mut r)?, two(&mut r)?)
            }
            k => bail!("unknown input {k}"),
        });
    }
    Ok(out)
}

/// Remembers what is held down, so nothing stays pressed when the phone disappears.
#[derive(Default)]
pub struct Held {
    keys: Vec<u16>,
    buttons: Vec<u8>,
}

impl Held {
    pub fn note(&mut self, i: &Input) {
        fn set<T: PartialEq + Copy>(v: &mut Vec<T>, x: T, down: bool) {
            v.retain(|y| *y != x);
            if down {
                v.push(x)
            }
        }
        match i {
            Input::Key(k, d) => set(&mut self.keys, *k, *d),
            Input::Button(b, d) => set(&mut self.buttons, *b, *d),
            _ => {}
        }
    }

    pub fn release(&mut self) -> Vec<Input> {
        self.buttons
            .drain(..)
            .map(|b| Input::Button(b, false))
            .chain(self.keys.drain(..).rev().map(|k| Input::Key(k, false)))
            .collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn unpacks() {
        let b = [
            1, 0, 8, 0xff, 0xf8, 2, 0, 1, 2, 0, 0, 3, 0xff, 0x88, 0, 0, 4, 0, 0x41, 1, 5, 0, 5, b'h', 0xc3, 0xa9, b'!',
            b' ', 6, 0, 0x80, 0, 0xff, 0xff,
        ];
        assert_eq!(
            unpack(&b).unwrap(),
            vec![
                Input::Move(8, -8),
                Input::Button(0, true),
                Input::Button(0, false),
                Input::Wheel(-120, 0),
                Input::Key(0x41, true),
                Input::Text("hé! ".into()),
                Input::Place(0, 0x8000, 0xffff)
            ]
        );
        for n in 1..b.len() {
            let _ = unpack(&b[..n]);
        }
        for bad in [&[1u8, 0][..], &[2, 9, 1], &[4, 1, 0, 1], &[5, 0, 9, 1], &[5, 0, 1, 0xff], &[77]] {
            assert!(unpack(bad).is_err());
        }
    }

    #[test]
    fn nothing_stays_down() {
        let mut h = Held::default();
        for i in [
            Input::Key(17, true),
            Input::Key(67, true),
            Input::Key(67, false),
            Input::Button(0, true),
            Input::Key(16, true),
        ] {
            h.note(&i)
        }
        assert_eq!(h.release(), vec![Input::Button(0, false), Input::Key(16, false), Input::Key(17, false)]);
        assert!(h.release().is_empty());
    }
}
