//! Plays the phone's sound into one of this PC's outputs. When that is a virtual cable, its other end is a microphone
//! for calls. Windows itself has no way to become a microphone without a driver.
use anyhow::{Context, Result};
use linkwand_cam::mic::RATE;
use linkwand_cam::{Outlet, Player, Speakers, Stream};
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::mpsc::{channel, Sender};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use windows::core::{w, HSTRING};
use windows::Win32::Devices::FunctionDiscovery::PKEY_Device_FriendlyName;
use windows::Win32::Foundation::{CloseHandle, HANDLE};
use windows::Win32::Media::Audio::*;
use windows::Win32::System::Com::*;
use windows::Win32::System::Threading::{AvSetMmThreadCharacteristicsW, CreateEventW, WaitForSingleObject};

pub struct Windows(Instant);

impl Default for Windows {
    fn default() -> Windows {
        Windows(Instant::now())
    }
}

fn devices() -> Result<IMMDeviceEnumerator> {
    unsafe {
        // Whoever called may have done this already. Then this changes nothing.
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        Ok(CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)?)
    }
}

fn outlets() -> Result<Vec<Outlet>> {
    let mut all = vec![];
    unsafe {
        let found = devices()?.EnumAudioEndpoints(eRender, DEVICE_STATE_ACTIVE)?;
        for i in 0..found.GetCount()? {
            let device = found.Item(i)?;
            let id = device.GetId()?;
            let text = id.to_string();
            CoTaskMemFree(Some(id.0 as _));
            let name = device.OpenPropertyStore(STGM_READ)?.GetValue(&PKEY_Device_FriendlyName)?.to_string();
            all.push(Outlet::new(text?, name))
        }
    }
    Ok(all)
}

impl Speakers for Windows {
    fn list(&self) -> Vec<Outlet> {
        outlets().unwrap_or_default()
    }

    fn play(&self, id: &str, stream: Arc<Mutex<Stream>>) -> Result<Box<dyn Player>> {
        let (on, id, began) = (Arc::new(AtomicBool::new(true)), id.to_string(), self.0);
        let going = on.clone();
        let (tell, told) = channel();
        std::thread::Builder::new().name("phone sound".into()).spawn(move || {
            if let Err(e) = run(&id, &stream, &going, began, &tell) {
                let _ = tell.send(Err(e));
            }
            going.store(false, Relaxed)
        })?;
        told.recv_timeout(Duration::from_secs(4)).context("This output doesn't answer")??;
        Ok(Box::new(Playing(on)))
    }

    fn now(&self) -> f64 {
        self.0.elapsed().as_secs_f64() * 1000.0
    }
}

struct Playing(Arc<AtomicBool>);

impl Player for Playing {
    fn is_alive(&self) -> bool {
        self.0.load(Relaxed)
    }
}

impl Drop for Playing {
    fn drop(&mut self) {
        self.0.store(false, Relaxed)
    }
}

/// Windows calls this one whenever it has room for more.
struct Bell(HANDLE);

impl Drop for Bell {
    fn drop(&mut self) {
        unsafe {
            let _ = CloseHandle(self.0);
        }
    }
}

/// Two channels, because a cable set to two would otherwise carry the sound on one side.
const CHANNELS: u16 = 2;

fn run(id: &str, stream: &Mutex<Stream>, going: &AtomicBool, began: Instant, tell: &Sender<Result<()>>) -> Result<()> {
    unsafe {
        let device = devices()?.GetDevice(&HSTRING::from(id)).context("This output is gone")?;
        let client: IAudioClient = device.Activate(CLSCTX_ALL, None)?;
        let format = WAVEFORMATEX {
            wFormatTag: 3, // Numbers with a point, from -1 to 1.
            nChannels: CHANNELS,
            nSamplesPerSec: RATE as u32,
            nAvgBytesPerSec: RATE as u32 * CHANNELS as u32 * 4,
            nBlockAlign: CHANNELS * 4,
            wBitsPerSample: 32,
            cbSize: 0,
        };
        // Windows changes it into whatever the output wants.
        let ways = AUDCLNT_STREAMFLAGS_EVENTCALLBACK
            | AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM
            | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY;
        client
            .Initialize(AUDCLNT_SHAREMODE_SHARED, ways, 300_000, 0, &format, None)
            .context("This output can't be used right now")?;
        let bell = Bell(CreateEventW(None, false, false, None)?);
        client.SetEventHandle(bell.0)?;
        let room: IAudioRenderClient = client.GetService()?;
        let size = client.GetBufferSize()?;
        // Windows lets this thread go first, so that drawing the picture doesn't hold up the sound. It ends with the
        // thread.
        let _ = AvSetMmThreadCharacteristicsW(w!("Pro Audio"), &mut 0);
        client.Start()?;
        let _ = tell.send(Ok(()));
        let mut one = vec![];
        let mut filled = false;
        while going.load(Relaxed) {
            WaitForSingleObject(bell.0, 200);
            let waiting = client.GetCurrentPadding()?;
            let free = size - waiting;
            if free == 0 {
                continue;
            }
            one.resize(free as usize, 0.0f32);
            // What is written now is heard after what waits.
            let (now, ahead) = (began.elapsed().as_secs_f64() * 1000.0, waiting as f64 * 1000.0 / RATE as f64);
            let mut sound = stream.lock().unwrap_or_else(|broken| broken.into_inner());
            sound.busy += (filled && waiting == 0) as u32;
            sound.pull(&mut one, now, ahead);
            drop(sound);
            filled = true;
            let into =
                std::slice::from_raw_parts_mut(room.GetBuffer(free)? as *mut f32, free as usize * CHANNELS as usize);
            for (pair, v) in into.chunks_exact_mut(CHANNELS as usize).zip(&one) {
                pair.fill(*v)
            }
            room.ReleaseBuffer(free, 0)?
        }
        client.Stop()?
    }
    Ok(())
}

/// Listens to what an output plays, for tests: what goes into a cable is what comes out of it.
#[cfg(feature = "lab")]
pub fn overhear(id: &str, seconds: f32) -> Result<Vec<f32>> {
    let mut all = vec![];
    unsafe {
        let device = devices()?.GetDevice(&HSTRING::from(id))?;
        let client: IAudioClient = device.Activate(CLSCTX_ALL, None)?;
        let format = WAVEFORMATEX {
            wFormatTag: 3,
            nChannels: 1,
            nSamplesPerSec: RATE as u32,
            nAvgBytesPerSec: RATE as u32 * 4,
            nBlockAlign: 4,
            wBitsPerSample: 32,
            cbSize: 0,
        };
        let ways =
            AUDCLNT_STREAMFLAGS_LOOPBACK | AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY;
        client.Initialize(AUDCLNT_SHAREMODE_SHARED, ways, 5_000_000, 0, &format, None)?;
        let from: IAudioCaptureClient = client.GetService()?;
        client.Start()?;
        let end = Instant::now() + Duration::from_secs_f32(seconds);
        while Instant::now() < end {
            std::thread::sleep(Duration::from_millis(10));
            while from.GetNextPacketSize()? > 0 {
                let (mut data, mut count, mut marks) = (std::ptr::null_mut(), 0, 0);
                from.GetBuffer(&mut data, &mut count, &mut marks, None, None)?;
                if marks & AUDCLNT_BUFFERFLAGS_SILENT.0 as u32 != 0 {
                    all.resize(all.len() + count as usize, 0.0)
                } else {
                    all.extend_from_slice(std::slice::from_raw_parts(data as *const f32, count as usize))
                }
                from.ReleaseBuffer(count)?
            }
        }
        client.Stop()?
    }
    Ok(all)
}
