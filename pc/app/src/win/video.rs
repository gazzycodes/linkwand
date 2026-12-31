//! Reads the phone's H.264 with the decoder that is part of Windows.
//!
//! Some editions of Windows come without it, so it's looked up while running. Everything else works there too.
use anyhow::{bail, Context, Result};
use linkwand_cam::{sps, Eyes, Picture};
use windows::core::{s, w, Interface, HRESULT, PCSTR};
use windows::Win32::Media::MediaFoundation::*;
use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, CLSCTX_INPROC_SERVER, COINIT_MULTITHREADED};
use windows::Win32::System::LibraryLoader::{GetProcAddress, LoadLibraryW};
use windows::Win32::System::Variant::VARIANT;

type Startup = unsafe extern "system" fn(u32, u32) -> HRESULT;
type NewType = unsafe extern "system" fn(*mut *mut std::ffi::c_void) -> HRESULT;
type NewSample = unsafe extern "system" fn(*mut *mut std::ffi::c_void) -> HRESULT;
type NewBuffer = unsafe extern "system" fn(u32, *mut *mut std::ffi::c_void) -> HRESULT;

/// The few functions that are needed besides the decoder itself.
struct Media {
    new_type: NewType,
    new_sample: NewSample,
    new_buffer: NewBuffer,
}

impl Media {
    fn load() -> Result<Media> {
        unsafe {
            let library = LoadLibraryW(w!("mfplat.dll"))
                .context("This Windows has no video parts. It's an N edition: add the Media Feature Pack in Windows' optional features.")?;
            let find = |name: PCSTR| GetProcAddress(library, name).context("a video part is missing");
            let start: Startup = std::mem::transmute(find(s!("MFStartup"))?);
            start(MF_VERSION, MFSTARTUP_LITE).ok()?;
            Ok(Media {
                new_type: std::mem::transmute::<_, NewType>(find(s!("MFCreateMediaType"))?),
                new_sample: std::mem::transmute::<_, NewSample>(find(s!("MFCreateSample"))?),
                new_buffer: std::mem::transmute::<_, NewBuffer>(find(s!("MFCreateMemoryBuffer"))?),
            })
        }
    }

    fn kind(&self) -> Result<IMFMediaType> {
        let mut out = std::ptr::null_mut();
        unsafe {
            (self.new_type)(&mut out).ok()?;
            Ok(IMFMediaType::from_raw(out))
        }
    }

    /// A sample with room for this many bytes.
    fn sample(&self, size: usize) -> Result<(IMFSample, IMFMediaBuffer)> {
        let (mut sample, mut buffer) = (std::ptr::null_mut(), std::ptr::null_mut());
        unsafe {
            (self.new_sample)(&mut sample).ok()?;
            let sample = IMFSample::from_raw(sample);
            (self.new_buffer)(size as u32, &mut buffer).ok()?;
            let buffer = IMFMediaBuffer::from_raw(buffer);
            sample.AddBuffer(&buffer)?;
            Ok((sample, buffer))
        }
    }
}

struct Decoder {
    transform: IMFTransform,
    about: sps::About,
    /// The rows and their length as the decoder writes them, a little more than the picture itself.
    stride: usize,
    rows: usize,
    size: usize,
    brings_own: bool,
}

pub struct WindowsEyes {
    media: Media,
    decoder: Option<Decoder>,
    time: i64,
}

impl WindowsEyes {
    pub fn new() -> Result<WindowsEyes> {
        unsafe {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        }
        Ok(WindowsEyes { media: Media::load()?, decoder: None, time: 0 })
    }
}

impl Decoder {
    fn new(media: &Media, about: sps::About) -> Result<Decoder> {
        unsafe {
            let transform: IMFTransform = CoCreateInstance(&CMSH264DecoderMFT, None, CLSCTX_INPROC_SERVER)
                .context("This Windows can't read H.264 video")?;
            // Every picture comes out at once, rather than after a handful of others.
            if let Ok(a) = transform.GetAttributes() {
                let _ = a.SetUINT32(&MF_LOW_LATENCY, 1);
            }
            if let Ok(c) = transform.cast::<ICodecAPI>() {
                let _ = c.SetValue(&CODECAPI_AVLowLatencyMode, &VARIANT::from(1u32));
            }
            let kind = media.kind()?;
            kind.SetGUID(&MF_MT_MAJOR_TYPE, &MFMediaType_Video)?;
            kind.SetGUID(&MF_MT_SUBTYPE, &MFVideoFormat_H264)?;
            kind.SetUINT64(&MF_MT_FRAME_SIZE, (about.width as u64) << 32 | about.height as u64)?;
            kind.SetUINT32(&MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive.0 as u32)?;
            transform.SetInputType(0, &kind, 0)?;
            let mut decoder = Decoder { transform, about, stride: 0, rows: 0, size: 0, brings_own: false };
            decoder.choose_output()?;
            decoder.transform.ProcessMessage(MFT_MESSAGE_NOTIFY_BEGIN_STREAMING, 0)?;
            decoder.transform.ProcessMessage(MFT_MESSAGE_NOTIFY_START_OF_STREAM, 0)?;
            Ok(decoder)
        }
    }

