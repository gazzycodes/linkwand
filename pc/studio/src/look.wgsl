// Everything that happens to a picture on the graphics card, in parts. A line that starts with //@ names a part and the
// parts it needs. passes.rs puts together the few that a pass uses, because Windows takes long to get large programs
// ready. gpu.rs says which passes run and what they read. Places are written from 0 to 1, from the top left.

//@ told:
struct Told {
  canvas: vec4f,  // width, height, 1/width, 1/height of what goes out
  source: vec4f,  // the same of the upright picture from the phone
  view: vec4f,    // the part of the source that is shown: middle x and y, half its width and height
  colour: vec4f,  // 0 for BT.601 or 1 for BT.709, 1 for full range, quarter turns, 1 when mirrored
  mask: vec4f,    // from a place in the source to one in the mask: scale x and y, then shift x and y
  head: vec4f,    // where the face is in the source: x, y, size, and how sure that is
  clock: vec4f,   // seconds, how far a change of scene is, 1 when there is a person to cut out, 1 for the away card
  back: vec4f,    // backdrop: kind, blur, which scene, shape of the own picture
  tone: vec4f,    // exposure, contrast, colour, warmth
  light: vec4f,   // key light, its side, soft skin, sharpness
  style: vec4f,   // which, how much, dark corners, grain
  edge: vec4f,    // which, how much, 1 when the picture is too narrow and something stands beside it, how dark the room is
  air: vec4f,     // which, how much, 1 when also in front, unused
  frame: vec4f,   // which, unused, unused, unused
  first: vec4f,   // the two colours of this look
  second: vec4f,
};
@group(0) @binding(0) var<uniform> told: Told;
@group(0) @binding(1) var smooth_: sampler;
@group(0) @binding(2) var t0: texture_2d<f32>;
@group(0) @binding(3) var t1: texture_2d<f32>;
@group(0) @binding(4) var t2: texture_2d<f32>;
@group(0) @binding(5) var t3: texture_2d<f32>;
@group(0) @binding(6) var t4: texture_2d<f32>;
@group(0) @binding(7) var t5: texture_2d<f32>;

struct Spot { @builtin(position) at: vec4f, @location(0) uv: vec2f };

@vertex fn whole(@builtin(vertex_index) i: u32) -> Spot {
  let p = vec2f(f32(i & 1u) * 4.0 - 1.0, f32(i >> 1u) * 4.0 - 1.0);
  return Spot(vec4f(p, 0.0, 1.0), vec2f(p.x * 0.5 + 0.5, 0.5 - p.y * 0.5));
}

//! card
fn look(t: texture_2d<f32>, uv: vec2f) -> vec4f { return textureSampleLevel(t, smooth_, uv, 0.0); }
//! hand
// The same worked out by hand. The stand-in for a graphics card in Windows is many times quicker this way.
fn look(t: texture_2d<f32>, uv: vec2f) -> vec4f {
  let size = vec2i(textureDimensions(t)); let at = uv * vec2f(size) - 0.5; let low = floor(at); let part = at - low;
  let a = clamp(vec2i(low), vec2i(0), size - 1); let b = min(a + 1, size - 1);
  let top = mix(textureLoad(t, a, 0), textureLoad(t, vec2i(b.x, a.y), 0), part.x);
  let foot = mix(textureLoad(t, vec2i(a.x, b.y), 0), textureLoad(t, b, 0), part.x);
  return mix(top, foot, part.y);
}
//! end
fn bright(c: vec3f) -> f32 { return dot(c, vec3f(0.2126, 0.7152, 0.0722)); }

//@ noise:
fn hash(p: vec2f) -> f32 {
  let q = fract(vec3f(p.xyx) * 0.1031);
  let r = q + dot(q, q.yzx + 33.33);
  return fract((r.x + r.y) * r.z);
}
fn hash2(p: vec2f) -> vec2f { return vec2f(hash(p), hash(p + 71.7)); }
fn noise(p: vec2f) -> f32 {
  let i = floor(p); let f = fract(p); let s = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash(i), hash(i + vec2f(1.0, 0.0)), s.x), mix(hash(i + vec2f(0.0, 1.0)), hash(i + 1.0), s.x), s.y);
}

//@ cloud: noise
fn cloud(p: vec2f) -> f32 {
  var q = p; var sum = 0.0; var size = 0.5;
  for (var i = 0; i < 4; i++) { sum += size * noise(q); q = q * 2.03 + vec2f(17.0, 9.0); size *= 0.5; }
  return sum;
}

//@ upright: told
// The phone's picture, upright and in colour. t0: brightness, t1: colour.
@fragment fn upright(s: Spot) -> @location(0) vec4f {
  var p = s.uv;
  let turns = i32(told.colour.z);
  if (turns == 1) { p = vec2f(s.uv.y, 1.0 - s.uv.x); }
  if (turns == 2) { p = 1.0 - s.uv; }
  if (turns == 3) { p = vec2f(1.0 - s.uv.y, s.uv.x); }
  var y = look(t0, p).r;
  var c = look(t1, p).rg - 128.0 / 255.0;
  if (told.colour.y < 0.5) { y = (y - 16.0 / 255.0) * 255.0 / 219.0; c = c * 255.0 / 224.0; }
  var rgb: vec3f;
  if (told.colour.x > 0.5) { rgb = vec3f(y + 1.5748 * c.y, y - 0.1873 * c.x - 0.4681 * c.y, y + 1.8556 * c.x); }
  else { rgb = vec3f(y + 1.402 * c.y, y - 0.3441 * c.x - 0.7141 * c.y, y + 1.772 * c.x); }
  return vec4f(clamp(rgb, vec3f(0.0), vec3f(1.0)), 1.0);
}

