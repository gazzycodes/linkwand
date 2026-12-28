//! The graphics card: textures, passes and the way back. What the passes do is in `look.wgsl`.
use crate::frame::Frame;
use crate::person::Mask;
use anyhow::{Context, Result};
use bytemuck::{Pod, Zeroable};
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

struct Passes {
    upright: wgpu::RenderPipeline,
    matte: wgpu::RenderPipeline,
    lift: wgpu::RenderPipeline,
    soften: wgpu::RenderPipeline,
    settle: wgpu::RenderPipeline,
    compose: wgpu::RenderPipeline,
    fly: wgpu::RenderPipeline,
    light: wgpu::RenderPipeline,
    tint: wgpu::RenderPipeline,
    plain: wgpu::RenderPipeline,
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

/// Everything that has the size of the phone's picture.
struct Source {
    light: Picture,
    tint: Picture,
    upright: Picture,
    matte: Picture,
    half: [Picture; 2],
    soft: Picture,
    mask: Option<(Picture, Picture)>,
}

/// Everything that has the size of what goes out.
struct Canvas {
    done: Picture,
    before: Picture,
    light: Picture,
    tint: Picture,
    back: wgpu::Buffer,
}

/// Which passes a picture needs.
#[derive(Clone, Copy, Default, Debug)]
pub struct Needs {
    pub cut: bool,
    pub blur: bool,
}

const COLOUR: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8Unorm;
const ONE: wgpu::TextureFormat = wgpu::TextureFormat::R8Unorm;
const TWO: wgpu::TextureFormat = wgpu::TextureFormat::Rg8Unorm;
const DEEP: wgpu::TextureFormat = wgpu::TextureFormat::Rgba16Float;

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
        let (device, queue) = pollster::block_on(adapter.request_device(&device)).context("the graphics card said no")?;
        let layout = layout(&device);
        let flying_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("flying"),
            entries: &[numbers(0)],
        });
        let passes = passes(&device, &layout, &flying_layout);
        let uniform = wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST;
        let buffer = |label, size: usize| {
            let size = size as u64;
            device.create_buffer(&wgpu::BufferDescriptor { label: Some(label), size, usage: uniform, mapped_at_creation: false })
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

    /// Takes over the next picture from the phone.
    pub fn take(&mut self, frame: &Frame, mask: Option<&Mask>) {
        let (w, h) = (frame.width as u32, frame.height as u32);
        let (uw, uh) = (frame.upright().0 as u32, frame.upright().1 as u32);
        let fits = |s: &Source| (s.light.width, s.light.height, s.upright.width) == (w, h, uw);
        if !self.source.as_ref().is_some_and(fits) {
            let make = |w: u32, h: u32, f| picture(&self.device, w, h, f);
            let (hw, hh) = (uw.div_ceil(2), uh.div_ceil(2));
            self.source = Some(Source {
                light: make(w, h, ONE),
                tint: make(w / 2, h / 2, TWO),
                upright: make(uw, uh, COLOUR),
                matte: make(hw, hh, ONE),
                half: [make(hw, hh, DEEP), make(hw, hh, DEEP)],
                soft: make(hw, hh, COLOUR),
                mask: None,
            });
        }
        let source = self.source.as_ref().unwrap();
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

    fn prepare_canvas(&mut self, to: For, width: u32, height: u32) {
        if self.canvases[to as usize].as_ref().is_some_and(|c| (c.done.width, c.done.height) == (width, height)) {
            return;
        }
        let make = |w: u32, h: u32, f| picture(&self.device, w, h, f);
        let size = (padded(width) * height + padded(width) * height / 2) as u64;
        let usage = wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ;
        let back = self.device.create_buffer(&wgpu::BufferDescriptor { label: Some("back"), size, usage, mapped_at_creation: false });
        self.canvases[to as usize] = Some(Canvas {
            done: make(width, height, COLOUR),
            before: make(width, height, COLOUR),
            light: make(width, height, ONE),
            tint: make(width / 2, height / 2, TWO),
            back,
        });
    }

    fn group(&self, textures: &[&Picture]) -> wgpu::BindGroup {
        let view = |i: usize| wgpu::BindingResource::TextureView(&textures.get(i).unwrap_or(&&self.empty).view);
        let mut entries = vec![
            wgpu::BindGroupEntry { binding: 0, resource: self.told.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::Sampler(&self.sampler) },
        ];
        entries.extend((0..6).map(|i| wgpu::BindGroupEntry { binding: 2 + i as u32, resource: view(i) }));
        self.device.create_bind_group(&wgpu::BindGroupDescriptor { label: None, layout: &self.layout, entries: &entries })
    }

    fn pass(&self, to: &mut wgpu::CommandEncoder, pipeline: &wgpu::RenderPipeline, from: &[&Picture], onto: &Picture) {
        let group = self.group(from);
        let mut pass = begin(to, onto, wgpu::LoadOp::Clear(wgpu::Color::BLACK));
        pass.set_pipeline(pipeline);
        pass.set_bind_group(0, &group, &[]);
        pass.draw(0..3, 0..1);
    }

    /// Draws one picture. It stays on the graphics card until `fetch`.
    pub fn draw(&mut self, to: For, told: &Told, needs: Needs, flying: &[Flying]) {
        let (width, height) = (told.canvas[0] as u32, told.canvas[1] as u32);
        self.prepare_canvas(to, width, height);
        self.queue.write_buffer(&self.told, 0, bytemuck::bytes_of(told));
        let canvas = self.canvases[to as usize].as_ref().unwrap();
        let mut work = self.device.create_command_encoder(&Default::default());
        let empty = &self.empty;
        let (mut upright, mut matte, mut soft) = (empty, empty, empty);
        if let Some(s) = &self.source {
            self.pass(&mut work, &self.passes.upright, &[&s.light, &s.tint], &s.upright);
            upright = &s.upright;
            if let (true, Some((mask, small))) = (needs.cut, &s.mask) {
                self.pass(&mut work, &self.passes.matte, &[&s.upright, mask, small], &s.matte);
                matte = &s.matte;
                if needs.blur {
                    self.pass(&mut work, &self.passes.lift, &[&s.upright, &s.matte], &s.half[0]);
                    self.pass(&mut work, &self.passes.soften, &[&s.half[0]], &s.half[1]);
                    self.pass(&mut work, &self.passes.settle, &[&s.half[1]], &s.soft);
                    soft = &s.soft;
                }
            }
        }
        let own = self.own.as_ref().map_or(empty, |o| &o.0);
        let over = self.overlay.as_ref().map_or(empty, |o| &o.0);
        self.pass(&mut work, &self.passes.compose, &[upright, matte, soft, own, over, &canvas.before], &canvas.done);
        if !flying.is_empty() {
            let count = flying.len().min(MOST_FLYING);
            self.queue.write_buffer(&self.flying, 0, bytemuck::cast_slice(&flying[..count]));
            let group = self.group(&[]);
            let mut pass = begin(&mut work, &canvas.done, wgpu::LoadOp::Load);
            pass.set_pipeline(&self.passes.fly);
            pass.set_bind_group(0, &group, &[]);
            pass.set_bind_group(1, &self.flying_group, &[]);
            pass.draw(0..4, 0..count as u32);
        }
        self.queue.submit([work.finish()]);
    }

    /// Keeps the finished picture, so the next scene can sweep over it.
    pub fn remember(&mut self) {
        let Some(c) = &self.canvases[For::Out as usize] else { return };
        let mut work = self.device.create_command_encoder(&Default::default());
        self.pass(&mut work, &self.passes.plain, &[&c.done], &c.before);
        self.queue.submit([work.finish()]);
    }

    /// Brings the finished picture back in the layout that camera programs use.
    pub fn fetch(&mut self, from: For, out: &mut Vec<u8>) -> Result<()> {
        let c = self.canvases[from as usize].as_ref().context("nothing was drawn")?;
        let mut work = self.device.create_command_encoder(&Default::default());
        self.pass(&mut work, &self.passes.light, &[&c.done], &c.light);
        self.pass(&mut work, &self.passes.tint, &[&c.done], &c.tint);
        let (width, height) = (c.done.width, c.done.height);
        let stride = padded(width);
        let copy = |work: &mut wgpu::CommandEncoder, from: &Picture, offset: u32| {
            let layout = wgpu::TexelCopyBufferLayout { offset: offset as u64, bytes_per_row: Some(stride), rows_per_image: None };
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
        self.device.poll(wgpu::PollType::Wait { submission_index: sent, timeout: Some(std::time::Duration::from_secs(2)) })?;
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

fn begin<'a>(work: &'a mut wgpu::CommandEncoder, onto: &Picture, load: wgpu::LoadOp<wgpu::Color>) -> wgpu::RenderPass<'a> {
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
    let ty = wgpu::BindingType::Buffer { ty: wgpu::BufferBindingType::Uniform, has_dynamic_offset: false, min_binding_size: None };
    wgpu::BindGroupLayoutEntry { binding, visibility: wgpu::ShaderStages::VERTEX_FRAGMENT, ty, count: None }
}

fn layout(device: &wgpu::Device) -> wgpu::BindGroupLayout {
    let fragment = |binding, ty| wgpu::BindGroupLayoutEntry { binding, visibility: wgpu::ShaderStages::FRAGMENT, ty, count: None };
    let texture = wgpu::BindingType::Texture {
        sample_type: wgpu::TextureSampleType::Float { filterable: true },
        view_dimension: wgpu::TextureViewDimension::D2,
        multisampled: false,
    };
    let mut entries = vec![numbers(0), fragment(1, wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering))];
    entries.extend((2..8).map(|i| fragment(i, texture)));
    device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor { label: None, entries: &entries })
}

