//! For tests on a real Windows: `feed` plays the part of LinkWand, `list` and `mf` the part of a video app.
#[cfg(not(windows))]
fn main() {}

#[cfg(windows)]
fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if let Err(e) = windows_only::run(&args) {
        eprintln!("FAILED {e}");
        std::process::exit(1);
    }
}

#[cfg(windows)]
#[allow(non_snake_case)]
mod windows_only {
    use linkwand_lens::{setup, share};
    use std::path::Path;
    use std::time::{Duration, Instant};
    use windows::core::{interface, IUnknown, IUnknown_Vtbl, Interface, Result, BOOL, GUID, HRESULT};
    use windows::Win32::Media::DirectShow::*;
    use windows::Win32::Media::MediaFoundation::*;
    use windows::Win32::System::Com::StructuredStorage::IPropertyBag;
    use windows::Win32::System::Com::*;
    use windows::Win32::System::Variant::VARIANT;

    pub fn run(args: &[String]) -> Result<()> {
        unsafe { CoInitializeEx(None, COINIT_MULTITHREADED).ok()? };
        let word = |i: usize| args.get(i).map(String::as_str).unwrap_or("");
        let number = |i: usize, or: u32| word(i).parse().unwrap_or(or);
        match word(0) {
            "feed" => feed(number(1, 30), number(2, 1920), number(3, 1080), number(4, 30)),
            "list" => list(),
            "mf" => look(number(1, 90)),
            "ds" => grab(number(1, 5)),
            "add-show" => setup::add_show(Path::new(word(1)), bits(word(2))),
            "remove-show" => setup::remove_show(bits(word(1))),
            "add-source" => setup::add_source(Path::new(word(1))),
            "remove-source" => setup::remove_source(),
            "show-source" => setup::show_source(),
            "hide-source" => setup::hide_source(),
            "can-source" => {
                println!("can: {}, in place: {}", setup::can_source(), setup::has_source());
                Ok(())
            }
            other => panic!("what is {other}?"),
        }
    }

    fn bits(word: &str) -> setup::Bits {
        if word == "32" {
            setup::Bits::B32
        } else {
            setup::Bits::B64
        }
    }

    /// Draws a moving bar, and writes the time into the top of the picture as 40 black and white blocks.
    fn feed(seconds: u32, width: u32, height: u32, fps: u32) -> Result<()> {
        let writer = share::Writer::new()?;
        let started = Instant::now();
        let mut count = 0u32;
        let mut said = vec![];
        while started.elapsed().as_secs() < seconds as u64 {
            let next = Duration::from_secs_f64(count as f64 / fps as f64);
            std::thread::sleep(next.saturating_sub(started.elapsed()));
            let time = share::clock() / 10_000;
            writer.write(width, height, |out| {
                let (w, h) = (width as usize, height as usize);
                out[..w * h].fill(110);
                out[w * h..].fill(128);
                let block = w / 40;
                for y in 0..h / 10 {
                    for (i, cell) in out[y * w..][..block * 40].chunks_exact_mut(block).enumerate() {
                        cell.fill(if time >> i & 1 == 1 { 220 } else { 30 })
                    }
                }
                let bar = count as usize * 8 % (w - 40);
                for y in h / 2..h {
                    out[y * w + bar..][..40].fill(200)
                }
            });
            count += 1;
            let now = writer.watchers();
            if now != said {
                println!("{:.1} s: {now:?}", started.elapsed().as_secs_f32());
                said = now
            }
        }
        println!("drew {count}");
        Ok(())
    }

    fn list() -> Result<()> {
        unsafe {
            let all: ICreateDevEnum = CoCreateInstance(&CLSID_SystemDeviceEnum, None, CLSCTX_INPROC_SERVER)?;
            let mut each = None;
            all.CreateClassEnumerator(&CLSID_VideoInputDeviceCategory, &mut each, 0)?;
            while let Some(each) = &each {
                let mut one = [None];
                if each.Next(&mut one, None).0 != 0 {
                    break;
                }
                let Some(one) = &one[0] else { break };
                let bag: IPropertyBag = one.BindToStorage(None, None)?;
                let mut name = VARIANT::default();
                bag.Read(windows::core::w!("FriendlyName"), &mut name, None)?;
                println!("DirectShow: {name}");
            }
            for (name, _) in cameras()? {
                println!("Media Foundation: {name}")
            }
            Ok(())
        }
    }