//@ calm: told
// A dark room without its grain: what stays where it was is averaged over time, what moves only with its neighbours.
// t0: upright picture, t1: what this pass made of the picture before.
fn around(t: texture_2d<f32>, p: vec2f, r: vec2f) -> vec3f {
  return (look(t, p + r).rgb + look(t, p - r).rgb + look(t, p + vec2f(r.x, -r.y)).rgb + look(t, p + vec2f(-r.x, r.y)).rgb + look(t, p).rgb) * 0.2;
}
@fragment fn calm(s: Spot) -> @location(0) vec4f {
  let o = told.source.zw * told.source.y / 1080.0; let dark = told.edge.w;
  let here = look(t0, s.uv).rgb; let old = look(t1, s.uv);
  var sum = here; var weight = 1.0;
  for (var i = 0; i < 8; i++) {
    let a = f32(i) * 0.7854 + 0.4; let n = look(t0, s.uv + vec2f(cos(a), sin(a)) * o * (1.5 + f32(i & 1) * 1.5)).rgb;
    let d = n - here; let w = exp(-dot(d, d) * 220.0) * dark; sum += n * w; weight += w;
  }
  let moved = around(t0, s.uv, o * 3.0) - around(t1, s.uv, o * 3.0);
  let still = exp(-dot(moved, moved) * 500.0) * 0.86 * dark * old.a;
  return vec4f(mix(sum / weight, old.rgb, still), 1.0);
}

//@ matte: told
// A sharp edge from the small mask. t0: upright picture, t1: mask, t2: the picture as small as the mask.
@fragment fn matte(s: Spot) -> @location(0) vec4f {
  let size = vec2f(textureDimensions(t1));
  let o = told.source.zw * 1.5; let dark = told.edge.w;
  var here = look(t0, s.uv).rgb;
  if (dark > 0.0) { here = mix(here, (look(t0, s.uv + o).rgb + look(t0, s.uv - o).rgb + here * 2.0) * 0.25, dark); }
  let at = s.uv * told.mask.xy + told.mask.zw;
  let near = floor(at * size - 0.5) + 0.5;
  var sum = 0.0; var weight = 0.0001;
  for (var y = -1; y <= 2; y++) { for (var x = -1; x <= 2; x++) {
    let p = (near + vec2f(f32(x), f32(y))) / size;
    let apart = here - look(t2, p).rgb;
    let away = (p - at) * size;
    // What has the same colour as this pixel is probably the same thing.
    let w = exp(-dot(away, away) * 0.45 - dot(apart, apart) * (45.0 + dark * 90.0)) + 0.0005 + dark * 0.004;
    sum += w * look(t1, p).r; weight += w;
  } }
  return vec4f(smoothstep(0.32, 0.72, sum / weight), 0.0, 0.0, 1.0);
}

//@ lift: told
// The blurred backdrop, without the person smearing into it. t0: upright picture, t1: matte.
@fragment fn lift(s: Spot) -> @location(0) vec4f {
  let o = told.source.zw; let shape = vec2f(told.source.y * told.source.z, 1.0);
  // Close to the person every colour has some of theirs in it, so a rim around them doesn't count either.
  var person = look(t1, s.uv).r;
  for (var i = 0; i < 8; i++) { let a = f32(i) * 0.7854; person = max(person, look(t1, s.uv + vec2f(cos(a), sin(a)) * 0.012 * shape).r); }
  var sum = vec4f(0.0);
  for (var i = 0; i < 4; i++) {
    let p = s.uv + o * vec2f(f32(i & 1) * 2.0 - 1.0, f32(i >> 1u) * 2.0 - 1.0);
    let c = look(t0, p).rgb;
    let w = 1.0 - max(person, look(t1, p).r);
    // Bright spots stay bright when they grow, like through a real lens.
    sum += vec4f(c * c * w, w);
  }
  return sum * 0.25;
}

//@ soften: told
// t0: lifted.
@fragment fn soften(s: Spot) -> @location(0) vec4f {
  let radius = told.back.y * 0.045;
  let shape = vec2f(told.source.y * told.source.z, 1.0);
  var sum = look(t0, s.uv) * 0.6; var total = 0.6;
  for (var i = 1; i < 44; i++) {
    let r = sqrt(f32(i) / 44.0); let a = f32(i) * 2.39996323;
    let c = look(t0, s.uv + vec2f(cos(a), sin(a)) * r * radius * shape);
    let w = 1.0 + 5.0 * max(bright(c.rgb) / max(c.a, 0.01) - 0.55, 0.0);
    sum += c * w; total += w;
  }
  return sum / total;
}

//@ wash: told
// Very wide, so that something of the room reaches even the middle of the person. t0: lifted, or this once more.
@fragment fn wash(s: Spot) -> @location(0) vec4f {
  let shape = vec2f(told.source.y * told.source.z, 1.0);
  var sum = vec4f(0.0);
  for (var i = 0; i < 48; i++) {
    let r = sqrt((f32(i) + 0.5) / 48.0); let a = f32(i) * 2.39996323;
    sum += look(t0, s.uv + vec2f(cos(a), sin(a)) * r * 0.3 * shape) * exp(-r * r * 2.0);
  }
  return sum / 48.0 + vec4f(vec3f(0.02), 0.1) * 0.004;
}

//@ settle: told
// t0: softened, t1: washed.
@fragment fn settle(s: Spot) -> @location(0) vec4f {
  let r = told.back.y * 0.0065 * vec2f(told.source.y * told.source.z, 1.0);
  var sum = look(t0, s.uv) * 2.0;
  for (var i = 0; i < 6; i++) { let a = f32(i) * 1.0472; sum += look(t0, s.uv + vec2f(cos(a), sin(a)) * r); }
  sum = sum / 8.0;
  // Where the person hid the room, large patches of its colours take over.
  let wide = look(t1, s.uv); let gap = 1.0 - smoothstep(0.1, 0.9, sum.a);
  return vec4f(sqrt(mix(sum.rgb / max(sum.a, 0.004), wide.rgb / max(wide.a, 0.0001), gap)), 1.0);
}

