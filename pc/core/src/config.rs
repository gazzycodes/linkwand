//! What is remembered between starts. One file, written whole and swapped in, so a crash can't leave half of it.
use crate::{desk::Desk, id::{b64, unb64, Identity}};
use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Phone {
    /// The fingerprint, as hex.
    pub id: String, pub name: String,
    #[serde(default)] pub model: String,
    /// The key both use to find each other on the network.
    pub find: String,
    #[serde(default)] pub last: Option<String>,
    #[serde(default)] pub since: i64,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Settings {
    pub clip_out: bool, pub clip_in: bool, pub clip_pictures: bool,
    pub control: bool, pub browse: bool, pub change: bool, pub grab: bool, pub shots: bool, pub links: bool,
    pub inbox: Option<PathBuf>, pub hidden: bool,
    pub start: bool, pub glow: bool, pub notes: bool, pub stop_key: bool,
    pub theme: String, pub motion: String, pub seen_guide: bool,
}
impl Default for Settings {
    fn default() -> Self {
        Settings { clip_out: true, clip_in: true, clip_pictures: true, control: true, browse: true, change: true, grab: true, shots: true, links: true, inbox: None, hidden: false, start: true, glow: true, notes: true, stop_key: true, theme: "aurora".into(), motion: "full".into(), seen_guide: false }
    }
}

#[derive(Serialize, Deserialize, Clone, Default)]
#[serde(default)]
pub struct Config { pub cert: String, pub key: String, pub phones: Vec<Phone>, pub addrs: Vec<String>, pub settings: Settings }

pub fn load(dir: &Path, desk: &dyn Desk) -> Result<(Config, Identity)> {
    std::fs::create_dir_all(dir).with_context(|| format!("can't make {}", dir.display()))?;
    let file = dir.join("sidekick.json");
    let mut c: Config = match std::fs::read(&file) {
        Ok(b) => serde_json::from_slice(&b).unwrap_or_else(|_| { let _ = std::fs::rename(&file, dir.join("sidekick.broken.json")); Config::default() }),
        Err(_) => Config::default(),
    };
    let old = (|| -> Result<Identity> { Ok(Identity { cert: unb64(&c.cert)?, key: desk.unseal(&unb64(&c.key)?)? }) })().ok().filter(|i| !i.cert.is_empty() && !i.key.is_empty());
    let me = match old {
        Some(i) => i,
        None => {
            // A new identity: phones paired with the old one couldn't recognise this PC.
            let i = Identity::new()?; c.cert = b64(&i.cert); c.key = b64(&desk.seal(&i.key)?); c.phones.clear(); save(dir, &c)?; i
        }
    };
    Ok((c, me))
}

pub fn save(dir: &Path, c: &Config) -> Result<()> {
    let tmp = dir.join("sidekick.json.new");
    { let mut f = std::fs::File::create(&tmp)?; std::io::Write::write_all(&mut f, &serde_json::to_vec_pretty(c)?)?; f.sync_all()?; }
    std::fs::rename(&tmp, dir.join("sidekick.json"))?;
    Ok(())
}
