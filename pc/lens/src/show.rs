//! The DirectShow camera. The program that shows it loads it into itself, so it needs no service and no administrator.
use crate::com::Alive;
use crate::picture;
use crate::watch::Watch;
use crate::{ids, SIZES};
use std::ffi::c_void;
use std::mem::{size_of, ManuallyDrop};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering::*};
use std::sync::{Arc, Mutex, MutexGuard};
use std::thread::JoinHandle;
use std::time::{Duration, Instant};
use windows::core::{
    implement, ComObject, Error, IUnknown, IUnknownImpl, Interface, OutRef, Ref, Result, Weak, GUID, HRESULT, PCWSTR,
    PWSTR,
};
use windows::Win32::Foundation::*;
use windows::Win32::Graphics::Gdi::BITMAPINFOHEADER;
use windows::Win32::Media::DirectShow::*;
use windows::Win32::Media::IReferenceClock;
use windows::Win32::Media::KernelStreaming::{IKsPropertySet, IKsPropertySet_Impl};
use windows::Win32::Media::MediaFoundation::{
    AMPROPSETID_Pin, CLSID_MemoryAllocator, FORMAT_VideoInfo, MFMediaType_Video, MFVideoFormat_NV12,
    MFVideoFormat_YUY2, AM_MEDIA_TYPE, PIN_CATEGORY_CAPTURE, VIDEOINFOHEADER,
};
use windows::Win32::System::Com::{
    CoCreateInstance, CoTaskMemAlloc, CoTaskMemFree, IPersist_Impl, CLSCTX_INPROC_SERVER,
};

/// One way of delivering pictures.
#[derive(Clone, Copy, PartialEq, Debug)]
struct Shape {
    packed: bool,
    width: u32,
    height: u32,
    /// The time from one picture to the next, in tenths of a microsecond.
    every: i64,
}

const BEST: Shape = Shape { packed: false, width: 1920, height: 1080, every: 333_333 };

fn shapes() -> Vec<Shape> {
    let layouts = [false, true];
    let all = layouts.iter().flat_map(|packed| {
        let packed = *packed;
        SIZES.iter().map(move |(width, height)| Shape { packed, width: *width, height: *height, every: BEST.every })
    });
    all.collect()
}

impl Shape {
    fn bytes(&self) -> usize {
        if self.packed {
            (self.width * self.height * 2) as usize
        } else {
            picture::size(self.width, self.height)
        }
    }

    fn layout(&self) -> GUID {
        if self.packed {
            MFVideoFormat_YUY2
        } else {
            MFVideoFormat_NV12
        }
    }

    /// The same in the words of DirectShow. Whoever gets it has to give the memory back.
    fn describe(&self) -> Result<AM_MEDIA_TYPE> {
        let room = size_of::<VIDEOINFOHEADER>();
        let place = unsafe { CoTaskMemAlloc(room) } as *mut VIDEOINFOHEADER;
        if place.is_null() {
            return Err(E_OUTOFMEMORY.into());
        }
        let bits = if self.packed { 16 } else { 12 };
        let info = VIDEOINFOHEADER {
            dwBitRate: (self.bytes() as i64 * 8 * 10_000_000 / self.every) as u32,
            AvgTimePerFrame: self.every,
            bmiHeader: BITMAPINFOHEADER {
                biSize: size_of::<BITMAPINFOHEADER>() as u32,
                biWidth: self.width as i32,
                biHeight: self.height as i32,
                biPlanes: 1,
                biBitCount: bits,
                biCompression: self.layout().data1,
                biSizeImage: self.bytes() as u32,
                ..Default::default()
            },
            ..Default::default()
        };
        unsafe { place.write_unaligned(info) };
        Ok(AM_MEDIA_TYPE {
            majortype: MFMediaType_Video,
            subtype: self.layout(),
            bFixedSizeSamples: true.into(),
            bTemporalCompression: false.into(),
            lSampleSize: self.bytes() as u32,
            formattype: FORMAT_VideoInfo,
            pUnk: ManuallyDrop::new(None),
            cbFormat: room as u32,
            pbFormat: place as *mut u8,
        })
    }