//@ scene_aurora: told cloud
// Backdrops made of nothing but numbers. Each is a pass of its own.
fn aurora(p: vec2f, t: f32) -> vec3f {
  let sky = mix(vec3f(0.015, 0.03, 0.08), vec3f(0.03, 0.09, 0.16), p.y);
  var out = sky;
  for (var i = 0; i < 3; i++) {
    let k = f32(i);
    let x = p.x * (1.3 + k * 0.4) + k * 3.7;
    let ridge = 0.28 + k * 0.1 + 0.16 * cloud(vec2f(x + t * 0.03, t * 0.02 + k)) + 0.05 * sin(x * 3.0 + t * 0.15);
    let rays = 0.55 + 0.45 * noise(vec2f(x * 22.0, t * 0.25 + k * 9.0));
    let fall = smoothstep(ridge + 0.03, ridge, p.y) * exp(-(ridge - p.y) * 5.0);
    out += mix(told.first.rgb, told.second.rgb, clamp(k * 0.5 + (ridge - p.y) * 1.6, 0.0, 1.0)) * fall * rays * 0.75;
  }
  return out;
}
@fragment fn scene_aurora(s: Spot) -> @location(0) vec4f { return vec4f(aurora(s.uv, told.clock.x), 1.0); }

//@ scene_dusk: told cloud
fn dusk(p: vec2f, t: f32, wide: f32) -> vec3f {
  var c = mix(vec3f(0.13, 0.08, 0.27), vec3f(0.98, 0.52, 0.34), pow(p.y, 1.5));
  c = mix(c, vec3f(1.0, 0.78, 0.5), smoothstep(0.45, 0.8, p.y) * 0.7);
  let sun = length((p - vec2f(0.72, 0.62)) * vec2f(wide, 1.0));
  c += vec3f(1.0, 0.7, 0.4) * (smoothstep(0.1, 0.092, sun) * 0.6 + exp(-sun * 4.5) * 0.4);
  for (var i = 0; i < 3; i++) {
    let k = f32(i);
    let hill = 0.7 + k * 0.09 - 0.11 * cloud(vec2f(p.x * (2.0 + k) + k * 5.0 + t * 0.004 * (k + 1.0), k));
    c = mix(c, mix(vec3f(0.55, 0.27, 0.36), vec3f(0.09, 0.06, 0.15), (k + 1.0) / 3.0), smoothstep(hill, hill + 0.006, p.y));
  }
  return c;
}
@fragment fn scene_dusk(s: Spot) -> @location(0) vec4f { return vec4f(dusk(s.uv, told.clock.x, told.canvas.x * told.canvas.w), 1.0); }

//@ scene_grid: told
fn grid(p: vec2f, t: f32, wide: f32) -> vec3f {
  let sky = p.y < 0.55;
  if (sky) {
    var c = mix(vec3f(0.03, 0.01, 0.1), told.second.rgb * 0.45, pow(p.y / 0.55, 2.5));
    let q = (p - vec2f(0.5, 0.42)) * vec2f(wide, 1.0); let sun = length(q);
    let cuts = step(0.35, fract(q.y * 26.0 - t * 0.1)) + step(q.y, -0.02);
    c = mix(c, mix(vec3f(1.0, 0.85, 0.35), told.second.rgb, clamp(q.y * 3.2 + 0.5, 0.0, 1.0)), smoothstep(0.2, 0.196, sun) * min(cuts, 1.0));
    return c + told.second.rgb * exp(-sun * 6.0) * 0.35;
  }
  let depth = 0.12 / (p.y - 0.55 + 0.004);
  let q = vec2f((p.x - 0.5) * wide * depth * 5.0, depth * 2.6 + t * 0.6);
  let w = vec2f(0.035, 0.035) * max(depth, 0.6);
  let l = abs(fract(q) - 0.5); let line = max(smoothstep(0.5 - w.x, 0.5, l.x), smoothstep(0.5 - w.y, 0.5, l.y));
  return vec3f(0.02, 0.005, 0.06) + told.first.rgb * line * exp(-depth * 0.35) + told.second.rgb * exp(-(p.y - 0.55) * 14.0) * 0.4;
}
@fragment fn scene_grid(s: Spot) -> @location(0) vec4f { return vec4f(grid(s.uv, told.clock.x, told.canvas.x * told.canvas.w), 1.0); }

//@ scene_stars: told cloud
fn stars(p: vec2f, t: f32, wide: f32) -> vec3f {
  let q = p * vec2f(wide, 1.0);
  let gas = cloud(q * 2.2 + vec2f(t * 0.008, 0.0)); let veil = cloud(q * 3.1 - vec2f(0.0, t * 0.006) + 11.0);
  var c = vec3f(0.01, 0.012, 0.04) + told.first.rgb * pow(gas, 3.0) * 1.3 + told.second.rgb * pow(veil, 3.2) * 1.3;
  for (var i = 0; i < 2; i++) {
    let s = 40.0 + f32(i) * 50.0; let g = q * s; let id = floor(g); let r = hash2(id + f32(i) * 90.0);
    let d = length(fract(g) - 0.2 - r * 0.6);
    c += vec3f(0.9, 0.95, 1.0) * smoothstep(0.09, 0.0, d) * step(0.86, hash(id * 1.7)) * (0.65 + 0.35 * sin(t * (0.6 + r.x * 1.5) + r.y * 6.3));
  }
  return c;
}
@fragment fn scene_stars(s: Spot) -> @location(0) vec4f { return vec4f(stars(s.uv, told.clock.x, told.canvas.x * told.canvas.w), 1.0); }

