//! Windows, as the engine sees it.
pub mod aim;
pub mod before;
pub mod cam;
pub mod carry;
pub mod clip;
pub mod front;
pub mod glow;
pub mod guard;
pub mod keys;
pub mod pops;
pub mod setup;
pub mod shell;
pub mod shot;
pub mod sound;
pub mod video;
pub mod words;

use anyhow::{bail, Result};
use linkwand_cam::Room;
use linkwand_core::cam::Cam;
use linkwand_core::{
    desk::{Clip, Desk},
    input::Input,
};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::sync::{atomic::Ordering::Relaxed, Arc, Mutex};
use windows::Win32::{
    Foundation::*,
    Security::Cryptography::*,
    System::{Power::SetSuspendState, Shutdown::LockWorkStation, SystemInformation::*},
};

/// Told to the window: phone came, someone wants to pair, and so on.
pub type Tell = Box<dyn Fn(&str, &str) + Send + Sync>;

pub struct Windows {
    pub tell: Tell,
    pub glow: Mutex<bool>,
    pub cam: Option<Arc<Room>>,
}

fn blob(b: &[u8]) -> CRYPT_INTEGER_BLOB {
    CRYPT_INTEGER_BLOB { cbData: b.len() as u32, pbData: b.as_ptr() as _ }
}

fn taken(o: CRYPT_INTEGER_BLOB) -> Vec<u8> {
    unsafe {
        let v = std::slice::from_raw_parts(o.pbData, o.cbData as usize).to_vec();
        LocalFree(Some(HLOCAL(o.pbData as _)));
        v
    }
}

impl Windows {
    fn light(&self, k: glow::Kind) {
        if *self.glow.lock().unwrap() {
            glow::play(k)
        }
    }
}

impl Desk for Windows {
    fn name(&self) -> String {
        let mut b = [0u16; 256];
        let mut n = 256;
        unsafe {
            let _ = GetComputerNameExW(ComputerNameDnsHostname, Some(windows::core::PWSTR(b.as_mut_ptr())), &mut n);
        }
        let s = String::from_utf16_lossy(&b[..n as usize]);
        if s.is_empty() {
            "My PC".into()
        } else {
            s
        }
    }

    /// Locked with this Windows account, so a copied settings file is useless elsewhere.
    fn seal(&self, b: &[u8]) -> Result<Vec<u8>> {
        let mut o = CRYPT_INTEGER_BLOB::default();
        unsafe {
            CryptProtectData(&blob(b), None, None, None, None, CRYPTPROTECT_UI_FORBIDDEN, &mut o)?;
        }
        Ok(taken(o))
    }

    fn unseal(&self, b: &[u8]) -> Result<Vec<u8>> {
        let mut o = CRYPT_INTEGER_BLOB::default();
        unsafe {
            CryptUnprotectData(&blob(b), None, None, None, None, CRYPTPROTECT_UI_FORBIDDEN, &mut o)?;
        }
        Ok(taken(o))
    }

    fn input(&self, i: &[Input]) {
        guard::send(i)
    }

    fn set_clip(&self, c: &Clip) -> Result<()> {
        clip::write(c)
    }

    fn places(&self) -> Vec<Value> {
        shell::places()
    }

    fn downloads(&self) -> PathBuf {
        shell::known("downloads").unwrap_or_else(std::env::temp_dir).join("From phone")
    }

    fn trash(&self, p: &Path) -> Result<()> {
        shell::trash(p)
    }

    fn open(&self, u: &str) -> Result<()> {
        shell::open(u)
    }

    fn reveal(&self, p: &Path) -> Result<()> {
        shell::reveal(p)
    }

    fn shot(&self, v: &Value) -> Result<(Value, Vec<u8>)> {
        if v["window"].is_i64() || v["whole"] == true {
            aim::portrait(v)
        } else {
            aim::warm();
            shot::shot(v)
        }
    }

    fn icon(&self, p: &Path, n: u32) -> Result<Vec<u8>> {
        shell::icon(p, n)
    }

    fn aim(&self, on: bool) -> Result<Value> {
        aim::aim(on)
    }

    fn windows(&self) -> Result<Value> {
        Ok(shot::list())
    }

    fn grab(&self, v: &Value) -> Result<Value> {
        aim::grab(v)
    }

    fn near(&self, v: &Value) -> Result<Value> {
        aim::near(v)
    }

    fn read(&self, v: &Value) -> Result<Value> {
        words::read(v)
    }

    fn folder_at(&self, v: &Value) -> Option<PathBuf> {
        aim::folder_at(v)
    }

    fn cam(&self) -> Option<Arc<dyn Cam>> {
        self.cam.clone().map(|c| c as Arc<dyn Cam>)
    }

    fn act(&self, v: &Value) -> Result<Value> {
        match v["what"].as_str().unwrap_or("") {
            "lock" => unsafe { LockWorkStation()? },
            "sleep" => {
                std::thread::spawn(|| {
                    std::thread::sleep(std::time::Duration::from_millis(600));
                    unsafe {
                        SetSuspendState(false, false, false);
                    }
                });
            }
            "volume" => {
                let n = (v["to"].as_f64().unwrap_or(50.0) / 100.0).clamp(0.0, 1.0) as f32;
                std::thread::spawn(move || unsafe {
                    let _ = windows::Win32::System::Com::CoInitializeEx(
                        None,
                        windows::Win32::System::Com::COINIT_MULTITHREADED,
                    );
                    let a = front::volume()?;
                    a.SetMasterVolumeLevelScalar(n, std::ptr::null())?;
                    if n > 0.0 {
                        a.SetMute(false, std::ptr::null())?
                    }
                    windows::core::Result::Ok(())
                })
                .join()
                .ok()
                .and_then(|r| r.ok())
                .ok_or_else(|| anyhow::anyhow!("This PC has no sound output right now"))?
            }
            x => bail!("This PC doesn't know \"{x}\" yet"),
        }
        Ok(json!({}))
    }

    fn steering(&self, on: bool) {
        if on {
            self.light(glow::Kind::Steer)
        }
        (self.tell)("steering", if on { "1" } else { "" })
    }

    fn landed(&self, p: &[PathBuf], h: &Value) {
        self.light(glow::Kind::Landed);
        if let Some(n) = h["note"].as_str() {
            (self.tell)("astray", n)
        }
        (self.tell)("landed", &p.first().map(|p| p.to_string_lossy().into_owned()).unwrap_or_default())
    }

    fn note(&self, k: &str, w: &str) {
        if k == "clip" {
            self.light(glow::Kind::Copied)
        }
        if k == "gone" {
            front::AWAKE.store(false, Relaxed)
        }
        (self.tell)(k, w)
    }

    fn pop(&self, p: &linkwand_core::notices::Pop) {
        let _r = pops::pop(p);
        #[cfg(feature = "lab")]
        if let Err(e) = _r {
            pops::CLOSED.lock().unwrap().push(json!({"n": p.n, "failed": format!("{e:#}")}))
        }
    }

    fn unpop(&self, n: Option<u64>) {
        pops::unpop(n)
    }

    fn locked(&self) -> bool {
        pops::locked()
    }

    fn set_code(&self, t: &str) -> Result<()> {
        clip::write_once(t)
    }

    fn awake(&self, on: bool) {
        front::AWAKE.store(on, Relaxed)
    }
}