    /// The same, in memory of its own.
    fn describe_new(&self) -> Result<*mut AM_MEDIA_TYPE> {
        let place = unsafe { CoTaskMemAlloc(size_of::<AM_MEDIA_TYPE>()) } as *mut AM_MEDIA_TYPE;
        if place.is_null() {
            return Err(E_OUTOFMEMORY.into());
        }
        let kind = self.describe().inspect_err(|_| unsafe { CoTaskMemFree(Some(place as _)) })?;
        unsafe { place.write(kind) };
        Ok(place)
    }

    /// Which of ours another program means. Some leave the pace out, or ask for one we round.
    unsafe fn read(kind: *const AM_MEDIA_TYPE) -> Option<Shape> {
        let kind = kind.as_ref()?;
        let long_enough = kind.cbFormat as usize >= size_of::<VIDEOINFOHEADER>() && !kind.pbFormat.is_null();
        if kind.majortype != MFMediaType_Video || kind.formattype != FORMAT_VideoInfo || !long_enough {
            return None;
        }
        let info = (kind.pbFormat as *const VIDEOINFOHEADER).read_unaligned();
        let (width, height) = (info.bmiHeader.biWidth, info.bmiHeader.biHeight.abs());
        let mut found = shapes()
            .into_iter()
            .find(|s| s.layout() == kind.subtype && s.width as i32 == width && s.height as i32 == height)?;
        if info.AvgTimePerFrame > 0 {
            found.every = info.AvgTimePerFrame.clamp(166_666, 10_000_000)
        }
        Some(found)
    }
}

fn free(kind: AM_MEDIA_TYPE) {
    unsafe { CoTaskMemFree(Some(kind.pbFormat as _)) }
}

fn to_wide<const N: usize>(text: &str) -> [u16; N] {
    let mut out = [0; N];
    for (to, from) in out[..N - 1].iter_mut().zip(text.encode_utf16()) {
        *to = from
    }
    out
}

// ---- the camera ----

#[implement(IBaseFilter)]
struct Camera {
    pin: ComObject<Pin>,
    inner: Mutex<Inner>,
    _alive: Alive,
}

#[derive(Default)]
struct Inner {
    /// The graph this camera is part of. It isn't counted, because the graph already holds the camera.
    graph: usize,
    name: Vec<u16>,
    clock: Option<IReferenceClock>,
    state: FILTER_STATE,
}

pub fn camera() -> IUnknown {
    let pin = ComObject::new(Pin { filter: Mutex::new(None), wire: Default::default(), _alive: Alive::new() });
    let camera = ComObject::new(Camera { pin, inner: Default::default(), _alive: Alive::new() });
    let filter: IBaseFilter = camera.to_interface();
    *camera.pin.filter.lock().unwrap() = filter.downgrade().ok();
    filter.into()
}

impl IPersist_Impl for Camera_Impl {
    fn GetClassID(&self) -> Result<GUID> {
        Ok(ids::SHOW)
    }
}

impl IMediaFilter_Impl for Camera_Impl {
    fn Stop(&self) -> Result<()> {
        self.pin.halt();
        self.inner.lock().unwrap().state = State_Stopped;
        Ok(())
    }

    fn Pause(&self) -> Result<()> {
        let mut inner = self.inner.lock().unwrap();
        if inner.state == State_Stopped {
            self.pin.go()?
        }
        self.pin.wire().start = None;
        inner.state = State_Paused;
        Ok(())
    }

    fn Run(&self, start: i64) -> Result<()> {
        let mut inner = self.inner.lock().unwrap();
        self.pin.wire().start = Some(Start { clock: inner.clock.clone(), at: start, here: Instant::now() });
        if inner.state == State_Stopped {
            self.pin.go()?
        }
        inner.state = State_Running;
        Ok(())
    }

    fn GetState(&self, _: u32) -> Result<FILTER_STATE> {
        Ok(self.inner.lock().unwrap().state)
    }

    fn SetSyncSource(&self, clock: Ref<IReferenceClock>) -> Result<()> {
        self.inner.lock().unwrap().clock = clock.cloned();
        Ok(())
    }

    fn GetSyncSource(&self) -> Result<IReferenceClock> {
        self.inner.lock().unwrap().clock.clone().ok_or_else(Error::empty)
    }
}

impl IBaseFilter_Impl for Camera_Impl {
    fn EnumPins(&self) -> Result<IEnumPins> {
        Ok(Pins { pin: self.pin.to_interface(), at: AtomicUsize::new(0), _alive: Alive::new() }.into())
    }