//@ scene_softbox: told
fn softbox(p: vec2f, t: f32, wide: f32) -> vec3f {
  let q = p * vec2f(wide, 1.0);
  let a = exp(-length(q - vec2f(0.35 + 0.05 * sin(t * 0.11), 0.25)) * 1.7); let b = exp(-length(q - vec2f(wide - 0.3, 0.85)) * 2.0);
  let base = mix(vec3f(0.16, 0.18, 0.23), vec3f(0.07, 0.08, 0.11), p.y);
  return base + mix(told.first.rgb, vec3f(1.0), 0.45) * a * 0.42 + told.second.rgb * b * 0.28;
}
@fragment fn scene_softbox(s: Spot) -> @location(0) vec4f { return vec4f(softbox(s.uv, told.clock.x, told.canvas.x * told.canvas.w), 1.0); }

//@ scene_waves: told
fn waves(p: vec2f, t: f32, wide: f32) -> vec3f {
  var c = mix(told.second.rgb * 0.16, vec3f(0.02, 0.025, 0.06), p.y);
  for (var i = 0; i < 9; i++) {
    let k = f32(i) / 8.0;
    let y = 0.3 + k * 0.5 + 0.09 * sin(p.x * (2.2 + k) * wide * 0.7 + t * (0.16 + k * 0.07) + k * 5.0) + 0.05 * sin(p.x * 5.1 - t * 0.12 + k * 8.0);
    let d = abs(p.y - y);
    c += mix(told.first.rgb, told.second.rgb, k) * (0.0016 / (d + 0.0022) * 0.36 + smoothstep(0.12, 0.0, p.y - y) * step(y, p.y) * 0.05);
  }
  return c;
}
@fragment fn scene_waves(s: Spot) -> @location(0) vec4f { return vec4f(waves(s.uv, told.clock.x, told.canvas.x * told.canvas.w), 1.0); }

//@ scene_city: told noise
fn city(p: vec2f, t: f32, wide: f32) -> vec3f {
  let q = p * vec2f(wide, 1.0);
  // Water on the glass bends what is behind it.
  let g = q * vec2f(9.0, 5.0) + vec2f(0.0, -t * 0.12); let id = floor(g); let r = hash2(id); let f = fract(g) - 0.5 - (r - 0.5) * 0.5;
  let drop = smoothstep(0.16 * r.x + 0.05, 0.0, length(f * vec2f(1.0, 0.8)));
  let b = q + f * drop * 0.35;
  var c = mix(vec3f(0.03, 0.04, 0.09), vec3f(0.09, 0.07, 0.13), p.y);
  for (var l = 0; l < 3; l++) {
    let s = 4.0 + f32(l) * 2.5; let h = b * s + f32(l) * 7.3; let k = floor(h); let z = hash2(k + f32(l) * 40.0);
    let d = length(fract(h) - 0.5 - (z - 0.5) * 0.4); let on = step(0.45, hash(k * 1.3 + 5.0)) * smoothstep(0.12, 0.5, b.y);
    let hue = mix(mix(vec3f(1.0, 0.65, 0.3), told.first.rgb, step(0.45, z.x)), told.second.rgb, step(0.75, z.x));
    c += hue * smoothstep(0.34, 0.27, d) * on * (0.17 + 0.05 * sin(t * 0.4 + z.y * 6.0)) * (0.8 + smoothstep(0.2, 0.34, d) * 0.7);
  }
  return c + drop * 0.05;
}
@fragment fn scene_city(s: Spot) -> @location(0) vec4f { return vec4f(city(s.uv, told.clock.x, told.canvas.x * told.canvas.w), 1.0); }

//@ scene_green: told
@fragment fn scene_green(s: Spot) -> @location(0) vec4f { return vec4f(0.0, 0.694, 0.251, 1.0); }

//@ scene_colours: told
@fragment fn scene_colours(s: Spot) -> @location(0) vec4f {
  return vec4f(mix(told.first.rgb, told.second.rgb, clamp(s.uv.x * 0.5 + s.uv.y * 0.5, 0.0, 1.0)), 1.0);
}

//@ air: told noise
// What falls or rises: snow, embers, rain or bubbles, behind the person or in front.
fn weather(p: vec2f) -> vec3f {
  let kind = KIND; let near = NEAR;
  let t = told.clock.x; let wide = told.canvas.x * told.canvas.w; var out = vec3f(0.0);
  for (var l = 0; l < 3; l++) {
    let k = f32(l) + select(0.0, 3.0, near); let s = select(16.0 - k * 2.5, 7.0 - f32(l) * 1.3, near);
    var q = p * vec2f(wide, 1.0) * s; var tint = vec3f(1.0); var stretch = vec2f(1.0); var size = 0.1;
    if (kind == 1) { q += vec2f(sin(t * 0.5 + k + q.y * 0.5) * 0.35, -t * (0.9 + k * 0.12)); }
    if (kind == 2) { q += vec2f(sin(t * 0.9 + k * 2.0 + q.y * 0.8) * 0.4, t * (0.8 + k * 0.15)); size = 0.055; }
    if (kind == 3) { q = q * vec2f(3.0, 0.55) + vec2f(0.0, -t * (5.0 + k)); stretch = vec2f(1.0, 0.09); size = 0.05; tint = vec3f(0.7, 0.8, 1.0) * 0.6; }
    if (kind == 4) { q += vec2f(sin(t * 0.3 + k * 1.7) * 0.6, t * (0.25 + k * 0.05)); size = 0.3; }
    let id = floor(q); let r = hash2(id + k * 31.0); let f = (fract(q) - 0.5 - (r - 0.5) * 0.55) * stretch; let d = length(f);
    let here = step(1.0 - told.air.y * 0.75, hash(id * 1.31 + k * 7.0)); let big = size * (0.5 + r.x * 0.8);
    if (kind == 2) { tint = mix(vec3f(1.0, 0.45, 0.12), vec3f(1.0, 0.8, 0.35), r.y) * (0.6 + 0.4 * sin(t * 5.0 + r.x * 40.0)); }
    if (kind == 4) { out += mix(told.first.rgb, told.second.rgb, r.y) * here * smoothstep(big, big * 0.82, d) * (0.13 + 0.25 * smoothstep(big * 0.6, big, d)); }
    else { out += tint * here * smoothstep(big, big * select(0.25, 0.0, near), d) * select(0.8, 0.55, near); }
  }
  return out;
}
@fragment fn air(s: Spot) -> @location(0) vec4f { return vec4f(weather(s.uv), 1.0); }

