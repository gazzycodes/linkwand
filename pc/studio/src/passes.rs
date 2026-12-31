//! The programs that run on the graphics card, put together from the parts of `look.wgsl` and made ready when they are
//! first needed. That happens on a thread of its own: it can take Windows a good part of a second, and the picture must
//! not stop for it.
use std::collections::HashMap;
use std::sync::mpsc::{channel, Receiver, Sender};

const PARTS: &str = include_str!("look.wgsl");

pub const COLOUR: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8Unorm;
pub const ONE: wgpu::TextureFormat = wgpu::TextureFormat::R8Unorm;
pub const TWO: wgpu::TextureFormat = wgpu::TextureFormat::Rg8Unorm;
pub const DEEP: wgpu::TextureFormat = wgpu::TextureFormat::Rgba16Float;

/// What a pass writes into.
pub fn format(name: &str) -> wgpu::TextureFormat {
    match name {
        "matte" | "plane_light" => ONE,
        "plane_tint" => TWO,
        "lift" | "soften" | "wash" | "away" => DEEP,
        n if ["compose", "scene_", "style_"].iter().any(|k| n.starts_with(k)) => DEEP,
        _ => COLOUR,
    }
}

/// The text of one part, and the names of the parts it builds on.
fn part(name: &str) -> (&'static str, &'static str) {
    let head = format!("//@ {name}:");
    let at = PARTS.find(&head).unwrap_or_else(|| panic!("no part {name}")) + head.len();
    let rest = &PARTS[at..];
    let (needs, text) = rest.split_once('\n').unwrap();
    (needs.trim(), text.split("//@ ").next().unwrap())
}

fn gather(name: &str, seen: &mut Vec<String>, text: &mut String) {
    if !seen.iter().any(|s| s == name) {
        let (needs, own) = part(name);
        needs.split_whitespace().for_each(|n| gather(n, seen, text));
        seen.push(name.into());
        text.push_str(own)
    }
}

/// Keeps these of the pieces between `//! name` lines, and everything outside of them.
fn choose(text: &str, pieces: [&str; 2]) -> String {
    let (mut out, mut keep) = (String::new(), true);
    for line in text.lines() {
        match line.trim().strip_prefix("//! ") {
            Some("end") => keep = true,
            Some(name) => keep = pieces.contains(&name),
            None if keep => out += &format!("{line}\n"),
            None => (),
        }
    }
    out
}

/// The whole program for a pass. `compose_glow` is the part `compose` with its piece `glow`, `air_2` is the part `air`
/// for the second kind of weather and `near_2` the same in front of the person. `card` says whether there is a real
/// graphics card.
fn program(name: &str, card: bool) -> (String, &str) {
    let mut text = String::new();
    let whole = ["scene_", "style_", "plane_"].iter().any(|k| name.starts_with(k));
    let (entry, piece) = if whole { (name, "") } else { name.split_once('_').unwrap_or((name, "")) };
    let near = entry == "near";
    let entry = if near { "air" } else { entry };
    gather(entry, &mut vec![], &mut text);
    let text = choose(&text, [piece, if card { "card" } else { "hand" }]);
    (if entry == "air" { text.replace("KIND", piece).replace("NEAR", &near.to_string()) } else { text }, entry)
}

pub struct Layouts {
    pub all: wgpu::BindGroupLayout,
    pub flying: wgpu::BindGroupLayout,
    /// Whether a real graphics card draws.
    pub card: bool,
}

