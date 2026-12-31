// The first page.
'use strict';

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
