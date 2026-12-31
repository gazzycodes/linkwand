//! The graphics card: textures, passes and the way back. What the passes do is in `look.wgsl`.
use crate::frame::Frame;
use crate::passes::{Layouts, Passes, COLOUR, DEEP, ONE, TWO};
use crate::person::Mask;
use anyhow::{Context, Result};
use bytemuck::{Pod, Zeroable};
use std::cell::Cell;
use std::sync::mpsc::channel;

/// The numbers every pass can read. `look.wgsl` explains each of them.
#[repr(C)]
#[derive(Clone, Copy, Default, Pod, Zeroable, Debug)]
pub struct Told {
    pub canvas: [f32; 4],
    pub source: [f32; 4],
    pub view: [f32; 4],
    pub colour: [f32; 4],
    pub mask: [f32; 4],
    pub head: [f32; 4],
    pub clock: [f32; 4],
    pub back: [f32; 4],
    pub tone: [f32; 4],
    pub light: [f32; 4],
    pub style: [f32; 4],
    pub edge: [f32; 4],
    pub air: [f32; 4],
    pub frame: [f32; 4],
    pub first: [f32; 4],
    pub second: [f32; 4],
}

/// One heart or snippet on its way across the picture.
#[repr(C)]
#[derive(Clone, Copy, Default, Pod, Zeroable, Debug)]
pub struct Flying {
    /// x, y, size and angle.
    pub place: [f32; 4],
    /// Colour, and the kind. The part after the point says how faint it is.
    pub tint: [f32; 4],
}
pub const MOST_FLYING: usize = 64;

struct Picture {
    texture: wgpu::Texture,
    view: wgpu::TextureView,
    width: u32,
    height: u32,
}

pub struct Gpu {
    device: wgpu::Device,
    queue: wgpu::Queue,
    pub name: String,
    /// True when Windows only pretends to have a graphics card.
    pub pretend: bool,
    sampler: wgpu::Sampler,
    told: wgpu::Buffer,
    flying: wgpu::Buffer,
    flying_group: wgpu::BindGroup,
    layout: wgpu::BindGroupLayout,
    passes: Passes,
    empty: Picture,
    pub own: Option<Own>,
    pub overlay: Option<Overlay>,
    source: Option<Source>,
    canvases: [Option<Canvas>; 2],
    sheet: Option<Drawn>,
}

/// What a picture is drawn for: the way out, or a small one to choose a look by.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum For {
    Out,
    Choosing,
}

/// A picture of one's own behind the person.
pub struct Own(Picture);

/// The words on top.
pub struct Overlay(Picture);

/// The phone's picture as it came, and what is made of it.
struct Source {
    light: Picture,
    tint: Picture,
    mask: Option<(Picture, Picture)>,
    full: Upright,
    /// Half the size. All the small pictures to choose from share it, so many of them cost little.
    small: Upright,
    /// The small one is still that of the picture before.
    stale: Cell<bool>,
}

/// The phone's picture upright, a sharp edge around the person, and the room blurred.
struct Upright {
    picture: Picture,
    /// The same without the grain of a dark room, this time and the time before, and which of the two is the newer.
    calm: Option<[Picture; 2]>,
    newer: Cell<usize>,
    matte: Picture,
    half: [Picture; 2],
    /// The room in nothing but large patches of colour, for places where the person hid it.
    wash: [Picture; 2],
    soft: Picture,
}

impl Upright {
    fn new(device: &wgpu::Device, width: u32, height: u32, pretend: bool) -> Upright {
        let make = |w: u32, h: u32, f| picture(device, w, h, f);
        let (w, h) = (width.div_ceil(2), height.div_ceil(2));
        // Without a real graphics card the blur is worked out on a quarter of the size. It's soft anyway.
        let (sw, sh) = if pretend { (w.div_ceil(2), h.div_ceil(2)) } else { (w, h) };
        Upright {
            picture: make(width, height, COLOUR),
            calm: None,
            newer: Cell::new(0),
            matte: make(w, h, ONE),
            half: [make(sw, sh, DEEP), make(sw, sh, DEEP)],
            wash: [make(48, 48, DEEP), make(48, 48, DEEP)],
            soft: make(sw, sh, COLOUR),
        }
    }
}