fn make(device: &wgpu::Device, layouts: &Layouts, name: &str) -> wgpu::RenderPipeline {
    let began = std::time::Instant::now();
    let (text, entry) = program(name, layouts.card);
    let source = wgpu::ShaderSource::Wgsl(text.into());
    let module = device.create_shader_module(wgpu::ShaderModuleDescriptor { label: Some(name), source });
    let quad = entry == "fly";
    let groups = [Some(&layouts.all), Some(&layouts.flying)];
    let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: None,
        bind_group_layouts: &groups[..if quad { 2 } else { 1 }],
        immediate_size: 0,
    });
    let blend = quad.then_some(wgpu::BlendState::PREMULTIPLIED_ALPHA_BLENDING);
    let target = wgpu::ColorTargetState { format: format(name), blend, write_mask: wgpu::ColorWrites::ALL };
    let topology = if quad { wgpu::PrimitiveTopology::TriangleStrip } else { wgpu::PrimitiveTopology::TriangleList };
    let made = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
        label: Some(name),
        layout: Some(&layout),
        vertex: wgpu::VertexState {
            module: &module,
            entry_point: Some(if quad { "fly" } else { "whole" }),
            compilation_options: Default::default(),
            buffers: &[],
        },
        primitive: wgpu::PrimitiveState { topology, ..Default::default() },
        depth_stencil: None,
        multisample: Default::default(),
        fragment: Some(wgpu::FragmentState {
            module: &module,
            entry_point: Some(if quad { "bit" } else { entry }),
            compilation_options: Default::default(),
            targets: &[Some(target)],
        }),
        multiview_mask: None,
        cache: None,
    });
    if std::env::var_os("LINKWAND_TIMES").is_some() {
        eprintln!("  {name}: ready after {} ms", began.elapsed().as_millis())
    }
    made
}

/// Every picture needs these, or hiding the room does. Nothing is drawn before they are there.
const FIRST: [&str; 15] = [
    "upright",
    "calm",
    "matte",
    "lift",
    "soften",
    "wash",
    "settle",
    "scene_colours",
    "compose",
    "away",
    "finish",
    "fly",
    "plane_light",
    "plane_tint",
    "plain",
];

pub struct Passes {
    ready: HashMap<String, Option<wgpu::RenderPipeline>>,
    ask: Sender<String>,
    made: Receiver<(String, wgpu::RenderPipeline)>,
    /// Waits for every pass instead of leaving out what isn't ready. For pictures that are drawn only once.
    pub patient: bool,
}

impl Passes {
    pub fn new(device: &wgpu::Device, layouts: Layouts) -> Passes {
        let ready = std::thread::scope(|s| {
            let all = FIRST.map(|n| (n, s.spawn(|| make(device, &layouts, n))));
            all.into_iter().map(|(n, t)| (n.into(), Some(t.join().expect("a pass that works")))).collect()
        });
        let (ask, asked) = channel::<String>();
        let (tell, made) = channel();
        let device = device.clone();
        std::thread::spawn(move || {
            for name in asked {
                let pass = make(&device, &layouts, &name);
                if tell.send((name, pass)).is_err() {
                    return;
                }
            }
        });
        Passes { ready, ask, made, patient: false }
    }

    /// Whether this one can be used. The first time it's asked for, somebody starts to make it.
    pub fn want(&mut self, name: &str) -> bool {
        while let Ok((n, p)) = self.made.try_recv() {
            self.ready.insert(n, Some(p));
        }
        if !self.ready.contains_key(name) {
            self.ready.insert(name.into(), None);
            let _ = self.ask.send(name.into());
        }
        while self.patient && self.ready[name].is_none() {
            let Ok((n, p)) = self.made.recv() else { break };
            self.ready.insert(n, Some(p));
        }
        self.ready[name].is_some()
    }

    /// One that `want` has said yes to.
    pub fn get(&self, name: &str) -> &wgpu::RenderPipeline {
        self.ready[name].as_ref().expect("asked for before")
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::look::{AIR, EDGES, MADE, STYLES};

    #[test]
    fn every_name_has_its_program() {
        let named = |k: &str, all: &[&str]| all.iter().map(|n| format!("{k}_{n}")).collect::<Vec<_>>();
        let mut all: Vec<String> = FIRST.map(String::from).to_vec();
        all.extend(named("scene", &MADE));
        all.extend(named("style", &STYLES[1..]));
        all.extend(named("compose", &EDGES[1..]));
        all.extend((1..AIR.len()).flat_map(|k| [format!("air_{k}"), format!("near_{k}")]));
        for name in all {
            let (text, entry) = program(&name, true);
            assert!(text.contains(&format!("fn {entry}(")), "{name}");
            assert!(!text.contains("KIND") && !text.contains("NEAR") && !text.contains("//!"), "{name}");
        }
        let glow = program("compose_glow", false).0;
        assert!(glow.contains("flow * near") && !glow.contains("shade") && glow.contains("look(t3, p)"));
        assert!(glow.contains("textureLoad") && !glow.contains("textureSample"));
        assert!(!program("compose", true).0.contains("flow * near"));
    }
}
