//! The camera that other Windows programs see, and how it gets on their lists.
//!
//! There are two ways. The older one, DirectShow, works on every Windows, needs no administrator, and is in place from
//! the start. The newer one exists on Windows 11, reaches every program there is, and takes one yes from an
//! administrator, because Windows' camera service loads the library itself.
use super::{front, setup, video::WindowsEyes};
use anyhow::{bail, Context, Result};
use linkwand_cam::{Out, Parts, Room, Show, Watcher};
use linkwand_core::desk::Event;
use linkwand_core::id::sha256;
use linkwand_lens::setup as lens;
use linkwand_lens::share::Writer;
use serde_json::{json, Value};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::mpsc::UnboundedSender;
use windows::core::{w, HSTRING, PCWSTR, PWSTR};
use windows::Win32::Foundation::{CloseHandle, HWND};
use windows::Win32::System::Registry::*;
use windows::Win32::System::SystemInformation::*;
use windows::Win32::System::Threading::*;
use windows::Win32::UI::Shell::{ShellExecuteExW, SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW};
use windows::Win32::UI::WindowsAndMessaging::SW_HIDE;

/// The libraries that other programs load, one for each kind of processor. Empty in builds without them.
const X64: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/lens-x64.dll"));
const X86: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/lens-x86.dll"));
const ARM64: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/lens-arm64.dll"));

/// The one that fits this PC's own 64 bit programs.
fn native() -> &'static [u8] {
    let (mut process, mut machine) = (IMAGE_FILE_MACHINE_UNKNOWN, IMAGE_FILE_MACHINE_UNKNOWN);
    unsafe {
        let _ = IsWow64Process2(GetCurrentProcess(), &mut process, Some(&mut machine));
    }
    if machine == IMAGE_FILE_MACHINE_ARM64 {
        ARM64
    } else {
        X64
    }
}

// ---- the older way ----

fn folder() -> PathBuf {
    setup::data().join("camera")
}

/// Writes a library beside the app's own things. Its name says what is in it, because a program that shows the camera
/// right now keeps the old one locked.
fn put(folder: &Path, name: &str, bytes: &[u8]) -> Result<PathBuf> {
    if bytes.is_empty() {
        bail!("this build has no camera in it")
    }
    let print: String = sha256(bytes)[..6].iter().map(|b| format!("{b:02x}")).collect();
    let file = folder.join(format!("{name}-{print}.dll"));
    if std::fs::read(&file).ok().as_deref() != Some(bytes) {
        std::fs::create_dir_all(folder)?;
        std::fs::write(&file, bytes).with_context(|| format!("can't write {}", file.display()))?
    }
    Ok(file)
}

fn add_older() -> Result<()> {
    let folder = folder();
    let files = [put(&folder, "linkwand-64", native())?, put(&folder, "linkwand-32", X86)?];
    lens::add_show(&files[0], lens::Bits::B64)?;
    lens::add_show(&files[1], lens::Bits::B32)?;
    // Libraries of earlier versions. Those still in use go next time.
    for f in std::fs::read_dir(&folder)?.flatten().filter(|f| !files.contains(&f.path())) {
        let _ = std::fs::remove_file(f.path());
    }
    Ok(())
}

fn remove_older() {
    for bits in [lens::Bits::B64, lens::Bits::B32] {
        let _ = lens::remove_show(bits);
    }
}

fn has_older() -> bool {
    lens::show_file(lens::Bits::B64).is_some_and(|f| Path::new(&f).is_file())
}

// ---- the way of Windows 11 ----

fn programs() -> PathBuf {
    under_programs("LinkWand Webcam")
}

fn under_programs(name: &str) -> PathBuf {
    // Asked of Windows itself. The part that runs as administrator takes no path from its surroundings.
    super::shell::known("programfiles").unwrap_or("C:\\Program Files".into()).join(name)
}

/// Whether the library that is in place is the one of this version.
fn is_current() -> bool {
    lens::source_file().and_then(|f| std::fs::read(f).ok()).is_some_and(|b| b == native())
}

