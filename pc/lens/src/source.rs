//! The Media Foundation camera of Windows 11. Windows' camera service loads it and shares it with every program.
use crate::com::Alive;
use crate::watch::Watch;
use crate::{ids, SIZES};
use std::ffi::c_void;
use std::sync::mpsc::{channel, Sender};
use std::sync::Mutex;
use std::time::Duration;
use windows::core::{
    implement, s, w, ComObject, IUnknown, IUnknownImpl, Interface, Ref, Result, BOOL, GUID, HRESULT, PCWSTR, PWSTR,
};
use windows::Win32::Foundation::{ERROR_SET_NOT_FOUND, E_INVALIDARG, E_NOTIMPL, E_POINTER};
use windows::Win32::Media::KernelStreaming::{
    IKsControl, IKsControl_Impl, KSCAMERAPROFILE_Legacy, KSIDENTIFIER, PINNAME_VIDEO_CAPTURE,
};
use windows::Win32::Media::MediaFoundation::*;
use windows::Win32::System::Com::StructuredStorage::PROPVARIANT;
use windows::Win32::System::LibraryLoader::{GetProcAddress, LoadLibraryW};

const FRAMES: [u32; 2] = [30, 60];

fn attributes(room: u32) -> Result<IMFAttributes> {
    let mut a = None;
    unsafe { MFCreateAttributes(&mut a, room)? };
    a.ok_or_else(|| E_POINTER.into())
}

// ---- what Windows asks for first ----

#[implement(IMFActivate)]
struct Activator {
    store: IMFAttributes,
    source: ComObject<Source>,
    _alive: Alive,
}

pub fn activator() -> Result<IUnknown> {
    let store = attributes(4)?;
    unsafe {
        store.SetUINT32(&MF_VIRTUALCAMERA_PROVIDE_ASSOCIATED_CAMERA_SOURCES, 1)?;
        store.SetGUID(&MFT_TRANSFORM_CLSID_Attribute, &ids::SOURCE)?;
    }
    let activate: IMFActivate = Activator { store, source: Source::new()?, _alive: Alive::new() }.into();
    activate.cast()
}

impl IMFActivate_Impl for Activator_Impl {
    fn ActivateObject(&self, iid: *const GUID, out: *mut *mut c_void) -> Result<()> {
        // What Windows wrote on this object belongs on the camera itself too.
        unsafe { self.store.CopyAllItems(&self.source.store)? };
        let source: IMFMediaSourceEx = self.source.to_interface();
        unsafe { source.query(iid, out).ok() }
    }

    fn ShutdownObject(&self) -> Result<()> {
        // The camera goes on: Windows lets go of this object while it still uses the camera.
        Ok(())
    }

    fn DetachObject(&self) -> Result<()> {
        Err(E_NOTIMPL.into())
    }
}

/// Everything about attributes goes to a store that Windows made.
impl IMFAttributes_Impl for Activator_Impl {
    fn GetItem(&self, key: *const GUID, value: *mut PROPVARIANT) -> Result<()> {
        unsafe { self.store.GetItem(key, (!value.is_null()).then_some(value)) }
    }

    fn GetItemType(&self, key: *const GUID) -> Result<MF_ATTRIBUTE_TYPE> {
        unsafe { self.store.GetItemType(key) }
    }

    fn CompareItem(&self, key: *const GUID, value: *const PROPVARIANT) -> Result<BOOL> {
        unsafe { self.store.CompareItem(key, value) }
    }

    fn Compare(&self, theirs: Ref<IMFAttributes>, how: MF_ATTRIBUTES_MATCH_TYPE) -> Result<BOOL> {
        unsafe { self.store.Compare(theirs.as_ref(), how) }
    }

    fn GetUINT32(&self, key: *const GUID) -> Result<u32> {
        unsafe { self.store.GetUINT32(key) }
    }

    fn GetUINT64(&self, key: *const GUID) -> Result<u64> {
        unsafe { self.store.GetUINT64(key) }
    }