    fn choose_output(&mut self) -> Result<()> {
        unsafe {
            for i in 0.. {
                let kind = self.transform.GetOutputAvailableType(0, i).context("no usable kind of picture")?;
                if kind.GetGUID(&MF_MT_SUBTYPE)? != MFVideoFormat_NV12 {
                    continue;
                }
                self.transform.SetOutputType(0, &kind, 0)?;
                let size = kind.GetUINT64(&MF_MT_FRAME_SIZE)?;
                let (width, height) = ((size >> 32) as usize, size as u32 as usize);
                self.stride =
                    kind.GetUINT32(&MF_MT_DEFAULT_STRIDE).map_or(width, |s| (s as i32).unsigned_abs() as usize);
                self.rows = height;
                let info = self.transform.GetOutputStreamInfo(0)?;
                self.size = (info.cbSize as usize).max(self.stride * self.rows * 3 / 2);
                self.brings_own = info.dwFlags & MFT_OUTPUT_STREAM_PROVIDES_SAMPLES.0 as u32 != 0;
                return Ok(());
            }
        }
        bail!("no usable kind of picture")
    }

    /// Takes one finished picture, if there is one.
    fn take(&mut self, media: &Media, into: &mut Picture) -> Result<bool> {
        loop {
            let own = if self.brings_own { None } else { Some(media.sample(self.size)?.0) };
            let mut out = [MFT_OUTPUT_DATA_BUFFER { pSample: std::mem::ManuallyDrop::new(own), ..Default::default() }];
            let mut status = 0;
            let done = unsafe { self.transform.ProcessOutput(0, &mut out, &mut status) };
            let [out] = out;
            let sample = std::mem::ManuallyDrop::into_inner(out.pSample);
            drop(std::mem::ManuallyDrop::into_inner(out.pEvents));
            match done {
                Ok(()) => return self.copy(&sample.context("an empty answer")?, into).map(|_| true),
                Err(e) if e.code() == MF_E_TRANSFORM_NEED_MORE_INPUT => return Ok(false),
                Err(e) if e.code() == MF_E_TRANSFORM_STREAM_CHANGE => self.choose_output()?,
                Err(e) => return Err(e.into()),
            }
        }
    }

    fn copy(&self, sample: &IMFSample, into: &mut Picture) -> Result<()> {
        unsafe {
            let buffer = sample.ConvertToContiguousBuffer()?;
            let (mut at, mut length) = (std::ptr::null_mut(), 0);
            buffer.Lock(&mut at, None, Some(&mut length))?;
            let bytes = std::slice::from_raw_parts(at, length as usize);
            let copied = self.copy_planes(bytes, into);
            buffer.Unlock()?;
            copied
        }
    }

    fn copy_planes(&self, bytes: &[u8], into: &mut Picture) -> Result<()> {
        let (width, height, stride) = (self.about.width, self.about.height, self.stride);
        let light = stride * self.rows;
        if stride < width || self.rows < height || bytes.len() < light + stride * height.div_ceil(2) {
            bail!("a picture of another size than promised")
        }
        (into.width, into.height, into.stride, into.colours) = (width, height, stride, self.about.colours);
        into.light.clear();
        into.light.extend_from_slice(&bytes[..stride * height]);
        into.tint.clear();
        into.tint.extend_from_slice(&bytes[light..][..stride * height.div_ceil(2)]);
        Ok(())
    }
}

impl Eyes for WindowsEyes {
    fn read(&mut self, coded: &[u8], into: &mut Picture) -> Result<bool> {
        if let Some(about) = sps::about(coded) {
            if self.decoder.as_ref().is_none_or(|d| d.about != about) {
                self.decoder = Some(Decoder::new(&self.media, about)?)
            }
        }
        let decoder = self.decoder.as_mut().context("the stream doesn't begin at its beginning")?;
        unsafe {
            let (sample, buffer) = self.media.sample(coded.len())?;
            let mut at = std::ptr::null_mut();
            buffer.Lock(&mut at, None, None)?;
            std::ptr::copy_nonoverlapping(coded.as_ptr(), at, coded.len());
            buffer.Unlock()?;
            buffer.SetCurrentLength(coded.len() as u32)?;
            // The real times don't matter, only that they go forward.
            self.time += 333_333;
            sample.SetSampleTime(self.time)?;
            sample.SetSampleDuration(333_333)?;
            decoder.transform.ProcessInput(0, &sample, 0)?;
        }
        let mut new = false;
        while decoder.take(&self.media, into)? {
            new = true
        }
        Ok(new)
    }
}
