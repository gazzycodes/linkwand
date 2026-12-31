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

// ---- frame ----
// The logo, in the brand's own green on every look. The phone in it takes the colour of the words.
const MARK =
  '<svg viewBox="0 0 512 512" aria-hidden="true"><defs>' +
  '<linearGradient id="lw" gradientUnits="userSpaceOnUse" x1="61" y1="451" x2="451" y2="82">' +
  '<stop offset="0" stop-color="var(--lw1)"/>' +
  '<stop offset="1" stop-color="var(--lw2)"/></linearGradient></defs><path fill="url(#lw)" ' +
  'd="M419.11,66.07A17.17,17.17 0 0 1 436.27,83.24L436.27,239.9A17.17,17.17 0 0 1 ' +
  '419.11,257.07L350.43,257.07L350.43,302.14L419.11,302.14A62.24,62.24 0 0 0 ' +
  '481.34,239.9L481.34,83.24A62.24,62.24 0 0 0 419.11,21L92.89,21A62.24,62.24 0 0 0 ' +
  '30.66,83.24L30.66,239.9A62.24,62.24 0 0 0 ' +
  '92.89,302.14L283.9,302.14L283.9,257.07L92.89,257.07A17.17,17.17 0 0 1 ' +
  '75.73,239.9L75.73,83.24A17.17,17.17 0 0 1 92.89,66.07ZM148.69,452.37A19.32,19.32 0 0 0 ' +
  '148.69,491L363.31,491A19.32,19.32 0 0 0 363.31,452.37Z"/><path fill="var(--text)" ' +
  'fill-rule="evenodd" d="M297.85,390.13A6.44,6.44 0 0 1 291.41,396.57L220.38,396.57A6.44,6.44 0 0 1 ' +
  '214.15,390.13L214.15,316.09L175.52,316.09L175.52,390.13A45.07,45.07 0 0 0 ' +
  '220.59,435.2L291.41,435.2A45.07,45.07 0 0 0 336.48,390.13L336.48,224.88A45.07,45.07 0 0 0 ' +
  '291.41,179.81L220.59,179.81A45.07,45.07 0 0 0 ' +
  '175.52,224.88L175.52,243.12L214.15,243.12L214.15,224.67A6.44,6.44 0 0 1 ' +
  '220.59,218.44L291.62,218.45A6.44,6.44 0 0 1 297.85,224.88Z"/></svg>';
const PAGES = [
  ['home', 'house', 'Home'],
  ['cam', 'video', 'Webcam'],
  ['phone', 'images', 'Browse phone'],
  ['notices', 'bell', 'Notifications'],
  ['moves', 'download', 'Transfers'],
  ['copies', 'clipboard', 'Copies'],
  ['settings', 'settings', 'Settings'],
  ['guide', 'circle-help', 'Guide'],
];
function nav() {
  const live = S.moves.filter(m => m.state === 'go' || m.state === 'wait').length;
  const h =
    `<div class="me"><i>${MARK}</i><b>LinkWand</b></div>` +
    PAGES.map(
      ([k, i, n]) =>
        `${k === 'settings' ? '<div class="gap"></div>' : ''}<button data-go="${k}" title="${n}" ` +
        `${page === k ? 'aria-current="page"' : ''}>${I(i)}<span>${n}</span>` +
        (k === 'moves' && live
          ? `<b class="n">${live}</b>`
          : k === 'notices' && S.notices?.new
            ? `<b class="n">${S.notices.new > 99 ? '99+' : S.notices.new}</b>`
            : '') +
        '</button>',
    ).join('');
  const n = $('#nav');
  if (n.dataset.h !== h && !isHeld(n)) {
    n.innerHTML = h;
    n.dataset.h = h;
  }
}
$('#top').onclick = e => {
  const b = e.target.closest('[data-way]');
  if (!b) return;
  const k = b.dataset.way,
    v = !S.settings[k];
  b.setAttribute('aria-checked', v);
  S.settings[k] = v;
  if (v) burst(k === 'clip_out', 8);
  run(call('set', { key: k, value: v }));
};
$('#nav').onclick = e => {
  const b = e.target.closest('[data-go]');
  if (b) go(b.dataset.go);
};
function go(p) {
  if (page === 'notices' && p !== page) noticesLook(false);
  page = p;
  $('#page').scrollTop = 0;
  $('#page').dataset.p = '';
  paint();
}

/** The clipboard's two switches. The phone has the same two. */
const WAYS = [
  ['clip_out', 'arrow-up-right', 'To phone', 'Copies here go to the phone'],
  ['clip_in', 'arrow-down-left', 'From phone', 'Copies on the phone come here'],
];
const ways = () => {
  const s = S.settings;
  return s.clip_out && s.clip_in
    ? 'both ways'
    : s.clip_out
      ? 'only to the phone'
      : s.clip_in
        ? 'only from the phone'
        : 'off';
};
function head() {
  const p = phone();
  const b = p?.battery;
  const state = !p
    ? '<small>No phone yet</small>'
    : S.paused
      ? '<small>Paused</small>'
      : p.on
        ? `<small>${S.steering ? 'is steering this PC' : 'connected'}</small>`
        : '<small>looking for it on your Wi-Fi</small>';
  const h =
    `<div class="who"><span class="dot ${S.paused ? 'wait' : p?.on ? 'on' : p ? 'wait' : ''}"></span><b>` +
    `${esc(p ? p.name : S.name)}</b>${state}` +
    (p?.on && b?.level != null
      ? `<small class="row" style="gap:5px">${I(b.charging ? 'battery-charging' : 'battery')}${b.level}%</small>`
      : '') +
    '</div>' +
    (p
      ? `<div class="ways" role="group" aria-label="Clipboard" title="Clipboard: ${ways()}">${I('clipboard')}` +
        WAYS.map(
          ([k, i, n, d]) =>
            `<button role="switch" aria-checked="${!!S.settings[k]}" aria-label="${d}" data-way="${k}" id="w-${k}` +
            `">${I(i)}${n}<i></i></button>`,
        ).join('') +
        `</div><button class="b ${S.paused ? 'go' : 'stop'}" id="pause">${I(S.paused ? 'play' : 'pause')}` +
        `${S.paused ? 'Let the phone in again' : 'Pause phone'}</button>`
      : '');
  const t = $('#top');
  if (t.dataset.h !== h && !isHeld(t)) {
    const f = document.activeElement?.id;
    const w = t.querySelector('.ways');
    if (w && t.dataset.k === h.replace(/aria-checked="\w+"|title="[^"]*"/g, '')) {
      w.title = `Clipboard: ${ways()}`;
      WAYS.forEach(([k]) => $('#w-' + k).setAttribute('aria-checked', !!S.settings[k]));
      t.dataset.h = h;
      return;
    }
    t.innerHTML = h;
    t.dataset.h = h;
    t.dataset.k = h.replace(/aria-checked="\w+"|title="[^"]*"/g, '');
    if (f) document.getElementById(f)?.focus();
    $('#pause') && ($('#pause').onclick = () => run(call('pause', { on: !S.paused })));
  }
}

function paint() {
  if (!S) return;
  nav();
  head();
  asking();
  const m = $('#page');
  m.classList.toggle('wide', page === 'phone' || page === 'cam');
  ({ home, cam: camPage, phone: browse, notices: noticesPage, moves, copies, settings, guide })[page](m);
  dock();
}
/**
 * What the pointer holds, from pressing until letting go, wherever that is. Drawing it anew would take it away from
 * under the hand: a slider lets go, and a click goes nowhere.
 */
let pressed = null,
  late = false;
const isHeld = m => {
  if (!pressed || !m?.contains(pressed)) return false;
  return (late = true);
};
addEventListener(
  'pointerdown',
  e => {
    pressed = e.target;
  },
  true,
);
function letGo(e) {
  // Any control that loses the keyboard says blur too. Only the window's own counts.
  if (!pressed || (e.type === 'blur' && e.target !== window) || (e.type === 'pointermove' && e.buttons)) return;
  // The click that belongs to this comes right after, and still needs its button.
  setTimeout(() => {
    pressed = null;
    if (late) {
      late = false;
      paint();
    }
  }, 0);
}
for (const end of ['pointerup', 'pointercancel', 'pointermove', 'blur']) addEventListener(end, letGo, true);

/**
 * Redraws only when something visible changed and nobody holds it, so lists don't jump, focus stays, and so does what
 * was typed.
 */
function put(m, key, html, wire) {
  const same = m.dataset.p === key;
  if (same && (m.dataset.h === html || isHeld(m))) return false;
  const y = m.scrollTop,
    now = document.activeElement,
    f = now?.id;
  const typed = same
    ? [...m.querySelectorAll('input.field[id],textarea[id]')]
        .filter(x => x.value !== x.defaultValue)
        .map(x => [x.id, x.value, x === now && [x.selectionStart, x.selectionEnd]])
    : [];
  m.innerHTML = html;
  m.dataset.p = key;
  m.dataset.h = html;
  m.scrollTop = y;
  if (f) document.getElementById(f)?.focus();
  for (const [id, value, place] of typed) {
    const x = document.getElementById(id);
    if (x) {
      x.value = value;
      if (place) x.setSelectionRange(...place);
    }
  }
  wire && wire(m);
  return true;
}

