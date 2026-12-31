// What was copied lately.
'use strict';

function copies(m) {
  const on = phone()?.on;
  const row = c =>
    `<div class="it two"><span class="ic ${c.phone ? 'in' : ''}">` +
    I(c.kind === 'image' ? 'image' : c.kind === 'files' ? 'file' : 'clipboard') +
    `</span><div class="t"><div>${c.kind === 'image' ? 'A picture' : esc(c.text)}</div>` +
    `<small class="own">${c.phone ? 'From the phone' : 'From this PC'} ${when(c.at)}` +
    (c.kind === 'text' && c.len > 60
      ? `, ${c.len} characters`
      : c.kind === 'files'
        ? `, ${c.len} file${c.len > 1 ? 's' : ''}`
        : '') +
    `</small></div><button class="b" data-here="${c.at}">Copy here</button><button class="b" data-there="` +
    `${c.at}" ${on ? '' : 'disabled'}>To phone</button></div>`;
  put(
    m,
    'copies',
    '<div><div class="head"><h1>Copies</h1><button class="b" id="wipe" ' +
      `${S.clips.length ? '' : 'disabled'}>${I('trash-2')}Forget all</button></div><p class="dim" ` +
      'style="margin-bottom:14px">The last 30 things copied on either side. They\'re kept only until ' +
      'LinkWand closes, and what a password manager marks as private never gets here.' +
      (S.settings.clip_out && S.settings.clip_in
        ? ''
        : ' Copies go ' +
          (S.settings.clip_out || S.settings.clip_in ? ways() : 'nowhere') +
          ' right now, so ' +
          (S.settings.clip_out
            ? 'what you copy on the phone'
            : S.settings.clip_in
              ? 'what you copy here'
              : 'nothing new') +
          ' ' +
          (S.settings.clip_out || S.settings.clip_in ? "isn't listed" : 'is listed') +
          '. The switches are at the top.') +
      '</p><div class="list">' +
      (S.clips.length
        ? S.clips.map(row).join('')
        : `<div class="empty">${I('clipboard')}<b>Nothing copied yet</b>` +
          (S.settings.clip_out
            ? "Copy something on this PC and it's on your phone a moment later."
            : 'Copies on this PC stay here right now.') +
          '</div>') +
      '</div></div>',
    () => {
      $('#wipe').onclick = () => run(call('clips_clear'));
      m.onclick = e => {
        const b = e.target.closest('[data-here],[data-there]');
        if (!b) return;
        const h = b.dataset.here;
        run(
          call('clip', { at: +(h || b.dataset.there), to: h ? 'pc' : 'phone' }).then(() =>
            toast(h ? 'Copied' : "It's on your phone's clipboard"),
          ),
        );
      };
    },
  );
}
