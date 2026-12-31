// Files dragged into the window, and things of the phone dragged out of it.
'use strict';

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