let asked = null;
function asking() {
  const a = S.pairing?.asking;
  if (!a) {
    if (asked) {
      $('#sheet').hidden = true;
      asked = null;
    }
    return;
  }
  if (asked) return;
  asked = a;
  sheet(
    `<div class="col"><span class="ic">${I('shield-check')}</span><h1>Let ${esc(a.name)} in?</h1>` +
      `<p class="dim">${a.model && a.model !== a.name ? esc(a.model) + '. ' : ''}It will be able to move ` +
      'the mouse, type, copy, and open files on this PC. You can stop it any time.</p><div class="row">' +
      `<button class="b go" id="yes">${I('check')}Yes, that's my phone</button>` +
      '<button class="b" id="no">No</button></div></div>',
    (s, close) => {
      s.onclick = null;
      $('#yes').onclick = () => {
        asked = null;
        close();
        run(call('answer', { yes: true }));
        go('home');
      };
      $('#no').onclick = () => {
        asked = null;
        close();
        run(call('answer', { yes: false }));
      };
    },
  );
}

// ---- home ----
function qr(p) {
  let d = '';
  const n = p.size;
  for (let y = 0; y < n; y++)
    for (let x = 0; x < n; x++)
      if (p.dots[y * n + x] === '1') {
        let w = 1;
        while (x + w < n && p.dots[y * n + x + w] === '1') w++;
        d += `M${x} ${y}h${w}v1h-${w}z`;
        x += w - 1;
      }
  return (
    `<svg viewBox="0 0 ${n} ${n}" shape-rendering="crispEdges" role="img" aria-label="Pairing code">` +
    `<path fill="#05070d" d="${d}"/></svg>`
  );
}
function pairing(m, first) {
  const p = S.pairing;
  if (!p) {
    run(call('pair', { on: true }));
    return;
  }
  put(
    m,
    'pair' + p.link,
    `<div class="pair card" style="padding:32px"><div class="qr in">${qr(p)}</div><div><h1>` +
      `${first ? 'Bring your phone over' : 'Add another phone'}</h1><ol class="steps"><li><span>Install ` +
      'LinkWand on the phone and open it. <button class="b" id="getapp" style="margin:8px 0 ' +
      `2px;display:flex">${I('download')}Get the phone app</button></span></li><li>` +
      '<span>Tap <b>Scan the code</b> and point it here.</span></li><li>' +
      '<span>Say yes on this screen.</span></li></ol><p class="dim small">Both need to be on the same ' +
      'Wi-Fi. The code changes every three minutes and works once.</p>' +
      (first ? '' : '<p style="margin-top:14px"><button class="b" id="nopair">Cancel</button></p>') +
      '</div></div>',
    () => {
      $('#getapp').onclick = () =>
        run(
          call('appcode').then(c =>
            sheet(
              '<div class="col" style="align-items:center;text-align:center"><h1>Get the phone app</h1><p ' +
                'class="dim">Open the phone\'s camera and point it here. It downloads the app file, and Android asks ' +
                'once whether your browser may install apps.</p><div class="qr" style="width:220px;height:220px">' +
                `${qr(c)}</div><p class="dim small" style="word-break:break-all">${esc(c.link)}</p>` +
                '<button class="b go" id="gotapp">Done</button></div>',
              (s, close) => {
                $('#gotapp').onclick = close;
              },
            ),
          ),
        );
      $('#nopair') &&
        ($('#nopair').onclick = () => {
          sub.pair = false;
          run(call('pair', { on: false }));
        });
    },
  );
}
function home(m) {
  if (!S.phones.length || sub.pair) {
    sub.was = S.phones.length;
    return pairing(m, !S.phones.length);
  }
  const p = phone();
  const recent = S.moves.length;
  const h =
    '<div class="col"><div class="card hero"><canvas id="link" aria-hidden="true"></canvas>' +
    `<div class="in"><button class="b go" id="send">${I('send')}Send files</button>` +
    `<button class="b" id="photos" ${p.on ? '' : 'disabled'}>${I('images')}Phone photos</button>` +
    `<button class="b" id="ring" ${p.on ? '' : 'disabled'}>${I('bell-ring')}` +
    `${sub.ring ? 'Stop ringing' : 'Ring my phone'}</button></div></div><div class="news-at">${newsRow()}` +
    `</div><p class="tip">${I('hand')}` +
    '<span>Drop files or whole folders anywhere on this window to send them.</span></p>' +
    '<form class="card row" id="note"><input class="field" id="text" placeholder="Type or paste ' +
    'something to put on the phone\'s clipboard" aria-label="Text for the phone" autocomplete="off">' +
    `<button class="b" ${p.on ? '' : 'disabled'}>${I('clipboard-copy')}Copy to phone</button></form><div>` +
    '<div class="head"><h2 style="flex:1">Lately</h2>' +
    (recent > 4 ? '<button class="b" id="all">See all</button>' : '') +
    '</div><div class="list" id="moves"></div></div>' +
    (S.phones.length > 1 ? `<p class="dim small">${S.phones.length} phones are paired. See Settings.</p>` : '') +
    '</div>';
  if (
    put(m, 'home', h, () => {
      $('#send').onclick = pick;
      $('#photos').onclick = () => go('phone');
      $('#ring').onclick = () => {
        sub.ring = !sub.ring;
        run(call('find_phone', { on: sub.ring }));
        paint();
      };
      $('#note').onsubmit = e => {
        e.preventDefault();
        const t = $('#text').value;
        if (!t) return;
        $('#text').value = '';
        run(
          call('text', { text: t }).then(() => {
            toast("It's on your phone's clipboard");
            burst(true);
          }),
        );
      };
      $('#all') && ($('#all').onclick = () => go('moves'));
      $('.news-at').onclick = () => go('notices');
    })
  ) {
    drawn = null;
    scene();
  }
  drawMoves(4);
  if (drawn !== stand()) scene();
}

// ---- things dropped on the window ----
/**
 * Where they would go on the phone: into the folder below the pointer, else the one that is open, else the usual place.
 */
function into(v) {
  if (page !== 'phone' || B.tab !== 'files' || !B.path || !B.list || !phone()?.on) return null;
  const e =
      v.x == null
        ? null
        : document.elementFromPoint(v.x / devicePixelRatio, v.y / devicePixelRatio)?.closest?.('#area .it[data-i]'),
    f = e && B.list[e.dataset.i];
  return f?.d
    ? { path: `${B.path}/${f.n}`, n: f.n, e }
    : { path: B.path, n: B.path === B.root.path ? B.root.name : B.path.split('/').pop() };
}
function over(v) {
  const p = phone(),
    a = v.on && p ? into(v) : null,
    d = $('#drop');
  d.classList.toggle('on', !!v.on);
  d.classList.toggle('in', !!a);
  document.querySelectorAll('.it.into').forEach(x => x.classList.remove('into'));
  a?.e?.classList.add('into');
  if (v.on) {
    $('b', d).textContent = !p ? 'Pair a phone first' : a ? `Put into ${a.n}` : 'Drop to send';
    $('span', d).textContent = !p
      ? 'Then files and folders can be dropped here'
      : `${a ? 'on' : 'to'} ${p.name}${p.on ? '' : ', as soon as it is back'}`;
  }
}
function dropped(v) {
  const a = into(v);
  over({ on: false });
  if (!v.paths?.length) return;
  if (!phone()) {
    toast('Pair a phone first, then drop it again');
    return;
  }
  run(
    call('send', { paths: v.paths, into: a?.path }).then(() => {
      toast(a ? `On its way into ${a.n}` : `On its way to ${phone().name}`);
      burst(true);
    }),
  );
}

// ---- things of the phone's dragged out of the window: a card of Windows' own follows the pointer from there ----
let held = null,
  still = 0;
addEventListener('pointerdown', e => {
  held = null;
  if (!native || e.button || e.pointerType === 'touch' || page !== 'phone' || !phone()?.on) return;
  const b = e.target.closest('#area [data-k], #area .it[data-i]');
  if (b && (b.dataset.k || B.path)) held = { b, x: e.clientX, y: e.clientY };
});
addEventListener('pointermove', e => {
  if (!held) return;
  if (!(e.buttons & 1)) {
    held = null;
    return;
  }
  if (Math.hypot(e.clientX - held.x, e.clientY - held.y) > 7) {
    const b = held.b;
    held = null;
    carry(b);
  }
});
addEventListener('pointerup', () => {
  held = null;
});
addEventListener('dragstart', e => {
  if (e.target.closest?.('#area')) e.preventDefault();
});
// Letting go is not a click on what was dragged.
addEventListener(
  'click',
  e => {
    if (performance.now() < still) {
      e.stopPropagation();
      e.preventDefault();
    }
  },
  true,
);
async function carry(b) {
  const k = b.dataset.k,
    many = k && B.sel.has(k),
    f = k ? null : B.list[b.dataset.i],
    l = many ? chosen() : [k ? JSON.parse(k) : { path: `${B.path}/${f.n}`, n: f.n }];
  still = Infinity;
  b.classList.add('held');
  const title = l.length > 1 ? `${l[0].n} and ${l.length - 1} more` : l[0].n;
  let r = {};
  try {
    r = await call('app:carry', { title });
  } catch (e) {
    toast(e.message, true);
  }
  still = performance.now() + 250;
  b.classList.remove('held');
  if (r.dir) {
    run(call('fetch', { items: l, title, dir: r.dir }));
    toast(`Saving to ${r.dir}`);
    if (many) none();
  } else if (r.nowhere) toast('Let go over the desktop or an open folder to save it there');
}
async function pick() {
  if (!native) {
    toast('Drop files on the window');
    return;
  }
  const p = await call('app:pick');
  if (p && p.length) run(call('send', { paths: p }));
}