    fn GetDouble(&self, key: *const GUID) -> Result<f64> {
        unsafe { self.store.GetDouble(key) }
    }

    fn GetGUID(&self, key: *const GUID) -> Result<GUID> {
        unsafe { self.store.GetGUID(key) }
    }

    fn GetStringLength(&self, key: *const GUID) -> Result<u32> {
        unsafe { self.store.GetStringLength(key) }
    }

    fn GetString(&self, key: *const GUID, value: PWSTR, room: u32, length: *mut u32) -> Result<()> {
        if value.is_null() {
            return Err(E_POINTER.into());
        }
        let place = unsafe { std::slice::from_raw_parts_mut(value.0, room as usize) };
        unsafe { self.store.GetString(key, place, (!length.is_null()).then_some(length)) }
    }

    fn GetAllocatedString(&self, key: *const GUID, value: *mut PWSTR, length: *mut u32) -> Result<()> {
        unsafe { self.store.GetAllocatedString(key, value, length) }
    }

    fn GetBlobSize(&self, key: *const GUID) -> Result<u32> {
        unsafe { self.store.GetBlobSize(key) }
    }

    fn GetBlob(&self, key: *const GUID, value: *mut u8, room: u32, length: *mut u32) -> Result<()> {
        if value.is_null() {
            return Err(E_POINTER.into());
        }
        let place = unsafe { std::slice::from_raw_parts_mut(value, room as usize) };
        unsafe { self.store.GetBlob(key, place, (!length.is_null()).then_some(length)) }
    }

    fn GetAllocatedBlob(&self, key: *const GUID, value: *mut *mut u8, length: *mut u32) -> Result<()> {
        unsafe { self.store.GetAllocatedBlob(key, value, length) }
    }

    fn GetUnknown(&self, key: *const GUID, iid: *const GUID, out: *mut *mut c_void) -> Result<()> {
        let found: IUnknown = unsafe { self.store.GetUnknown(key)? };
        unsafe { found.query(iid, out).ok() }
    }

    fn SetItem(&self, key: *const GUID, value: *const PROPVARIANT) -> Result<()> {
        unsafe { self.store.SetItem(key, value) }
    }

    fn DeleteItem(&self, key: *const GUID) -> Result<()> {
        unsafe { self.store.DeleteItem(key) }
    }

    fn DeleteAllItems(&self) -> Result<()> {
        unsafe { self.store.DeleteAllItems() }
    }

    fn SetUINT32(&self, key: *const GUID, value: u32) -> Result<()> {
        unsafe { self.store.SetUINT32(key, value) }
    }

    fn SetUINT64(&self, key: *const GUID, value: u64) -> Result<()> {
        unsafe { self.store.SetUINT64(key, value) }
    }

    fn SetDouble(&self, key: *const GUID, value: f64) -> Result<()> {
        unsafe { self.store.SetDouble(key, value) }
    }

    fn SetGUID(&self, key: *const GUID, value: *const GUID) -> Result<()> {
        unsafe { self.store.SetGUID(key, value) }
    }

    fn SetString(&self, key: *const GUID, value: &PCWSTR) -> Result<()> {
        unsafe { self.store.SetString(key, *value) }
    }

    fn SetBlob(&self, key: *const GUID, value: *const u8, length: u32) -> Result<()> {
        if value.is_null() {
            return Err(E_POINTER.into());
        }
        unsafe { self.store.SetBlob(key, std::slice::from_raw_parts(value, length as usize)) }
    }

    fn SetUnknown(&self, key: *const GUID, value: Ref<IUnknown>) -> Result<()> {
        unsafe { self.store.SetUnknown(key, value.as_ref()) }
    }

    fn LockStore(&self) -> Result<()> {
        unsafe { self.store.LockStore() }
    }

    fn UnlockStore(&self) -> Result<()> {
        unsafe { self.store.UnlockStore() }
    }

    fn GetCount(&self) -> Result<u32> {
        unsafe { self.store.GetCount() }
    }

