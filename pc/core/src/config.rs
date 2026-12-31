//! What is remembered between starts. One file, written whole and swapped in, so a crash can't leave half of it.
use crate::{
    desk::Desk,
    id::{b64, unb64, Identity},
};
use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Phone {
    /// The fingerprint, as hex.
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub model: String,
    /// The key both use to find each other on the network.
    pub find: String,
    #[serde(default)]
    pub last: Option<String>,
    #[serde(default)]
    pub since: i64,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Settings {
    /// Which way copies go by themselves: from here to the phone, and from the phone to here. Phones keep the same two
    /// switches, so each also remembers when it was last turned.
    pub clip_out: bool,
    pub clip_in: bool,
    pub clip_out_at: i64,
    pub clip_in_at: i64,
    pub clip_pictures: bool,
    pub control: bool,
    pub browse: bool,
    pub change: bool,
    pub grab: bool,
    pub shots: bool,
    pub links: bool,
    pub inbox: Option<PathBuf>,
    pub photos: Option<PathBuf>,
    pub hidden: bool,
    /// Whether the phone may be this PC's camera.
    pub webcam: bool,
    /// The phone's notifications: at all, popping up, with their words, with a sound, not while the phone is in use,
    /// and cleared there when they're cleared here. Then the apps that never pop up here, each with its name.
    pub notices: bool,
    pub notices_pop: bool,
    pub notices_words: bool,
    pub notices_sound: bool,
    pub notices_busy: bool,
    pub notices_clear: bool,
    pub notices_quiet: Vec<(String, String)>,
    pub start: bool,
    pub glow: bool,
    pub notes: bool,
    pub stop_key: bool,
    pub theme: String,
    pub motion: String,
    pub seen_guide: bool,
    /// What of the phone's photos was looked at last: album, kind and order. Only the window knows what is in it.
    pub view: serde_json::Value,
}

impl Default for Settings {
    fn default() -> Self {
        Settings {
            clip_out: true,
            clip_in: true,
            clip_out_at: 0,
            clip_in_at: 0,
            clip_pictures: true,
            control: true,
            browse: true,
            change: true,
            grab: true,
            shots: true,
            links: true,
            webcam: true,
            notices: true,
            notices_pop: true,
            notices_words: true,
            notices_sound: false,
            notices_busy: false,
            notices_clear: true,
            notices_quiet: vec![],
            inbox: None,
            photos: None,
            hidden: false,
            start: true,
            glow: true,
            notes: true,
            stop_key: true,
            theme: "moss".into(),
            motion: "full".into(),
            seen_guide: false,
            view: serde_json::Value::Null,
        }
    }
}

impl Settings {
    /// The clipboard's two switches, the way both devices write them down.
    pub fn share(&self) -> Value {
        json!({"pc": self.clip_in, "pc_at": self.clip_in_at, "phone": self.clip_out, "phone_at": self.clip_out_at})
    }

    /// Turns one switch here. Always later than the turn before it, also when the other device's clock runs ahead.
    pub fn turn(&mut self, out: bool, on: bool, now: i64) {
        let (v, at) =
            if out { (&mut self.clip_out, &mut self.clip_out_at) } else { (&mut self.clip_in, &mut self.clip_in_at) };
        if *v != on {
            *v = on;
            *at = now.max(at.saturating_add(1))
        }
    }

    /// Takes over what the phone turned later. When there is no telling which was later, off counts. True when
    /// something changed.
    pub fn merge(&mut self, o: &Value) -> bool {
        let mut new = false;
        for (k, v, at) in
            [("pc", &mut self.clip_in, &mut self.clip_in_at), ("phone", &mut self.clip_out, &mut self.clip_out_at)]
        {
            let (Some(b), Some(t)) = (o[k].as_bool(), o[format!("{k}_at")].as_i64()) else { continue };
            if t < 0 || t > LATEST {
                continue;
            }
            if t > *at || t == *at && *v && !b {
                new |= *v != b || *at != t;
                *v = b;
                *at = t
            }
        }
        new
    }
}
/// The year 2200. No honest clock is past it, and a wrong one must not win forever.
const LATEST: i64 = 7_258_118_400_000;

#[derive(Serialize, Deserialize, Clone, Default)]
#[serde(default)]
pub struct Config {
    pub cert: String,
    pub key: String,
    pub phones: Vec<Phone>,
    pub addrs: Vec<String>,
    pub settings: Settings,
}

pub fn load(dir: &Path, desk: &dyn Desk) -> Result<(Config, Identity)> {
    std::fs::create_dir_all(dir).with_context(|| format!("can't make {}", dir.display()))?;
    let file = dir.join("linkwand.json");
    // A virus check or a backup can hold the file for a moment. Taking that for a first start would forget every phone.
    let mut read = std::fs::read(&file);
    for _ in 0..20 {
        if read.as_ref().err().is_none_or(|e| e.kind() == std::io::ErrorKind::NotFound) {
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(150));
        read = std::fs::read(&file)
    }
    let mut c: Config = match read {
        Ok(b) => serde_json::from_slice(&b).unwrap_or_else(|_| {
            let _ = std::fs::rename(&file, dir.join("linkwand.broken.json"));
            Config::default()
        }),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Config::default(),
        Err(e) => return Err(e).with_context(|| format!("can't read {}", file.display())),
    };
    let open = || -> Result<Identity> { Ok(Identity { cert: unb64(&c.cert)?, key: desk.unseal(&unb64(&c.key)?)? }) };
    let mut old = open().ok();
    if !c.key.is_empty() {
        for _ in 0..5 {
            if old.is_some() {
                break;
            }
            std::thread::sleep(std::time::Duration::from_millis(200));
            old = open().ok()
        }
    }
    let old = old.filter(|i| !i.cert.is_empty() && !i.key.is_empty());
    let me = match old {
        Some(i) => i,
        None => {
            // A new identity: phones paired with the old one couldn't recognise this PC.
            if !c.key.is_empty() {
                let _ = std::fs::copy(&file, dir.join("linkwand.broken.json"));
            }
            let i = Identity::new()?;
            c.cert = b64(&i.cert);
            c.key = b64(&desk.seal(&i.key)?);
            c.phones.clear();
            save(dir, &c)?;
            i
        }
    };
    Ok((c, me))
}

pub fn save(dir: &Path, c: &Config) -> Result<()> {
    let tmp = dir.join("linkwand.json.new");
    {
        let mut f = std::fs::File::create(&tmp)?;
        std::io::Write::write_all(&mut f, &serde_json::to_vec_pretty(c)?)?;
        f.sync_all()?;
    }
    // Whoever looks at the old file at this moment keeps it for a blink.
    for k in 0..10 {
        match std::fs::rename(&tmp, dir.join("linkwand.json")) {
            Ok(()) => break,
            Err(e) if k == 9 => return Err(e.into()),
            Err(_) => std::thread::sleep(std::time::Duration::from_millis(40)),
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn both_sides_end_up_the_same() {
        // Every order of turning and telling, with clocks that disagree: both must agree once they have talked.
        let mut seed = 7u64;
        let mut r = |n: u64| {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            seed % n
        };
        for _ in 0..3000 {
            let mut d = [Settings::default(), Settings::default()];
            let skew = [0i64, r(20_000) as i64 - 10_000];
            let mut last = None;
            for step in 0..12i64 {
                let who = r(2) as usize;
                if r(3) > 0 {
                    let (out, on) = (r(2) == 0, r(2) == 0);
                    let was = d[who].share();
                    d[who].turn(out, on, 1_000_000 + step * 100 + skew[who]);
                    if d[who].share() != was {
                        last = Some((who, out, on))
                    } else {
                        last = None
                    }
                } else {
                    let (a, b) = (d[0].share(), d[1].share());
                    d[0].merge(&b);
                    d[1].merge(&a);
                    assert_eq!(d[0].share(), d[1].share());
                    last = None
                }
            }
            // Turned while connected and told at once: the turn counts, whatever the clocks say.
            let (a, b) = (d[0].share(), d[1].share());
            d[0].merge(&b);
            d[1].merge(&a);
            let _ = last;
            let (who, out) = (r(2) as usize, r(2) == 0);
            let on = !(if out { d[who].clip_out } else { d[who].clip_in });
            d[who].turn(out, on, 1_000_000 + skew[who]);
            let v = d[who].share();
            assert!(d[1 - who].merge(&v));
            assert_eq!(d[1 - who].share(), v);
            assert_eq!(if out { d[1 - who].clip_out } else { d[1 - who].clip_in }, on);
        }
    }

    #[test]
    fn old_settings_and_rubbish() {
        let mut s: Settings = serde_json::from_value(json!({"clip_in": false})).unwrap();
        assert!(!s.clip_in && s.clip_out && s.clip_in_at == 0);
        // Switched off before the switches knew the time: off stays, on both.
        assert!(!s.merge(&json!({"pc": true, "pc_at": 0, "phone": true, "phone_at": 0})) && !s.clip_in);
        for v in [
            json!(null),
            json!({"pc": true}),
            json!({"pc": true, "pc_at": i64::MAX}),
            json!({"pc": "yes", "pc_at": 5}),
            json!({"pc": true, "pc_at": -1}),
        ] {
            assert!(!s.merge(&v));
        }
    }
}