    fn FindPin(&self, id: &PCWSTR) -> Result<IPin> {
        if unsafe { id.to_string() }.is_ok_and(|n| n == PIN) {
            Ok(self.pin.to_interface())
        } else {
            Err(VFW_E_NOT_FOUND.into())
        }
    }

    fn QueryFilterInfo(&self, info: *mut FILTER_INFO) -> Result<()> {
        let info = unsafe { info.as_mut() }.ok_or(E_POINTER)?;
        let inner = self.inner.lock().unwrap();
        info.achName = [0; 128];
        for (to, from) in info.achName[..127].iter_mut().zip(&inner.name) {
            *to = *from
        }
        let graph = inner.graph as *mut c_void;
        info.pGraph = ManuallyDrop::new(unsafe { IFilterGraph::from_raw_borrowed(&graph) }.cloned());
        Ok(())
    }

    fn JoinFilterGraph(&self, graph: Ref<IFilterGraph>, name: &PCWSTR) -> Result<()> {
        let mut inner = self.inner.lock().unwrap();
        inner.graph = graph.as_ref().map_or(0, |g| g.as_raw() as usize);
        inner.name = if name.is_null() { vec![] } else { unsafe { name.as_wide() }.to_vec() };
        Ok(())
    }

    fn QueryVendorInfo(&self) -> Result<PWSTR> {
        Err(E_NOTIMPL.into())
    }
}

// ---- where the pictures come out ----

const PIN: &str = "Out";

#[implement(IPin, IAMStreamConfig, IKsPropertySet)]
struct Pin {
    filter: Mutex<Option<Weak<IBaseFilter>>>,
    wire: Mutex<Wire>,
    _alive: Alive,
}

#[derive(Default)]
struct Wire {
    /// What the program asked for before connecting.
    wish: Option<Shape>,
    shape: Option<Shape>,
    to: Option<IPin>,
    input: Option<IMemInputPin>,
    allocator: Option<IMemAllocator>,
    start: Option<Start>,
    runner: Option<(Arc<AtomicBool>, JoinHandle<()>)>,
}

/// When the program pressed play, by its own clock.
#[derive(Clone)]
struct Start {
    clock: Option<IReferenceClock>,
    at: i64,
    here: Instant,
}

unsafe impl Send for Start {}

impl Start {
    fn now(&self) -> i64 {
        let by_clock = self.clock.as_ref().and_then(|c| unsafe { c.GetTime() }.ok());
        by_clock.map_or(self.here.elapsed().as_nanos() as i64 / 100, |t| t - self.at)
    }
}

/// These objects may be used from any thread.
struct Passed<T>(T);

unsafe impl<T> Send for Passed<T> {}

impl Pin {
    fn wire(&self) -> MutexGuard<'_, Wire> {
        self.wire.lock().unwrap()
    }

    /// Settles who owns the buffers.
    fn agree(&self, input: &IMemInputPin, shape: &Shape) -> Result<IMemAllocator> {
        let wish = unsafe { input.GetAllocatorRequirements() }.unwrap_or_default();
        let ask = ALLOCATOR_PROPERTIES {
            cBuffers: wish.cBuffers.max(4),
            cbBuffer: wish.cbBuffer.max(shape.bytes() as i32),
            cbAlign: wish.cbAlign.max(1),
            cbPrefix: wish.cbPrefix.max(0),
        };
        let try_with = |a: IMemAllocator| -> Result<IMemAllocator> {
            unsafe {
                let got = a.SetProperties(&ask)?;
                if got.cbBuffer < shape.bytes() as i32 {
                    return Err(E_FAIL.into());
                }
                input.NotifyAllocator(&a, false)?;
            }
            Ok(a)
        };
        let theirs = unsafe { input.GetAllocator() }.and_then(try_with);
        theirs.or_else(|_| try_with(unsafe { CoCreateInstance(&CLSID_MemoryAllocator, None, CLSCTX_INPROC_SERVER)? }))
    }

    /// Starts the thread that delivers pictures.
    fn go(&self) -> Result<()> {
        let mut wire = self.wire();
        let (Some(input), Some(allocator), Some(shape)) = (wire.input.clone(), wire.allocator.clone(), wire.shape)
        else {
            // Nobody is connected, so there is nothing to do.
            return Ok(());
        };
        if wire.runner.is_some() {
            return Ok(());
        }
        unsafe { allocator.Commit()? };
        let stop = Arc::new(AtomicBool::new(false));
        let me = self as *const Pin as usize;
        let passed = Passed((input, allocator));
        let ended = stop.clone();
        // `halt` waits for this thread before the pin can go away, so the address stays good.
        let thread = std::thread::spawn(move || unsafe {
            let passed = passed;
            let Passed((input, allocator)) = &passed;
            deliver(&*(me as *const Pin), input, allocator, shape, &ended)
        });
        wire.runner = Some((stop, thread));
        Ok(())
    }

    fn halt(&self) {
        let (runner, allocator) = {
            let mut wire = self.wire();
            (wire.runner.take(), wire.allocator.clone())
        };
        let Some((stop, thread)) = runner else { return };
        stop.store(true, SeqCst);
        if let Some(a) = allocator {
            // Lets go of a thread that waits for a free buffer.
            unsafe {
                let _ = a.Decommit();
            }
        }
        if thread.thread().id() != std::thread::current().id() {
            let _ = thread.join();
        }
    }
}