/// A finished picture and its way back from the graphics card.
struct Drawn {
    picture: Picture,
    light: Picture,
    tint: Picture,
    back: wgpu::Buffer,
}

impl Drawn {
    fn new(device: &wgpu::Device, width: u32, height: u32) -> Drawn {
        let size = (padded(width) * height + padded(width) * height / 2) as u64;
        let usage = wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ;
        Drawn {
            picture: picture(device, width, height, COLOUR),
            light: picture(device, width, height, ONE),
            tint: picture(device, width / 2, height / 2, TWO),
            back: device.create_buffer(&wgpu::BufferDescriptor {
                label: Some("back"),
                size,
                usage,
                mapped_at_creation: false,
            }),
        }
    }

    fn measures(&self) -> (u32, u32) {
        (self.picture.width, self.picture.height)
    }
}

/// Everything that has the size of what goes out.
struct Canvas {
    /// The scene behind the person or around the frame.
    made: Picture,
    /// What falls behind the person, and what falls in front.
    far: Picture,
    near: Picture,
    /// Before and after the style.
    mid: Picture,
    styled: Picture,
    done: Drawn,
    before: Picture,
}

/// What is behind the person.
#[derive(Clone, Copy, Default, PartialEq, Debug)]
pub enum Behind {
    #[default]
    Room,
    Blur,
    Own,
    Scene,
}

/// Which passes a picture needs. Names are the ones in `look`, and "none" means none.
#[derive(Clone, Default, Debug)]
pub struct Plan {
    pub away: bool,
    pub cut: bool,
    pub behind: Behind,
    /// The picture is too narrow, and a blurred room goes on beside it.
    pub sides: bool,
    /// The person was looked for in this very picture, so what depends on them is drawn anew.
    pub fresh: bool,
    /// It's dark, so the grain is worth taking out.
    pub calm: bool,
    /// Drawn behind the person, around a frame, or under the words of the away card.
    pub scene: Option<String>,
    pub edge: String,
    pub style: String,
    /// The number of the weather, 0 for none, and whether it also falls in front.
    pub air: usize,
    pub front: bool,
}

/// The passes that were ready.
struct Chosen {
    scene: Option<String>,
    edge: String,
    style: Option<String>,
    far: Option<String>,
    near: Option<String>,
}

fn padded(bytes: u32) -> u32 {
    bytes.next_multiple_of(wgpu::COPY_BYTES_PER_ROW_ALIGNMENT)
}