    fn GetItemByIndex(&self, index: u32, key: *mut GUID, value: *mut PROPVARIANT) -> Result<()> {
        unsafe { self.store.GetItemByIndex(index, key, (!value.is_null()).then_some(value)) }
    }

    fn CopyAllItems(&self, to: Ref<IMFAttributes>) -> Result<()> {
        unsafe { self.store.CopyAllItems(to.as_ref()) }
    }
}

// ---- the camera ----

#[implement(IMFMediaSourceEx, IMFGetService, IKsControl, IMFSampleAllocatorControl)]
struct Source {
    store: IMFAttributes,
    events: IMFMediaEventQueue,
    shown: IMFPresentationDescriptor,
    stream: ComObject<Stream>,
    state: Mutex<State>,
    _alive: Alive,
}

#[derive(Default)]
struct State {
    shut: bool,
    announced: bool,
}

/// The formats on offer, in the order programs should prefer them.
fn formats() -> Result<Vec<Option<IMFMediaType>>> {
    let mut all = vec![];
    for fps in FRAMES {
        for (layout, bits) in [(MFVideoFormat_NV12, 12), (MFVideoFormat_YUY2, 16)] {
            for (width, height) in SIZES {
                all.push(Some(format(layout, bits, width, height, fps)?));
            }
        }
    }
    Ok(all)
}

fn format(layout: GUID, bits: u32, width: u32, height: u32, fps: u32) -> Result<IMFMediaType> {
    let pair = |a: u32, b: u32| (a as u64) << 32 | b as u64;
    let bytes = width * height * bits / 8;
    unsafe {
        let t = MFCreateMediaType()?;
        t.SetGUID(&MF_MT_MAJOR_TYPE, &MFMediaType_Video)?;
        t.SetGUID(&MF_MT_SUBTYPE, &layout)?;
        t.SetUINT64(&MF_MT_FRAME_SIZE, pair(width, height))?;
        t.SetUINT64(&MF_MT_FRAME_RATE, pair(fps, 1))?;
        t.SetUINT64(&MF_MT_PIXEL_ASPECT_RATIO, pair(1, 1))?;
        t.SetUINT32(&MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive.0 as u32)?;
        t.SetUINT32(&MF_MT_ALL_SAMPLES_INDEPENDENT, 1)?;
        t.SetUINT32(&MF_MT_FIXED_SIZE_SAMPLES, 1)?;
        t.SetUINT32(&MF_MT_SAMPLE_SIZE, bytes)?;
        t.SetUINT32(&MF_MT_DEFAULT_STRIDE, if bits == 12 { width } else { width * 2 })?;
        t.SetUINT32(&MF_MT_AVG_BITRATE, bytes * 8 * fps)?;
        // High definition colours, in the range that video uses.
        t.SetUINT32(&MF_MT_YUV_MATRIX, MFVideoTransferMatrix_BT709.0 as u32)?;
        t.SetUINT32(&MF_MT_VIDEO_PRIMARIES, MFVideoPrimaries_BT709.0 as u32)?;
        t.SetUINT32(&MF_MT_TRANSFER_FUNCTION, MFVideoTransFunc_709.0 as u32)?;
        t.SetUINT32(&MF_MT_VIDEO_NOMINAL_RANGE, MFNominalRange_16_235.0 as u32)?;
        Ok(t)
    }
}