// ---- the light between the two: drawn when something happens, still otherwise ----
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

// ---- transfers ----
const ICONS = {
  jpg: 'image',
  jpeg: 'image',
  png: 'image',
  webp: 'image',
  gif: 'image',
  heic: 'image',
  mp4: 'film',
  mov: 'film',
  mkv: 'film',
  mp3: 'music',
  m4a: 'music',
  wav: 'music',
  zip: 'archive',
  rar: 'archive',
  '7z': 'archive',
  pdf: 'file-text',
  txt: 'file-text',
  docx: 'file-text',
  doc: 'file-text',
};
const icon = (n, d) => (d ? 'folder' : ICONS[(n.split('.').pop() || '').toLowerCase()] || 'file');
function move(m) {
  const part = m.total ? m.done / m.total : 0,
    left = m.rate > 1000 ? (m.total - m.done) / m.rate : 0;
  const s = {
    go:
      `${size(m.done)} of ${size(m.total)}${m.rate ? `, ${size(m.rate)} a second` : ''}` +
      (left > 2 ? `, ${left < 90 ? Math.ceil(left) + ' s' : Math.ceil(left / 60) + ' min'} left` : ''),
    wait: 'Waiting for the phone, goes on by itself',
    done: `${m.out ? 'Sent' : 'Arrived'} ${when(m.at)}, ${size(m.total)}`,
    failed: m.err || 'Did not work',
    stopped: 'Stopped',
  }[m.state];
  return (
    `<div class="it" data-id="${m.id}"><span class="ic ` +
    `${m.state === 'failed' ? 'bad' : m.out ? '' : 'in'}">` +
    I(m.state === 'failed' ? 'triangle-alert' : m.out ? 'arrow-up-right' : 'arrow-down-left') +
    `</span><div class="t"><div>${esc(m.title)}</div><small>${esc(s)}</small>` +
    (m.note && m.state === 'done' ? `<small class="warn">${esc(m.note)}</small>` : '') +
    (m.state === 'go' ? `<div class="bar"><i style="transform:scaleX(${part.toFixed(4)})"></i></div>` : '') +
    '</div>' +
    (m.state === 'go' || m.state === 'wait'
      ? `<button class="b" data-stop="${m.id}">Stop</button>`
      : m.again
        ? `<button class="b" data-again="${m.id}">${I('refresh-cw')}Try again</button>`
        : m.got?.length
          ? `<button class="b" data-open="${esc(m.got[0])}">Open</button>` +
            `<button class="b sq" title="Show in folder" aria-label="Show in folder" data-show="${esc(m.got[0])}` +
            `">${I('folder')}</button>`
          : '') +
    '</div>'
  );
}
function drawMoves(max = page === 'home' ? 4 : 99) {
  const l = $('#moves');
  if (!l) return;
  const v = S.moves.slice(0, max);
  const h = v.length
    ? v.map(move).join('')
    : `<div class="empty">${I('send')}<b>Nothing moved yet</b>Drop files or folders anywhere on this ` +
      'window, or right click a file and choose Send to, My phone.</div>';
  if (l.dataset.h === h) return;
  // While files move only the numbers change, so buttons keep their place under the pointer.
  const ids = v.map(m => m.id + m.state + !!m.again).join();
  if (l.dataset.ids === ids && v.length) {
    v.forEach((m, i) => {
      const n = E(move(m)),
        o = l.children[i];
      o.querySelector('small').textContent = n.querySelector('small').textContent;
      const b = o.querySelector('.bar i');
      if (b) b.style.transform = n.querySelector('.bar i').style.transform;
    });
  } else l.innerHTML = h;
  l.dataset.h = h;
  l.dataset.ids = ids;
}
document.addEventListener('click', e => {
  const l = e.target.closest('.set');
  if (l && !e.target.closest('button,input,select,a') && !getSelection().toString()) {
    const w = l.querySelector(':scope > .sw');
    if (w) {
      w.click();
      return;
    }
  }
  const b = e.target.closest('[data-stop],[data-open],[data-show],[data-again]');
  if (!b) return;
  if (b.dataset.again) run(call('again', { id: b.dataset.again }));
  if (b.dataset.stop) run(call('stop', { id: b.dataset.stop }));
  if (b.dataset.open) run(call('open', { path: b.dataset.open }));
  if (b.dataset.show) run(call('reveal', { path: b.dataset.show }));
});
function moves(m) {
  put(
    m,
    'moves',
    `<div><div class="head"><h1>Transfers</h1><button class="b go" id="send">${I('send')}` +
      'Send files</button><button class="b" id="tidy">Clear finished</button></div>' +
      '<div class="list" id="moves"></div></div>',
    () => {
      $('#send').onclick = pick;
      $('#tidy').onclick = () => run(call('tidy'));
    },
  );
  drawMoves();
}

function copies(m) {
  const on = phone()?.on;
  const row = c =>
    `<div class="it two"><span class="ic ${c.phone ? 'in' : ''}">` +
    I(c.kind === 'image' ? 'image' : c.kind === 'files' ? 'file' : 'clipboard') +
    `</span><div class="t"><div>${c.kind === 'image' ? 'A picture' : esc(c.text)}</div>` +
    `<small class="own">${c.phone ? 'From the phone' : 'From this PC'} ${when(c.at)}` +
    (c.kind === 'text' && c.len > 60
      ? `, ${c.len} characters`
      : c.kind === 'files'
        ? `, ${c.len} file${c.len > 1 ? 's' : ''}`
        : '') +
    `</small></div><button class="b" data-here="${c.at}">Copy here</button><button class="b" data-there="` +
    `${c.at}" ${on ? '' : 'disabled'}>To phone</button></div>`;
  put(
    m,
    'copies',
    '<div><div class="head"><h1>Copies</h1><button class="b" id="wipe" ' +
      `${S.clips.length ? '' : 'disabled'}>${I('trash-2')}Forget all</button></div><p class="dim" ` +
      'style="margin-bottom:14px">The last 30 things copied on either side. They\'re kept only until ' +
      'LinkWand closes, and what a password manager marks as private never gets here.' +
      (S.settings.clip_out && S.settings.clip_in
        ? ''
        : ' Copies go ' +
          (S.settings.clip_out || S.settings.clip_in ? ways() : 'nowhere') +
          ' right now, so ' +
          (S.settings.clip_out
            ? 'what you copy on the phone'
            : S.settings.clip_in
              ? 'what you copy here'
              : 'nothing new') +
          ' ' +
          (S.settings.clip_out || S.settings.clip_in ? "isn't listed" : 'is listed') +
          '. The switches are at the top.') +
      '</p><div class="list">' +
      (S.clips.length
        ? S.clips.map(row).join('')
        : `<div class="empty">${I('clipboard')}<b>Nothing copied yet</b>` +
          (S.settings.clip_out
            ? "Copy something on this PC and it's on your phone a moment later."
            : 'Copies on this PC stay here right now.') +
          '</div>') +
      '</div></div>',
    () => {
      $('#wipe').onclick = () => run(call('clips_clear'));
      m.onclick = e => {
        const b = e.target.closest('[data-here],[data-there]');
        if (!b) return;
        const h = b.dataset.here;
        run(
          call('clip', { at: +(h || b.dataset.there), to: h ? 'pc' : 'phone' }).then(() =>
            toast(h ? 'Copied' : "It's on your phone's clipboard"),
          ),
        );
      };
    },
  );
}