impl Gpu {
    /// `pretend` asks for the slow stand-in that Windows has for PCs without a usable graphics card.
    pub fn new(pretend: bool) -> Result<Gpu> {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor::new_without_display_handle());
        let wish = wgpu::RequestAdapterOptions {
            // The saving one is quick enough, and on a laptop it leaves the big one asleep.
            power_preference: wgpu::PowerPreference::LowPower,
            force_fallback_adapter: pretend,
            compatible_surface: None,
            ..Default::default()
        };
        let adapter = pollster::block_on(instance.request_adapter(&wish)).context("no graphics card can be used")?;
        let info = adapter.get_info();
        let limits = wgpu::Limits::downlevel_defaults().using_resolution(adapter.limits());
        let device = wgpu::DeviceDescriptor { required_limits: limits, ..Default::default() };
        let (device, queue) =
            pollster::block_on(adapter.request_device(&device)).context("the graphics card said no")?;
        // A picture that goes wrong is a picture less, never a reason for the program to end.
        device.on_uncaptured_error(std::sync::Arc::new(|e| eprintln!("graphics card: {e}")));
        let layout = layout(&device);
        let flying_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("flying"),
            entries: &[numbers(0)],
        });
        let uniform = wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST;
        let buffer = |label, size: usize| {
            let size = size as u64;
            device.create_buffer(&wgpu::BufferDescriptor {
                label: Some(label),
                size,
                usage: uniform,
                mapped_at_creation: false,
            })
        };
        let told = buffer("told", size_of::<Told>());
        let flying = buffer("flying", size_of::<Flying>() * MOST_FLYING);
        let flying_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("flying"),
            layout: &flying_layout,
            entries: &[wgpu::BindGroupEntry { binding: 0, resource: flying.as_entire_binding() }],
        });
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            ..Default::default()
        });
        let empty = picture(&device, 1, 1, COLOUR);
        let passes = Passes::new(
            &device,
            Layouts { all: layout.clone(), flying: flying_layout, card: info.device_type != wgpu::DeviceType::Cpu },
        );
        Ok(Gpu {
            name: info.name,
            pretend: info.device_type == wgpu::DeviceType::Cpu,
            sampler,
            told,
            flying,
            flying_group,
            layout,
            passes,
            empty,
            own: None,
            overlay: None,
            source: None,
            canvases: [None, None],
            sheet: None,
            device,
            queue,
        })
    }

    /// True once the graphics card was taken away, by a driver update for example. A new `Gpu` is needed then.
    pub fn lost(&self) -> bool {
        self.device.poll(wgpu::PollType::Poll).is_err()
    }

    /// Red, green, blue and transparency, one byte each.
    fn upload(&self, bytes: &[u8], width: u32, height: u32) -> Picture {
        let p = picture(&self.device, width, height, COLOUR);
        self.fill(&p, bytes, width * 4);
        p
    }

    fn fill(&self, to: &Picture, bytes: &[u8], stride: u32) {
        let layout = wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(stride), rows_per_image: None };
        self.queue.write_texture(to.texture.as_image_copy(), bytes, layout, to.texture.size());
    }

    pub fn own_picture(&mut self, image: Option<&image::RgbaImage>) {
        self.own = image.map(|i| Own(self.upload(i.as_raw(), i.width(), i.height())))
    }

    /// Width divided by height of the own picture.
    pub fn own_shape(&self) -> f32 {
        self.own.as_ref().map_or(1.0, |o| o.0.width as f32 / o.0.height as f32)
    }

    pub fn overlay(&mut self, image: Option<&image::RgbaImage>) {
        self.overlay = image.map(|i| {
            // The colours are multiplied by the transparency beforehand, so edges don't get dark rims.
            let clear = |p: &image::Rgba<u8>| {
                let by = |v: u8| (v as u16 * p[3] as u16 / 255) as u8;
                [by(p[0]), by(p[1]), by(p[2]), p[3]]
            };
            let bytes: Vec<u8> = i.pixels().flat_map(clear).collect();
            Overlay(self.upload(&bytes, i.width(), i.height()))
        })
    }

    /// Whether it is known where the person is in a picture of this size.
    pub fn has_mask(&self) -> bool {
        self.source.as_ref().is_some_and(|s| s.mask.is_some())
    }

    /// Takes over the next picture from the phone.
    pub fn take(&mut self, frame: &Frame, mask: Option<&Mask>) {
        let (w, h) = (frame.width as u32, frame.height as u32);
        let (uw, uh) = (frame.upright().0 as u32, frame.upright().1 as u32);
        let fits = |s: &Source| (s.light.width, s.light.height, s.full.picture.width) == (w, h, uw);
        if !self.source.as_ref().is_some_and(fits) {
            self.source = Some(Source {
                light: picture(&self.device, w, h, ONE),
                tint: picture(&self.device, w / 2, h / 2, TWO),
                mask: None,
                full: Upright::new(&self.device, uw, uh, self.pretend),
                small: Upright::new(&self.device, uw.div_ceil(2), uh.div_ceil(2), self.pretend),
                stale: Cell::new(true),
            });
        }
        let source = self.source.as_ref().unwrap();
        source.stale.set(true);
        self.fill(&source.light, frame.light, frame.stride as u32);
        self.fill(&source.tint, frame.tint, frame.stride as u32);
        if let Some(m) = mask {
            let (mw, mh) = (m.width as u32, m.height as u32);
            if !source.mask.as_ref().is_some_and(|p| (p.0.width, p.0.height) == (mw, mh)) {
                let pair = (picture(&self.device, mw, mh, ONE), picture(&self.device, mw, mh, COLOUR));
                self.source.as_mut().unwrap().mask = Some(pair);
            }
            let (one, small) = self.source.as_ref().unwrap().mask.as_ref().unwrap();
            self.fill(one, &m.bytes, mw);
            self.fill(small, &m.small, mw * 4);
        }
    }

    /// Makes room for the picture without grain, only once it is needed.
    fn prepare_calm(&mut self, plan: &Plan) {
        let Some(s) = &mut self.source else { return };
        if !plan.calm {
            s.full.calm = None
        } else if s.full.calm.is_none() {
            let (w, h) = (s.full.picture.width, s.full.picture.height);
            s.full.calm = Some([picture(&self.device, w, h, COLOUR), picture(&self.device, w, h, COLOUR)]);
            let mut work = self.device.create_command_encoder(&Default::default());
            for one in s.full.calm.as_ref().unwrap() {
                begin(&mut work, one, wgpu::LoadOp::Clear(wgpu::Color::TRANSPARENT));
            }
            self.queue.submit([work.finish()]);
        }
    }

    fn prepare_canvas(&mut self, to: For, width: u32, height: u32) {
        if self.canvases[to as usize].as_ref().is_some_and(|c| c.done.measures() == (width, height)) {
            return;
        }
        let make = |w: u32, h: u32, f| picture(&self.device, w, h, f);
        self.canvases[to as usize] = Some(Canvas {
            made: make(width, height, DEEP),
            far: make(width, height, COLOUR),
            near: make(width, height, COLOUR),
            mid: make(width, height, DEEP),
            styled: make(width, height, DEEP),
            done: Drawn::new(&self.device, width, height),
            before: make(width, height, COLOUR),
        });
    }

    fn group(&self, textures: &[&Picture]) -> wgpu::BindGroup {
        let view = |i: usize| wgpu::BindingResource::TextureView(&textures.get(i).unwrap_or(&&self.empty).view);
        let mut entries = vec![
            wgpu::BindGroupEntry { binding: 0, resource: self.told.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::Sampler(&self.sampler) },
        ];
        entries.extend((0..6).map(|i| wgpu::BindGroupEntry { binding: 2 + i as u32, resource: view(i) }));
        self.device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: None,
            layout: &self.layout,
            entries: &entries,
        })
    }

    fn pass(&self, to: &mut wgpu::CommandEncoder, name: &str, from: &[&Picture], onto: &Picture) {
        let group = self.group(from);
        let mut pass = begin(to, onto, wgpu::LoadOp::Clear(wgpu::Color::BLACK));
        pass.set_pipeline(self.passes.get(name));
        pass.set_bind_group(0, &group, &[]);
        pass.draw(0..3, 0..1);
    }

    /// Has every pass finished before it's used, even if that takes a while.
    pub fn patient(&mut self, on: bool) {
        self.passes.patient = on
    }

    /// Finds the passes for this plan. What isn't ready yet is left out or stands in for something close, but the room
    /// is never shown in place of what should hide it. False when something is missing.
    fn choose(&mut self, plan: &Plan) -> (Chosen, bool) {
        let mut all = true;
        let mut want = |name: String| {
            let ready = self.passes.want(&name);
            all &= ready;
            ready.then_some(name)
        };
        let some = |kind: &str, name: &str| (!name.is_empty() && name != "none").then(|| format!("{kind}_{name}"));
        let chosen = Chosen {
            scene: plan.scene.as_ref().map(|n| want(format!("scene_{n}")).unwrap_or("scene_colours".into())),
            edge: some("compose", &plan.edge).filter(|_| plan.cut).and_then(&mut want).unwrap_or("compose".into()),
            style: some("style", &plan.style).and_then(&mut want),
            far: (plan.air > 0).then(|| format!("air_{}", plan.air)).and_then(&mut want),
            near: (plan.air > 0 && plan.front).then(|| format!("near_{}", plan.air)).and_then(&mut want),
        };
        (chosen, all)
    }

    /// Draws one picture. It stays on the graphics card until `fetch`. False when a part of it wasn't ready yet: then a
    /// small picture isn't drawn at all, and a large one without that part.
    pub fn draw(&mut self, to: For, told: &Told, plan: &Plan, flying: &[Flying]) -> bool {
        let (chosen, all) = self.choose(plan);
        if !all && to == For::Choosing {
            return false;
        }
        let (width, height) = (told.canvas[0] as u32, told.canvas[1] as u32);
        self.prepare_canvas(to, width, height);
        if to == For::Out && !plan.away {
            self.prepare_calm(plan)
        }
        self.queue.write_buffer(&self.told, 0, bytemuck::bytes_of(told));
        let canvas = self.canvases[to as usize].as_ref().unwrap();
        let mut work = self.device.create_command_encoder(&Default::default());
        let empty = &self.empty;
        let mut maybe = |name: &Option<String>, onto| match name {
            Some(n) => {
                self.pass(&mut work, n, &[], onto);
                onto
            }
            None => empty,
        };
        let made = maybe(&chosen.scene, &canvas.made);
        let far = maybe(&chosen.far, &canvas.far);
        let near = maybe(&chosen.near, &canvas.near);
        if plan.away {
            self.pass(&mut work, "away", &[made, far], &canvas.mid)
        } else {
            let (upright, matte, soft) = self.prepare(&mut work, plan, to);
            let behind = match plan.behind {
                Behind::Room | Behind::Blur => soft,
                Behind::Own => self.own.as_ref().map_or(made, |o| &o.0),
                Behind::Scene => made,
            };
            self.pass(&mut work, &chosen.edge, &[upright, matte, behind, far], &canvas.mid);
            if let Some(style) = &chosen.style {
                self.pass(&mut work, style, &[upright, &canvas.mid], &canvas.styled)
            }
        }
        let styled = chosen.style.is_some() && !plan.away;
        let last = if styled { &canvas.styled } else { &canvas.mid };
        let over = self.overlay.as_ref().map_or(empty, |o| &o.0);
        self.pass(&mut work, "finish", &[last, made, near, over, &canvas.before], &canvas.done.picture);
        if !flying.is_empty() {
            self.fly(&mut work, flying, &canvas.done.picture)
        }
        self.queue.submit([work.finish()]);
        all
    }

    fn prepare(&self, work: &mut wgpu::CommandEncoder, plan: &Plan, to: For) -> (&Picture, &Picture, &Picture) {
        let empty = &self.empty;
        let Some(s) = &self.source else { return (empty, empty, empty) };
        let small = to == For::Choosing;
        let u = if small { &s.small } else { &s.full };
        let anew = !small || s.stale.replace(false);
        if anew {
            self.pass(work, "upright", &[&s.light, &s.tint], &u.picture)
        }
        let seen = match &u.calm {
            Some(two) if plan.calm => {
                let next = 1 - u.newer.get();
                self.pass(work, "calm", &[&u.picture, &two[1 - next]], &two[next]);
                u.newer.set(next);
                &two[next]
            }
            _ => &u.picture,
        };
        // The next small picture may need the edge even when this one doesn't.
        let mask = s.mask.as_ref().filter(|_| plan.cut || small);
        let fresh = plan.fresh || small;
        if let (Some((mask, tiny)), true) = (mask, anew && fresh) {
            self.pass(work, "matte", &[seen, mask, tiny], &u.matte)
        }
        let matte = if mask.is_some() && plan.cut { &u.matte } else { empty };
        let blurred =
            plan.behind == Behind::Blur && mask.is_some() && plan.cut || plan.behind == Behind::Room && plan.sides;
        if !blurred {
            return (seen, matte, empty);
        }
        if !fresh {
            return (seen, matte, &u.soft);
        }
        self.pass(work, "lift", &[seen, matte], &u.half[0]);
        self.pass(work, "soften", &[&u.half[0]], &u.half[1]);
        self.pass(work, "wash", &[&u.half[0]], &u.wash[0]);
        self.pass(work, "wash", &[&u.wash[0]], &u.wash[1]);
        self.pass(work, "settle", &[&u.half[1], &u.wash[1]], &u.soft);
        (seen, matte, &u.soft)
    }

    fn fly(&self, work: &mut wgpu::CommandEncoder, flying: &[Flying], onto: &Picture) {
        let count = flying.len().min(MOST_FLYING);
        self.queue.write_buffer(&self.flying, 0, bytemuck::cast_slice(&flying[..count]));
        let group = self.group(&[]);
        let mut pass = begin(work, onto, wgpu::LoadOp::Load);
        pass.set_pipeline(self.passes.get("fly"));
        pass.set_bind_group(0, &group, &[]);
        pass.set_bind_group(1, &self.flying_group, &[]);
        pass.draw(0..4, 0..count as u32);
    }

    /// Keeps the finished picture, so the next scene can sweep over it.
    pub fn remember(&mut self) {
        let Some(c) = &self.canvases[For::Out as usize] else { return };
        let mut work = self.device.create_command_encoder(&Default::default());
        self.pass(&mut work, "plain", &[&c.done.picture], &c.before);
        self.queue.submit([work.finish()]);
    }

    /// Puts the small picture that was just drawn onto the sheet of this size, its upper left corner at `at`.
    pub fn lay(&mut self, at: (u32, u32), size: (u32, u32)) {
        let Some(c) = &self.canvases[For::Choosing as usize] else { return };
        if !self.sheet.as_ref().is_some_and(|s| s.measures() == size) {
            self.sheet = Some(Drawn::new(&self.device, size.0, size.1))
        }
        let from = &c.done.picture.texture;
        let mut to = self.sheet.as_ref().unwrap().picture.texture.as_image_copy();
        to.origin = wgpu::Origin3d { x: at.0, y: at.1, z: 0 };
        let mut work = self.device.create_command_encoder(&Default::default());
        work.copy_texture_to_texture(from.as_image_copy(), to, from.size());
        self.queue.submit([work.finish()]);
    }

    /// Brings the finished picture back in the layout that camera programs use. For choosing it's the whole sheet.
    pub fn fetch(&mut self, from: For, out: &mut Vec<u8>) -> Result<(u32, u32)> {
        let drawn = match from {
            For::Out => self.canvases[0].as_ref().map(|c| &c.done),
            For::Choosing => self.sheet.as_ref(),
        };
        let done = drawn.context("nothing was drawn").and_then(|d| self.bring(d, out).map(|_| d.measures()));
        if done.is_err() {
            // Its way back may be stuck half way, and using it once more would be an error. The next picture gets a new
            // one.
            match from {
                For::Out => self.canvases[0] = None,
                For::Choosing => self.sheet = None,
            }
        }
        done
    }

    fn bring(&self, c: &Drawn, out: &mut Vec<u8>) -> Result<()> {
        let mut work = self.device.create_command_encoder(&Default::default());
        self.pass(&mut work, "plane_light", &[&c.picture], &c.light);
        self.pass(&mut work, "plane_tint", &[&c.picture], &c.tint);
        let (width, height) = c.measures();
        let stride = padded(width);
        let copy = |work: &mut wgpu::CommandEncoder, from: &Picture, offset: u32| {
            let layout = wgpu::TexelCopyBufferLayout {
                offset: offset as u64,
                bytes_per_row: Some(stride),
                rows_per_image: None,
            };
            let to = wgpu::TexelCopyBufferInfo { buffer: &c.back, layout };
            work.copy_texture_to_buffer(from.texture.as_image_copy(), to, from.texture.size());
        };
        copy(&mut work, &c.light, 0);
        copy(&mut work, &c.tint, stride * height);
        let sent = self.queue.submit([work.finish()]);
        let (tell, told) = channel();
        c.back.slice(..).map_async(wgpu::MapMode::Read, move |r| {
            let _ = tell.send(r);
        });
        // A graphics card that takes this long hangs. The stand-in for one can really need it.
        let most = std::time::Duration::from_secs(if self.pretend { 10 } else { 2 });
        self.device.poll(wgpu::PollType::Wait { submission_index: sent, timeout: Some(most) })?;
        told.recv().context("the graphics card gave nothing back")??;
        {
            let bytes = c.back.slice(..).get_mapped_range()?;
            out.clear();
            for row in bytes.chunks_exact(stride as usize) {
                out.extend_from_slice(&row[..width as usize])
            }
        }
        c.back.unmap();
        Ok(())
    }
}