impl Drop for Pin {
    fn drop(&mut self) {
        self.halt()
    }
}

fn deliver(pin: &Pin, input: &IMemInputPin, allocator: &IMemAllocator, shape: Shape, stop: &AtomicBool) {
    let every = Duration::from_nanos(shape.every as u64 * 100);
    let mut watch = Watch::new(1, shape.width, shape.height, every);
    let mut first = true;
    while !stop.load(SeqCst) {
        let picture = watch.next();
        if stop.load(SeqCst) {
            return;
        }
        let mut sample = None;
        if unsafe { allocator.GetBuffer(&mut sample, None, None, 0) }.is_err() {
            return;
        }
        let Some(sample) = sample else { return };
        let done = (|| -> Result<()> {
            unsafe {
                let place = sample.GetPointer()?;
                let room = sample.GetSize() as usize;
                if room < shape.bytes() {
                    return Err(E_FAIL.into());
                }
                let place = std::slice::from_raw_parts_mut(place, room);
                if shape.packed {
                    picture.to_yuy2(place, shape.width as usize * 2)
                } else {
                    picture.to_nv12(place, shape.width as usize)
                }
                sample.SetActualDataLength(shape.bytes() as i32)?;
                sample.SetSyncPoint(true)?;
                sample.SetDiscontinuity(first)?;
                let start = pin.wire().start.clone();
                if let Some(start) = start {
                    let now = start.now().max(0);
                    sample.SetTime(Some(&now), Some(&(now + shape.every)))?;
                }
                input.Receive(&sample)
            }
        })();
        first = false;
        if done.is_err() {
            // The program is stopping, or can't take pictures just now.
            std::thread::sleep(Duration::from_millis(20))
        }
    }
}

impl IPin_Impl for Pin_Impl {
    fn Connect(&self, to: Ref<IPin>, wanted: *const AM_MEDIA_TYPE) -> Result<()> {
        let to = to.ok()?;
        let wish = {
            let wire = self.wire();
            if wire.to.is_some() {
                return Err(VFW_E_ALREADY_CONNECTED.into());
            }
            wire.wish
        };
        let wanted = unsafe { wanted.as_ref() };
        let exact = wanted.filter(|w| w.formattype != GUID::zeroed() && !w.pbFormat.is_null());
        let mut tries: Vec<Shape> = match exact {
            Some(w) => vec![unsafe { Shape::read(w) }.ok_or(VFW_E_TYPE_NOT_ACCEPTED)?],
            None => wish.into_iter().chain(shapes()).collect(),
        };
        if let Some(w) = wanted.filter(|w| w.subtype != GUID::zeroed()) {
            tries.retain(|s| s.layout() == w.subtype)
        }
        let me: IPin = self.to_object().to_interface();
        for shape in tries {
            let kind = shape.describe()?;
            let taken = unsafe { to.ReceiveConnection(&me, &kind) };
            free(kind);
            if taken.is_err() {
                continue;
            }
            let joined = to.cast::<IMemInputPin>().and_then(|i| self.agree(&i, &shape).map(|a| (i, a)));
            match joined {
                Ok((input, allocator)) => {
                    let mut wire = self.wire();
                    wire.shape = Some(shape);
                    wire.to = Some(to.clone());
                    wire.input = Some(input);
                    wire.allocator = Some(allocator);
                    return Ok(());
                }
                Err(_) => unsafe {
                    let _ = to.Disconnect();
                },
            }
        }
        Err(VFW_E_NO_ACCEPTABLE_TYPES.into())
    }

