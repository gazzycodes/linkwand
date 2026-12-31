'use strict';
// The phone's notifications: a card for each. A card is changed in place, so nothing jumps and no half-written answer
// is lost.
const Notice = {
  list: [],
  pics: new Map(),
  typed: new Map(),
  open: new Set(),
  long: new Set(),
  fresh: new Set(),
  busy: false,
  again: false,
  looks: false,
  asked: 0,
  late: null,
};

const NOTICE_TIPS = [
  'Notifications',
  [
    [
      'message-square',
      "The phone's notifications here",
      "They pop up on this PC as Windows' own, and stay on the Notifications page until they are cleared. " +
        'On the phone: Settings, Notifications on the PC. Android asks there once.',
    ],
    [
      'reply',
      'Answer from here',
      'Messages have a box for your answer, in the pop-up and on the page. It goes out through the app on ' +
        "your phone, as if you had typed it there. If it can't go out, your words stay in the box.",
    ],
    [
      'x',
      'Clear once',
      'Clear a notification here and it is gone on the phone, and the other way round. In Settings you can ' +
        'keep them on the phone instead.',
    ],
    [
      'bell-off',
      'Too many?',
      'Press the dots on a notification: that app can stop popping up on this PC, or stop coming at all. ' +
        'The phone has the full list of apps, and there you can also pick only the few you want.',
    ],
    [
      'key-round',
      'Codes',
      'A sign-in code comes with a Copy button, and stays out of the clipboard history of Windows. Since ' +
        'Android 15 the phone hides many codes from other apps. Then only its app and a short note show up ' +
        'here.',
    ],
    [
      'moon',
      'Quiet times',
      'Do not disturb on Windows and on the phone both count, and while this PC is locked nothing pops up. ' +
        'Afterwards you get one short summary. Calls, music and things that only show progress never come.',
    ],
    [
      'eye-off',
      'What they say stays private',
      'It travels encrypted from your phone to this PC and nowhere else, and is never saved: it is gone ' +
        'when LinkWand closes. In Settings the pop-ups can leave out the words, for when others see your ' +
        'screen.',
    ],
    [
      'keyboard',
      'With the keyboard',
      'On the Notifications page, <kbd>↑</kbd> and <kbd>↓</kbd> move between them, <kbd>R</kbd> answers ' +
        'and <kbd>Del</kbd> clears.',
    ],
  ],
];

const noticeMoves = () => S?.settings.motion !== 'off' && !matchMedia('(prefers-reduced-motion:reduce)').matches;
/** Moves the page and nothing around it. */
const noticeTo = (e, above) => {
  const p = $('#page');
  p.scrollTop += e.getBoundingClientRect().top - p.getBoundingClientRect().top - above;
};
const noticeCard = n => document.querySelector(`#shelf [data-n="${n}"]`);
/** One line on the first page, only when there is something. */
function newsRow() {
  const c = S.notices;
  if (!S.settings.notices || !c?.all) return '';
  return (
    `<button class="card news${c.new ? ' new' : ''}"><span class="ic">${I('bell')}</span><span class="t">` +
    '<b>' +
    (c.new ? `${c.new} new notification${c.new > 1 ? 's' : ''}` : `${c.all} notification${c.all > 1 ? 's' : ''}`) +
    `</b><small>${c.new ? 'From your phone' : 'On your phone, all seen'}</small></span>` +
    `${I('chevron-right')}</button>`
  );
}
function noticesNews() {
  if (page === 'notices') noticesLoad();
  else if (page === 'home') {
    const n = $('.news-at'),
      h = newsRow();
    if (n && n.innerHTML !== h && !isHeld(n)) n.innerHTML = h;
  }
}

// ---- looking at them ----
/** While somebody looks at this page nothing has to pop up, and what is on it counts as seen. */
function noticesLook(on) {
  if (Notice.looks === on) return;
  Notice.looks = on;
  if (!on) Notice.fresh.clear();
  call('notices:look', { on }).catch(() => {});
}
const noticesSeen = () => noticesLook(page === 'notices' && !document.hidden && document.hasFocus());
addEventListener('focus', () => {
  if (page === 'notices') noticesLoad();
});
addEventListener('blur', () => noticesLook(false));
document.addEventListener('visibilitychange', noticesSeen);