//@ place: told
fn to_source(p: vec2f) -> vec2f {
  let q = vec2f(select(p.x, 1.0 - p.x, told.colour.w > 0.5), p.y);
  return told.view.xy + (q * 2.0 - 1.0) * told.view.zw;
}
fn box_edge(p: vec2f, half1: vec2f, r: f32) -> f32 { let q = abs(p) - half1 + r; return length(max(q, vec2f(0.0))) + min(max(q.x, q.y), 0.0) - r; }

/// Past the edge the picture goes on backwards, as in a mirror. Blurred, that passes for more of the room.
fn folded(s: vec2f) -> vec2f { return vec2f(1.0 - abs(1.0 - abs(s.x)), s.y); }

/// 1 inside the picture, and 0 at the sides, where something else takes over.
fn within(s: vec2f) -> f32 {
  if (told.edge.z < 0.5) { return 1.0; }
  return smoothstep(0.0, 0.075, 0.5 - abs(s.x - 0.5));
}

/// Where the camera's picture goes on the canvas. The rounded card is a little smaller.
fn inner(uv: vec2f) -> vec2f {
  if (i32(told.frame.x) != 1) { return uv; }
  return (uv - 0.5) / vec2f(1.0 - 0.14 / (told.canvas.x * told.canvas.w), 0.86) + 0.5;
}

//@ compose: place
// Person, light, edge and backdrop. t0: upright, t1: matte, t2: the backdrop, t3: what falls behind the person.
fn skin(c: vec3f) -> f32 {
  let y = bright(c); let cb = (c.b - y) * 0.54; let cr = (c.r - y) * 0.64;
  let d = vec2f((cb + 0.08) / 0.09, (cr - 0.1) / 0.09);
  return exp(-dot(d, d) * 0.7) * smoothstep(0.08, 0.25, y);
}

fn retouch(s: vec2f, c: vec3f) -> vec3f {
  let o = told.source.zw; var out = c;
  if (told.light.z > 0.01) {
    var sum = c; var total = 1.0;
    for (var i = 1; i < 21; i++) {
      let a = f32(i) * 2.39996; let r = sqrt(f32(i) / 20.0) * 9.0 * told.source.y / 1080.0;
      let n = look(t0, s + vec2f(cos(a), sin(a)) * r * o).rgb; let d = n - c;
      let w = exp(-dot(d, d) * 140.0); sum += n * w; total += w;
    }
    // Some of the fine grain stays, so a face doesn't turn into wax.
    let smooth1 = sum / total; out = mix(c, smooth1 + (c - smooth1) * 0.22, told.light.z * skin(c));
  }
  if (told.light.w > 0.01) {
    let n = look(t0, s + vec2f(o.x, 0.0)).rgb + look(t0, s - vec2f(o.x, 0.0)).rgb + look(t0, s + vec2f(0.0, o.y)).rgb + look(t0, s - vec2f(0.0, o.y)).rgb;
    let d = c - n * 0.25; out += clamp(d * told.light.w * 1.6, vec3f(-0.12), vec3f(0.12));
  }
  return out;
}

fn tone(c0: vec3f) -> vec3f {
  var c = max(c0, vec3f(0.0)) * exp2(told.tone.x * 1.2 + told.edge.w * 0.6);
  c *= vec3f(1.0 + told.tone.w * 0.16, 1.0 + told.tone.w * 0.02, 1.0 - told.tone.w * 0.16);
  c = c / (1.0 + max(c - 0.85, vec3f(0.0)) * 0.9);
  let k = told.tone.y; c = mix(vec3f(0.46), c, 1.0 + k * 0.55);
  return mix(vec3f(bright(c)), c, 1.0 + told.tone.z);
}

/// The blurred room. Beside the picture it gets softer the further out, or one would see that it is only a mirror.
fn room(s: vec2f) -> vec3f {
  let out = abs(s.x - 0.5) - 0.44;
  if (told.edge.z < 0.5 || out < 0.0) { return look(t2, s).rgb; }
  let r = min(out * 0.7, 0.2) * vec2f(told.source.y * told.source.z, 1.0);
  // A small canvas is one drawn without a graphics card, or a small picture. There fewer looks are enough.
  let many = select(20, 8, told.canvas.y < 400.0);
  var sum = vec3f(0.0);
  for (var i = 0; i < many; i++) {
    let a = f32(i) * 2.39996;
    sum += look(t2, folded(s + vec2f(cos(a), sin(a)) * sqrt((f32(i) + 0.5) / f32(many)) * r)).rgb;
  }
  return sum / f32(many);
}

fn backdrop(p: vec2f, s: vec2f) -> vec3f {
  let kind = i32(told.back.x);
  if (kind == 1) { return room(s); }
  if (kind == 3) { return look(t2, p).rgb; }
  // An own picture fills the canvas and keeps its shape.
  let k = told.back.w * told.canvas.y * told.canvas.z;
  let scale = select(vec2f(1.0, k), vec2f(1.0 / k, 1.0), k > 1.0);
  return look(t2, (p - 0.5) * scale + 0.5).rgb;
}

