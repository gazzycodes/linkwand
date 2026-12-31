// The light between PC and phone: drawn when something happens, still otherwise.
'use strict';

let drawn = null,
  beams = [],
  raf = 0,
  lastBeam = 0;
const css = n => getComputedStyle(document.documentElement).getPropertyValue(n).trim();
const stand = () => {
  const p = phone();
  return [p?.on, S.settings.theme, S.paused, p?.battery?.level].join();
};
function scene() {
  drawn = stand();
  frame(performance.now(), true);
}
function burst(out = false, n = 14) {
  if (S?.settings.motion === 'off') return;
  for (let i = 0; i < n; i++) beams.push({ t: performance.now() + i * 45, d: 900, y: Math.random() - 0.5, out });
  tick();
}
function pulse() {
  const n = performance.now();
  if (S.settings.motion === 'off' || n - lastBeam < 180) return;
  const m = S.moves.find(m => m.state === 'go');
  if (!m) return;
  lastBeam = n;
  for (let i = 0; i < 6; i++) beams.push({ t: n + i * 80, d: 1000, y: Math.random() - 0.5, out: m.out });
  tick();
}
function tick() {
  if (!raf && $('#link') && !document.hidden)
    raf = requestAnimationFrame(t => {
      raf = 0;
      frame(t);
      if (beams.length) tick();
    });
}
function frame(t) {
  const c = $('#link');
  if (!c || !S) {
    beams = [];
    return;
  }
  const r = c.getBoundingClientRect(),
    k = devicePixelRatio || 1;
  if (c.width !== Math.round(r.width * k)) {
    c.width = Math.round(r.width * k);
    c.height = Math.round(r.height * k);
  }
  const g = c.getContext('2d'),
    W = r.width,
    H = r.height;
  g.setTransform(k, 0, 0, k, 0, 0);
  g.clearRect(0, 0, W, H);
  const a = css('--a'),
    b = css('--b'),
    line = css('--line'),
    dim = css('--faint'),
    on = phone()?.on && !S.paused;
  const cy = H * 0.41,
    pw = 150,
    ph = 92,
    px = W * 0.24 - pw / 2,
    fw = 50,
    fh = 100,
    fx = W * 0.76 - fw / 2;
  const x0 = px + pw + 6,
    x1 = fx - 6;
  const glow = g.createRadialGradient(W / 2, cy, 0, W / 2, cy, W * 0.5);
  glow.addColorStop(0, on ? b + '33' : line + '44');
  glow.addColorStop(1, 'transparent');
  g.fillStyle = glow;
  g.fillRect(0, 0, W, H);
  const rr = (x, y, w, h, q) => {
    g.beginPath();
    g.roundRect(x, y, w, h, q);
  };
  const wave = (y, x) => cy + Math.sin(((x - x0) / (x1 - x0)) * Math.PI) * y * 62;
  for (let i = -3; i <= 3; i++) {
    g.beginPath();
    for (let x = x0; x <= x1; x += 8) g.lineTo(x, wave(i / 6, x));
    const l = g.createLinearGradient(x0, 0, x1, 0);
    l.addColorStop(0, on ? a : dim);
    l.addColorStop(1, on ? b : dim);
    g.strokeStyle = l;
    g.globalAlpha = on ? 0.3 - Math.abs(i) * 0.05 : 0.14;
    g.lineWidth = 1.4;
    if (!on) g.setLineDash([3, 7]);
    g.stroke();
    g.setLineDash([]);
  }
  g.globalAlpha = 1;
  beams = beams.filter(q => t < q.t + q.d);
  g.globalCompositeOperation = S.settings.theme === 'paper' ? 'source-over' : 'lighter';
  for (const q of beams) {
    const f = (t - q.t) / q.d;
    if (f < 0) continue;
    const e = f < 0.5 ? 2 * f * f : 1 - (2 - 2 * f) ** 2 / 2,
      dir = q.out ? 1 : -1,
      x = q.out ? x0 + (x1 - x0) * e : x1 - (x1 - x0) * e;
    for (let j = 0; j < 12; j++) {
      const X = x - dir * j * 6;
      if (X < x0 || X > x1) continue;
      g.globalAlpha = (1 - j / 12) * Math.sin(f * Math.PI);
      g.fillStyle = j < 2 ? a : b;
      g.beginPath();
      g.arc(X, wave(q.y, X), 3.4 - j * 0.22, 0, 7);
      g.fill();
    }
  }
  g.globalAlpha = 1;
  g.globalCompositeOperation = 'source-over';
  g.lineWidth = 2;
  const body = (x, y, w, h, q) => {
    rr(x, y, w, h, q);
    g.fillStyle = css('--bg2');
    g.fill();
    const l = g.createLinearGradient(x, y, x + w, y + h);
    l.addColorStop(0, on ? a : dim);
    l.addColorStop(1, on ? b : dim);
    g.strokeStyle = l;
    g.stroke();
  };
  body(px, cy - ph / 2 - 6, pw, ph, 10);
  g.beginPath();
  g.moveTo(px + pw / 2, cy + ph / 2 - 5);
  g.lineTo(px + pw / 2, cy + ph / 2 + 10);
  g.moveTo(px + pw / 2 - 26, cy + ph / 2 + 11);
  g.lineTo(px + pw / 2 + 26, cy + ph / 2 + 11);
  g.stroke();
  body(fx, cy - fh / 2, fw, fh, 12);
  g.fillStyle = css('--dim');
  g.font = '600 13px "Segoe UI",system-ui';
  g.textAlign = 'center';
  const fit = (s, w) => {
    while (g.measureText(s).width > w && s.length > 4) s = s.slice(0, -2).trimEnd() + '…';
    return s;
  };
  g.fillText(fit(S.name, pw - 20), px + pw / 2, cy);
  if (phone()?.battery?.level != null && on) g.fillText(phone().battery.level + '%', fx + fw / 2, cy + 5);
}
addEventListener('resize', () => page === 'home' && scene());
// "Just now" doesn't stay true, also when nothing else happens.
setInterval(() => {
  if (S && !document.hidden) {
    if (page === 'home' || page === 'moves') drawMoves();
    else if (page === 'copies') paint();
  }
}, 15000);