async function noticesLoad() {
  if (Notice.busy) {
    Notice.again = true;
    return;
  }
  Notice.busy = true;
  try {
    const r = await call('notices'),
      was = new Set(Notice.list.map(o => o.n));
    Notice.list = r.list;
    r.list.forEach(o => {
      if (o.new) Notice.fresh.add(o.n);
      if (o.draft && !Notice.typed.has(o.n)) Notice.typed.set(o.n, o.draft);
      if (o.draft) Notice.open.add(o.n);
    });
    if (page === 'notices') {
      if (r.ask) {
        Notice.asked = r.ask;
        const o = r.list.find(o => o.n === r.ask);
        if (o?.reply && o.here) Notice.open.add(r.ask);
      }
      // A button somebody is pressing stays where it is. The page is painted once more when they let go.
      if (isHeld($('#shelf'))) Notice.late ||= was;
      else noticesDraw(was);
      if (r.list.some(o => o.new) && Notice.looks) await call('notices:look', { on: true });
      noticesSeen();
    }
  } catch (e) {}
  Notice.busy = false;
  if (Notice.again) {
    Notice.again = false;
    noticesLoad();
  }
}

function noticesPage(m) {
  if (
    put(
      m,
      'notices',
      '<div id="notices"><div class="head"><h1>Notifications</h1>' +
        '<button class="b" id="n-set" title="Settings" aria-label="Settings for notifications">' +
        `${I('settings')}<span class="wide">Settings</span></button><button class="b" id="n-clear">` +
        `${I('check')}Clear all</button></div><div id="n-none"></div><div id="shelf" role="list"></div></div>`,
      () => {
        m.onclick = noticesClick;
        Notice.list = [];
        $('#n-set').onclick = () => {
          go('settings');
          noticeTo($('#set-notices'), 12);
        };
        $('#n-clear').onclick = () => {
          const all = [...document.querySelectorAll('#shelf>[data-n]')];
          all.slice(0, 12).forEach((c, i) => noticeAway(c, i * 35));
          setTimeout(() => run(call('notices:clear', { all: true }).finally(noticesLoad)), noticeMoves() ? 260 : 0);
        };
        $('#shelf').onsubmit = e => {
          e.preventDefault();
          noticeSend(+e.target.closest('[data-n]').dataset.n);
        };
        $('#shelf').oninput = e => {
          const c = e.target.closest('[data-n]');
          Notice.typed.set(+c.dataset.n, e.target.value);
          $('.go', c).disabled = !e.target.value.trim();
        };
      },
    )
  )
    noticesLoad();
  noticesNone();
  if (Notice.late) noticesDraw(Notice.late);
}

/** Why the page is empty, and what helps. */
function noticesNone() {
  const s = S.settings,
    p = phone(),
    m = may(p),
    say = (i, t, d, b = '') =>
      `<div class="empty card">${I(i)}<b>${t}</b>${d}${b ? `<div class="help">${b}</div>` : ''}</div>`;
  let h = '';
  if (!p)
    h = say(
      'smartphone',
      'No phone yet',
      'Pair one, and its notifications can come here.',
      '<button class="b go" data-to="home">Pair a phone</button>',
    );
  else if (!s.notices)
    h = say(
      'bell-off',
      'Switched off on this PC',
      'Your phone keeps its notifications to itself.',
      '<button class="b go" data-switch>Switch on</button>',
    );
  else if (Notice.list.length) h = '';
  else if (!p.on) h = say('wifi-off', `${esc(p.name)} isn't here right now`, 'Its notifications come back with it.');
  else if (p.notices == null)
    h = say('download', 'Your phone has an older LinkWand', 'Update it there, then its notifications can come here.');
  else if (m && m.notices !== 'yes')
    h = say(
      'message-square',
      "See and answer your phone's notifications here",
      'Android asks you once on the phone. You choose there which apps may come.',
      askFor('notices') + answer('notices'),
    );
  else if (!p.notices)
    h = say(
      'bell-off',
      'Switched off on the phone',
      'In LinkWand on the phone, open Settings, then Notifications on the PC.',
    );
  else h = say('bell', 'All quiet', 'What arrives on your phone shows up here.');
  const n = $('#n-none');
  if (n.dataset.h !== h && !isHeld(n)) {
    n.innerHTML = h;
    n.dataset.h = h;
  }
  $('#n-clear').disabled = !Notice.list.length || !s.notices;
  $('#shelf').hidden = !s.notices;
}

