//! The markers the phone's camera looks for. The phone has the same list in `core/Marks.kt`.
//! A marker is 8 by 8 squares: a light ring, a dark ring, and 4 by 4 squares that say which one it is.
pub const CODES: [u16; 32] = [
    0xDE8C, 0xA520, 0x2EE1, 0x23A7, 0x669D, 0x083D, 0x1506, 0xD3F9, 0xC73B, 0x630E, 0xAED4, 0x5457, 0xF3B6, 0xD122,
    0x2647, 0x98C5, 0x10DC, 0xB703, 0xBD8E, 0xB280, 0x4561, 0x575C, 0xC2D6, 0x3B9F, 0xF041, 0x6BEC, 0xEDA9, 0x492B,
    0x8A7B, 0x2E1B, 0x29D9, 0x46EE,
];

pub fn light(id: usize, x: usize, y: usize) -> bool {
    if x == 0 || y == 0 || x == 7 || y == 7 {
        true
    } else if x == 1 || y == 1 || x == 6 || y == 6 {
        false
    } else {
        CODES[id] >> (15 - ((y - 2) * 4 + (x - 2))) & 1 == 1
    }
}

/// One marker on a monitor: its number, its top left corner and the size of one square, in pixels of that monitor.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Mark {
    pub id: usize,
    pub x: i32,
    pub y: i32,
    pub unit: i32,
}

/// Corners and the middles of the sides, so that some are in view even from close by.
pub fn place(monitor: usize, w: i32, h: i32) -> Vec<Mark> {
    if monitor > 3 {
        return vec![];
    }
    let unit = (w.min(h) / 72).max(8);
    let s = unit * 8;
    let e = (w.min(h) / 45).max(8);
    let (r, b, cx, cy) = (w - e - s, h - e - s, (w - s) / 2, (h - s) / 2);
    [(e, e), (r, e), (r, b), (e, b), (cx, e), (cx, b), (e, cy), (r, cy)]
        .iter()
        .enumerate()
        .map(|(i, p)| Mark { id: monitor * 8 + i, x: p.0, y: p.1, unit })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn markers_fit_and_differ() {
        for (w, h) in [(1920, 1080), (1080, 1920), (3440, 1440), (1024, 768), (3840, 2160)] {
            let m = place(1, w, h);
            assert_eq!(m.len(), 8);
            for (i, a) in m.iter().enumerate() {
                assert!(a.x > 0 && a.y > 0 && a.x + a.unit * 8 < w && a.y + a.unit * 8 < h);
                for b in &m[..i] {
                    assert!((a.x - b.x).abs() > a.unit * 8 || (a.y - b.y).abs() > a.unit * 8)
                }
            }
        }
        let turn = |c: u16| {
            (0..16).fold(0u16, |v, i| {
                let (x, y) = (i % 4, i / 4);
                v << 1 | (c >> (15 - ((3 - x) * 4 + y)) & 1)
            })
        };
        for a in 0..32 {
            for b in 0..32 {
                let mut c = CODES[b];
                for t in 0..4 {
                    if a != b || t > 0 {
                        assert!((CODES[a] ^ c).count_ones() >= 5)
                    }
                    c = turn(c)
                }
            }
        }
    }
}
