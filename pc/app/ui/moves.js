// Transfers: what is on its way and what has arrived.
'use strict';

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
