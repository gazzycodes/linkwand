// The phone's photos: which ones, by month, and one of them large.
'use strict';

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
