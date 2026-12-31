//! Which app is in front, what is playing, how loud it is.
use linkwand_core::desk::Event;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{
    atomic::{AtomicBool, Ordering::Relaxed},
    Mutex, OnceLock,
};
use tokio::sync::mpsc::UnboundedSender;
use windows::core::{Interface, PCWSTR, PWSTR};
use windows::Win32::{
    Foundation::*,
    Media::Audio::{eConsole, eRender, Endpoints::IAudioEndpointVolume, IMMDeviceEnumerator, MMDeviceEnumerator},
    Storage::FileSystem::*,
    System::{Com::*, Threading::*},
    UI::WindowsAndMessaging::*,
};

pub static AWAKE: AtomicBool = AtomicBool::new(false);

pub fn wide(s: &str) -> Vec<u16> {
    s.encode_utf16().chain([0]).collect()
}

pub fn exe(h: HWND) -> String {
    unsafe {
        let mut pid = 0;
        GetWindowThreadProcessId(h, Some(&mut pid));
        let Ok(p) = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) else { return String::new() };
        let mut b = [0u16; 1024];
        let mut n = b.len() as u32;
        let r = QueryFullProcessImageNameW(p, PROCESS_NAME_WIN32, PWSTR(b.as_mut_ptr()), &mut n);
        let _ = CloseHandle(p);
        if r.is_ok() {
            String::from_utf16_lossy(&b[..n as usize])
        } else {
            String::new()
        }
    }
}

/// Does it run with more rights than this app? Then Windows ignores every key and click from here, without a word.
pub fn above(h: HWND) -> bool {
    use windows::Win32::Security::*;
    unsafe fn level(p: HANDLE) -> windows::core::Result<u32> {
        let mut t = HANDLE::default();
        OpenProcessToken(p, TOKEN_QUERY, &mut t)?;
        let mut b = [0u64; 16];
        let mut n = 0;
        let r = GetTokenInformation(t, TokenIntegrityLevel, Some(b.as_mut_ptr() as _), 128, &mut n);
        let _ = CloseHandle(t);
        r?;
        let s = (*(b.as_ptr() as *const TOKEN_MANDATORY_LABEL)).Label.Sid;
        Ok(*GetSidSubAuthority(s, *GetSidSubAuthorityCount(s) as u32 - 1))
    }
    unsafe {
        let mut pid = 0;
        GetWindowThreadProcessId(h, Some(&mut pid));
        if pid == 0 {
            return false;
        }
        let mine = level(GetCurrentProcess()).unwrap_or(0x2000);
        if mine >= 0x3000 {
            return false;
        }
        // A program with more rights doesn't even let its rights be read.
        let Ok(p) = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) else {
            return GetLastError() == ERROR_ACCESS_DENIED;
        };
        let r = level(p);
        let _ = CloseHandle(p);
        match r {
            Ok(l) => l > mine,
            Err(e) => e.code() == ERROR_ACCESS_DENIED.to_hresult(),
        }
    }
}

/// The name a program gives itself, like "Google Chrome" for chrome.exe.
pub fn called(path: &str) -> String {
    static KNOWN: OnceLock<Mutex<HashMap<String, String>>> = OnceLock::new();
    let k = KNOWN.get_or_init(Default::default);
    if let Some(n) = k.lock().unwrap().get(path) {
        return n.clone();
    }
    let stem = path.rsplit('\\').next().unwrap_or("").trim_end_matches(".exe").trim_end_matches(".EXE").to_string();
    let n = (|| unsafe {
        let p = wide(path);
        let n = GetFileVersionInfoSizeW(PCWSTR(p.as_ptr()), None);
        if n == 0 {
            return None;
        }
        let mut b = vec![0u8; n as usize];
        GetFileVersionInfoW(PCWSTR(p.as_ptr()), None, n, b.as_mut_ptr() as _).ok()?;
        let (mut q, mut l) = (std::ptr::null_mut(), 0u32);
        let t = wide("\\VarFileInfo\\Translation");
        if !VerQueryValueW(b.as_ptr() as _, PCWSTR(t.as_ptr()), &mut q, &mut l).as_bool() || l < 4 {
            return None;
        }
        let lang = *(q as *const [u16; 2]);
        let t = wide(&format!("\\StringFileInfo\\{:04x}{:04x}\\FileDescription", lang[0], lang[1]));
        if !VerQueryValueW(b.as_ptr() as _, PCWSTR(t.as_ptr()), &mut q, &mut l).as_bool() || l < 2 {
            return None;
        }
        Some(
            String::from_utf16_lossy(std::slice::from_raw_parts(q as *const u16, l as usize - 1))
                .trim_end_matches('\0')
                .trim()
                .to_string(),
        )
    })()
    .filter(|n| !n.is_empty() && n.len() < 60)
    .unwrap_or_else(|| stem.clone());
    k.lock().unwrap().insert(path.into(), n.clone());
    n
}

