// What every page uses: small helpers, the line to the engine, what the app knows now, short messages and sheets.
'use strict';

const $ = (s, r = document) => r.querySelector(s);
const E = h => {
  const t = document.createElement('template');
  t.innerHTML = h.trim();
  return t.content.firstElementChild;
};
const esc = s =>
  String(s ?? '').replace(
    /[&<>"']/g,
    c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c],
  );
const I = n => `<svg class="i" viewBox="0 0 24 24" aria-hidden="true">${ICON[n] || ''}</svg>`;
const size = b =>
  b < 1000
    ? `${b} B`
    : b < 1e6
      ? `${(b / 1e3).toFixed(0)} KB`
      : b < 1e9
        ? `${(b / 1e6).toFixed(b < 1e7 ? 1 : 0)} MB`
        : `${(b / 1e9).toFixed(1)} GB`;
const when = t => {
  const s = (Date.now() - t) / 1000;
  return s < 60
    ? 'just now'
    : s < 3600
      ? `${Math.floor(s / 60)} min ago`
      : s < 86400
        ? new Date(t).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })
        : new Date(t).toLocaleDateString([], { day: 'numeric', month: 'short' });
};

// ---- talking to the engine ----
const native = !!(window.ipc && window.ipc.postMessage);
let seq = 0;
const waits = new Map();
window.__re = (id, ok, v) => {
  const w = waits.get(id);
  waits.delete(id);
  if (w) ok ? w[0](v) : w[1](new Error(v));
};
const call = (what, more = {}) => {
  const m = { do: what, ...more };
  if (native)
    return new Promise((a, b) => {
      const id = ++seq;
      waits.set(id, [a, b]);
      window.ipc.postMessage(JSON.stringify({ id, m }));
    });
  return fetch('/do', { method: 'POST', body: JSON.stringify(m) }).then(async r => {
    const j = await r.json();
    if (!r.ok) throw new Error(j.err);
    return j;
  });
};
const ask = (t, more = {}) => call('ask', { phone: phone()?.id, q: { t, ...more } });
const run = p => Promise.resolve(p).catch(e => toast(e.message || 'That did not work', true));

let S = null,
  page = 'home',
  sub = {};
const phone = () => S && (S.phones.find(p => p.on) || S.phones[0]);

window.__ev = v => {
  if (v.t === 'changed') refresh();
  else if (v.t === 'moves') {
    if (S) {
      S.moves = v.moves;
      nav();
      if (page === 'moves' || page === 'home') drawMoves();
      pulse();
    }
  } else if (v.t === 'cam') {
    camNews(v.cam);
  } else if (v.t === 'notices') {
    if (S) {
      S.notices = v.count;
      nav();
      noticesNews();
    }
  } else if (v.t === 'landed') {
    burst();
  } else if (v.t === 'ringing') {
    if (sub.ring !== v.on) {
      sub.ring = v.on;
      if (page === 'home') paint();
    }
  } else if (v.t === 'fresh') fresh(v);
  else if (v.t === 'toast') toast(v.text);
  else if (v.t === 'drag') over(v);
  else if (v.t === 'dropped') dropped(v);
  else if (v.t === 'go') go(v.page);
};
if (!native) {
  const s = new EventSource('/events');
  s.onmessage = e => window.__ev(JSON.parse(e.data));
}
let busy = false,
  again = false;
async function refresh() {
  if (busy) {
    again = true;
    return;
  }
  busy = true;
  try {
    S = await call('state');
    if (S.cam && !Cam.state) camNews(S.cam);
    look();
    paint();
  } catch (e) {}
  busy = false;
  if (again) {
    again = false;
    refresh();
  }
}
function look() {
  const d = document.documentElement;
  d.dataset.theme = S.settings.theme;
  d.dataset.motion = S.settings.motion;
}

function toast(t, bad) {
  const e = E(`<div class="toast${bad ? ' bad' : ''}">${esc(t)}</div>`);
  $('#toasts').append(e);
  setTimeout(() => e.remove(), bad ? 6000 : 3500);
}
function sheet(html, wire) {
  const s = $('#sheet');
  s.innerHTML = `<div class="box" role="dialog" aria-modal="true">${html}</div>`;
  s.hidden = false;
  const close = () => {
    s.hidden = true;
    s.innerHTML = '';
  };
  s.onclick = e => {
    if (e.target === s || e.target.closest('[data-x]')) close();
  };
  wire && wire(s, close);
  (s.querySelector('.go') || s.querySelector('button'))?.focus();
  return close;
}
addEventListener('keydown', e => {
  if (e.key === 'Escape' && !$('#sheet').hidden && !S?.pairing?.asking) {
    $('#sheet').hidden = true;
  }
});