    // Windows still has these two, but no longer describes them anywhere.
    const SAMPLE_GRABBER: GUID = GUID::from_u128(0xc1f400a0_3f08_11d3_9f0b_006008039e37);
    const NULL_RENDERER: GUID = GUID::from_u128(0xc1f400a4_3f08_11d3_9f0b_006008039e37);

    #[interface("6B652FFF-11FE-4fce-92AD-0266B5D7C78F")]
    unsafe trait ISampleGrabber: IUnknown {
        fn SetOneShot(&self, one: BOOL) -> HRESULT;
        fn SetMediaType(&self, kind: *const AM_MEDIA_TYPE) -> HRESULT;
        fn GetConnectedMediaType(&self, kind: *mut AM_MEDIA_TYPE) -> HRESULT;
        fn SetBufferSamples(&self, keep: BOOL) -> HRESULT;
        fn GetCurrentBuffer(&self, size: *mut i32, buffer: *mut u8) -> HRESULT;
    }

    /// Reads pictures the way older programs do, inside this very program.
    fn grab(seconds: u32) -> Result<()> {
        unsafe {
            let all: ICreateDevEnum = CoCreateInstance(&CLSID_SystemDeviceEnum, None, CLSCTX_INPROC_SERVER)?;
            let mut each = None;
            all.CreateClassEnumerator(&CLSID_VideoInputDeviceCategory, &mut each, 0)?;
            let each = each.expect("no cameras at all");
            let camera: IBaseFilter = loop {
                let mut one = [None];
                assert!(each.Next(&mut one, None).0 == 0, "no LinkWand camera");
                let one = one[0].take().unwrap();
                let bag: IPropertyBag = one.BindToStorage(None, None)?;
                let mut name = VARIANT::default();
                bag.Read(windows::core::w!("FriendlyName"), &mut name, None)?;
                if name.to_string().contains("LinkWand") {
                    break one.BindToObject(None, None)?;
                }
            };
            let graph: IGraphBuilder = CoCreateInstance(&CLSID_FilterGraph, None, CLSCTX_INPROC_SERVER)?;
            let build: ICaptureGraphBuilder2 =
                CoCreateInstance(&CLSID_CaptureGraphBuilder2, None, CLSCTX_INPROC_SERVER)?;
            let grabber: IBaseFilter = CoCreateInstance(&SAMPLE_GRABBER, None, CLSCTX_INPROC_SERVER)?;
            let end: IBaseFilter = CoCreateInstance(&NULL_RENDERER, None, CLSCTX_INPROC_SERVER)?;
            let hand: ISampleGrabber = grabber.cast()?;
            let wish =
                AM_MEDIA_TYPE { majortype: MFMediaType_Video, subtype: MFVideoFormat_NV12, ..Default::default() };
            hand.SetMediaType(&wish).ok()?;
            hand.SetBufferSamples(true.into()).ok()?;
            graph.AddFilter(&camera, windows::core::w!("camera"))?;
            graph.AddFilter(&grabber, windows::core::w!("grabber"))?;
            graph.AddFilter(&end, windows::core::w!("end"))?;
            build.SetFiltergraph(&graph)?;
            build.RenderStream(Some(&PIN_CATEGORY_CAPTURE), &MFMediaType_Video, &camera, &grabber, &end)?;
            let mut kind = AM_MEDIA_TYPE::default();
            hand.GetConnectedMediaType(&mut kind).ok()?;
            let head = &(*(kind.pbFormat as *const VIDEOINFOHEADER)).bmiHeader;
            let (width, height) = (head.biWidth as usize, head.biHeight as usize);
            println!("using {width}x{height}, {} bit program", usize::BITS);
            let play: IMediaControl = graph.cast()?;
            play.Run()?;
            let (mut ages, mut seen, mut last) = (vec![], 0, 0);
            let started = Instant::now();
            let mut bytes = vec![0u8; width * height * 3 / 2];
            while started.elapsed().as_secs() < seconds as u64 {
                std::thread::sleep(Duration::from_millis(2));
                let mut size = bytes.len() as i32;
                if hand.GetCurrentBuffer(&mut size, bytes.as_mut_ptr()).is_err() {
                    continue;
                }
                let time = stamp(&bytes, width, height);
                if time != last {
                    last = time;
                    seen += 1;
                    ages.extend(age(time))
                }
            }
            play.Stop()?;
            say(seen, started.elapsed().as_secs_f32(), ages);
            Ok(())
        }
    }

