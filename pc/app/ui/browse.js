// Browsing the phone: loading small pictures as they come into view, choosing things, and what to do with them.
'use strict';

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