/// Windows wants to hear that this camera does the usual things.
fn profiles() -> Result<IMFSensorProfileCollection> {
    type Collect = unsafe extern "system" fn(*mut *mut c_void) -> HRESULT;
    type Make = unsafe extern "system" fn(*const GUID, u32, PCWSTR, *mut *mut c_void) -> HRESULT;
    unsafe {
        // Older versions of Windows don't have these, and there the other camera has to load all the same.
        let library = LoadLibraryW(w!("mfsensorgroup.dll"))?;
        let collect = GetProcAddress(library, s!("MFCreateSensorProfileCollection")).ok_or(E_NOTIMPL)?;
        let make = GetProcAddress(library, s!("MFCreateSensorProfile")).ok_or(E_NOTIMPL)?;
        let (collect, make): (Collect, Make) = (std::mem::transmute(collect), std::mem::transmute(make));
        let mut out = std::ptr::null_mut();
        collect(&mut out).ok()?;
        let all = IMFSensorProfileCollection::from_raw(out);
        let mut out = std::ptr::null_mut();
        make(&KSCAMERAPROFILE_Legacy, 0, PCWSTR::null(), &mut out).ok()?;
        let usual = IMFSensorProfile::from_raw(out);
        usual.AddProfileFilter(0, w!("((RES==;FRT<=60,1;SUT==))"))?;
        all.AddProfile(&usual)?;
        Ok(all)
    }
}

impl Source {
    fn new() -> Result<ComObject<Source>> {
        let store = attributes(8)?;
        let stream = Stream::new()?;
        let descriptor = stream.descriptor.clone();
        unsafe {
            store.SetUnknown(&MF_DEVICEMFT_SENSORPROFILE_COLLECTION, &profiles()?)?;
            let shown = MFCreatePresentationDescriptor(Some(&[Some(descriptor)]))?;
            let source = ComObject::new(Source {
                store,
                events: MFCreateEventQueue()?,
                shown,
                stream,
                state: Default::default(),
                _alive: Alive::new(),
            });
            Ok(source)
        }
    }

    fn open(&self) -> Result<std::sync::MutexGuard<'_, State>> {
        let state = self.state.lock().unwrap();
        if state.shut {
            return Err(MF_E_SHUTDOWN.into());
        }
        Ok(state)
    }
}

impl IMFMediaEventGenerator_Impl for Source_Impl {
    fn GetEvent(&self, flags: MEDIA_EVENT_GENERATOR_GET_EVENT_FLAGS) -> Result<IMFMediaEvent> {
        // Waiting here with the lock held would block everything else.
        drop(self.open()?);
        unsafe { self.events.GetEvent(flags.0) }
    }

    fn BeginGetEvent(&self, call: Ref<IMFAsyncCallback>, state: Ref<IUnknown>) -> Result<()> {
        let _open = self.open()?;
        unsafe { self.events.BeginGetEvent(call.as_ref(), state.as_ref()) }
    }

    fn EndGetEvent(&self, result: Ref<IMFAsyncResult>) -> Result<IMFMediaEvent> {
        unsafe { self.events.EndGetEvent(result.as_ref()) }
    }

    fn QueueEvent(&self, kind: u32, extra: *const GUID, status: HRESULT, value: *const PROPVARIANT) -> Result<()> {
        let _open = self.open()?;
        unsafe { self.events.QueueEventParamVar(kind, extra, status, value) }
    }
}

impl IMFMediaSource_Impl for Source_Impl {
    fn GetCharacteristics(&self) -> Result<u32> {
        let _open = self.open()?;
        Ok(MFMEDIASOURCE_IS_LIVE.0 as u32)
    }

    fn CreatePresentationDescriptor(&self) -> Result<IMFPresentationDescriptor> {
        let _open = self.open()?;
        unsafe { self.shown.Clone() }
    }

    fn Start(&self, wanted: Ref<IMFPresentationDescriptor>, clock: *const GUID, _: *const PROPVARIANT) -> Result<()> {
        let wanted = wanted.ok()?;
        if !clock.is_null() && unsafe { *clock } != GUID::zeroed() {
            return Err(MF_E_UNSUPPORTED_TIME_FORMAT.into());
        }
        let mut state = self.open()?;
        let mut on = BOOL::default();
        let mut descriptor = None;
        unsafe {
            wanted.GetStreamDescriptorByIndex(0, &mut on, &mut descriptor)?;
            let descriptor = descriptor.ok_or(E_POINTER)?;
            if on.as_bool() {
                let kind = descriptor.GetMediaTypeHandler()?.GetCurrentMediaType()?;
                let me: IMFMediaSourceEx = self.to_object().to_interface();
                let stream: IMFMediaStream2 = self.stream.to_interface();
                let news = if state.announced { MEUpdatedStream } else { MENewStream };
                state.announced = true;
                self.events.QueueEventParamUnk(news.0 as u32, &GUID::zeroed(), HRESULT(0), &stream)?;
                self.stream.start(&me.cast()?, &kind)?;
            } else {
                self.stream.stop()?
            }
            let now = PROPVARIANT::from(MFGetSystemTime());
            self.events.QueueEventParamVar(MESourceStarted.0 as u32, &GUID::zeroed(), HRESULT(0), &now)
        }
    }

