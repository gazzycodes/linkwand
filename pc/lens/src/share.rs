//! The shared memory between LinkWand and the programs that show its camera.
//!
//! LinkWand writes each picture into one of three slots and then says which one is newest, so nobody ever waits for
//! anybody. Only this Windows user and the camera service of Windows can open any of it.
use crate::picture::{self, Nv12};
use std::sync::atomic::{fence, AtomicU32, AtomicU64, Ordering::*};
use windows::core::{Result, HSTRING, PCWSTR, PWSTR};
use windows::Win32::Foundation::*;
use windows::Win32::Security::Authorization::{
    ConvertSidToStringSidW, ConvertStringSecurityDescriptorToSecurityDescriptorW, SDDL_REVISION_1,
};
use windows::Win32::Security::{
    GetTokenInformation, TokenUser, PSECURITY_DESCRIPTOR, SECURITY_ATTRIBUTES, TOKEN_QUERY, TOKEN_USER,
};
use windows::Win32::System::Memory::*;
use windows::Win32::System::RemoteDesktop::{ProcessIdToSessionId, WTSGetActiveConsoleSessionId};
use windows::Win32::System::SystemInformation::{GetSystemTimePreciseAsFileTime, GetTickCount64};
use windows::Win32::System::Threading::*;

/// Changes whenever the layout below does, so an old library never reads a new layout. It still has the app's first
/// name, so that a camera Windows 11 took in before the renaming goes on working until it is renewed.
const BASE: &str = "SidekickLens-1";
pub const MOST: (u32, u32) = (2560, 1440);
const SLOTS: usize = 3;
const SLOT: usize = 4096 + picture::size(MOST.0, MOST.1);
const PICTURES: usize = 4096 + SLOTS * SLOT;
const WATCHERS: usize = 16;

#[repr(C)]
struct Head {
    /// The number of the newest picture. It is in slot `newest % 3`. Zero means none yet.
    newest: AtomicU64,
}

#[repr(C)]
struct SlotHead {
    /// Odd while the slot is being written.
    turn: AtomicU64,
    number: AtomicU64,
    time: AtomicU64,
    width: AtomicU32,
    height: AtomicU32,
}

/// One program that is looking right now.
#[repr(C)]
struct Watcher {
    process: AtomicU32,
    width: AtomicU32,
    height: AtomicU32,
    /// 1 for DirectShow, 2 for Media Foundation.
    kind: AtomicU32,
    seen: AtomicU64,
}

/// The time now, in tenths of a microsecond.
pub fn clock() -> u64 {
    let t = unsafe { GetSystemTimePreciseAsFileTime() };
    (t.dwHighDateTime as u64) << 32 | t.dwLowDateTime as u64
}

struct Shut(HANDLE);

unsafe impl Send for Shut {}
unsafe impl Sync for Shut {}
impl Drop for Shut {
    fn drop(&mut self) {
        unsafe {
            let _ = CloseHandle(self.0);
        }
    }
}

struct Memory {
    at: *mut u8,
    _handle: Shut,
}

unsafe impl Send for Memory {}
unsafe impl Sync for Memory {}
impl Drop for Memory {
    fn drop(&mut self) {
        unsafe {
            let _ = UnmapViewOfFile(MEMORY_MAPPED_VIEW_ADDRESS { Value: self.at as _ });
        }
    }
}

impl Memory {
    fn map(handle: HANDLE, access: FILE_MAP, size: usize) -> Result<Memory> {
        let handle = Shut(handle);
        let view = unsafe { MapViewOfFile(handle.0, access, 0, 0, size) };
        if view.Value.is_null() {
            return Err(windows::core::Error::from_thread());
        }
        Ok(Memory { at: view.Value as _, _handle: handle })
    }

    /// Safety: `T` holds only atomics, and `offset` lies inside the memory.
    unsafe fn part<T>(&self, offset: usize) -> &T {
        &*(self.at.add(offset) as *const T)
    }