    /// The time written into the picture.
    fn stamp(bytes: &[u8], width: usize, height: usize) -> u64 {
        let row = &bytes[height / 20 * width..][..width];
        let block = width / 40;
        (0..40).filter(|i| row[i * block + block / 2] > 125).fold(0u64, |v, i| v | 1 << i)
    }

    fn age(stamp: u64) -> Option<u64> {
        let now = share::clock() / 10_000 & ((1 << 40) - 1);
        now.checked_sub(stamp).filter(|a| stamp != 0 && *a < 5000)
    }

    fn say(count: u32, seconds: f32, mut ages: Vec<u64>) {
        ages.sort();
        let at = |part: usize| ages.get(ages.len() * part / 100).copied().unwrap_or(0);
        println!("{count} pictures in {seconds:.1} s, {:.1} a second", count as f32 / seconds);
        println!("{} with a readable time; age: middle {} ms, 95 of 100 under {} ms", ages.len(), at(50), at(95));
        assert!(ages.len() as u32 * 2 > count, "the pictures aren't the ones that were drawn");
    }

    fn cameras() -> Result<Vec<(String, IMFActivate)>> {
        unsafe {
            MFStartup(MF_VERSION, MFSTARTUP_FULL)?;
            let mut wish = None;
            MFCreateAttributes(&mut wish, 1)?;
            let wish = wish.unwrap();
            wish.SetGUID(&MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE, &MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_GUID)?;
            let (mut found, mut count) = (std::ptr::null_mut(), 0);
            MFEnumDeviceSources(&wish, &mut found, &mut count)?;
            let mut out = vec![];
            for i in 0..count as usize {
                let one = (*found.add(i)).take().unwrap();
                let (mut name, mut length) = (windows::core::PWSTR::null(), 0);
                one.GetAllocatedString(&MF_DEVSOURCE_ATTRIBUTE_FRIENDLY_NAME, &mut name, &mut length)?;
                out.push((name.to_string().unwrap_or_default(), one));
            }
            Ok(out)
        }
    }

    /// Reads pictures the way Windows 11 programs do, and says how old each one was.
    fn look(count: u32) -> Result<()> {
        unsafe {
            let all = cameras()?;
            let (name, camera) = all.into_iter().find(|c| c.0.contains("LinkWand")).expect("no LinkWand camera");
            println!("opening {name}");
            let source: IMFMediaSource = camera.ActivateObject()?;
            let reader = MFCreateSourceReaderFromMediaSource(&source, None)?;
            let first = MF_SOURCE_READER_FIRST_VIDEO_STREAM.0 as u32;
            let mut kinds = 0;
            while reader.GetNativeMediaType(first, kinds).is_ok() {
                kinds += 1
            }
            let kind = reader.GetCurrentMediaType(first)?;
            let size = kind.GetUINT64(&MF_MT_FRAME_SIZE)?;
            let (width, height) = ((size >> 32) as usize, size as u32 as usize);
            println!("{kinds} formats, using {width}x{height}");
            let (mut ages, mut took) = (vec![], 0u32);
            let started = Instant::now();
            while took < count && started.elapsed().as_secs() < 30 {
                let (mut flags, mut time, mut sample) = (0, 0, None);
                reader.ReadSample(first, 0, None, Some(&mut flags), Some(&mut time), Some(&mut sample))?;
                let Some(sample) = sample else { continue };
                took += 1;
                let buffer = sample.ConvertToContiguousBuffer()?;
                let (mut at, mut length) = (std::ptr::null_mut(), 0);
                buffer.Lock(&mut at, None, Some(&mut length))?;
                let bytes = std::slice::from_raw_parts(at, length as usize);
                ages.extend(age(stamp(bytes, width, height)));
                buffer.Unlock()?;
            }
            say(took, started.elapsed().as_secs_f32(), ages);
            source.Shutdown()
        }
    }
}
