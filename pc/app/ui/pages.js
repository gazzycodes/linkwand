// The frame around the pages: the menu, the head and going from one page to another.
'use strict';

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