/// `(chrome, Google Chrome)`
pub fn app(h: HWND) -> (String, String) {
    let p = exe(h);
    (p.rsplit('\\').next().unwrap_or("").to_lowercase().trim_end_matches(".exe").to_string(), called(&p))
}

pub fn volume() -> windows::core::Result<IAudioEndpointVolume> {
    unsafe {
        let e: IMMDeviceEnumerator = CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)?;
        e.GetDefaultAudioEndpoint(eRender, eConsole)?.Activate(CLSCTX_ALL, None)
    }
}

fn playing() -> Value {
    use windows::Media::Control::*;
    let mut v = json!({});
    unsafe {
        if let Ok(x) = volume() {
            if let (Ok(l), Ok(m)) = (x.GetMasterVolumeLevelScalar(), x.GetMute()) {
                v["vol"] = json!((l * 100.0).round());
                v["mute"] = json!(m.as_bool())
            }
        }
    }
    let _ = (|| -> windows::core::Result<()> {
        let s = GlobalSystemMediaTransportControlsSessionManager::RequestAsync()?.join()?.GetCurrentSession()?;
        let p = s.TryGetMediaPropertiesAsync()?.join()?;
        v["title"] = json!(p.Title()?.to_string());
        v["artist"] = json!(p.Artist()?.to_string());
        v["playing"] = json!(
            s.GetPlaybackInfo()?.PlaybackStatus()? == GlobalSystemMediaTransportControlsSessionPlaybackStatus::Playing
        );
        Ok(())
    })();
    v
}

/// Looks only while the phone's screen is on and showing the app; the rest of the time this sleeps.
static SOON: OnceLock<Mutex<std::sync::mpsc::Sender<()>>> = OnceLock::new();
/// Something changed: the phone hears it now, not at the next look.
pub fn again() {
    if let Some(t) = SOON.get() {
        let _ = t.lock().unwrap().send(());
    }
}

pub fn watch(tx: UnboundedSender<Event>) {
    let (t, rx) = std::sync::mpsc::channel();
    let _ = SOON.set(Mutex::new(t));
    std::thread::spawn(move || {
        unsafe {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        }
        let (mut last, mut song, mut n) = (Value::Null, Value::Null, 0u32);
        loop {
            match rx.recv_timeout(std::time::Duration::from_millis(if AWAKE.load(Relaxed) { 350 } else { 2000 })) {
                Ok(()) => while rx.try_recv().is_ok() {},
                Err(_) => {}
            }
            if !AWAKE.load(Relaxed) {
                last = Value::Null;
                song = Value::Null;
                continue;
            }
            super::guard::look();
            let (over, _) = super::guard::sight();
            let h = unsafe { GetForegroundWindow() };
            if !h.is_invalid() {
                let (e, a) = app(h);
                let v = json!({
                    "exe": e,
                    "app": a,
                    "title": super::shot::title(h).chars().take(200).collect::<String>(),
                    "above": above(h),
                    "over": over.unwrap_or_default(),
                    "refused": super::guard::REFUSED.load(Relaxed)
                });
                if v != last {
                    last = v.clone();
                    let _ = tx.send(Event::Front(v));
                }
            }
            n += 1;
            if n % 3 == 0 || song.is_null() {
                let v = playing();
                if v != song {
                    song = v.clone();
                    let _ = tx.send(Event::Media(v));
                }
            }
        }
    });
}

#[allow(unused)]
fn _keep(x: IAudioEndpointVolume) {
    let _ = x.as_raw();
}