    fn slot(&self, number: u64) -> (&SlotHead, *mut u8) {
        let offset = 4096 + (number % SLOTS as u64) as usize * SLOT;
        unsafe { (self.part(offset), self.at.add(offset + 4096)) }
    }

    fn watcher(&self, i: usize) -> &Watcher {
        unsafe { self.part(i * std::mem::size_of::<Watcher>()) }
    }
}

/// Lets in this Windows user and the camera service, nobody else.
struct Door {
    descriptor: PSECURITY_DESCRIPTOR,
}

impl Door {
    fn new(service_may: &str) -> Result<Door> {
        let mut descriptor = PSECURITY_DESCRIPTOR::default();
        let rules = HSTRING::from(format!("D:P(A;;GA;;;{})(A;;GA;;;SY)(A;;{service_may};;;LS)", me()?));
        unsafe {
            ConvertStringSecurityDescriptorToSecurityDescriptorW(&rules, SDDL_REVISION_1, &mut descriptor, None)?
        };
        Ok(Door { descriptor })
    }

    fn attributes(&self) -> SECURITY_ATTRIBUTES {
        SECURITY_ATTRIBUTES {
            nLength: std::mem::size_of::<SECURITY_ATTRIBUTES>() as u32,
            lpSecurityDescriptor: self.descriptor.0,
            bInheritHandle: false.into(),
        }
    }
}

impl Drop for Door {
    fn drop(&mut self) {
        unsafe { LocalFree(Some(HLOCAL(self.descriptor.0))) };
    }
}

/// This Windows user, the way access rules name them.
fn me() -> Result<String> {
    unsafe {
        let mut token = HANDLE::default();
        OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &mut token)?;
        let token = Shut(token);
        let mut buffer = [0u64; 32];
        let mut length = 0;
        let size = std::mem::size_of_val(&buffer) as u32;
        GetTokenInformation(token.0, TokenUser, Some(buffer.as_mut_ptr() as _), size, &mut length)?;
        let user = &*(buffer.as_ptr() as *const TOKEN_USER);
        let mut text = PWSTR::null();
        ConvertSidToStringSidW(user.User.Sid, &mut text)?;
        let name = text.to_string().unwrap_or_default();
        LocalFree(Some(HLOCAL(text.0 as _)));
        Ok(name)
    }
}

fn name(prefix: &str, what: &str) -> HSTRING {
    HSTRING::from(format!("{prefix}{BASE}-{what}"))
}

/// LinkWand's end.
pub struct Writer {
    pictures: Memory,
    watchers: Memory,
    /// Two bells that take turns, so everyone who waits hears each picture exactly once.
    bells: [Shut; 2],
    knock: Shut,
    number: AtomicU64,
}

impl Writer {
    pub fn new() -> Result<Writer> {
        let read = Door::new("GR")?;
        let write = Door::new("GRGW")?;
        let ring = Door::new("GRGWGX")?;
        let hear = Door::new("GRGX")?;
        let memory = |door: &Door, what: &str, size: usize| -> Result<Memory> {
            let name = name("Local\\", what);
            let attributes = door.attributes();
            let handle = unsafe {
                CreateFileMappingW(INVALID_HANDLE_VALUE, Some(&attributes), PAGE_READWRITE, 0, size as u32, &name)?
            };
            Memory::map(handle, FILE_MAP_ALL_ACCESS, size)
        };
        let bell = |door: &Door, what: &str, by_hand: bool| -> Result<Shut> {
            let name = name("Local\\", what);
            Ok(Shut(unsafe { CreateEventW(Some(&door.attributes()), by_hand, false, &name)? }))
        };
        let pictures = memory(&read, "pictures", PICTURES)?;
        let watchers = memory(&write, "watchers", 4096)?;
        let bells = [bell(&hear, "even", true)?, bell(&hear, "odd", true)?];
        let knock = bell(&ring, "knock", false)?;
        // Someone may still hold the memory of an earlier start. Go on counting from there.
        let number = unsafe { pictures.part::<Head>(0) }.newest.load(Acquire);
        Ok(Writer { pictures, watchers, bells, knock, number: AtomicU64::new(number) })
    }