fn outline(s: vec2f, r: f32) -> f32 {
  let shape = vec2f(told.source.y * told.source.z, 1.0); var sum = 0.0;
  for (var i = 0; i < 16; i++) { let a = f32(i) * 0.392699; sum += look(t1, s + vec2f(cos(a), sin(a)) * r * shape).r; }
  return sum / 16.0;
}

// The transparency carries how much of a place comes from the camera. What a style draws along its lines needs that.
@fragment fn compose(sp: Spot) -> @location(0) vec4f {
  let p = inner(sp.uv); let s = to_source(p); let t = told.clock.x;
  let raw = look(t0, s).rgb; let cut = told.clock.z > 0.5; let changed = cut && told.back.x > 0.5; let own = within(s);
  var m = own; if (cut) { m *= look(t1, s).r; }
  var back = raw;
  if (told.edge.z > 0.5 && !changed) {
    // The room gets blurred slowly towards the sides, so no line shows where the picture ends.
    let near = smoothstep(0.02, 0.3, 0.5 - abs(s.x - 0.5));
    back = mix(room(s), raw, near);
  }
  if (changed) { back = backdrop(p, s); }
  if (told.back.x < 1.5) { back = tone(back); }
  var person = tone(retouch(s, raw));
  if (told.head.w > 0.0 && told.light.x > 0.01) {
    let reach = (s - told.head.xy - vec2f(told.light.y * told.head.z * 1.3, -told.head.z * 0.35)) * vec2f(told.source.x * told.source.w, 1.0);
    let lit = exp(-dot(reach, reach) / max(told.head.z * told.head.z * 5.0, 0.01)) * told.light.x * told.head.w;
    person = 1.0 - (1.0 - min(person, vec3f(1.0))) * (1.0 - person * lit * vec3f(0.62, 0.56, 0.48));
    if (!changed) { back = mix(back, back * (1.0 - told.light.x * 0.18), told.head.w); }
  }
  if (cut) {
    let flow = mix(told.first.rgb, told.second.rgb, 0.5 + 0.5 * sin(p.y * 5.0 + p.x * 3.0 - t * 1.4)); let size = told.edge.y;
    //! glow
    let near = outline(s, 0.012) * 0.55 + outline(s, 0.032) * 0.3 + outline(s, 0.06) * 0.22;
    back += flow * near * size * 1.25;
    person += flow * (1.0 - outline(s, 0.018)) * size * 0.7;
    //! line
    back = mix(back, flow, smoothstep(0.12, 0.35, outline(s, 0.004 + size * 0.006)));
    //! sticker
    let line = smoothstep(0.1, 0.22, outline(s, 0.006 + size * 0.009)); let shade = outline(s - vec2f(0.008, 0.012), 0.02);
    back = mix(back * (1.0 - shade * 0.55), vec3f(1.0), line);
    //! end
  }
  back += look(t3, p).rgb;
  let out = clamp(mix(back, person, m), vec3f(0.0), vec3f(1.0));
  return vec4f(out, select(own, m, changed && told.back.x > 1.5));
}

//@ away: told
// The card for a break. t0: a scene, t1: what falls.
@fragment fn away(s: Spot) -> @location(0) vec4f { return vec4f(look(t0, s.uv).rgb * 0.72 + look(t1, s.uv).rgb * 0.5, 1.0); }

//@ style_film: place
// Styles. t0: upright, t1: the picture so far, with how much of each place comes from the camera.
@fragment fn style_film(sp: Spot) -> @location(0) vec4f {
  let p = inner(sp.uv); let s = to_source(p); let t = told.clock.x;
  let was = look(t1, sp.uv); let c0 = was.rgb; let own = was.a; let y = bright(c0); var c = c0;
  c = pow(max(c0, vec3f(0.0)), vec3f(0.94, 1.0, 1.08));
  c = mix(c, c * c * (3.0 - 2.0 * c), 0.45);
  c += vec3f(-0.02, 0.012, 0.035) * (1.0 - y) + vec3f(0.045, 0.018, -0.035) * y;
  c = 0.035 + c * 0.95;
  return vec4f(clamp(mix(c0, c, told.style.y), vec3f(0.0), vec3f(1.0)), 1.0);
}

//@ style_noir: place
@fragment fn style_noir(sp: Spot) -> @location(0) vec4f {
  let p = inner(sp.uv); let s = to_source(p); let t = told.clock.x;
  let was = look(t1, sp.uv); let c0 = was.rgb; let own = was.a; let y = bright(c0); var c = c0;
  let k = clamp((y - 0.06) * 1.18, 0.0, 1.0);
  c = vec3f(mix(k, k * k * (3.0 - 2.0 * k), 0.8));
  return vec4f(clamp(mix(c0, c, told.style.y), vec3f(0.0), vec3f(1.0)), 1.0);
}

//@ style_neon: place
@fragment fn style_neon(sp: Spot) -> @location(0) vec4f {
  let p = inner(sp.uv); let s = to_source(p); let t = told.clock.x;
  let was = look(t1, sp.uv); let c0 = was.rgb; let own = was.a; let y = bright(c0); var c = c0;
  let side = smoothstep(0.15, 0.85, p.x + (y - 0.5) * 0.25);
  let lit = mix(told.first.rgb, told.second.rgb, side);
  c = mix(vec3f(0.02, 0.01, 0.06), lit, smoothstep(0.02, 0.62, y));
  c = mix(c, vec3f(1.0), smoothstep(0.62, 1.0, y) * 0.85);
  c = mix(c, c0, 0.22);
  return vec4f(clamp(mix(c0, c, told.style.y), vec3f(0.0), vec3f(1.0)), 1.0);
}