    fn Stop(&self) -> Result<()> {
        let _open = self.open()?;
        self.stream.stop()?;
        let now = PROPVARIANT::from(unsafe { MFGetSystemTime() });
        unsafe { self.events.QueueEventParamVar(MESourceStopped.0 as u32, &GUID::zeroed(), HRESULT(0), &now) }
    }

    fn Pause(&self) -> Result<()> {
        Err(MF_E_INVALID_STATE_TRANSITION.into())
    }

    fn Shutdown(&self) -> Result<()> {
        let mut state = self.open()?;
        state.shut = true;
        self.stream.shut();
        unsafe { self.events.Shutdown() }
    }
}

impl IMFMediaSourceEx_Impl for Source_Impl {
    fn GetSourceAttributes(&self) -> Result<IMFAttributes> {
        let _open = self.open()?;
        Ok(self.store.clone())
    }

    fn GetStreamAttributes(&self, id: u32) -> Result<IMFAttributes> {
        let _open = self.open()?;
        if id != 0 {
            return Err(MF_E_INVALIDSTREAMNUMBER.into());
        }
        Ok(self.stream.store.clone())
    }

    fn SetD3DManager(&self, manager: Ref<IUnknown>) -> Result<()> {
        let _open = self.open()?;
        self.stream.inner.lock().unwrap().graphics = manager.cloned();
        Ok(())
    }
}

impl IMFSampleAllocatorControl_Impl for Source_Impl {
    fn SetDefaultAllocator(&self, id: u32, allocator: Ref<IUnknown>) -> Result<()> {
        let _open = self.open()?;
        if id != 0 {
            return Err(MF_E_INVALIDSTREAMNUMBER.into());
        }
        self.stream.inner.lock().unwrap().allocator = Some(allocator.ok()?.cast()?);
        Ok(())
    }

    fn GetAllocatorUsage(&self, id: u32, input: *mut u32, usage: *mut MFSampleAllocatorUsage) -> Result<()> {
        if input.is_null() || usage.is_null() {
            return Err(E_POINTER.into());
        }
        let _open = self.open()?;
        if id != 0 {
            return Err(MF_E_INVALIDSTREAMNUMBER.into());
        }
        unsafe {
            *input = 0;
            *usage = MFSampleAllocatorUsage_UsesProvidedAllocator;
        }
        Ok(())
    }
}

impl IMFGetService_Impl for Source_Impl {
    fn GetService(&self, _: *const GUID, _: *const GUID, _: *mut *mut c_void) -> Result<()> {
        Err(MF_E_UNSUPPORTED_SERVICE.into())
    }
}

/// This camera has no knobs of its own. They are in LinkWand's window and on the phone.
impl IKsControl_Impl for Source_Impl {
    fn KsProperty(&self, _: *const KSIDENTIFIER, _: u32, _: *mut c_void, _: u32, _: *mut u32) -> Result<()> {
        Err(ERROR_SET_NOT_FOUND.to_hresult().into())
    }

    fn KsMethod(&self, _: *const KSIDENTIFIER, _: u32, _: *mut c_void, _: u32, _: *mut u32) -> Result<()> {
        Err(ERROR_SET_NOT_FOUND.to_hresult().into())
    }

