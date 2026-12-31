//! Short light effects on the desktop: something arrived, the phone took over. Drawn only while they play.
use super::{aim::Sprite, shot};
use std::sync::{mpsc, Mutex, OnceLock};
use std::time::{Duration, Instant};
use windows::Win32::{Foundation::POINT, UI::WindowsAndMessaging::*};

#[derive(Clone, Copy, PartialEq)]
pub enum Kind {
    Landed,
    Copied,
    Steer,
}
static TX: OnceLock<Mutex<mpsc::Sender<Kind>>> = OnceLock::new();

const A: [f32; 3] = [255.0, 214.0, 90.0]; // cyan, as blue green red
const B: [f32; 3] = [255.0, 92.0, 158.0]; // violet

fn frame(k: Kind, t: f32, n: i32, px: &mut [u8]) {
    let c = n as f32 / 2.0;
    let ease = 1.0 - (1.0 - t).powi(3);
    let fade = (1.0 - t).powf(1.4);
    let (r0, wide) = match k {
        Kind::Landed => (c * (0.12 + 0.74 * ease), 10.0 + 14.0 * (1.0 - t)),
        Kind::Copied => (c * (0.1 + 0.5 * ease), 6.0),
        Kind::Steer => (c * (0.75 - 0.6 * ease), 7.0),
    };
    let sparks: Vec<(f32, f32, f32)> = if k == Kind::Landed {
        (0..26)
            .map(|i| {
                let a = i as f32 * 2.399;
                let d = c * (0.15 + 0.8 * ease * (0.55 + 0.45 * ((i * 7 % 11) as f32 / 11.0)));
                (c + a.cos() * d, c + a.sin() * d, 2.2 + (i % 3) as f32)
            })
            .collect()
    } else {
        vec![]
    };
    for y in 0..n {
        for x in 0..n {
            let (dx, dy) = (x as f32 + 0.5 - c, y as f32 + 0.5 - c);
            let d = (dx * dx + dy * dy).sqrt();
            let mut v = (-((d - r0) / wide).powi(2)).exp() + 0.35 * (-((d - r0) / (wide * 3.5)).powi(2)).exp();
            if k == Kind::Landed {
                v += 0.8 * (1.0 - t).powi(4) * (-(d / (c * 0.3)).powi(2)).exp()
            }
            for s in &sparks {
                let q = (x as f32 - s.0).powi(2) + (y as f32 - s.1).powi(2);
                if q < 90.0 {
                    v += (-q / (s.2 * s.2 * 2.0)).exp()
                }
            }
            let v = (v * fade).min(1.0) * (1.0 - (d / c).powi(5)).max(0.0);
            let i = ((y * n + x) * 4) as usize;
            let m = (dy.atan2(dx) / 6.2832 + 0.5 + t * 0.6).fract();
            let m = 1.0 - (m * 2.0 - 1.0).abs();
            for j in 0..3 {
                px[i + j] = ((A[j] * m + B[j] * (1.0 - m)) * v) as u8
            }
            px[i + 3] = (v * 235.0) as u8;
        }
    }
}

/// Plays at the pointer: that's where the eyes are.
pub fn play(k: Kind) {
    let tx = TX.get_or_init(|| {
        let (tx, rx) = mpsc::channel::<Kind>();
        std::thread::spawn(move || {
            while let Ok(k) = rx.recv() {
                let mut p = POINT::default();
                unsafe {
                    let _ = GetCursorPos(&mut p);
                }
                let s = shot::monitors().iter().find(|a| a.has(p.x, p.y)).map(shot::dpi).unwrap_or(1.0);
                let n = (match k {
                    Kind::Landed => 340.0,
                    Kind::Copied => 130.0,
                    Kind::Steer => 190.0,
                } * s) as i32;
                let long = match k {
                    Kind::Landed => 0.8,
                    Kind::Copied => 0.38,
                    Kind::Steer => 0.45,
                };
                let (x, y) = (p.x - n / 2, p.y - n / 2);
                let Ok(w) = Sprite::new(x, y, n, n) else { continue };
                let mut px = vec![0u8; (n * n * 4) as usize];
                let began = Instant::now();
                let mut first = true;
                loop {
                    let t = began.elapsed().as_secs_f32() / long;
                    if t >= 1.0 {
                        break;
                    }
                    frame(k, t, n, &mut px);
                    if w.draw(x, y, n, n, &px).is_err() {
                        break;
                    }
                    if first {
                        w.show();
                        first = false
                    }
                    let mut m = MSG::default();
                    while unsafe { PeekMessageW(&mut m, None, 0, 0, PM_REMOVE) }.as_bool() {
                        unsafe {
                            DispatchMessageW(&m);
                        }
                    }
                    std::thread::sleep(Duration::from_millis(14));
                }
                drop(w);
                while let Ok(_) = rx.try_recv() {}
            }
        });
        Mutex::new(tx)
    });
    let _ = tx.lock().unwrap().send(k);
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn frames_start_and_end_clear() {
        for k in [Kind::Landed, Kind::Copied, Kind::Steer] {
            let n = 120;
            let mut p = vec![0u8; (n * n * 4) as usize];
            frame(k, 0.3, n, &mut p);
            assert!(p.iter().any(|b| *b > 100));
            assert!(p.chunks(4).all(|c| c[3] as u32 + 21 >= c[0].max(c[1]).max(c[2]) as u32 * 235 / 255));
            frame(k, 1.0, n, &mut p);
            assert!(p.iter().all(|b| *b == 0));
        }
    }
}
