//! Puts the camera into Windows' list, and takes it out again. LinkWand itself calls this, never another program.
use crate::{ids, show, BEFORE, NAME};
use std::path::Path;
use windows::core::{s, w, Error, Interface, Result, GUID, HRESULT, HSTRING, PCWSTR};
use windows::Win32::Foundation::{E_NOTIMPL, ERROR_FILE_NOT_FOUND, WIN32_ERROR};
use windows::Win32::Media::MediaFoundation::*;
use windows::Win32::System::LibraryLoader::{GetProcAddress, LoadLibraryW};
use windows::Win32::System::Registry::*;

/// Windows' list of cameras for DirectShow.
const CAMERAS: &str = "{860BB310-5D01-11D0-BD3B-00A0C911CE86}";

fn braced(id: &GUID) -> String {
    format!("{{{id:?}}}")
}

/// Programs of 32 and of 64 bits keep separate lists.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Bits {
    B64,
    B32,
}

impl Bits {
    fn view(self) -> REG_SAM_FLAGS {
        if self == Bits::B64 {
            KEY_WOW64_64KEY
        } else {
            KEY_WOW64_32KEY
        }
    }
}

struct Key(HKEY);
impl Drop for Key {
    fn drop(&mut self) {
        unsafe {
            let _ = RegCloseKey(self.0);
        }
    }
}

impl Key {
    fn make(root: HKEY, path: &str, bits: Bits) -> Result<Key> {
        let mut key = HKEY::default();
        let access = KEY_WRITE | bits.view();
        let path = HSTRING::from(path);
        unsafe {
            RegCreateKeyExW(root, &path, None, None, REG_OPTION_NON_VOLATILE, access, None, &mut key, None).ok()?
        };
        Ok(Key(key))
    }

    fn text(&self, name: PCWSTR, value: &str) -> Result<()> {
        let bytes: Vec<u8> = value.encode_utf16().chain([0]).flat_map(|u| u.to_le_bytes()).collect();
        unsafe { RegSetValueExW(self.0, name, None, REG_SZ, Some(&bytes)).ok() }
    }

    fn bytes(&self, name: PCWSTR, value: &[u8]) -> Result<()> {
        unsafe { RegSetValueExW(self.0, name, None, REG_BINARY, Some(value)).ok() }
    }
}

fn remove(root: HKEY, path: &str, bits: Bits) -> Result<()> {
    let path = HSTRING::from(path);
    let mut parent = HKEY::default();
    // Opened in the right list first, because deleting a whole branch can't be told which list is meant.
    let access = KEY_ALL_ACCESS | bits.view();
    let found = unsafe { RegOpenKeyExW(root, &path, None, access, &mut parent) };
    if found == ERROR_FILE_NOT_FOUND {
        return Ok(());
    }
    found.ok()?;
    let key = Key(parent);
    unsafe {
        RegDeleteTreeW(key.0, PCWSTR::null()).ok()?;
        let gone: WIN32_ERROR = RegDeleteKeyExW(root, &path, bits.view().0, None);
        gone.ok()
    }
}

fn library(root: HKEY, id: &GUID, file: &Path, bits: Bits) -> Result<()> {
    let path = format!("Software\\Classes\\CLSID\\{}", braced(id));
    Key::make(root, &path, bits)?.text(PCWSTR::null(), NAME)?;
    let server = Key::make(root, &format!("{path}\\InprocServer32"), bits)?;
    server.text(PCWSTR::null(), &file.to_string_lossy())?;
    server.text(w!("ThreadingModel"), "Both")
}

// ---- DirectShow, for this person only ----

fn entry() -> String {
    format!("Software\\Classes\\CLSID\\{CAMERAS}\\Instance\\{}", braced(&ids::SHOW))
}

/// Adds the DirectShow camera for this Windows user. It needs no administrator.
pub fn add_show(file: &Path, bits: Bits) -> Result<()> {
    library(HKEY_CURRENT_USER, &ids::SHOW, file, bits)?;
    let entry = Key::make(HKEY_CURRENT_USER, &entry(), bits)?;
    entry.text(w!("FriendlyName"), NAME)?;
    entry.text(w!("CLSID"), &braced(&ids::SHOW))?;
    entry.bytes(w!("FilterData"), &show::listing())
}

pub fn remove_show(bits: Bits) -> Result<()> {
    remove(HKEY_CURRENT_USER, &entry(), bits)?;
    remove(HKEY_CURRENT_USER, &format!("Software\\Classes\\CLSID\\{}", braced(&ids::SHOW)), bits)
}

// ---- the camera system of Windows 11 ----