    fn KsEvent(&self, _: *const KSIDENTIFIER, _: u32, _: *mut c_void, _: u32, _: *mut u32) -> Result<()> {
        Err(ERROR_SET_NOT_FOUND.to_hresult().into())
    }
}

// ---- its one stream ----

#[implement(IMFMediaStream2, IKsControl)]
struct Stream {
    store: IMFAttributes,
    events: IMFMediaEventQueue,
    descriptor: IMFStreamDescriptor,
    inner: Mutex<Inner>,
    _alive: Alive,
}

#[derive(Default)]
struct Inner {
    shut: bool,
    source: Option<IMFMediaSource>,
    allocator: Option<IMFVideoSampleAllocator>,
    graphics: Option<IUnknown>,
    /// Requests for pictures go to the thread that waits for them.
    work: Option<Sender<Option<Passed<IUnknown>>>>,
}

/// These objects may be used from any thread.
struct Passed<T>(T);

unsafe impl<T> Send for Passed<T> {}

struct Shape {
    packed: bool,
    width: u32,
    height: u32,
    every: Duration,
}

fn shape(kind: &IMFMediaType) -> Result<Shape> {
    unsafe {
        let size = kind.GetUINT64(&MF_MT_FRAME_SIZE)?;
        let rate = kind.GetUINT64(&MF_MT_FRAME_RATE)?;
        let layout = kind.GetGUID(&MF_MT_SUBTYPE)?;
        let (width, height) = ((size >> 32) as u32, size as u32);
        let (count, seconds) = ((rate >> 32) as u32, rate as u32);
        if !SIZES.contains(&(width, height)) || count == 0 {
            return Err(MF_E_INVALIDMEDIATYPE.into());
        }
        let every = Duration::from_secs_f64((seconds as f64 / count as f64).clamp(0.01, 1.0));
        Ok(Shape { packed: layout == MFVideoFormat_YUY2, width, height, every })
    }
}

impl Stream {
    fn new() -> Result<ComObject<Stream>> {
        let store = attributes(4)?;
        let types = formats()?;
        unsafe {
            store.SetGUID(&MF_DEVICESTREAM_STREAM_CATEGORY, &PINNAME_VIDEO_CAPTURE)?;
            store.SetUINT32(&MF_DEVICESTREAM_STREAM_ID, 0)?;
            store.SetUINT32(&MF_DEVICESTREAM_FRAMESERVER_SHARED, 1)?;
            store.SetUINT32(&MF_DEVICESTREAM_ATTRIBUTE_FRAMESOURCE_TYPES, MFFrameSourceTypes_Color.0 as u32)?;
            let descriptor = MFCreateStreamDescriptor(0, &types)?;
            descriptor.GetMediaTypeHandler()?.SetCurrentMediaType(types[0].as_ref())?;
            // The descriptor says the same things about the stream.
            store.CopyAllItems(&descriptor.cast::<IMFAttributes>()?).ok();
            Ok(ComObject::new(Stream {
                store,
                events: MFCreateEventQueue()?,
                descriptor,
                inner: Default::default(),
                _alive: Alive::new(),
            }))
        }
    }

