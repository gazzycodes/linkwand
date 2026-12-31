// What the phone's owner allows, and asking for it.
'use strict';

/** The PC can't allow anything. This brings the question up on the phone, where its owner answers it. */
const HOW = {
  shown: 'Look at your phone, the question is there now.',
  notice: 'Your phone shows a notification. Tap it to answer.',
  open: 'Open LinkWand on your phone. The question waits there.',
  done: "It's allowed already.",
};
async function please(what, b) {
  if (b) b.disabled = true;
  try {
    const r = await ask('please', { what });
    sub.asked = { what, how: HOW[r.how] || HOW.open };
    toast(sub.asked.how);
    if (r.how === 'done') forget();
  } catch (e) {
    toast(/doesn't know/.test(e.message) ? 'Update LinkWand on the phone first' : e.message, true);
  }
  if (b) b.disabled = false;
  document.querySelectorAll('[data-how]').forEach(x => {
    x.textContent = sub.asked?.what === x.dataset.how ? sub.asked.how : '';
  });
}
document.addEventListener('click', e => {
  const b = e.target.closest('[data-please]');
  if (b) please(b.dataset.please, b);
});
const askFor = (what, t = 'Ask on the phone') =>
  `<button class="b go" data-please="${what}">${I('smartphone')}${t}</button>`;
const answer = what =>
  `<p class="dim small" data-how="${what}" aria-live="polite">${sub.asked?.what === what ? sub.asked.how : ''}</p>`;
const ALLOWS = [
  ['photos', 'images', 'Photos and videos'],
  ['files', 'folder', 'All files'],
  ['notices', 'message-square', 'Its notifications here'],
  ['notes', 'bell-ring', "LinkWand's own notifications"],
  ['camera', 'scan-line', 'Camera, for Point to grab'],
  ['background', 'battery-charging', 'Stay awake for this PC'],
];
const may = p => {
  const m = p?.may;
  return m && Object.keys(m).length ? m : null;
};

// ---- looking around the phone ----
const B = {
  tab: 'photos',
  items: [],
  base: 0,
  ask: 0,
  v: null,
  old: false,
  sel: new Map(),
  from: null,
  next: null,
  more: true,
  loading: false,
  path: null,
  list: null,
  places: null,
};