fn passes(device: &wgpu::Device, layout: &wgpu::BindGroupLayout, flying: &wgpu::BindGroupLayout) -> Passes {
    let source = wgpu::ShaderSource::Wgsl(include_str!("look.wgsl").into());
    let module = device.create_shader_module(wgpu::ShaderModuleDescriptor { label: Some("look"), source });
    let lay = |groups: &[Option<&wgpu::BindGroupLayout>]| {
        let what = wgpu::PipelineLayoutDescriptor { label: None, bind_group_layouts: groups, immediate_size: 0 };
        device.create_pipeline_layout(&what)
    };
    let (one, two) = (lay(&[Some(layout)]), lay(&[Some(layout), Some(flying)]));
    let make = |vertex: &str, fragment: &str, format: wgpu::TextureFormat| {
        let quad = vertex == "fly";
        let blend = quad.then_some(wgpu::BlendState::PREMULTIPLIED_ALPHA_BLENDING);
        let target = wgpu::ColorTargetState { format, blend, write_mask: wgpu::ColorWrites::ALL };
        let topology = if quad { wgpu::PrimitiveTopology::TriangleStrip } else { wgpu::PrimitiveTopology::TriangleList };
        let began = std::time::Instant::now();
        let made = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some(fragment),
            layout: Some(if quad { &two } else { &one }),
            vertex: wgpu::VertexState {
                module: &module,
                entry_point: Some(vertex),
                compilation_options: Default::default(),
                buffers: &[],
            },
            primitive: wgpu::PrimitiveState { topology, ..Default::default() },
            depth_stencil: None,
            multisample: Default::default(),
            fragment: Some(wgpu::FragmentState {
                module: &module,
                entry_point: Some(fragment),
                compilation_options: Default::default(),
                targets: &[Some(target)],
            }),
            multiview_mask: None,
            cache: None,
        });
        if std::env::var_os("SIDEKICK_TIMES").is_some() {
            eprintln!("  {fragment}: ready after {:?}", began.elapsed())
        }
        made
    };
    Passes {
        upright: make("whole", "upright", COLOUR),
        matte: make("whole", "matte", ONE),
        lift: make("whole", "lift", DEEP),
        soften: make("whole", "soften", DEEP),
        settle: make("whole", "settle", COLOUR),
        compose: make("whole", "compose", COLOUR),
        fly: make("fly", "bit", COLOUR),
        light: make("whole", "plane_light", ONE),
        tint: make("whole", "plane_tint", TWO),
        plain: make("whole", "plain", COLOUR),
    }
}