    fn start(&self, source: &IMFMediaSource, kind: &IMFMediaType) -> Result<()> {
        let shape = shape(kind)?;
        let mut inner = self.inner.lock().unwrap();
        end(&mut inner);
        inner.source = Some(source.clone());
        let allocator = match &inner.allocator {
            Some(a) => a.clone(),
            None => {
                let mut made: Option<IMFVideoSampleAllocator> = None;
                unsafe { MFCreateVideoSampleAllocatorEx(&IMFVideoSampleAllocator::IID, &mut made as *mut _ as _)? };
                made.ok_or(E_POINTER)?
            }
        };
        unsafe {
            if let Some(g) = &inner.graphics {
                let _ = allocator.SetDirectXManager(g);
            }
            allocator.InitializeSampleAllocator(8, kind)?;
        }
        inner.allocator = Some(allocator.clone());
        let (ask, asked) = channel::<Option<Passed<IUnknown>>>();
        let to = Passed((allocator, self.events.clone()));
        std::thread::spawn(move || {
            let to = to;
            let Passed((allocator, events)) = &to;
            let _alive = Alive::new();
            unsafe {
                let _ = MFStartup(MF_VERSION, MFSTARTUP_LITE);
            }
            let mut watch = Watch::new(2, shape.width, shape.height, shape.every);
            while let Ok(token) = asked.recv() {
                if let Err(e) = deliver(&mut watch, &shape, allocator, events, token) {
                    if e.code() != MF_E_SHUTDOWN {
                        let none = std::ptr::null();
                        let _ = unsafe { events.QueueEventParamVar(MEError.0 as u32, &GUID::zeroed(), e.code(), none) };
                    }
                    break;
                }
            }
            unsafe {
                let _ = MFShutdown();
            }
        });
        inner.work = Some(ask);
        let now = PROPVARIANT::from(unsafe { MFGetSystemTime() });
        unsafe { self.events.QueueEventParamVar(MEStreamStarted.0 as u32, &GUID::zeroed(), HRESULT(0), &now) }
    }

    fn stop(&self) -> Result<()> {
        let mut inner = self.inner.lock().unwrap();
        if inner.work.is_none() {
            return Ok(());
        }
        end(&mut inner);
        unsafe {
            self.events.QueueEventParamVar(MEStreamStopped.0 as u32, &GUID::zeroed(), HRESULT(0), std::ptr::null())
        }
    }

    fn shut(&self) {
        let mut inner = self.inner.lock().unwrap();
        end(&mut inner);
        inner.shut = true;
        inner.source = None;
        inner.allocator = None;
        inner.graphics = None;
        unsafe {
            let _ = self.events.Shutdown();
        }
    }

    fn open(&self) -> Result<std::sync::MutexGuard<'_, Inner>> {
        let inner = self.inner.lock().unwrap();
        if inner.shut {
            return Err(MF_E_SHUTDOWN.into());
        }
        Ok(inner)
    }
}

fn end(inner: &mut Inner) {
    // The thread ends by itself once nobody can ask it for anything.
    inner.work = None;
    if let Some(a) = &inner.allocator {
        unsafe {
            let _ = a.UninitializeSampleAllocator();
        }
    }
}

/// Fills one sample with the next picture and hands it over.
fn deliver(
    watch: &mut Watch,
    shape: &Shape,
    allocator: &IMFVideoSampleAllocator,
    events: &IMFMediaEventQueue,
    token: Option<Passed<IUnknown>>,
) -> Result<()> {
    let picture = watch.next();
    unsafe {
        let sample = loop {
            match allocator.AllocateSample() {
                Ok(s) => break s,
                // All of them are still with the program. One comes back soon.
                Err(e) if e.code() == MF_E_SAMPLEALLOCATOR_EMPTY => std::thread::sleep(Duration::from_millis(3)),
                // Stopped in the meantime.
                Err(_) => return Err(MF_E_SHUTDOWN.into()),
            }
        };
        let plane: IMF2DBuffer2 = sample.GetBufferByIndex(0)?.cast()?;
        let (mut row, mut start) = (std::ptr::null_mut(), std::ptr::null_mut());
        let (mut stride, mut length) = (0, 0);
        plane.Lock2DSize(MF2DBuffer_LockFlags_Write, &mut row, &mut stride, &mut start, &mut length)?;
        if stride > 0 && !row.is_null() {
            let room = length as usize - (row as usize - start as usize);
            let place = std::slice::from_raw_parts_mut(row, room);
            if shape.packed {
                picture.to_yuy2(place, stride as usize)
            } else {
                picture.to_nv12(place, stride as usize)
            }
        }
        plane.Unlock2D()?;
        sample.SetSampleTime(MFGetSystemTime())?;
        sample.SetSampleDuration(shape.every.as_nanos() as i64 / 100)?;
        if let Some(Passed(token)) = token {
            sample.SetUnknown(&MFSampleExtension_Token, &token)?;
        }
        events.QueueEventParamUnk(MEMediaSample.0 as u32, &GUID::zeroed(), HRESULT(0), &sample)
    }
}