/// Runs as administrator, for the moment this takes. It brings its own library, so nothing that others could have
/// changed gets in.
pub fn as_administrator(what: &str) -> Result<()> {
    if what == "in" {
        let file = put(&programs(), "linkwand", native())?;
        lens::add_source(&file)?;
        for f in std::fs::read_dir(programs())?.flatten().filter(|f| f.path() != file) {
            let _ = std::fs::remove_file(f.path());
        }
        let _ = std::fs::remove_dir_all(under_programs(linkwand_lens::BEFORE));
        return Ok(());
    }
    lens::remove_source()?;
    let _ = std::fs::remove_dir_all(programs());
    let _ = std::fs::remove_dir_all(under_programs(linkwand_lens::BEFORE));
    Ok(())
}

/// Starts this program once more as administrator, which has Windows ask the person, and waits for it.
fn ask_administrator(what: &str) -> Result<()> {
    let me = HSTRING::from(std::env::current_exe()?.as_os_str());
    let arguments = HSTRING::from(format!("--camera {what}"));
    let mut info = SHELLEXECUTEINFOW {
        cbSize: std::mem::size_of::<SHELLEXECUTEINFOW>() as u32,
        fMask: SEE_MASK_NOCLOSEPROCESS,
        hwnd: HWND::default(),
        lpVerb: w!("runas"),
        lpFile: PCWSTR(me.as_ptr()),
        lpParameters: PCWSTR(arguments.as_ptr()),
        nShow: SW_HIDE.0,
        ..Default::default()
    };
    unsafe {
        ShellExecuteExW(&mut info).context("Windows wasn't given the yes it asked for, so nothing changed")?;
        WaitForSingleObject(info.hProcess, 60_000);
        let mut code = 1;
        let _ = GetExitCodeProcess(info.hProcess, &mut code);
        let _ = CloseHandle(info.hProcess);
        if code != 0 {
            bail!("Windows refused to add the camera")
        }
    }
    Ok(())
}

fn add_newer() -> Result<()> {
    if !lens::can_source() {
        bail!("This needs Windows 11")
    }
    if !is_current() {
        ask_administrator("in")?
    }
    lens::show_source().context("Windows didn't take the camera")?;
    // The same camera twice in every list would only confuse.
    remove_older();
    Ok(())
}

fn remove_newer() -> Result<()> {
    let _ = lens::hide_source();
    if lens::has_source() {
        ask_administrator("out")?
    }
    Ok(())
}

/// Puts the camera on the lists of other programs, unless it's there already or was taken off on purpose.
pub fn prepare() {
    if std::fs::exists(off_mark()).unwrap_or(false) || lens::has_source() {
        return;
    }
    let _ = add_older();
}

/// Its being there says that the person took the camera off the lists.
fn off_mark() -> PathBuf {
    setup::data().join("studio").join("off")
}

/// Takes everything out again, when LinkWand goes.
pub fn remove() {
    remove_older();
    let _ = remove_newer();
    let _ = std::fs::remove_dir_all(folder());
    let _ = std::fs::remove_dir_all(setup::data().join("studio"));
}

// ---- who is looking ----

fn program(process: u32) -> Option<String> {
    let mut path = [0u16; 1024];
    let mut length = path.len() as u32;
    unsafe {
        let handle = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, process).ok()?;
        let found = QueryFullProcessImageNameW(handle, PROCESS_NAME_WIN32, PWSTR(path.as_mut_ptr()), &mut length);
        let _ = CloseHandle(handle);
        found.ok()?
    }
    Some(front::called(&String::from_utf16_lossy(&path[..length as usize])))
}

/// Windows keeps a list of who uses a camera, for its own privacy page. With the newer way only it knows.
fn programs_on_the_list() -> Vec<String> {
    const LIST: &str = "Software\\Microsoft\\Windows\\CurrentVersion\\CapabilityAccessManager\\ConsentStore\\webcam";
    let mut names = vec![];
    for (path, packed) in [(LIST.to_string(), true), (format!("{LIST}\\NonPackaged"), false)] {
        for key in keys(&path) {
            if key == "NonPackaged" || !is_looking(&format!("{path}\\{key}")) {
                continue;
            }
            names.push(if packed { packed_name(&key) } else { front::called(&key.replace('#', "\\")) })
        }
    }
    names
}