/// Tells Windows where the library is. Its camera service only believes what an administrator wrote.
pub fn add_source(file: &Path) -> Result<()> {
    library(HKEY_LOCAL_MACHINE, &ids::SOURCE, file, Bits::B64)
}

pub fn remove_source() -> Result<()> {
    remove(HKEY_LOCAL_MACHINE, &format!("Software\\Classes\\CLSID\\{}", braced(&ids::SOURCE)), Bits::B64)
}

/// Whether an administrator has put the library in place.
pub fn has_source() -> bool {
    source_file().is_some_and(|f| Path::new(&f).is_file())
}

pub fn source_file() -> Option<String> {
    file_of(HKEY_LOCAL_MACHINE, &ids::SOURCE, Bits::B64)
}

/// The library behind the DirectShow camera, if it's on this person's list.
pub fn show_file(bits: Bits) -> Option<String> {
    file_of(HKEY_CURRENT_USER, &ids::SHOW, bits)
}

fn file_of(root: HKEY, id: &GUID, bits: Bits) -> Option<String> {
    let path = HSTRING::from(format!("Software\\Classes\\CLSID\\{}\\InprocServer32", braced(id)));
    let mut text = [0u16; 512];
    let mut length = std::mem::size_of_val(&text) as u32;
    let view = if bits == Bits::B64 { RRF_SUBKEY_WOW6464KEY } else { RRF_SUBKEY_WOW6432KEY };
    let flags = RRF_RT_REG_SZ | view;
    let place = Some(text.as_mut_ptr() as *mut _);
    let found =
        unsafe { RegGetValueW(root, &path, PCWSTR::null(), flags, None, place, Some(&mut length)) };
    found.ok().ok()?;
    let end = text.iter().position(|u| *u == 0).unwrap_or(text.len());
    Some(String::from_utf16_lossy(&text[..end]))
}

type Create = unsafe extern "system" fn(
    MFVirtualCameraType,
    MFVirtualCameraLifetime,
    MFVirtualCameraAccess,
    PCWSTR,
    PCWSTR,
    *const GUID,
    u32,
    *mut *mut std::ffi::c_void,
) -> HRESULT;

/// Whether this Windows can show cameras that are made of software. Windows 10 can't.
pub fn can_source() -> bool {
    create().is_ok()
}

fn create() -> Result<Create> {
    unsafe {
        let library = LoadLibraryW(w!("mfsensorgroup.dll"))?;
        let create = GetProcAddress(library, s!("MFCreateVirtualCamera")).ok_or(E_NOTIMPL)?;
        Ok(std::mem::transmute::<unsafe extern "system" fn() -> isize, Create>(create))
    }
}

/// Starts Windows' media system. Some editions come without it, so it's looked up only when it's needed.
fn wake() -> Result<()> {
    type Startup = unsafe extern "system" fn(u32, u32) -> HRESULT;
    unsafe {
        let library = LoadLibraryW(w!("mfplat.dll"))?;
        let start = GetProcAddress(library, s!("MFStartup")).ok_or(E_NOTIMPL)?;
        std::mem::transmute::<unsafe extern "system" fn() -> isize, Startup>(start)(MF_VERSION, MFSTARTUP_FULL).ok()
    }
}

/// The camera as Windows 11 lists it, for this person, until it's taken out again.
fn camera(name: &str) -> Result<IMFVirtualCamera> {
    let (name, id) = (HSTRING::from(name), HSTRING::from(braced(&ids::SOURCE)));
    let mut out = std::ptr::null_mut();
    unsafe {
        create()?(
            MFVirtualCameraType_SoftwareCameraSource,
            MFVirtualCameraLifetime_System,
            MFVirtualCameraAccess_CurrentUser,
            PCWSTR(name.as_ptr()),
            PCWSTR(id.as_ptr()),
            std::ptr::null(),
            0,
            &mut out,
        )
        .ok()?;
        if out.is_null() {
            return Err(Error::empty());
        }
        Ok(IMFVirtualCamera::from_raw(out))
    }
}

/// Shows the camera to every program on Windows 11. Do this after `add_source`, as the person who wants it.
pub fn show_source() -> Result<()> {
    unsafe {
        wake()?;
        // The one with the earlier name goes first, or both would be on every list.
        let _ = camera(BEFORE).and_then(|c| c.Remove());
        let camera = camera(NAME)?;
        camera.Start(None)
    }
}

pub fn hide_source() -> Result<()> {
    unsafe {
        wake()?;
        let _ = camera(BEFORE).and_then(|c| c.Remove());
        let camera = camera(NAME)?;
        camera.Remove()
    }
}