    fn ReceiveConnection(&self, _: Ref<IPin>, _: *const AM_MEDIA_TYPE) -> Result<()> {
        Err(E_UNEXPECTED.into())
    }

    fn Disconnect(&self) -> Result<()> {
        self.halt();
        let mut wire = self.wire();
        if wire.to.take().is_none() {
            return Err(Error::from_hresult(S_FALSE));
        }
        wire.input = None;
        wire.allocator = None;
        wire.shape = None;
        Ok(())
    }

    fn ConnectedTo(&self) -> Result<IPin> {
        self.wire().to.clone().ok_or_else(|| VFW_E_NOT_CONNECTED.into())
    }

    fn ConnectionMediaType(&self, out: *mut AM_MEDIA_TYPE) -> Result<()> {
        if out.is_null() {
            return Err(E_POINTER.into());
        }
        let shape = self.wire().shape.ok_or(VFW_E_NOT_CONNECTED)?;
        unsafe { out.write(shape.describe()?) };
        Ok(())
    }

    fn QueryPinInfo(&self, info: *mut PIN_INFO) -> Result<()> {
        if info.is_null() {
            return Err(E_POINTER.into());
        }
        let filter = self.filter.lock().unwrap().as_ref().and_then(|w| w.upgrade());
        let found = PIN_INFO { pFilter: ManuallyDrop::new(filter), dir: PINDIR_OUTPUT, achName: to_wide(PIN) };
        unsafe { info.write(found) };
        Ok(())
    }

    fn QueryDirection(&self) -> Result<PIN_DIRECTION> {
        Ok(PINDIR_OUTPUT)
    }

    fn QueryId(&self) -> Result<PWSTR> {
        let name: [u16; 4] = to_wide(PIN);
        let place = unsafe { CoTaskMemAlloc(8) } as *mut [u16; 4];
        if place.is_null() {
            return Err(E_OUTOFMEMORY.into());
        }
        unsafe { place.write(name) };
        Ok(PWSTR(place as *mut u16))
    }

    fn QueryAccept(&self, kind: *const AM_MEDIA_TYPE) -> HRESULT {
        if unsafe { Shape::read(kind) }.is_some() {
            S_OK
        } else {
            S_FALSE
        }
    }

    fn EnumMediaTypes(&self) -> Result<IEnumMediaTypes> {
        let wish = self.wire().wish;
        let shapes = wish.into_iter().chain(shapes().into_iter().filter(|s| Some(*s) != wish)).collect();
        Ok(Kinds { shapes, at: AtomicUsize::new(0), _alive: Alive::new() }.into())
    }

    fn QueryInternalConnections(&self, _: OutRef<IPin>, _: *mut u32) -> Result<()> {
        Err(E_NOTIMPL.into())
    }

    fn EndOfStream(&self) -> Result<()> {
        Err(E_UNEXPECTED.into())
    }

    fn BeginFlush(&self) -> Result<()> {
        Err(E_UNEXPECTED.into())
    }

    fn EndFlush(&self) -> Result<()> {
        Err(E_UNEXPECTED.into())
    }

    fn NewSegment(&self, _: i64, _: i64, _: f64) -> Result<()> {
        Ok(())
    }
}

impl IAMStreamConfig_Impl for Pin_Impl {
    fn SetFormat(&self, kind: *const AM_MEDIA_TYPE) -> Result<()> {
        if kind.is_null() {
            self.wire().wish = None;
            return Ok(());
        }
        let shape = unsafe { Shape::read(kind) }.ok_or(VFW_E_INVALIDMEDIATYPE)?;
        let to = {
            let mut wire = self.wire();
            if wire.runner.is_some() {
                return Err(VFW_E_NOT_STOPPED.into());
            }
            wire.wish = Some(shape);
            wire.to.clone().filter(|_| wire.shape != Some(shape))
        };
        // Already connected: join again in the new shape.
        if let Some(to) = to {
            unsafe {
                let _ = to.Disconnect();
            }
            let _ = self.Disconnect();
            let me: IPin = self.to_object().to_interface();
            let kind = shape.describe()?;
            let joined = unsafe { me.Connect(&to, Some(&kind)) };
            free(kind);
            joined?
        }
        Ok(())
    }