// ---- what the phone's owner allows ----
/** The PC can't allow anything. This brings the question up on the phone, where its owner answers it. */
const HOW = {
  shown: 'Look at your phone, the question is there now.',
  notice: 'Your phone shows a notification. Tap it to answer.',
  open: 'Open LinkWand on your phone. The question waits there.',
  done: "It's allowed already.",
};
async function please(what, b) {
  if (b) b.disabled = true;
  try {
    const r = await ask('please', { what });
    sub.asked = { what, how: HOW[r.how] || HOW.open };
    toast(sub.asked.how);
    if (r.how === 'done') forget();
  } catch (e) {
    toast(/doesn't know/.test(e.message) ? 'Update LinkWand on the phone first' : e.message, true);
  }
  if (b) b.disabled = false;
  document.querySelectorAll('[data-how]').forEach(x => {
    x.textContent = sub.asked?.what === x.dataset.how ? sub.asked.how : '';
  });
}
document.addEventListener('click', e => {
  const b = e.target.closest('[data-please]');
  if (b) please(b.dataset.please, b);
});
const askFor = (what, t = 'Ask on the phone') =>
  `<button class="b go" data-please="${what}">${I('smartphone')}${t}</button>`;
const answer = what =>
  `<p class="dim small" data-how="${what}" aria-live="polite">${sub.asked?.what === what ? sub.asked.how : ''}</p>`;
const ALLOWS = [
  ['photos', 'images', 'Photos and videos'],
  ['files', 'folder', 'All files'],
  ['notices', 'message-square', 'Its notifications here'],
  ['notes', 'bell-ring', "LinkWand's own notifications"],
  ['camera', 'scan-line', 'Camera, for Point to grab'],
  ['background', 'battery-charging', 'Stay awake for this PC'],
];
const may = p => {
  const m = p?.may;
  return m && Object.keys(m).length ? m : null;
};

// ---- looking around the phone ----
const B = {
  tab: 'photos',
  items: [],
  base: 0,
  ask: 0,
  v: null,
  old: false,
  sel: new Map(),
  from: null,
  next: null,
  more: true,
  loading: false,
  path: null,
  list: null,
  places: null,
};
let eye = null;
const thumbs = new Map(),
  queue = [];
let flying = 0;
function thumb(el, q) {
  const k = JSON.stringify(q);
  if (thumbs.has(k)) {
    show(el, thumbs.get(k));
    return;
  }
  queue.push([el, q, k]);
  feed();
}
function feed() {
  while (flying < 6 && queue.length) {
    const [el, q, k] = queue.pop();
    if (!el.isConnected) continue;
    flying++;
    ask('thumb', q)
      .then(r => {
        if (r.data) {
          const u = `data:image/jpeg;base64,${r.data}`;
          thumbs.set(k, u);
          if (thumbs.size > 1500) thumbs.delete(thumbs.keys().next().value);
          show(el, u);
        }
      })
      .catch(() => {})
      .finally(() => {
        flying--;
        feed();
      });
  }
}
function show(el, u) {
  if (el.isConnected && !el.querySelector('img')) {
    const i = new Image();
    i.alt = '';
    i.src = u;
    el.prepend(i);
  }
}
/** Forgets what was looked at, so it is asked again. Pictures already here are kept. */
function forget() {
  B.ask++;
  B.loading = false;
  B.items = [];
  B.more = true;
  B.list = null;
  B.places = null;
  if (page === 'phone') {
    const y = $('#page').scrollTop;
    Promise.resolve(fill()).then(() => {
      $('#page').scrollTop = y;
    });
  }
}
/** The phone says that something changed there while this PC looks at it. */
async function fresh(v) {
  if (page === 'phone' && B.tab === 'albums' && v.what === 'photos') {
    B.items = [];
    B.more = true;
    const y = $('#page').scrollTop;
    await albums();
    $('#page').scrollTop = y;
    return;
  }
  if (page !== 'phone' || B.tab !== v.what) {
    if (v.what === 'photos') {
      B.items = [];
      B.more = true;
    } else if (v.path === B.path) B.list = null;
    return;
  }
  const y = $('#page').scrollTop,
    stay = () => {
      $('#page').scrollTop = y;
    };
  if (v.what === 'files') {
    if (v.path === B.path) {
      try {
        B.list = (await ask('ls', { path: B.path })).items;
      } catch {
        B.list = null;
      }
      await files();
      stay();
    }
    return;
  }
  if (B.loading) {
    setTimeout(() => fresh(v), 800);
    return;
  }
  B.loading = true;
  try {
    const n = Math.min(400, Math.max(120, B.items.length)),
      k = B.ask,
      r = await ask('photos', { ...looks(), from: B.base, count: n });
    if (k !== B.ask) return;
    if (
      r.items.map(i => i.id).join() !==
      B.items
        .slice(0, n)
        .map(i => i.id)
        .join()
    ) {
      B.items = r.items;
      B.more = r.more;
      B.some = r.some;
      B.loading = false;
      await photos();
      stay();
    }
  } catch {}
  B.loading = false;
}
function browse(m) {
  const p = phone();
  const k = JSON.stringify([p?.id, p?.may?.photos, p?.may?.files]);
  if (B.may !== k) {
    const had = B.may;
    B.may = k;
    if (had) {
      B.items = [];
      B.more = true;
      B.list = null;
      B.places = null;
      B.path = null;
      B.sel.clear();
      m.scrollTop = 0;
      if (p?.on && m.dataset.p === 'browse' + B.tab) {
        fill();
        return;
      }
    }
  }
  if (!p?.on) {
    put(
      m,
      'nophone',
      `<div class="empty card">${I('wifi-off')}<b>` +
        `${p ? esc(p.name) + " isn't here right now" : 'No phone yet'}</b>` +
        (p
          ? 'Open LinkWand on the phone, or check that both are on the same Wi-Fi.'
          : 'Pair your phone first, on the Home page.') +
        '</div>',
    );
    return;
  }
  if (
    !put(
      m,
      'browse' + B.tab,
      '<div><div class="head"><div class="tabs" role="group"><button id="tp" aria-pressed="' +
        `${B.tab === 'photos'}">${I('images')}Photos</button><button id="ta" aria-pressed="` +
        `${B.tab === 'albums'}">${I('layout-grid')}Albums</button><button id="tf" aria-pressed="` +
        `${B.tab === 'files'}">${I('folder')}Files</button></div><div class="sp"></div>` +
        '<div class="row tools"><button class="b" id="all" title="Ctrl A" aria-label="Choose all">' +
        `${I('check')}<span><span class="wide">Choose a</span><span class="cap">A</span>ll</span></button>` +
        '<button class="b" id="up2" title="Send files to the phone" aria-label="Send files here">' +
        `${I('upload')}<span class="wide">Send files here</span></button>` +
        `<button class="b sq" id="again" title="Look again" aria-label="Look again">${I('refresh-cw')}` +
        '</button></div><div class="crumbs" id="trail"></div><div id="view"></div></div>' +
        '<div id="area"></div></div>',
      () => {
        $('#tp').onclick = () => {
          if (view().album) turn({ album: null });
          else tab('photos');
        };
        $('#ta').onclick = () => tab('albums');
        $('#tf').onclick = () => tab('files');
        $('#all').hidden = B.tab === 'albums';
        $('#up2').onclick = pick;
        $('#all').onclick = all;
        $('#again').onclick = () => {
          B.ask++;
          B.loading = false;
          B.items = [];
          B.more = true;
          B.list = null;
          B.places = null;
          B.sel.clear();
          thumbs.clear();
          fill();
        };
      },
    )
  )
    return;
  fill();
}
function fill() {
  $('#trail').innerHTML = '';
  $('#view').innerHTML = '';
  dock();
  return B.tab === 'photos' ? photos() : B.tab === 'albums' ? albums() : files();
}
// ---- choosing: click, Shift for a range, Ctrl A for all, Esc for none ----
const rows = () => [...document.querySelectorAll('#area [data-k]')];
function mark(b, on) {
  if (on) B.sel.set(b.dataset.k, +b.dataset.b || 0);
  else B.sel.delete(b.dataset.k);
  b.setAttribute('aria-pressed', on);
  const x = $('.pick', b);
  if (x) x.innerHTML = I(on ? 'check' : 'plus');
}
function choose(b, e) {
  const l = rows(),
    i = l.indexOf(b),
    j = l.findIndex(x => x.dataset.k === B.from);
  if (e?.shiftKey && j >= 0) l.slice(Math.min(i, j), Math.max(i, j) + 1).forEach(x => mark(x, true));
  else {
    mark(b, !B.sel.has(b.dataset.k));
    B.from = b.dataset.k;
  }
  dock();
}
function none() {
  B.all = 0;
  B.sel.clear();
  B.from = null;
  rows().forEach(x => mark(x, false));
  dock();
}
/** All of them, also the photos further down that haven't been asked for yet. */
async function all() {
  const k = (B.all = Math.random()),
    t = B.tab,
    here = () => B.all === k && page === 'phone' && B.tab === t;
  rows().forEach(x => mark(x, true));
  dock();
  const q = B.ask;
  // The phone tells what there is in one go, so thousands are chosen without drawing them.
  if (t === 'photos' && !B.old) {
    try {
      for (let from = 0; ;) {
        const r = await ask('ids', { ...looks(), from });
        if (!here() || q !== B.ask) return;
        for (const [id, n, b] of r.ids) B.sel.set(JSON.stringify({ id, n }), b);
        from += r.ids.length;
        dock();
        if (!r.more || !r.ids.length) break;
      }
    } catch (e) {
      toast(e.message, true);
    }
    if (!B.sel.size) toast('No photos here');
    return;
  }
  while (here() && t === 'photos' && B.more && B.next) {
    const n = B.items.length;
    if (B.loading) await new Promise(f => setTimeout(f, 60));
    else {
      await B.next();
      if (B.items.length === n) break;
    }
    if (here()) {
      rows()
        .slice(n)
        .forEach(x => mark(x, true));
      dock();
    }
  }
  if (here() && !B.sel.size) toast(t === 'photos' ? 'No photos here' : 'No files here, only folders');
}
addEventListener('keydown', e => {
  if (page !== 'phone' || !$('#sheet').hidden || e.target.closest?.('input,textarea')) return;
  if (e.key === 'Escape' && B.sel.size) none();
  else if ((e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && e.key.toLowerCase() === 'a' && phone()?.on) {
    e.preventDefault();
    all();
  }
});
/** What to do with the chosen ones lies over the end of the window, however long the list is. */
function dock() {
  const d = $('#dock'),
    n = B.sel.size,
    on = page === 'phone' && n > 0 && !!phone()?.on;
  d.classList.toggle('on', on);
  d.inert = !on;
  $('#page').classList.toggle('docked', on);
  if (!on) return;
  const w = [...B.sel.values()].reduce((a, b) => a + b, 0);
  $('b', d).textContent = `${n.toLocaleString()} chosen`;
  $('small', d).textContent = w ? size(w) : '';
}
$('#dock').innerHTML =
  `<div><span class="ic">${I('check')}</span><div class="t" aria-live="polite"><b></b>` +
  `<small></small></div><button class="b" id="none" title="Esc" aria-label="Choose none">${I('x')}` +
  '<span class="wide">None</span></button><button class="b" id="getto" aria-label="Save to a folder" ' +
  `title="Choose a folder for these, only this time">${I('folder')}` +
  `<span class="wide">Save to…</span></button><button class="b go" id="get">${I('download')}` +
  '<span>Save<span class="wide"> to this PC</span></span></button></div>';
$('#none').onclick = none;
/** Saves things from the phone here: where Settings say, or in the folder asked for this once. True when it started. */
const isPhoto = n => /\.(jpe?g|png|gif|webp|hei[cf]|avif|bmp|tiff?|dng|raw|mp4|m4v|mov|mkv|webm|avi|3gpp?)$/i.test(n);
async function keep(items, ask, open) {
  let dir;
  if (ask) {
    if (!native) {
      toast('Only in the app');
      return false;
    }
    dir = await call('app:folder');
    if (!dir) return false;
  }
  const n = items[0].n,
    a = items.every(i => isPhoto(i.n)),
    b = !a && items.some(i => isPhoto(i.n));
  run(call('fetch', { items, title: items.length > 1 ? `${n} and ${items.length - 1} more` : n, dir, open }));
  toast(`Saving to ${dir || (a ? S.album : S.inbox)}${!dir && b && S.album !== S.inbox ? ` and ${S.album}` : ''}`);
  return true;
}
const chosen = () => [...B.sel.keys()].map(x => JSON.parse(x));
$('#get').onclick = () => {
  const l = chosen();
  if (l.length) {
    keep(l);
    none();
  }
};
$('#getto').onclick = async () => {
  const l = chosen();
  if (l.length && (await keep(l, true))) none();
};
/** What of the phone's photos is shown: which album, which kind, and in which order. It is kept for the next time. */
const KINDS = [
    ['', 'All'],
    ['photos', 'Photos'],
    ['videos', 'Videos'],
    ['shots', 'Screenshots'],
  ],
  ORDERS = [
    ['taken', false, 'Newest first (taken)'],
    ['taken', true, 'Oldest first (taken)'],
    ['added', false, 'Newest first (added)'],
    ['added', true, 'Oldest first (added)'],
    ['size', false, 'Largest first'],
    ['size', true, 'Smallest first'],
  ];
const view = () => (B.v ||= { kind: '', by: 'taken', old: false, album: null, ...(S?.settings.view || {}) });
const looks = () => {
  const v = view();
  return { kind: v.kind, by: v.by, old: v.old, ...(v.album ? { album: v.album.id } : {}) };
};
function turn(n) {
  Object.assign(view(), n);
  run(call('set', { key: 'view', value: B.v }));
  anew(0);
}
/** Asks anew, starting somewhere in the list. What is chosen stays chosen. */
function anew(from) {
  B.items = [];
  B.more = true;
  B.base = from;
  B.ask = (B.ask || 0) + 1;
  B.loading = false;
  $('#page').scrollTop = 0;
  if (B.tab !== 'photos') {
    B.tab = 'photos';
    paint();
  } else fill();
}
/** Kinds, order and a way to a month, always above the photos. */
function sights() {
  const v = view(),
    x = $('#view'),
    t = $('#trail');
  if (!x) return;
  if (B.old) {
    x.innerHTML = '';
    return;
  }
  if (t) {
    t.innerHTML = v.album ? `<button data-al>Albums</button>${I('chevron-right')}<b>${esc(v.album.n)}</b>` : '';
    t.onclick = e => {
      if (e.target.closest('[data-al]')) tab('albums');
    };
  }
  const h =
    '' +
    (native
      ? `<p class="tip">${I('hand')}<span>Drag photos out to the desktop or a folder to save them there.</span></p>`
      : '') +
    '<div class="tabs" role="group" aria-label="Show">' +
    KINDS.map(([k, n]) => `<button data-kind="${k}" aria-pressed="${v.kind === k}">${n}</button>`).join('') +
    '</div><select class="pickone" id="order" aria-label="Order">' +
    [
      ['When it was taken', 0, 2],
      ['When it came to the phone', 2, 4],
      ['How large it is', 4, 6],
    ]
      .map(
        ([g, f, t]) =>
          `<optgroup label="${g}">${ORDERS.slice(f, t)
            .map(
              ([b, o, n], i) =>
                `<option value="${f + i}" ${v.by === b && !!v.old === o ? 'selected' : ''}>${n}</option>`,
            )
            .join('')}</optgroup>`,
      )
      .join('') +
    '</select><select class="pickone" id="jump" aria-label="Go to a month" ' +
    `${v.by === 'size' ? 'hidden' : ''}><option value="">Go to a month</option></select>`;
  x.innerHTML = h;
  x.onclick = e => {
    const b = e.target.closest('[data-kind]');
    if (b && b.dataset.kind !== v.kind) turn({ kind: b.dataset.kind });
  };
  $('#order').onchange = e => {
    const [by, old] = ORDERS[e.target.value];
    turn({ by, old });
  };
  if (v.by === 'size') return;
  const j = $('#jump'),
    k = B.ask;
  ask('months', looks())
    .then(r => {
      if (!j.isConnected || k !== B.ask) return;
      let at = 0,
        y = 0,
        o = '<option value="">Go to a month</option>';
      for (const [a, m, n] of r.months.map(x => x.map(Number))) {
        if (a !== y) {
          o += `${y ? '</optgroup>' : ''}<optgroup label="${a}">`;
          y = a;
        }
        o +=
          `<option value="${at}">` +
          new Date(a, m - 1).toLocaleDateString([], { month: 'long', year: 'numeric' }) +
          ` (${n})</option>`;
        at += n;
      }
      j.innerHTML = o + (y ? '</optgroup>' : '');
    })
    .catch(() => {});
  j.onchange = () => {
    if (j.value !== '') anew(+j.value);
  };
}
function tab(t) {
  if ((t === 'files') !== (B.tab === 'files')) none();
  B.tab = t;
  paint();
}
async function photos() {
  const a = $('#area'),
    k = B.ask;
  a.innerHTML = '<div id="some"></div><div id="newer"></div><div id="ph"></div><div id="end" style="height:1px"></div>';
  sights();
  let day = null;
  B.base ||= 0;
  const add = list => {
    const box = $('#ph');
    if (!box) return;
    for (const i of list) {
      const d =
        view().by === 'size'
          ? ''
          : new Date(i.m).toLocaleDateString([], { weekday: 'short', day: 'numeric', month: 'long', year: 'numeric' });
      if (d !== day) {
        day = d;
        if (d) box.append(E(`<div class="day">${esc(d)}</div>`));
        box.append(E('<div class="grid"></div>'));
      }
      const key = JSON.stringify({ id: i.id, n: i.n });
      const b = E(
        `<button class="ph" data-k="${esc(key)}" data-b="${+i.s || 0}" aria-pressed="${B.sel.has(key)}` +
          `" aria-label="${esc(i.n)}">` +
          (i.v
            ? '<span class="vd">' +
              (i.dur
                ? Math.floor(i.dur / 60000) + ':' + String(Math.floor(i.dur / 1000) % 60).padStart(2, '0')
                : 'Video') +
              '</span>'
            : view().by === 'size'
              ? `<span class="vd">${size(i.s)}</span>`
              : '') +
          `<span class="ck">${I('check')}</span></button>`,
      );
      b.onclick = e => {
        if (e.target.closest('.ck') || B.sel.size || e.shiftKey || e.ctrlKey) choose(b, e);
        else big(i, key);
      };
      box.lastElementChild.append(b);
      see(b, { id: i.id, size: 280 });
    }
  };
  const none_ = () => {
    const v = view(),
      some = v.kind || v.album;
    return (
      `<div class="empty card">${I('images')}<b>` +
      (some ? `Nothing like that ${v.album ? 'in this album' : 'on this phone'}` : 'No photos on this phone') +
      '</b>' +
      (some ? '<p style="margin-top:14px"><button class="b" id="wide">Show all photos</button></p>' : '') +
      '</div>'
    );
  };
  const next = async () => {
    if (B.loading || !B.more || k !== B.ask) return;
    B.loading = true;
    try {
      const r = await ask('photos', { ...looks(), from: B.base + B.items.length, count: 120 });
      if (k !== B.ask) return;
      if (B.old !== !r.by && !r.denied) {
        B.old = !r.by;
        sights();
      }
      B.items.push(...r.items);
      B.more = r.more;
      B.some = r.some;
      B.total = r.total;
      some();
      add(r.items);
      if (!B.items.length) {
        a.innerHTML = r.denied
          ? may(phone())
            ? `<div class="empty card">${I('lock')}<b>The phone doesn't share its photos yet</b>` +
              '<p>Its owner decides that, on the phone. This page fills by itself afterwards.</p>' +
              `<p style="margin-top:16px">${askFor('photos')}</p>${answer('photos')}</div>`
            : `<div class="empty card">${I('lock')}<b>The phone hasn't allowed photos yet</b>Open LinkWand on the ` +
              'phone, then Settings, Photos and videos.</div>'
          : none_();
        if ($('#wide')) $('#wide').onclick = () => turn({ kind: '', album: null });
      }
    } catch (e) {
      if (k === B.ask && !B.items.length)
        a.innerHTML = `<div class="empty card">${I('triangle-alert')}<b>Couldn't look</b>${esc(e.message)}</div>`;
    }
    if (k === B.ask) B.loading = false;
  };
  const some = () => {
    const x = $('#some');
    if (x)
      x.innerHTML = B.some
        ? `<div class="card row wrap" style="margin-bottom:12px">${I('images')}` +
          '<span class="sp">You see only the photos that were picked on the phone.</span>' +
          `${askFor('photos', 'Pick more on the phone')}${answer('photos')}</div>`
        : '';
    const n = $('#newer');
    if (n) {
      n.innerHTML =
        B.base > 0 ? `<button class="b wide" id="before">${I('arrow-up')}Show the ones before these</button>` : '';
      if (B.base > 0) $('#before').onclick = before;
    }
  };
  B.next = next;
  some();
  add(B.items);
  if (!B.items.length) await next();
  const end = $('#end');
  if (end)
    new IntersectionObserver(e => e[0].isIntersecting && next(), { root: $('#page'), rootMargin: '900px' }).observe(
      end,
    );
}
/** After a jump to a month: what comes before it, without losing the place. */
async function before() {
  if (B.loading) return;
  B.loading = true;
  const k = B.ask,
    n = Math.min(120, B.base);
  try {
    const r = await ask('photos', { ...looks(), from: B.base - n, count: n });
    if (k !== B.ask) return;
    B.items.unshift(...r.items);
    B.base -= n;
  } catch (e) {
    toast(e.message, true);
  }
  B.loading = false;
  if (k !== B.ask) return;
  const p = $('#page'),
    h = p.scrollHeight,
    y = p.scrollTop;
  await photos();
  p.scrollTop = y + p.scrollHeight - h;
}
async function albums() {
  const a = $('#area');
  $('#view').innerHTML = '';
  a.innerHTML = '';
  try {
    const r = await ask('albums');
    if (B.tab !== 'albums' || page !== 'phone') return;
    if (r.denied) {
      tab('photos');
      return;
    }
    a.innerHTML =
      '' +
      (r.some
        ? `<div class="card row wrap" style="margin-bottom:12px">${I('images')}` +
          '<span class="sp">You see only the photos that were picked on the phone.</span>' +
          `${askFor('photos', 'Pick more on the phone')}${answer('photos')}</div>`
        : '') +
      (r.albums.length
        ? '<div class="grid albums">' +
          r.albums
            .map(
              (x, i) =>
                `<button class="al" data-i="${i}"><span class="ph"></span><b>${esc(x.n)}</b><small>` +
                `${(+x.count || 0).toLocaleString()}</small></button>`,
            )
            .join('') +
          '</div>'
        : `<div class="empty card">${I('images')}<b>No albums on this phone</b></div>`);
    [...a.querySelectorAll('.al')].forEach((b, i) => {
      const x = r.albums[i];
      see($('.ph', b), { id: x.cover, size: 280 });
      b.onclick = () => {
        turn({ album: { id: x.id, n: x.n }, kind: '' });
      };
    });
  } catch (e) {
    a.innerHTML =
      `<div class="empty card">${I('triangle-alert')}<b>` +
      (/doesn't know/.test(e.message) ? 'Update LinkWand on the phone to see albums' : "Couldn't look") +
      `</b>${/doesn't know/.test(e.message) ? '' : esc(e.message)}</div>`;
  }
}
function see(el, q) {
  if (!eye)
    eye = new IntersectionObserver(
      l =>
        l.forEach(x => {
          if (x.isIntersecting) {
            eye.unobserve(x.target);
            thumb(x.target, x.target._q);
          }
        }),
      { root: $('#page'), rootMargin: '300px' },
    );
  el._q = q;
  eye.observe(el);
}
function big(i, key) {
  sheet(
    '<div class="col">' +
      '<div class="ph" style="aspect-ratio:auto;min-height:180px;border-radius:12px"></div><div>' +
      `<b style="overflow-wrap:anywhere">${esc(i.n)}</b><div class="dim small">` +
      new Date(i.m).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' }) +
      `, ${size(i.s)}</div></div><div class="row wrap"><button class="b go" id="save">${I('download')}` +
      `Save</button><button class="b" id="open">${I('external-link')}Save and open</button>` +
      `<button class="b" id="saveto">${I('folder')}Save to…</button>` +
      '<button class="b" data-x>Close</button></div></div>',
    (s, close) => {
      thumb($('.ph', s), { id: i.id, size: 900 });
      const get = open => {
        keep([JSON.parse(key)], false, open);
        close();
      };
      $('#saveto').onclick = async () => {
        if (await keep([JSON.parse(key)], true)) close();
      };
      $('#save').onclick = () => get(false);
      $('#open').onclick = () => get(true);
    },
  );
}
async function files() {
  const a = $('#area');
  try {
    if (!B.path) {
      const t = $('#trail');
      if (t) t.innerHTML = '';
      if (!B.places) B.places = await ask('places');
      const l = B.places.places;
      a.innerHTML =
        '' +
        (B.places.all
          ? ''
          : may(phone())
            ? `<div class="empty card">${I('lock')}<b>The phone doesn't share its folders yet</b>` +
              '<p>Its owner decides that, on the phone. This page fills by itself afterwards.</p>' +
              `<p style="margin-top:16px">${askFor('files')}</p>${answer('files')}</div>`
            : `<div class="card row" style="margin-bottom:12px">${I('lock')}<span class="t sp">The phone shares ` +
              'only what you allow. To see all folders, open LinkWand on the phone, then Settings, All ' +
              'files.</span></div>') +
        `${l.length ? '<div class="list">' : '<div hidden>'}` +
        l
          .map(
            (p, i) =>
              `<button class="it" data-i="${i}"><span class="ic">${I(p.kind === 'drive' ? 'hard-drive' : 'folder')}` +
              `</span><div class="t"><div>${esc(p.name)}</div>` +
              (p.total ? `<small>${size(p.free)} free of ${size(p.total)}</small>` : '') +
              `</div>${I('chevron-right')}</button>`,
          )
          .join('') +
        '</div>';
      a.onclick = e => {
        const b = e.target.closest('[data-i]');
        if (b) {
          B.root = l[b.dataset.i];
          B.path = B.root.path;
          B.list = null;
          files();
        }
      };
      return;
    }
    if (!B.list) B.list = (await ask('ls', { path: B.path })).items;
    const rest = B.path.slice(B.root.path.length).split('/').filter(Boolean);
    const t = $('#trail');
    if (t)
      t.innerHTML =
        `<button data-to="">Phone</button>${I('chevron-right')}<button data-to="${esc(B.root.path)}">` +
        `${esc(B.root.name)}</button>` +
        rest
          .map(
            (r, i) =>
              `${I('chevron-right')}<button data-to="${esc(B.root.path + '/' + rest.slice(0, i + 1).join('/'))}">` +
              `${esc(r)}</button>`,
          )
          .join('');
    a.innerHTML =
      '<div class="list">' +
      (B.list.length
        ? B.list
            .map((f, i) => {
              const k = JSON.stringify({ path: B.path + '/' + f.n, n: f.n });
              return (
                `<button class="it" data-i="${i}" ` +
                (f.d ? '' : `data-k="${esc(k)}" data-b="${+f.s || 0}" aria-pressed="${B.sel.has(k)}"`) +
                `><span class="ic">${I(icon(f.n, f.d))}</span><div class="t"><div>${esc(f.n)}</div><small>` +
                `${f.d ? '' : size(f.s) + ', '}${when(f.m)}</small></div>` +
                (f.d ? I('chevron-right') : `<span class="pick">${B.sel.has(k) ? I('check') : I('plus')}</span>`) +
                '</button>'
              );
            })
            .join('')
        : `<div class="empty">${I('folder')}<b>Empty folder</b></div>`) +
      '</div>';
    const o = $('#view');
    if (o) {
      o.innerHTML =
        `<p class="tip">${I('hand')}<span>` +
        (native
          ? 'Drop things here to put them in this folder, or drag them out to save them.'
          : 'Drop things on the app to put them in this folder.') +
        '</span></p>' +
        (rest.length || !/drive/.test(B.root.kind || '')
          ? `<button class="b" id="whole">${I('download')}Save this whole folder</button>`
          : '');
      o.onclick = e => {
        if (e.target.closest('#whole')) keep([{ path: B.path, n: B.path.split('/').pop() }]);
      };
    }
    if (t)
      t.onclick = e => {
        const c = e.target.closest('[data-to]');
        if (c) {
          B.path = c.dataset.to || null;
          B.list = null;
          B.from = null;
          files();
          $('#page').scrollTop = 0;
        }
      };
    a.onclick = e => {
      const b = e.target.closest('[data-i]');
      if (!b) return;
      const f = B.list[b.dataset.i];
      if (f.d) {
        B.path += '/' + f.n;
        B.list = null;
        B.from = null;
        files();
        $('#page').scrollTop = 0;
      } else choose(b, e);
    };
  } catch (e) {
    a.innerHTML =
      `<div class="empty card">${I('triangle-alert')}<b>Couldn't look there</b>${esc(e.message)}<br><br>` +
      '<button class="b" id="back">Back</button></div>';
    $('#back').onclick = () => {
      B.path = null;
      B.list = null;
      files();
    };
  }
}

// ---- settings ----
const THEMES = [
  ['moss', 'Moss', '#7dffb0,#2fb7c9', '#070d0a'],
  ['aurora', 'Aurora', '#35e0ff,#9a6bff', '#070a13'],
  ['ember', 'Ember', '#ffb057,#ff4f7b', '#120a0a'],
  ['ink', 'Ink', '#fff,#8d8d96', '#000'],
  ['paper', 'Paper', '#0a63e0,#7a3ff2', '#f3f5fa'],
];
/** A folder in Settings: where it is, another one, and the way back. */
function spot(k, n, to) {
  const own = S.settings[k],
    gone = own && own !== to;
  return (
    `<div class="set wrap"><div class="t">${n}<small class="path">${esc(to)}</small>` +
    (gone
      ? `<small class="warn">${esc(own)} isn't there right now</small>`
      : own
        ? ''
        : `<small>${k === 'photos' && S.settings.inbox ? 'With the other files' : 'The usual folder'}</small>`) +
    '</div><div class="row">' +
    (own ? `<button class="b" data-usual="${k}">Use the usual</button>` : '') +
    `<button class="b" data-where="${k}">${I('folder')}Change</button></div></div>`
  );
}
function settings(m) {
  const s = S.settings;
  const sw = (k, n, d) =>
    `<div class="set"><div class="t">${n}${d ? `<small>${d}</small>` : ''}</div>` +
    `<button class="sw" role="switch" aria-checked="${!!s[k]}" aria-label="${n}" data-k="${k}" id="s-${k}` +
    '"></button></div>';
  put(
    m,
    'settings',
    '<div><h1 style="margin-bottom:16px">Settings</h1><h2 class="sec">Phones</h2><div class="list">' +
      S.phones
        .map(
          p =>
            `<div class="it"><span class="ic">${I('smartphone')}</span><div class="t"><div>${esc(p.name)}</div>` +
            `<small>${p.on ? 'Connected' : 'Not here right now'}</small></div><button class="b bad" data-unpair="` +
            `${p.id}">Unpair</button></div>`,
        )
        .join('') +
      '<div class="it"><div class="t dim">' +
      (S.phones.length ? 'Pair another phone with this PC' : 'No phone is paired') +
      `</div><button class="b" id="addp">${I('qr-code')}Show code</button></div></div>` +
      (may(phone())
        ? `<h2 class="sec">What ${esc(phone().name)} allows</h2><div class="list">` +
          ALLOWS.filter(([k]) => may(phone())[k])
            .map(([k, i, n]) => {
              const v = may(phone())[k];
              return (
                `<div class="it"><span class="ic">${I(i)}</span><div class="t"><div>${n}</div><small>` +
                (v === 'yes' ? 'Allowed' : v === 'some' ? 'Only the photos picked there' : 'Off') +
                '</small></div>' +
                (v === 'yes' ? '' : `<button class="b" data-please="${k}">Ask on the phone</button>`) +
                '</div>'
              );
            })
            .join('') +
          '</div>'
        : '') +
      '<h2 class="sec">What the phone may do</h2><div class="list">' +
      sw('control', 'Mouse and keyboard', 'Also volume, lock and sleep') +
      `${sw('browse', 'See files on this PC')}` +
      sw('change', 'Make folders, rename, and move to the Recycle Bin') +
      sw('grab', 'Point to grab', 'Aim the phone at the screen and take what is there') +
      `${sw('shots', 'See pictures of the screen')}${sw('links', 'Open web pages here')}` +
      sw('webcam', 'Be the webcam', 'Only a tap on the phone turns its camera on') +
      sw(
        'stop_key',
        'Stop shortcut',
        '<kbd>Ctrl</kbd> <kbd>Alt</kbd> <kbd>.</kbd> pauses the phone at once, and lets it in again',
      ) +
      '</div><h2 class="sec" id="set-notices">Notifications from the phone</h2><div class="list">' +
      `${noticesSet(sw)}</div><h2 class="sec">Clipboard</h2><div class="list">` +
      `${sw('clip_out', 'Copies here go to the phone')}${sw('clip_in', 'Copies on the phone come here')}` +
      `${sw('clip_pictures', 'Pictures too')}</div><h2 class="sec">Files</h2><div class="list">` +
      `${spot('inbox', 'Save files in', S.inbox)}${spot('photos', 'Save photos and videos in', S.album)}` +
      `${sw('hidden', 'Show hidden files on the phone')}</div><h2 class="sec">Look</h2>` +
      '<div class="card col"><div class="themes">' +
      THEMES.map(
        ([k, n, g, b]) =>
          `<button class="th" aria-pressed="${s.theme === k}" data-theme-to="${k}">` +
          `<i style="background:linear-gradient(135deg,${g}) padding-box,${b}` +
          `;background:radial-gradient(circle at 70% 35%,${g.split(',')[0]},${g.split(',')[1]} 38%,${b}` +
          ` 80%)"></i>${n}</button>`,
      ).join('') +
      '</div><div class="row"><span class="sp">Movement</span><div class="tabs" role="group">' +
      [
        ['full', 'Full'],
        ['off', 'Still'],
      ]
        .map(([k, n]) => `<button aria-pressed="${s.motion === k}" data-motion-to="${k}">${n}</button>`)
        .join('') +
      '</div></div></div><div class="list" style="margin-top:12px">' +
      sw('glow', 'Light on the desktop', 'A short glow at the pointer when something arrives') +
      sw('notes', 'Tell me through Windows', 'When files arrive, or a phone wants to pair') +
      '</div><h2 class="sec">This PC</h2><div class="list">' +
      sw('start', 'Start with Windows', 'It waits quietly beside the clock') +
      '<div class="set wrap"><div class="t">Address of the phone<small>Only if the two don\'t find each ' +
      'other, for example 192.168.1.20:47111. The phone shows it under Settings.</small></div>' +
      '<input class="field" id="addr" style="flex:1 1 130px;min-width:0;max-width:220px" value="' +
      `${esc(S.addrs.join(', '))}" aria-label="Address of the phone">` +
      '<button class="b" id="addrs">Save</button></div><div class="set"><div class="t">LinkWand ' +
      `${esc(S.version)}<small>By URUJ Labs. Icons by Lucide.</small></div></div></div></div>`,
    () => {
      m.onclick = e => {
        const t = e.target.closest('button');
        if (!t || page !== 'settings') return;
        const d = t.dataset;
        if (d.k) {
          const v = t.getAttribute('aria-checked') !== 'true';
          t.setAttribute('aria-checked', v);
          run(call('set', { key: d.k, value: v }));
        }
        if (d.themeTo) run(call('set', { key: 'theme', value: d.themeTo }));
        if (d.usual) run(call('set', { key: d.usual, value: null }));
        if (d.where)
          (async () => {
            if (!native) return toast('Only in the app');
            const p = await call('app:folder');
            if (p) run(call('set', { key: d.where, value: p }));
          })();
        if (d.motionTo) run(call('set', { key: 'motion', value: d.motionTo }));
        if (d.unpair) {
          const p = S.phones.find(x => x.id === d.unpair);
          sheet(
            `<div class="col"><h1>Unpair ${esc(p.name)}?</h1>` +
              '<p class="dim">It loses access to this PC at once. To use it again, scan a new code.</p>' +
              '<div class="row"><button class="b bad" id="un">Unpair</button>' +
              '<button class="b" data-x>Keep it</button></div></div>',
            (s, c) => {
              $('#un').onclick = () => {
                c();
                run(call('unpair', { id: p.id }));
              };
            },
          );
        }
      };
      $('#quietapps').onclick = noticesQuiet;
      $('#addp').onclick = () => {
        sub.pair = true;
        run(call('pair', { on: true }));
        go('home');
      };
      $('#addrs').onclick = () => {
        const l = $('#addr')
          .value.split(/[,\s]+/)
          .filter(Boolean)
          .map(x => (x.includes(':') ? x : x + ':47111'));
        run(
          call('addrs', { list: l }).then(n =>
            toast(
              n < l.length ? "That doesn't look like an address" : l.length ? 'Saved, trying it now' : 'Cleared',
              n < l.length,
            ),
          ),
        );
      };
    },
  );
}

const TIPS = [
  [
    'Start',
    [
      [
        'qr-code',
        'Pair a phone',
        'Install LinkWand on the phone, tap Scan the code and point it at the code here. Then say yes on ' +
          'this screen. Both have to be on the same Wi-Fi.',
      ],
      [
        'shield-check',
        'What the phone allows',
        'Photos, files, its notifications, the camera and running in the background are asked on the phone, ' +
          'one at a time. If something is off, press Ask on the phone here. The question comes up there, and ' +
          'the page here fills by itself once it is allowed.',
      ],
      [
        'battery-charging',
        'If the link drops after a while',
        'Some phones close apps to save battery. In LinkWand on the phone, open Settings and allow Stay ' +
          'awake for your PC. Its guide has the extra steps for each brand.',
      ],
    ],
  ],
  [
    'Clipboard',
    [
      [
        'clipboard',
        'One clipboard',
        'Copy here, paste there. From the phone it takes one tap: the button in Quick Settings, or Send to ' +
          'PC in the menu over selected text.',
      ],
      [
        'arrow-down-left',
        'On and off, each way',
        'Two switches at the top: copies to the phone, and copies from it. The phone has the same two, and ' +
          'they are in the menu beside the clock too. While a way is off nothing is kept for later, and To ' +
          'phone still sends just that one.',
      ],
      [
        'clipboard-copy',
        'Copies',
        'The last 30 things copied on either side, to use again. They are gone when LinkWand closes, and ' +
          'what a password manager marks as private never gets there.',
      ],
    ],
  ],
  [
    'Files and photos',
    [
      [
        'send',
        'Send files and folders',
        'Drop them anywhere on this window: any kind of file, and whole folders with everything in them, ' +
          "empty ones too. Or right click a file, Send to, My phone. If something can't be read, or is only a " +
          'link, both devices say its name. A name that starts with a dot gets a _ in front, because Android ' +
          'hides such files. On the phone, use Share and pick LinkWand.',
      ],
      [
        'folder',
        'Drop into a folder on the phone',
        'Open Browse phone, Files, and a folder. What you drop now goes right in there, or into the folder ' +
          'below the pointer. A line at the bottom says where.',
      ],
      [
        'hand',
        'Drag things off the phone',
        'In Browse phone, take hold of a photo, a file or a folder and drag it out of the window. A small ' +
          'card follows the pointer and names the folder it would land in: the desktop, or a folder that is ' +
          'open in Explorer. Several chosen ones go together. <kbd>Esc</kbd>, or letting go on LinkWand, puts ' +
          'them back.',
      ],
      [
        'images',
        'Browse the phone',
        'See its photos and folders here and save what you want, without a cable. New photos show up by themselves.',
      ],
      [
        'layout-grid',
        'Albums and order',
        'Albums shows the folders of the phone, like Camera and Screenshots, each with its number of photos. ' +
          'Above the photos you can show only photos, videos or screenshots, choose the order, by when they ' +
          'were taken, when they came to the phone, or how large they are, and go straight to a month. It ' +
          'stays that way until you change it. Albums made inside an app, like Google Photos, are kept by that ' +
          "app and don't show up here.",
      ],
      [
        'folder',
        'Where things are saved',
        'Without a choice everything lands in Downloads, in the folder From phone. In Settings you can ' +
          'choose a folder for files and another one for photos and videos, and go back with one click. Save ' +
          'to… asks for a folder just this once. If a chosen folder is gone, things go to the usual place and ' +
          'Transfers says so.',
      ],
      [
        'check',
        'Choose several',
        'Click files, or the ring on a photo. Hold <kbd>Shift</kbd> for everything in between, ' +
          '<kbd>Ctrl</kbd> <kbd>A</kbd> takes all and <kbd>Esc</kbd> none. A bar at the bottom shows how many ' +
          'and how large, with Save to this PC. Saving clears the choice, and Transfers has Try again if one ' +
          'fails.',
      ],
      [
        'download',
        'Transfers',
        'Everything that moves, with Open and Show in folder. If the link breaks, it goes on where it ' +
          'stopped. What failed or was stopped has Try again. ',
      ],
    ],
  ],
  NOTICE_TIPS,
  [
    'Control and grab',
    [
      [
        'mouse-pointer-2',
        'Trackpad',
        'Lay the phone flat and slide. Tap to click, two fingers to scroll or right click, three fingers for ' +
          "windows and desktops. Type opens the phone's keyboard.",
      ],
      [
        'hand',
        'Lean back',
        'Hold the round pad, turn the phone, and the pointer follows. Media and volume are under your thumb.',
      ],
      [
        'scan-line',
        'Point to grab',
        'Hold the phone up at this screen and rest the crosshair on something. Its name says what you would ' +
          'get. Tap Grab, and it is on your phone. In a web page it finds the link you aim at, also on the ' +
          'picture of a video or a product. The light on the phone holds on to the nearest link, file or ' +
          'window while your hand shakes, and Tune on the phone says how strongly. Text gives you the words of ' +
          'any window, and Picture a picture of it. In File Explorer it takes the file you aim at, what is ' +
          'selected, or the folder of the tab you see. Swipe up to throw something back.',
      ],
    ],
  ],
  [
    'Webcam',
    [
      [
        'video',
        'Phone as webcam',
        'Tap Webcam on the phone, then Go live, and pick LinkWand Webcam in your call. Looks, backgrounds, ' +
          'light and your name are on the Webcam page here.',
      ],
      [
        'mic',
        'Phone as microphone',
        "Your call can keep this PC's own microphone. To use the phone's, tap Use this phone's microphone " +
          "there while you're live. The PC needs a virtual audio cable for it, and Microphone on the Webcam " +
          'page says how that works. It is off until you switch it on, and Mute closes it for real.',
      ],
      [
        'smartphone',
        'Upright or sideways',
        'Both work, and you can turn the phone during a call. Held upright, you stay as large as sideways. ' +
          'Your background fills the sides, or a soft blur of your room when you have none. On the phone, the ' +
          'bright part of the preview is what others see.',
      ],
      [
        'crop',
        'Follow me and Closer',
        'Under Framing on the Webcam page. Follow me keeps your whole head in the picture while you move, ' +
          'and waits when you leave. Without it the picture is set up once by where you sit, and only moves ' +
          'again after your head has been cut off for a moment. Closer zooms in on you, and so does Zoom under ' +
          'Camera while it shows you.',
      ],
      [
        'flip-horizontal-2',
        'Words look backwards?',
        'Meet, Zoom and Teams show you your own picture as in a mirror, so the away card and words you hold ' +
          'up look backwards to you. Others read them properly. Leave Mirror for others off.',
      ],
      [
        'sun',
        'A dark room',
        'Light on your face does more than any setting: a lamp or a window in front of you, never behind. In ' +
          'the dark every camera gets grainy, and the edge around you gets rougher. Under Light, Help in a ' +
          'dark room takes out some of the grain and is on by itself.',
      ],
      [
        'layers',
        'Face to desk',
        'Tip the phone so its camera looks down, and the picture cuts to your desk. Tip it back for your face.',
      ],
      [
        'user',
        'Face, Desk and Away',
        'Three buttons for what others see. Face shows you, with your look. Desk is for a phone that looks ' +
          'down at your table: others see it plain and whole, so looks and Follow me are off there. The back ' +
          'camera is the better one for it, and a button offers it. Away hides you behind a card with your ' +
          'words, until you press Face or Desk.',
      ],
      [
        'coffee',
        'Short break',
        'Put a hand over the lens, or press Away: others see your away card instead of you. After the button ' +
          'only Face or Desk shows you again, so you can pick the phone up.',
      ],
      [
        'power',
        'When it ends',
        'The phone always shows that it is live, and one tap there stops it. The Stop button here does too. ' +
          'The phone rests its camera while no program looks.',
      ],
    ],
  ],
  [
    'Stop and private',
    [
      [
        'pause',
        'Stop it',
        'The Pause button at the top, or <kbd>Ctrl</kbd> <kbd>Alt</kbd> <kbd>.</kbd> on this keyboard, stops ' +
          'the phone at once. In Settings you can switch off single things, like the mouse or seeing the ' +
          'screen.',
      ],
      ['bell-ring', 'Find the phone', 'Ring my phone on the first page makes it ring, even when it is on silent.'],
      [
        'lock',
        'Private',
        'Only a phone you paired gets in. Everything is encrypted and stays on your own network. There is no account.',
      ],
      [
        'triangle-alert',
        "What it can't do",
        'Windows protects the lock screen, the "allow changes" question and programs run as administrator, ' +
          "like Task Manager. The phone's pointer moves across them, with a small lock beside it, but clicks " +
          "and keys don't get in. Use the real mouse there. When such a program is in front, moving the " +
          'pointer from the phone puts it in the background, without closing it, because Windows would ignore ' +
          'the phone everywhere else too.',
      ],
      [
        'wifi-off',
        "They don't find each other",
        'Check that both are on the same Wi-Fi, not a guest network, and that no VPN is on. Otherwise type ' +
          "the phone's address in Settings here. The phone shows it at the end of its Settings.",
      ],
    ],
  ],
];
function guide(m) {
  put(
    m,
    'guide',
    '<div><h1 style="margin-bottom:4px">What you can do</h1>' +
      TIPS.map(
        ([h, l]) =>
          `<h2 class="sec">${h}</h2><div class="guide">` +
          l
            .map(
              ([i, t, d]) =>
                `<div class="card"><span class="ic">${I(i)}</span><h3>${t}</h3><p class="dim">${d}</p></div>`,
            )
            .join('') +
          '</div>',
      ).join('') +
      '</div>',
  );
}

// Files dropped in a normal browser have no path; the app's own window handles drops itself.
addEventListener('contextmenu', e => {
  if (!e.target.closest('input')) e.preventDefault();
});
document.addEventListener('visibilitychange', () => {
  if (!document.hidden) {
    refresh();
  }
});
refresh().then(() => {
  if (S && S.pairing && !S.phones.length) go('home');
  if (S && S.phones.length) setTimeout(() => burst(), 250);
});
