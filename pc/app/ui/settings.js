// Settings.
'use strict';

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