impl IMFMediaEventGenerator_Impl for Stream_Impl {
    fn GetEvent(&self, flags: MEDIA_EVENT_GENERATOR_GET_EVENT_FLAGS) -> Result<IMFMediaEvent> {
        drop(self.open()?);
        unsafe { self.events.GetEvent(flags.0) }
    }

    fn BeginGetEvent(&self, call: Ref<IMFAsyncCallback>, state: Ref<IUnknown>) -> Result<()> {
        let _open = self.open()?;
        unsafe { self.events.BeginGetEvent(call.as_ref(), state.as_ref()) }
    }

    fn EndGetEvent(&self, result: Ref<IMFAsyncResult>) -> Result<IMFMediaEvent> {
        unsafe { self.events.EndGetEvent(result.as_ref()) }
    }

    fn QueueEvent(&self, kind: u32, extra: *const GUID, status: HRESULT, value: *const PROPVARIANT) -> Result<()> {
        let _open = self.open()?;
        unsafe { self.events.QueueEventParamVar(kind, extra, status, value) }
    }
}

impl IMFMediaStream_Impl for Stream_Impl {
    fn GetMediaSource(&self) -> Result<IMFMediaSource> {
        self.open()?.source.clone().ok_or_else(|| MF_E_INVALIDREQUEST.into())
    }

    fn GetStreamDescriptor(&self) -> Result<IMFStreamDescriptor> {
        let _open = self.open()?;
        Ok(self.descriptor.clone())
    }

    fn RequestSample(&self, token: Ref<IUnknown>) -> Result<()> {
        let inner = self.open()?;
        let work = inner.work.as_ref().ok_or(MF_E_INVALIDREQUEST)?;
        work.send(token.cloned().map(Passed)).map_err(|_| MF_E_INVALIDREQUEST.into())
    }
}

impl IMFMediaStream2_Impl for Stream_Impl {
    fn SetStreamState(&self, state: MF_STREAM_STATE) -> Result<()> {
        match state {
            MF_STREAM_STATE_RUNNING => {
                let (source, kind) = {
                    let inner = self.open()?;
                    if inner.work.is_some() {
                        return Ok(());
                    }
                    let source = inner.source.clone().ok_or(MF_E_INVALID_STATE_TRANSITION)?;
                    (source, unsafe { self.descriptor.GetMediaTypeHandler()?.GetCurrentMediaType()? })
                };
                self.start(&source, &kind)
            }
            MF_STREAM_STATE_STOPPED => self.stop(),
            MF_STREAM_STATE_PAUSED => Err(MF_E_INVALID_STATE_TRANSITION.into()),
            _ => Err(E_INVALIDARG.into()),
        }
    }

    fn GetStreamState(&self) -> Result<MF_STREAM_STATE> {
        let running = self.open()?.work.is_some();
        Ok(if running { MF_STREAM_STATE_RUNNING } else { MF_STREAM_STATE_STOPPED })
    }
}

impl IKsControl_Impl for Stream_Impl {
    fn KsProperty(&self, _: *const KSIDENTIFIER, _: u32, _: *mut c_void, _: u32, _: *mut u32) -> Result<()> {
        Err(ERROR_SET_NOT_FOUND.to_hresult().into())
    }

    fn KsMethod(&self, _: *const KSIDENTIFIER, _: u32, _: *mut c_void, _: u32, _: *mut u32) -> Result<()> {
        Err(ERROR_SET_NOT_FOUND.to_hresult().into())
    }

    fn KsEvent(&self, _: *const KSIDENTIFIER, _: u32, _: *mut c_void, _: u32, _: *mut u32) -> Result<()> {
        Err(ERROR_SET_NOT_FOUND.to_hresult().into())
    }
}