    /// Shows a new picture. `fill` gets the place for `width * height * 3 / 2` bytes of NV12. Only one thread may
    /// write.
    pub fn write(&self, width: u32, height: u32, fill: impl FnOnce(&mut [u8])) {
        let bytes = picture::size(width, height);
        assert!(width % 2 == 0 && height % 2 == 0 && bytes <= SLOT - 4096, "a picture that doesn't fit");
        let number = self.number.load(Relaxed) + 1;
        let (slot, at) = self.pictures.slot(number);
        let turn = slot.turn.load(Relaxed) | 1;
        slot.turn.store(turn, Relaxed);
        fence(SeqCst);
        fill(unsafe { std::slice::from_raw_parts_mut(at, bytes) });
        slot.width.store(width, Relaxed);
        slot.height.store(height, Relaxed);
        slot.number.store(number, Relaxed);
        slot.time.store(clock(), Relaxed);
        slot.turn.store(turn + 1, Release);
        unsafe { self.pictures.part::<Head>(0) }.newest.store(number, Release);
        self.number.store(number, Relaxed);
        unsafe {
            let _ = ResetEvent(self.bells[(number as usize + 1) % 2].0);
            let _ = SetEvent(self.bells[number as usize % 2].0);
        }
    }

    /// Waits until a program starts or stops looking, at most this long.
    pub fn wait(&self, milliseconds: u32) {
        unsafe { WaitForSingleObject(self.knock.0, milliseconds) };
    }

    /// Ends a `wait` early, from any thread.
    pub fn nudge(&self) {
        unsafe {
            let _ = SetEvent(self.knock.0);
        }
    }

    /// The programs that are looking right now.
    pub fn watchers(&self) -> Vec<Look> {
        let now = unsafe { GetTickCount64() };
        let all = (0..WATCHERS).map(|i| self.watchers.watcher(i));
        all.filter(|w| w.process.load(Acquire) != 0 && now.saturating_sub(w.seen.load(Relaxed)) < 3000)
            .map(|w| Look {
                process: w.process.load(Relaxed),
                service: w.kind.load(Relaxed) == 2,
                size: (w.width.load(Relaxed), w.height.load(Relaxed)),
            })
            .collect()
    }
}

/// A program that is looking. When it's Windows' camera service, the program behind it isn't known here.
#[derive(Clone, Debug, PartialEq)]
pub struct Look {
    pub process: u32,
    pub service: bool,
    pub size: (u32, u32),
}

/// The end inside other programs.
pub struct Reader {
    pictures: Memory,
    watchers: Option<Memory>,
    bells: [Shut; 2],
    knock: Option<Shut>,
    place: Option<usize>,
    pub number: u64,
}

impl Reader {
    /// None when LinkWand isn't running.
    pub fn open() -> Option<Reader> {
        prefixes().iter().find_map(|p| Reader::open_at(p).ok())
    }

    fn open_at(prefix: &str) -> Result<Reader> {
        let memory = |what: &str, access: FILE_MAP, size: usize| -> Result<Memory> {
            let handle = unsafe { OpenFileMappingW(access.0, false, &name(prefix, what))? };
            Memory::map(handle, access, size)
        };
        let bell = |what: &str, access| -> Result<Shut> {
            Ok(Shut(unsafe { OpenEventW(access, false, PCWSTR(name(prefix, what).as_ptr()))? }))
        };
        Ok(Reader {
            pictures: memory("pictures", FILE_MAP_READ, PICTURES)?,
            watchers: memory("watchers", FILE_MAP_READ | FILE_MAP_WRITE, 4096).ok(),
            bells: [bell("even", SYNCHRONIZATION_SYNCHRONIZE)?, bell("odd", SYNCHRONIZATION_SYNCHRONIZE)?],
            knock: bell("knock", EVENT_MODIFY_STATE).ok(),
            place: None,
            number: 0,
        })
    }