//@ style_dream: place
@fragment fn style_dream(sp: Spot) -> @location(0) vec4f {
  let p = inner(sp.uv); let s = to_source(p); let t = told.clock.x;
  let was = look(t1, sp.uv); let c0 = was.rgb; let own = was.a; let y = bright(c0); var c = c0;
  var g = vec3f(0.0);
  for (var i = 1; i < 17; i++) { let a = f32(i) * 2.39996; let r = sqrt(f32(i) / 16.0) * 0.035; let n = look(t0, s + vec2f(cos(a) * told.source.y * told.source.z, sin(a)) * r).rgb; g += n * n; } g = g / 16.0 * own;
  c = 1.0 - (1.0 - c0) * (1.0 - g * 0.7);
  c = mix(c, vec3f(1.0, 0.86, 0.9) * bright(c), 0.18);
  return vec4f(clamp(mix(c0, c, told.style.y), vec3f(0.0), vec3f(1.0)), 1.0);
}

//@ style_hologram: place
@fragment fn style_hologram(sp: Spot) -> @location(0) vec4f {
  let p = inner(sp.uv); let s = to_source(p); let t = told.clock.x;
  let was = look(t1, sp.uv); let c0 = was.rgb; let own = was.a; let y = bright(c0); var c = c0;
  let line = 0.78 + 0.22 * sin(p.y * told.canvas.y * 1.05);
  let roll = smoothstep(0.03, 0.0, abs(fract(p.y - t * 0.13) - 0.5));
  let k = pow(y, 0.85);
  c = told.first.rgb * k * 1.25 * line + vec3f(1.0) * pow(k, 5.0) * 0.6 + told.first.rgb * roll * 0.22;
  c *= 0.95 + 0.05 * sin(t * 31.0);
  return vec4f(clamp(mix(c0, c, told.style.y), vec3f(0.0), vec3f(1.0)), 1.0);
}

//@ style_comic: place
@fragment fn style_comic(sp: Spot) -> @location(0) vec4f {
  let p = inner(sp.uv); let s = to_source(p); let t = told.clock.x;
  let was = look(t1, sp.uv); let c0 = was.rgb; let own = was.a; let y = bright(c0); var c = c0;
  let o = told.source.zw * 1.6;
  let gx = bright(look(t0, s + vec2f(o.x, 0.0)).rgb) - bright(look(t0, s - vec2f(o.x, 0.0)).rgb);
  let gy = bright(look(t0, s + vec2f(0.0, o.y)).rgb) - bright(look(t0, s - vec2f(0.0, o.y)).rgb);
  let ink = smoothstep(0.1, 0.3, length(vec2f(gx, gy)) * 1.5) * own;
  let step1 = floor(y * 5.0 + 0.5) / 5.0;
  c = c0 / max(y, 0.04) * mix(step1, y, 0.2);
  c = mix(vec3f(bright(c)), c, 1.55);
  let dot1 = length(fract(p * told.canvas.xy / 7.0) - 0.5);
  c *= mix(1.0, smoothstep(0.1, 0.45, dot1 + y * 0.9), 0.3);
  c = mix(c, vec3f(0.04, 0.03, 0.08), ink);
  return vec4f(clamp(mix(c0, c, told.style.y), vec3f(0.0), vec3f(1.0)), 1.0);
}

//@ style_heat: place
@fragment fn style_heat(sp: Spot) -> @location(0) vec4f {
  let p = inner(sp.uv); let s = to_source(p); let t = told.clock.x;
  let was = look(t1, sp.uv); let c0 = was.rgb; let own = was.a; let y = bright(c0); var c = c0;
  let k = clamp(y * 1.12, 0.0, 1.0);
  c = clamp(vec3f(k * 3.0 - 0.75, sin(k * 3.1416) * 1.05 * smoothstep(0.25, 0.9, k) + smoothstep(0.75, 1.0, k), sin(k * 6.2832) * 0.75 * step(k, 0.5) + smoothstep(0.82, 1.0, k)), vec3f(0.0), vec3f(1.0));
  return vec4f(clamp(mix(c0, c, told.style.y), vec3f(0.0), vec3f(1.0)), 1.0);
}

//@ style_glitch: place noise
@fragment fn style_glitch(sp: Spot) -> @location(0) vec4f {
  let p = inner(sp.uv); let s = to_source(p); let t = told.clock.x;
  let was = look(t1, sp.uv); let c0 = was.rgb; let own = was.a; let y = bright(c0); var c = c0;
  let beat = step(0.72, noise(vec2f(t * 2.3, 1.0)));
  let band = floor(p.y * 26.0);
  let shift = (hash(vec2f(band, floor(t * 11.0))) - 0.5) * 0.09 * beat * step(0.6, hash(vec2f(band, floor(t * 7.0) + 3.0))) + 0.0028;
  c = mix(c0, vec3f(look(t0, s + vec2f(shift, 0.0)).r, c0.g, look(t0, s - vec2f(shift, 0.0)).b), own);
  c = mix(c, c * (0.88 + 0.12 * sin(p.y * told.canvas.y * 2.0)), 0.8) + (hash(p * 900.0 + t) - 0.5) * 0.07;
  return vec4f(clamp(mix(c0, c, told.style.y), vec3f(0.0), vec3f(1.0)), 1.0);
}