// ---- a card ----
/** Words with their web addresses to press. */
const noticeWords = t =>
  String(t ?? '')
    .split(/(https?:\/\/[^\s<>"']+[^\s<>"'.,;:!?)\]])/g)
    .map((x, i) => (i % 2 ? `<button class="web" data-web="${esc(x)}">${esc(x)}</button>` : esc(x)))
    .join('');
function noticeSays(o) {
  const lines = (o.lines || []).slice(-5),
    told = lines.length
      ? lines
          .map(
            (l, i) =>
              `<p class="say${l.me ? ' me' : ''}">` +
              (l.who && !l.me && l.who !== o.title && l.who !== lines[i - 1]?.who
                ? `<small>${esc(l.who)}</small>`
                : '') +
              `<span>${noticeWords(l.text)}</span></p>`,
          )
          .join('')
      : o.text
        ? `<p class="words">${noticeWords(o.text)}</p>`
        : '';
  return (
    `<div class="top"><b>${esc(o.name)}</b>${o.sub ? `<span class="sub">${esc(o.sub)}</span>` : ''}<time>` +
    `${when(o.at)}</time></div>` +
    (o.title && o.title !== o.name ? `<h3>${esc(o.title)}</h3>` : '') +
    (o.hidden ? `<p class="kept">${I(o.hidden === 'code' ? 'key-round' : 'eye-off')}${esc(o.why)}</p>` : '') +
    `<div class="body${lines.length ? ' talk' : ''}${Notice.long.has(o.n) ? ' long' : ''}">` +
    `${told && `<div>${told}</div>`}</div><button class="b more" data-long hidden>Show all</button>` +
    o.sent.map(t => `<p class="say me sent"><span>${esc(t)}</span><small>${I('check')}Sent</small></p>`).join('') +
    (o.code
      ? `<div class="code"><b>${esc(o.code)}</b><button class="b go" data-code>${I('clipboard-copy')}` +
        'Copy code</button></div>'
      : '')
  );
}
const noticeDoes = o =>
  !o.here
    ? '<p class="dim small">The phone isn\'t here right now.</p>'
    : '' +
      (o.reply && !o.hidden && !Notice.open.has(o.n)
        ? `<button class="b" data-reply>${I('reply')}Reply</button>`
        : '') +
      (o.hidden ? '' : o.acts.map(a => `<button class="b" data-act="${esc(a.k)}">${esc(a.n)}</button>`).join(''));
const noticeBox = o =>
  !(o.reply && o.here && !o.hidden && Notice.open.has(o.n))
    ? ''
    : '<form>' +
      (o.reply.quick.length
        ? '<div class="quick">' +
          o.reply.quick.map((q, i) => `<button type="button" class="b" data-quick="${i}">${esc(q)}</button>`).join('') +
          '</div>'
        : '') +
      '<div class="row"><input class="field" maxlength="4000" autocomplete="off" placeholder="' +
      `${esc(o.reply.label || 'Your answer')}" aria-label="Your answer to ${esc(o.title || o.name)}">` +
      `<button class="b go">${I('send')}Send</button></div></form>`;

function noticesDraw(was) {
  const shelf = $('#shelf');
  if (!shelf) return;
  was = Notice.late || was;
  Notice.late = null;
  noticesNone();
  const first = !shelf.children.length,
    now = new Set(Notice.list.map(o => String(o.n)));
  for (const c of [...shelf.children]) if (!now.has(c.dataset.n) && !c.dataset.gone) noticeAway(c, 0);
  let at = null;
  for (const o of Notice.list) {
    let c = noticeCard(o.n);
    if (c?.dataset.gone) continue;
    if (!c) {
      c = E(
        `<article class="card" role="listitem" tabindex="0" data-n="${o.n}"><div class="face"></div>` +
          '<div class="in"><div class="what"></div><div class="box"></div><p class="err" role="alert"></p>' +
          '<div class="can"></div></div><div class="side">' +
          `<button class="b sq" data-menu title="More" aria-label="More for ${esc(o.name)}">${I('ellipsis')}` +
          `</button><button class="b sq" data-clear title="Clear" aria-label="Clear this one">${I('x')}` +
          '</button></div></article>',
      );
      noticeFace(c, o);
      at ? at.after(c) : shelf.prepend(c);
      if (!first && !was.has(o.n)) noticeComes(c);
    } else {
      let p = c.previousElementSibling;
      while (p?.dataset.gone) p = p.previousElementSibling;
      if (p !== at) at ? at.after(c) : shelf.prepend(c);
    }
    at = c;
    c.classList.toggle('new', Notice.fresh.has(o.n));
    const part = (q, h) => {
      const e = $(q, c);
      if (e.dataset.h === h) return false;
      const f = e.contains(document.activeElement) ? document.activeElement.dataset : null;
      e.innerHTML = h;
      e.dataset.h = h;
      if (f) ((Object.keys(f)[0] && $(`[data-${Object.keys(f)[0]}]`, e)) || c).focus({ preventScroll: true });
      return true;
    };
    if (part('.what', noticeSays(o))) {
      const b = $('.body', c),
        all = Notice.long.has(o.n);
      const cut = !all && b.firstElementChild?.offsetHeight > b.clientHeight + 2;
      b.classList.toggle('cut', cut);
      $('.more', c).hidden = !all && !cut;
      $('.more', c).textContent = all ? 'Show less' : 'Show all';
    }
    part('.can', noticeDoes(o));
    const typing = c.querySelector('input') === document.activeElement;
    if (part('.box', noticeBox(o))) {
      const i = $('input', c);
      if (i) {
        i.value = Notice.typed.get(o.n) || '';
        if (typing) i.focus({ preventScroll: true });
      }
    }
    const i = $('input', c);
    if (i) {
      i.disabled = o.busy;
      const b = $('.go', c.querySelector('form'));
      b.disabled = o.busy || !i.value.trim();
      c.classList.toggle('busy', o.busy);
    }
    $('.err', c).textContent = o.err || '';
  }
  if (Notice.asked) {
    const c = noticeCard(Notice.asked);
    Notice.asked = 0;
    if (c) {
      noticeTo(c, 90);
      ($('input', c) || c).focus({ preventScroll: true });
      noticeSweep(c);
    }
  }
}

/** Its picture, and a light behind it in the colour of the app. */
async function noticeFace(c, o) {
  const get = (what, key, type) => {
    if (!Notice.pics.has(key)) {
      if (Notice.pics.size > 150) Notice.pics.clear();
      Notice.pics.set(
        key,
        call('notices:' + what, { n: o.n }).then(
          r => `data:image/${type};base64,${r.data}`,
          () => {
            Notice.pics.delete(key);
            return '';
          },
        ),
      );
    }
    return Notice.pics.get(key);
  };
  const box = $('.face', c);
  box.textContent = (o.name || '?').slice(0, 1).toUpperCase();
  const img = async (u, k) => {
    if (!u) return null;
    const i = new Image();
    i.alt = '';
    i.className = k;
    i.src = u;
    await i.decode().catch(() => {});
    return i.naturalWidth ? i : null;
  };
  const [a, f] = await Promise.all([
    get('icon', 'icon ' + o.app, 'png').then(u => img(u, 'app')),
    o.face ? get('face', `face ${o.n} ${o.at}`, 'png').then(u => img(u, 'who')) : null,
  ]);
  if (a || f) box.replaceChildren(...[f, a].filter(Boolean));
  box.classList.toggle('two', !!(a && f));
  if (a) c.style.setProperty('--tint', noticeTint(a));
  if (o.pic) {
    const i = await img(await get('pic', `pic ${o.n} ${o.at}`, 'jpeg'), 'pic');
    if (i) {
      $('.pic', c)?.remove();
      $('.what', c).after(i);
      i.onclick = () =>
        sheet(`<div class="col"><img src="${i.src}" alt=""><button class="b" data-x>Close</button></div>`);
    }
  }
}
function noticeTint(i) {
  const n = 12,
    k = document.createElement('canvas');
  k.width = k.height = n;
  const g = k.getContext('2d', { willReadFrequently: true });
  g.drawImage(i, 0, 0, n, n);
  const d = g.getImageData(0, 0, n, n).data;
  let r = 0,
    v = 0,
    b = 0,
    w = 0.001;
  for (let p = 0; p < d.length; p += 4) {
    const most = Math.max(d[p], d[p + 1], d[p + 2]),
      least = Math.min(d[p], d[p + 1], d[p + 2]),
      x = (most - least + 4) * d[p + 3];
    r += d[p] * x;
    v += d[p + 1] * x;
    b += d[p + 2] * x;
    w += x;
  }
  return `rgb(${[r, v, b].map(x => Math.round(x / w)).join(' ')})`;
}

// ---- movement: only when something happens ----
function noticeSweep(c) {
  if (!noticeMoves()) return;
  const l = E('<i class="sweep" aria-hidden="true"></i>');
  c.append(l);
  setTimeout(() => l.remove(), 1100);
}
function noticeComes(c) {
  if (!noticeMoves()) return;
  const h = c.offsetHeight;
  c.animate(
    [
      { height: 0, marginBottom: '-10px', opacity: 0, transform: 'translateX(46px) scale(.97)' },
      { height: h + 'px', marginBottom: 0, opacity: 1, transform: 'none' },
    ],
    { duration: 380, easing: 'cubic-bezier(.2,.9,.25,1)' },
  );
  noticeSweep(c);
}
function noticeAway(c, wait) {
  c.dataset.gone = 1;
  Notice.open.delete(+c.dataset.n);
  Notice.typed.delete(+c.dataset.n);
  const on = c.contains(document.activeElement);
  if (on) {
    let x = c.nextElementSibling;
    while (x?.dataset.gone) x = x.nextElementSibling;
    (x || $('#n-set'))?.focus({ preventScroll: true });
  }
  if (!noticeMoves()) {
    c.remove();
    return;
  }
  c.animate(
    [
      { height: c.offsetHeight + 'px', opacity: 1 },
      { opacity: 0, transform: 'translateX(38%) rotate(1.2deg)', height: c.offsetHeight + 'px', offset: 0.55 },
      { height: 0, marginBottom: '-10px', opacity: 0, paddingBlock: 0, borderWidth: 0, transform: 'translateX(38%)' },
    ],
    { duration: 340, delay: wait, fill: 'both', easing: 'cubic-bezier(.3,.1,.3,1)' },
  ).onfinish = () => c.remove();
}
/** The words fly off to the phone. */
function noticeBeam(c) {
  if (!noticeMoves()) return;
  const f = $('form', c);
  if (!f) return;
  const l = E('<i class="beam" aria-hidden="true"></i>');
  f.append(l);
  setTimeout(() => l.remove(), 700);
}

// ---- doing something ----
async function noticeSend(n, words) {
  const c = noticeCard(n),
    i = c && $('input', c),
    text = (words ?? i?.value ?? '').trim();
  if (!text || c.classList.contains('busy')) return;
  c.classList.add('busy');
  noticeBeam(c);
  i.disabled = true;
  try {
    await call('notices:reply', { n, text });
    if (words == null || i.value.trim() === text) Notice.typed.delete(n);
    Notice.open.delete(n);
    c.focus({ preventScroll: true });
  } catch (e) {
    if (words != null) Notice.typed.set(n, text);
    const x = noticeCard(n);
    if (x) {
      $('.err', x).textContent = e.message;
      const y = $('input', x);
      if (y) {
        y.disabled = false;
        y.value = Notice.typed.get(n) || '';
      }
    }
  }
  noticeCard(n)?.classList.remove('busy');
  noticesLoad();
}
function noticeOpen(n) {
  Notice.open.add(n);
  noticesDraw(new Set(Notice.list.map(o => o.n)));
  $('input', noticeCard(n))?.focus();
}
function noticeClear(c) {
  const n = +c.dataset.n;
  noticeAway(c, 0);
  run(call('notices:clear', { n }).finally(noticesLoad));
}
function noticesClick(e) {
  const b = e.target.closest('button');
  if (!b) return;
  if (b.dataset.to) return go(b.dataset.to);
  if ('switch' in b.dataset) return run(call('set', { key: 'notices', value: true }));
  const c = b.closest('#shelf>[data-n]');
  if (!c) return;
  const n = +c.dataset.n,
    o = Notice.list.find(x => x.n === n),
    d = b.dataset;
  if (!o) return;
  if ('clear' in d) noticeClear(c);
  else if ('reply' in d) noticeOpen(n);
  else if (d.quick != null) noticeSend(n, o.reply.quick[d.quick]);
  else if ('code' in d)
    run(call('notices:copy', { n }).then(() => toast('Copied, and kept out of the clipboard history')));
  else if (d.act) {
    b.disabled = true;
    call('notices:act', { n, k: d.act })
      .then(
        () => toast(`${o.acts.find(a => a.k === d.act)?.n}: done on the phone`),
        e => toast(e.message, true),
      )
      .then(() => {
        b.disabled = false;
      });
  } else if (d.web) run(call('notices:web', { n, url: d.web }));
  else if ('long' in d) {
    Notice.long.has(n) ? Notice.long.delete(n) : Notice.long.add(n);
    noticesDraw(new Set(Notice.list.map(x => x.n)));
  } else if ('menu' in d) noticeMenu(o);
}
function noticeMenu(o) {
  const quiet = S.settings.notices_quiet.some(q => q[0] === o.app),
    name = esc(o.name);
  sheet(
    `<div class="col"><h1>${name}</h1><button class="b" id="n-quiet">${I(quiet ? 'bell' : 'bell-off')}` +
      `${quiet ? 'Let it pop up again' : 'No pop-ups on this PC'}</button><p class="dim small">` +
      (quiet ? 'Right now it only shows up on this page.' : 'It still shows up on this page.') +
      '</p>' +
      (o.here
        ? `<button class="b" id="n-mute">${I('eye-off')}Keep it on the phone</button><p class="dim small">It ` +
          'stops coming to your PCs. You can allow it again on the phone, under Notifications on the PC.</p>'
        : '') +
      '<div class="row"><button class="b" data-x>Close</button></div></div>',
    (s, close) => {
      $('#n-quiet').onclick = () => {
        close();
        run(
          call('notices:quiet', { app: o.app, name: o.name, on: !quiet }).then(() =>
            toast(quiet ? `${o.name} pops up again` : `${o.name} no longer pops up here`),
          ),
        );
      };
      $('#n-mute') &&
        ($('#n-mute').onclick = () => {
          close();
          run(call('notices:mute', { n: o.n }).then(() => toast(`${o.name} stays on the phone now`)));
        });
    },
  );
}
addEventListener('keydown', e => {
  if (page !== 'notices' || !$('#sheet').hidden || e.ctrlKey || e.altKey || e.metaKey) return;
  const typing = e.target.closest('input'),
    c = document.activeElement?.closest?.('#shelf>[data-n]'),
    all = [...document.querySelectorAll('#shelf>[data-n]')].filter(x => !x.dataset.gone);
  if (typing) {
    if (e.key === 'Escape') {
      const n = +c.dataset.n;
      Notice.open.delete(n);
      noticesDraw(new Set(Notice.list.map(o => o.n)));
      noticeCard(n).focus();
    }
    return;
  }
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    if (!all.length) return;
    e.preventDefault();
    const x = all[Math.max(0, Math.min(all.length - 1, c ? all.indexOf(c) + (e.key === 'ArrowDown' ? 1 : -1) : 0))],
      r = x.getBoundingClientRect(),
      q = $('#page').getBoundingClientRect();
    x.focus({ preventScroll: true });
    if (r.top < q.top + 90 || r.bottom > q.bottom) noticeTo(x, 90);
  } else if (c && e.key === 'Delete') {
    e.preventDefault();
    noticeClear(c);
  } else if (c && (e.key === 'r' || e.key === 'R') && $('[data-reply],input', c)) {
    e.preventDefault();
    noticeOpen(+c.dataset.n);
  }
});

// ---- its part of Settings ----
function noticesSet(sw) {
  const q = S.settings.notices_quiet || [];
  return (
    '' +
    sw('notices', 'Show them on this PC', 'Which apps may come is chosen on the phone') +
    sw('notices_pop', 'Pop up when they arrive', 'Otherwise they only show up on the Notifications page') +
    sw('notices_words', 'Show the words in the pop-up', "Off: only the app's name, for when others see your screen") +
    `${sw('notices_sound', 'With a sound')}` +
    sw('notices_busy', "Not while I'm using the phone", 'They still show up on the page') +
    `${sw('notices_clear', 'Clear here, clear on the phone')}<div class="set">` +
    '<div class="t">Apps that don\'t pop up here<small>' +
    (q.length
      ? q
          .slice(0, 3)
          .map(x => esc(x[1] || x[0]))
          .join(', ') + (q.length > 3 ? ` and ${q.length - 3} more` : '')
      : 'None. Add one with the dots on its notification.') +
    `</small></div><button class="b" id="quietapps" ${q.length ? '' : 'disabled'}>Change</button></div>`
  );
}
function noticesQuiet() {
  sheet(
    '<div class="col"><h1>Apps that don\'t pop up here</h1><div class="list">' +
      S.settings.notices_quiet
        .map(
          (x, i) =>
            `<div class="it"><div class="t"><div>${esc(x[1] || x[0])}</div></div><button class="b" data-loud="` +
            `${i}">Pop up again</button></div>`,
        )
        .join('') +
      '</div><div class="row"><button class="b" data-x>Close</button></div></div>',
    (s, close) => {
      const all = S.settings.notices_quiet;
      s.querySelectorAll('[data-loud]').forEach(b => {
        b.onclick = () => {
          b.disabled = true;
          b.textContent = 'Done';
          const x = all[b.dataset.loud];
          run(call('notices:quiet', { app: x[0], name: x[1], on: false }));
          if (![...s.querySelectorAll('[data-loud]')].some(y => !y.disabled)) close();
        };
      });
    },
  );
}