    /// Tells LinkWand that someone looks, in which size, and that they still do.
    pub fn here(&mut self, kind: u32, width: u32, height: u32) {
        let Some(memory) = &self.watchers else { return };
        let now = unsafe { GetTickCount64() };
        let new = self.place.is_none();
        if new {
            let me = std::process::id();
            self.place = (0..WATCHERS).find(|i| {
                let w = memory.watcher(*i);
                let owner = w.process.load(Relaxed);
                let free = owner == 0 || now.saturating_sub(w.seen.load(Relaxed)) > 5000;
                free && w.process.compare_exchange(owner, me, AcqRel, Relaxed).is_ok()
            });
        }
        let Some(place) = self.place else { return };
        let w = memory.watcher(place);
        w.width.store(width, Relaxed);
        w.height.store(height, Relaxed);
        w.kind.store(kind, Relaxed);
        w.seen.store(now, Release);
        if new {
            self.ring()
        }
    }

    fn ring(&self) {
        if let Some(k) = &self.knock {
            unsafe {
                let _ = SetEvent(k.0);
            }
        }
    }

    /// Waits for a picture newer than the last one taken. False when none came in time.
    pub fn wait(&self, milliseconds: u32) -> bool {
        let newest = || unsafe { self.pictures.part::<Head>(0) }.newest.load(Acquire);
        if newest() != self.number {
            return true;
        }
        let bell = &self.bells[(self.number as usize + 1) % 2];
        unsafe { WaitForSingleObject(bell.0, milliseconds) };
        newest() != self.number
    }

    /// Takes the newest picture, and says when it was drawn. None when there is nothing new.
    pub fn take(&mut self, into: &mut Nv12) -> Option<u64> {
        for _ in 0..8 {
            let newest = unsafe { self.pictures.part::<Head>(0) }.newest.load(Acquire);
            if newest == 0 || newest == self.number {
                return None;
            }
            let (slot, at) = self.pictures.slot(newest);
            let turn = slot.turn.load(Acquire);
            let (width, height) = (slot.width.load(Relaxed), slot.height.load(Relaxed));
            let bytes = picture::size(width, height);
            if turn % 2 == 1 || width < 2 || height < 2 || width > 8192 || height > 8192 || bytes > SLOT - 4096 {
                std::thread::yield_now();
                continue;
            }
            into.width = width;
            into.height = height;
            into.bytes.resize(bytes, 0);
            unsafe { std::ptr::copy_nonoverlapping(at, into.bytes.as_mut_ptr(), bytes) };
            let time = slot.time.load(Relaxed);
            fence(SeqCst);
            if slot.turn.load(Relaxed) == turn {
                self.number = newest;
                return Some(time);
            }
        }
        None
    }
}

impl Drop for Reader {
    fn drop(&mut self) {
        if let (Some(memory), Some(place)) = (&self.watchers, self.place) {
            memory.watcher(place).process.store(0, Release);
            self.ring()
        }
    }
}

/// Where to look for LinkWand. The camera service lives outside of everybody's desktop, so it tries each of them.
fn prefixes() -> Vec<String> {
    let mut session = 0;
    unsafe {
        let _ = ProcessIdToSessionId(GetCurrentProcessId(), &mut session);
    }
    if session != 0 {
        return vec!["Local\\".into()];
    }
    let front = unsafe { WTSGetActiveConsoleSessionId() };
    let others = (1..=16).filter(|s| *s != front);
    let desktops = std::iter::once(front).filter(|s| *s != u32::MAX).chain(others);
    desktops.map(|s| format!("Session\\{s}\\")).chain(["Local\\".into()]).collect()
}
