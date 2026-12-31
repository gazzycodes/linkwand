//! Pairing. The PC shows a code holding its fingerprint and a one-time secret.
//! Seeing the screen is the proof: whoever knows the secret was in front of it.
use crate::id::{b64, random, same, tag, unb64};
use anyhow::{bail, Context, Result};
use std::time::{Duration, Instant};

pub const LIFE: Duration = Duration::from_secs(180);

#[derive(Clone)]
pub struct Offer {
    pub secret: [u8; 16],
    pub print: [u8; 32],
    pub name: String,
    pub born: Instant,
}

impl Offer {
    pub fn new(print: [u8; 32], name: &str) -> Offer {
        Offer { secret: random(), print, name: name.chars().take(24).collect(), born: Instant::now() }
    }

    pub fn fresh(&self) -> bool {
        self.born.elapsed() < LIFE
    }

    /// The key both sides use to find each other while pairing.
    pub fn find_key(&self) -> [u8; 32] {
        tag(&self.secret, &[b"find"])
    }

    pub fn link(&self) -> String {
        format!("linkwand://pair?v=1&s={}&f={}&n={}", b64(&self.secret), b64(&self.print), escape(&self.name))
    }

    pub fn phone_proof(&self, phone: &[u8]) -> [u8; 32] {
        tag(&self.secret, &[b"phone", phone, &self.print])
    }

    pub fn check(&self, phone: &[u8], proof: &[u8]) -> bool {
        self.fresh() && same(&self.phone_proof(phone), proof)
    }

    pub fn parse(link: &str) -> Result<Offer> {
        let q = link
            .strip_prefix("linkwand://pair?")
            .or(link.strip_prefix("sidekick://pair?"))
            .context("not a pairing code")?;
        let get =
            |k: &str| q.split('&').find_map(|p| p.split_once('=').filter(|(a, _)| *a == k).map(|(_, v)| v.to_string()));
        if get("v").as_deref() != Some("1") {
            bail!("made by another version")
        }
        Ok(Offer {
            secret: unb64(&get("s").context("no secret")?)?.try_into().ok().context("bad secret")?,
            print: unb64(&get("f").context("no fingerprint")?)?.try_into().ok().context("bad fingerprint")?,
            name: unescape(&get("n").unwrap_or_default()),
            born: Instant::now(),
        })
    }
}

fn escape(s: &str) -> String {
    s.bytes()
        .map(|b| {
            if b.is_ascii_alphanumeric() || b == b'-' || b == b'_' {
                (b as char).to_string()
            } else {
                format!("%{b:02X}")
            }
        })
        .collect()
}

fn unescape(s: &str) -> String {
    let b = s.as_bytes();
    let mut o = Vec::new();
    let mut i = 0;
    while i < b.len() {
        if b[i] == b'%' {
            if let Some(h) = b
                .get(i + 1..i + 3)
                .and_then(|h| std::str::from_utf8(h).ok())
                .and_then(|h| u8::from_str_radix(h, 16).ok())
            {
                o.push(h);
                i += 3;
                continue;
            }
        }
        o.push(b[i]);
        i += 1;
    }
    String::from_utf8_lossy(&o).into_owned()
}

/// A screen has no scratches, so the least spare data and the largest squares are easiest to read.
/// The code as an SVG path on a grid of `size` modules, so the window can draw it in any colour and size.
pub fn picture(link: &str) -> Result<(usize, Vec<bool>)> {
    let c = qrcode::QrCode::with_error_correction_level(link, qrcode::EcLevel::L)?;
    Ok((c.width(), c.to_colors().into_iter().map(|c| c == qrcode::Color::Dark).collect()))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn link_survives_odd_names() {
        for n in ["DESK-1", "Büro & co=1", "", "a b%20c", "机"] {
            let o = Offer::new([7; 32], n);
            let p = Offer::parse(&o.link()).unwrap();
            assert_eq!((p.secret, p.print, p.name.as_str()), (o.secret, o.print, n));
        }
        // A code shown by a version from before the renaming.
        let o = Offer::new([7; 32], "PC");
        assert_eq!(Offer::parse(&o.link().replace("linkwand", "sidekick")).unwrap().secret, o.secret);
        for bad in ["", "https://x", "linkwand://pair?v=2&s=a&f=b", "linkwand://pair?v=1&s=AAAA&f=AAAA"] {
            assert!(Offer::parse(bad).is_err());
        }
    }

    #[test]
    fn proof_is_bound_to_both_devices() {
        let o = Offer::new([1; 32], "pc");
        let p = o.phone_proof(&[2; 32]);
        assert!(o.check(&[2; 32], &p));
        assert!(!o.check(&[3; 32], &p));
        assert!(!o.check(&[2; 32], &p[..31]));
        let mut other = o.clone();
        other.print = [9; 32];
        assert!(!other.check(&[2; 32], &p));
        let mut old = o.clone();
        if let Some(t) = Instant::now().checked_sub(LIFE) {
            old.born = t;
            assert!(!old.check(&[2; 32], &p));
        }
    }
}