    fn GetFormat(&self) -> Result<*mut AM_MEDIA_TYPE> {
        let shape = {
            let wire = self.wire();
            wire.shape.or(wire.wish).unwrap_or(BEST)
        };
        shape.describe_new()
    }

    fn GetNumberOfCapabilities(&self, count: *mut i32, size: *mut i32) -> Result<()> {
        if count.is_null() || size.is_null() {
            return Err(E_POINTER.into());
        }
        unsafe {
            *count = shapes().len() as i32;
            *size = size_of::<VIDEO_STREAM_CONFIG_CAPS>() as i32;
        }
        Ok(())
    }

    fn GetStreamCaps(&self, i: i32, kind: *mut *mut AM_MEDIA_TYPE, caps: *mut u8) -> Result<()> {
        if kind.is_null() || caps.is_null() {
            return Err(E_POINTER.into());
        }
        if i < 0 {
            return Err(E_INVALIDARG.into());
        }
        let shape = *shapes().get(i as usize).ok_or_else(|| Error::from_hresult(S_FALSE))?;
        let size = SIZE { cx: shape.width as i32, cy: shape.height as i32 };
        let rate = |every: i64| (shape.bytes() as i64 * 8 * 10_000_000 / every) as i32;
        let (fastest, slowest) = (166_666, 10_000_000);
        let found = VIDEO_STREAM_CONFIG_CAPS {
            guid: FORMAT_VideoInfo,
            InputSize: size,
            MinCroppingSize: size,
            MaxCroppingSize: size,
            CropGranularityX: 1,
            CropGranularityY: 1,
            CropAlignX: 1,
            CropAlignY: 1,
            MinOutputSize: size,
            MaxOutputSize: size,
            OutputGranularityX: 1,
            OutputGranularityY: 1,
            MinFrameInterval: fastest,
            MaxFrameInterval: slowest,
            MinBitsPerSecond: rate(slowest),
            MaxBitsPerSecond: rate(fastest),
            ..Default::default()
        };
        unsafe {
            (caps as *mut VIDEO_STREAM_CONFIG_CAPS).write_unaligned(found);
            *kind = shape.describe_new()?;
        }
        Ok(())
    }
}

/// Programs ask here whether this is a camera's main output.
impl IKsPropertySet_Impl for Pin_Impl {
    fn Set(&self, _: *const GUID, _: u32, _: *const c_void, _: u32, _: *const c_void, _: u32) -> Result<()> {
        Err(E_NOTIMPL.into())
    }

    fn Get(
        &self,
        set: *const GUID,
        id: u32,
        _: *const c_void,
        _: u32,
        out: *mut c_void,
        room: u32,
        length: *mut u32,
    ) -> Result<()> {
        if set.is_null() || unsafe { *set } != AMPROPSETID_Pin {
            return Err(E_PROP_SET_UNSUPPORTED.into());
        }
        if id != AMPROPERTY_PIN_CATEGORY.0 as u32 {
            return Err(E_PROP_ID_UNSUPPORTED.into());
        }
        let size = size_of::<GUID>() as u32;
        if let Some(length) = unsafe { length.as_mut() } {
            *length = size
        }
        if out.is_null() {
            return Ok(());
        }
        if room < size {
            return Err(E_UNEXPECTED.into());
        }
        unsafe { (out as *mut GUID).write_unaligned(PIN_CATEGORY_CAPTURE) };
        Ok(())
    }

    fn QuerySupported(&self, set: *const GUID, id: u32) -> Result<u32> {
        if set.is_null() || unsafe { *set } != AMPROPSETID_Pin {
            return Err(E_PROP_SET_UNSUPPORTED.into());
        }
        if id != AMPROPERTY_PIN_CATEGORY.0 as u32 {
            return Err(E_PROP_ID_UNSUPPORTED.into());
        }
        const CAN_BE_READ: u32 = 1;
        Ok(CAN_BE_READ)
    }
}

const E_PROP_SET_UNSUPPORTED: HRESULT = HRESULT(0x80070492u32 as i32);
const E_PROP_ID_UNSUPPORTED: HRESULT = HRESULT(0x80070490u32 as i32);

// ---- lists ----