/// "Microsoft.WindowsCamera_8wekyb3d8bbwe" becomes "WindowsCamera".
fn packed_name(family: &str) -> String {
    let name = family.split('_').next().unwrap_or(family);
    name.rsplit('.').next().unwrap_or(name).to_string()
}

fn keys(path: &str) -> Vec<String> {
    let mut found = vec![];
    unsafe {
        let mut key = HKEY::default();
        if RegOpenKeyExW(HKEY_CURRENT_USER, &HSTRING::from(path), None, KEY_READ, &mut key).is_err() {
            return found;
        }
        for i in 0.. {
            let mut name = [0u16; 512];
            let mut length = name.len() as u32;
            let place = Some(PWSTR(name.as_mut_ptr()));
            if RegEnumKeyExW(key, i, place, &mut length, None, None, None, None).is_err() {
                break;
            }
            found.push(String::from_utf16_lossy(&name[..length as usize]))
        }
        let _ = RegCloseKey(key);
    }
    found
}

/// Whoever is still looking has no time at which it stopped.
fn is_looking(path: &str) -> bool {
    let time = |name: PCWSTR| {
        let mut value = 0u64;
        let mut size = 8;
        let place = Some(&mut value as *mut u64 as *mut _);
        let path = HSTRING::from(path);
        let read =
            unsafe { RegGetValueW(HKEY_CURRENT_USER, &path, name, RRF_RT_REG_QWORD, None, place, Some(&mut size)) };
        read.is_ok().then_some(value)
    };
    time(w!("LastUsedTimeStop")) == Some(0) && time(w!("LastUsedTimeStart")).is_some_and(|t| t > 0)
}

struct Lens {
    writer: Writer,
    problem: Mutex<Option<String>>,
}

impl Show for Lens {
    fn show(&self, picture: &Out) {
        self.writer.write(picture.width, picture.height, |place| place.copy_from_slice(&picture.bytes))
    }

    fn watchers(&self) -> Vec<Watcher> {
        let looks = self.writer.watchers();
        let mut on_the_list = if looks.iter().any(|l| l.service) { programs_on_the_list() } else { vec![] }.into_iter();
        let mut all: Vec<Watcher> = vec![];
        for look in looks {
            let name = if look.service { on_the_list.next() } else { program(look.process) };
            let name = name.filter(|n| !n.is_empty()).unwrap_or("A program".into());
            if all.iter().all(|w| w.name != name) {
                all.push(Watcher { name, size: look.size })
            }
        }
        all
    }

    fn wait(&self, most: Duration) {
        self.writer.wait(most.as_millis() as u32)
    }

    fn state(&self) -> Value {
        let newer = lens::has_source();
        json!({
            "older": has_older(),
            "newer": newer,
            "renew": newer && !is_current(),
            "can_newer": lens::can_source(),
            "built_in": !native().is_empty(),
            "problem": *self.problem.lock().unwrap()
        })
    }

    fn ask(&self, v: &Value) -> Result<Value> {
        let on = v["on"] == true;
        let done = match v["way"].as_str().unwrap_or("") {
            "newer" if on => add_newer(),
            "newer" => remove_newer().and_then(|_| add_older()),
            "older" if on => {
                let _ = std::fs::remove_file(off_mark());
                add_older()
            }
            "older" => {
                remove_older();
                let _ = std::fs::create_dir_all(setup::data().join("studio"));
                Ok(std::fs::write(off_mark(), "")?)
            }
            _ => bail!("no such way"),
        };
        *self.problem.lock().unwrap() = done.as_ref().err().map(|e| format!("{e:#}"));
        done.map(|_| self.state())
    }
}

/// The room, with everything in it that is Windows. None when the shared memory can't be made.
pub fn open(tx: UnboundedSender<Event>) -> Option<Arc<Room>> {
    let show = Arc::new(Lens { writer: Writer::new().ok()?, problem: Mutex::default() });
    let other = tx.clone();
    Some(Room::open(Parts {
        folder: setup::data().join("studio"),
        show,
        speakers: Arc::new(super::sound::Windows::default()),
        eyes: Box::new(|| Ok(Box::new(WindowsEyes::new()?))),
        window: Box::new(move |v| drop(tx.send(Event::CamWindow(v)))),
        phones: Box::new(move |v| drop(other.send(Event::CamPhones(v)))),
    }))
}