//@ finish: place noise
// Frame, dark corners, grain, words and the change of scene. t0: the picture so far, t1: a scene, t2: what falls in front, t3: words, t4: the scene before.
@fragment fn finish(sp: Spot) -> @location(0) vec4f {
  let wide = told.canvas.x * told.canvas.w; let kind = i32(told.frame.x); let t = told.clock.x;
  let p = inner(sp.uv); let q = (sp.uv - 0.5) * vec2f(wide, 1.0);
  var out = look(t0, sp.uv).rgb + look(t2, p).rgb;
  let corner = (p - 0.5) * vec2f(1.1, 1.25); out *= 1.0 - told.style.z * smoothstep(0.12, 0.62, dot(corner, corner)) * 0.85;
  if (kind == 1 || kind == 2) {
    var hole = length(q) - 0.42;
    if (kind == 1) { hole = box_edge(q, vec2f(wide * 0.5 - 0.07, 0.43), 0.06); }
    let around = look(t1, sp.uv).rgb; let soft = told.canvas.w * 1.2; let shade = exp(-max(hole, 0.0) * 22.0) * 0.45;
    out = mix(out, around * (1.0 - shade), smoothstep(-soft, soft, hole));
    out += mix(told.first.rgb, told.second.rgb, sp.uv.x) * smoothstep(0.0045, 0.0015, abs(hole));
  }
  if (kind == 3) {
    let d = -box_edge(q, vec2f(wide * 0.5 - 0.02, 0.48), 0.035); let run = 0.72 + 0.28 * sin(atan2(q.y, q.x) * 2.0 - t * 1.2);
    let lit = mix(told.first.rgb, told.second.rgb, sp.uv.x); out += lit * run * (smoothstep(0.004, 0.001, abs(d)) + exp(-abs(d) * 55.0) * 0.45);
  }
  if (kind == 4) { let bar = (1.0 - wide / 2.39) * 0.5; out *= smoothstep(0.0, 0.001, sp.uv.y - bar) * smoothstep(0.0, 0.001, 1.0 - bar - sp.uv.y); }
  out += (hash(sp.uv * told.canvas.xy + fract(t) * 311.0) - 0.5) * told.style.w * 0.16;
  let over = look(t3, sp.uv); out = out * (1.0 - over.a) + over.rgb;
  // A change of scene sweeps across with a thin line of light.
  if (told.clock.y < 1.0) {
    let f = told.clock.y; let e = f * f * (3.0 - 2.0 * f) * 1.3 - 0.15; let along = sp.uv.x + (sp.uv.y - 0.5) * 0.18;
    out = mix(look(t4, sp.uv).rgb, out, smoothstep(e + 0.05, e - 0.05, along));
    out += mix(told.first.rgb, told.second.rgb, sp.uv.y) * exp(-abs(along - e) * 60.0) * 0.8 * (1.0 - f);
  }
  return vec4f(clamp(out, vec3f(0.0), vec3f(1.0)), 1.0);
}

//@ fly: told
// Things that fly by: hearts, confetti and so on.
struct Flying { place: vec4f, tint: vec4f }; // x, y, size, angle; then colour and kind, where a fraction of the kind is how faint it is
@group(1) @binding(0) var<uniform> flying: array<Flying, 64>;
struct Bit { @builtin(position) at: vec4f, @location(0) uv: vec2f, @location(1) @interpolate(flat) which: u32 };

@vertex fn fly(@builtin(vertex_index) v: u32, @builtin(instance_index) i: u32) -> Bit {
  let corner = vec2f(f32(v & 1u), f32(v >> 1u)) * 2.0 - 1.0; let f = flying[i];
  let c = cos(f.place.w); let s = sin(f.place.w); let turned = vec2f(corner.x * c - corner.y * s, corner.x * s + corner.y * c) * f.place.z;
  let p = f.place.xy + turned * vec2f(told.canvas.y * told.canvas.z, 1.0);
  return Bit(vec4f(p.x * 2.0 - 1.0, 1.0 - p.y * 2.0, 0.0, 1.0), corner, i);
}

fn heart(p0: vec2f) -> f32 {
  let p = vec2f(abs(p0.x), -p0.y + 0.55) * vec2f(1.05, 1.0) / 1.15;
  if (p.x + p.y > 1.0) { let d = p - vec2f(0.25, 0.75); return length(d) - 0.35355; }
  let a = p - vec2f(0.0, 1.0); let b = p - 0.5 * max(p.x + p.y, 0.0);
  return sqrt(min(dot(a, a), dot(b, b))) * sign(p.x - p.y);
}
fn star(p0: vec2f) -> f32 {
  let a = atan2(p0.x, -p0.y); let r = length(p0); let k = 1.2566; let m = abs(fract(a / k + 0.5) - 0.5) * k;
  return r * cos(m) + r * sin(m) * 1.15 - 0.62;
}

@fragment fn bit(b: Bit) -> @location(0) vec4f {
  let f = flying[b.which]; let kind = i32(floor(f.tint.w)); let clear = 1.0 - fract(f.tint.w); var d = 1.0; var c = f.tint.rgb;
  if (kind == 1) { d = heart(b.uv); c *= 1.15 - 0.35 * length(b.uv - vec2f(-0.3, -0.35)); c += smoothstep(0.2, 0.0, length(b.uv - vec2f(-0.34, -0.3))) * 0.45; }
  if (kind == 2) { d = max(abs(b.uv.x) - 0.75, abs(b.uv.y) - 0.42); }
  if (kind == 3) { d = star(b.uv); c += smoothstep(0.5, 0.0, length(b.uv)) * 0.3; }
  if (kind == 4) { let r = length(b.uv); return vec4f(c, 1.0) * exp(-r * r * 7.0) * clear; }
  let a = smoothstep(0.04, -0.04, d) * clear; return vec4f(clamp(c, vec3f(0.0), vec3f(1.0)) * a, a);
}

//@ plane_light: told
// The way out: the layout that every camera program understands. t0: finished picture.
@fragment fn plane_light(s: Spot) -> @location(0) vec4f {
  let c = look(t0, s.uv).rgb; return vec4f((16.0 + 219.0 * bright(c)) / 255.0, 0.0, 0.0, 1.0);
}

//@ plane_tint: told
@fragment fn plane_tint(s: Spot) -> @location(0) vec4f {
  let c = look(t0, s.uv).rgb; let y = bright(c);
  return vec4f((128.0 + 224.0 * (c.b - y) / 1.8556) / 255.0, (128.0 + 224.0 * (c.r - y) / 1.5748) / 255.0, 0.0, 1.0);
}

//@ plain: told
@fragment fn plain(s: Spot) -> @location(0) vec4f { return look(t0, s.uv); }