#[implement(IEnumPins)]
struct Pins {
    pin: IPin,
    at: AtomicUsize,
    _alive: Alive,
}

impl IEnumPins_Impl for Pins_Impl {
    fn Next(&self, count: u32, out: *mut Option<IPin>, fetched: *mut u32) -> HRESULT {
        if out.is_null() || count > 1 && fetched.is_null() {
            return E_POINTER;
        }
        let give = count > 0 && self.at.swap(1, SeqCst) == 0;
        if give {
            unsafe { out.write(Some(self.pin.clone())) }
        }
        if let Some(f) = unsafe { fetched.as_mut() } {
            *f = give as u32
        }
        if give as u32 == count {
            S_OK
        } else {
            S_FALSE
        }
    }

    fn Skip(&self, count: u32) -> Result<()> {
        let left = 1 - self.at.load(SeqCst);
        self.at.store(1, SeqCst);
        if count as usize > left {
            return Err(Error::from_hresult(S_FALSE));
        }
        Ok(())
    }

    fn Reset(&self) -> Result<()> {
        self.at.store(0, SeqCst);
        Ok(())
    }

    fn Clone(&self) -> Result<IEnumPins> {
        let at = AtomicUsize::new(self.at.load(SeqCst));
        Ok(Pins { pin: self.pin.clone(), at, _alive: Alive::new() }.into())
    }
}

#[implement(IEnumMediaTypes)]
struct Kinds {
    shapes: Vec<Shape>,
    at: AtomicUsize,
    _alive: Alive,
}

impl IEnumMediaTypes_Impl for Kinds_Impl {
    fn Next(&self, count: u32, out: *mut *mut AM_MEDIA_TYPE, fetched: *mut u32) -> HRESULT {
        if out.is_null() || count > 1 && fetched.is_null() {
            return E_POINTER;
        }
        let mut given = 0;
        while given < count {
            let Some(shape) = self.shapes.get(self.at.load(SeqCst)) else { break };
            match shape.describe_new() {
                Ok(kind) => unsafe { out.add(given as usize).write(kind) },
                Err(e) => return e.code(),
            }
            self.at.fetch_add(1, SeqCst);
            given += 1
        }
        if let Some(f) = unsafe { fetched.as_mut() } {
            *f = given
        }
        if given == count {
            S_OK
        } else {
            S_FALSE
        }
    }

    fn Skip(&self, count: u32) -> Result<()> {
        let at = self.at.fetch_add(count as usize, SeqCst) + count as usize;
        if at > self.shapes.len() {
            return Err(Error::from_hresult(S_FALSE));
        }
        Ok(())
    }

    fn Reset(&self) -> Result<()> {
        self.at.store(0, SeqCst);
        Ok(())
    }

    fn Clone(&self) -> Result<IEnumMediaTypes> {
        let at = AtomicUsize::new(self.at.load(SeqCst));
        Ok(Kinds { shapes: self.shapes.clone(), at, _alive: Alive::new() }.into())
    }
}

// ---- how Windows' list of cameras describes this one ----

/// The value `FilterData` of the camera list: what kind of thing this is and what it delivers.
pub fn listing() -> Vec<u8> {
    let subtypes = [MFVideoFormat_NV12, MFVideoFormat_YUY2];
    let mut words: Vec<u32> = vec![2, MERIT_DO_NOT_USE.0 as u32, 1, 0];
    const IS_OUTPUT: u32 = 8;
    words.extend([tag(b"0pi3"), IS_OUTPUT, 0, subtypes.len() as u32, 0, 0]);
    // The identifiers follow after all the numbers, and the numbers say where.
    let numbers = words.len() + subtypes.len() * 4;
    let first = numbers * 4;
    for i in 0..subtypes.len() {
        let name = [b'0' + i as u8, b't', b'y', b'3'];
        words.extend([tag(&name), 0, first as u32, (first + 16 * (i + 1)) as u32]);
    }
    let mut out: Vec<u8> = words.iter().flat_map(|w| w.to_le_bytes()).collect();
    for id in [MFMediaType_Video].iter().chain(&subtypes) {
        out.extend(id.data1.to_le_bytes());
        out.extend(id.data2.to_le_bytes());
        out.extend(id.data3.to_le_bytes());
        out.extend(id.data4);
    }
    out
}

fn tag(name: &[u8; 4]) -> u32 {
    u32::from_le_bytes(*name)
}
