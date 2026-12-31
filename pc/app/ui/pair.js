// Pairing a phone: the code to scan and the question whether it is the right phone.
'use strict';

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
