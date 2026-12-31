// The phone's folders.
'use strict';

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