fn begin<'a>(
    work: &'a mut wgpu::CommandEncoder,
    onto: &Picture,
    load: wgpu::LoadOp<wgpu::Color>,
) -> wgpu::RenderPass<'a> {
    let ops = wgpu::Operations { load, store: wgpu::StoreOp::Store };
    let target = wgpu::RenderPassColorAttachment { view: &onto.view, depth_slice: None, resolve_target: None, ops };
    work.begin_render_pass(&wgpu::RenderPassDescriptor { color_attachments: &[Some(target)], ..Default::default() })
}

fn picture(device: &wgpu::Device, width: u32, height: u32, format: wgpu::TextureFormat) -> Picture {
    let usage = wgpu::TextureUsages::TEXTURE_BINDING
        | wgpu::TextureUsages::COPY_DST
        | wgpu::TextureUsages::COPY_SRC
        | wgpu::TextureUsages::RENDER_ATTACHMENT;
    let (width, height) = (width.max(1), height.max(1));
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: None,
        size: wgpu::Extent3d { width, height, depth_or_array_layers: 1 },
        mip_level_count: 1,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format,
        usage,
        view_formats: &[],
        texture_binding_view_dimension: None,
    });
    let view = texture.create_view(&Default::default());
    Picture { texture, view, width, height }
}

fn numbers(binding: u32) -> wgpu::BindGroupLayoutEntry {
    let ty = wgpu::BindingType::Buffer {
        ty: wgpu::BufferBindingType::Uniform,
        has_dynamic_offset: false,
        min_binding_size: None,
    };
    wgpu::BindGroupLayoutEntry { binding, visibility: wgpu::ShaderStages::VERTEX_FRAGMENT, ty, count: None }
}

fn layout(device: &wgpu::Device) -> wgpu::BindGroupLayout {
    let fragment =
        |binding, ty| wgpu::BindGroupLayoutEntry { binding, visibility: wgpu::ShaderStages::FRAGMENT, ty, count: None };
    let texture = wgpu::BindingType::Texture {
        sample_type: wgpu::TextureSampleType::Float { filterable: true },
        view_dimension: wgpu::TextureViewDimension::D2,
        multisampled: false,
    };
    let mut entries = vec![numbers(0), fragment(1, wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering))];
    entries.extend((2..8).map(|i| fragment(i, texture)));
    device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor { label: None, entries: &entries })
}
