// Opens every page of the PC app's window in many sizes, with long names and full lists, and looks for what a person
// would stumble over: something cut off, words that don't fit, buttons on top of each other, out of reach or too small.
// One find fails the build. With WEBCAM=1 a PC side without the webcam counts as a fault too. usage: node
// window-fit.mjs <browser> <address of the PC side> <folder for pictures>
import { spawn } from 'node:child_process';
import { mkdtempSync, mkdirSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const [program, address, folder, only = ''] = process.argv.slice(2);
mkdirSync(folder, { recursive: true });
const wait = ms => new Promise(r => setTimeout(r, ms));
const child = spawn(
  program,
  [
    '--headless=new',
    '--no-sandbox',
    '--no-first-run',
    '--hide-scrollbars=false',
    `--remote-debugging-port=${process.env.PORT || 9334}`,
    `--user-data-dir=${mkdtempSync(join(tmpdir(), 'f-'))}`,
    'about:blank',
  ],
  { stdio: 'ignore' },
);
let bad = 0,
  seen = 0;
async function tab() {
  for (let i = 0; i < 300; i++) {
    try {
      return (await (await fetch(`http://127.0.0.1:${process.env.PORT || 9334}/json`)).json()).find(
        t => t.type === 'page',
      ).webSocketDebuggerUrl;
    } catch {
      await wait(150);
    }
  }
  throw new Error('the browser did not start');
}
const line = new WebSocket(await tab());
await new Promise(r => (line.onopen = r));
const waiting = new Map(),
  problems = [];
let number = 0;
line.onmessage = ({ data }) => {
  const m = JSON.parse(data);
  if (m.id) {
    waiting.get(m.id)?.(m.result ?? m.error);
    waiting.delete(m.id);
  }
  if (m.method === 'Runtime.exceptionThrown')
    problems.push(m.params.exceptionDetails.exception?.description ?? m.params.exceptionDetails.text);
};
const send = (method, params = {}) =>
  new Promise(r => {
    waiting.set(++number, r);
    line.send(JSON.stringify({ id: number, method, params }));
  });
const js = async code => {
  const r = await send('Runtime.evaluate', { expression: code, awaitPromise: true, returnByValue: true });
  if (r.exceptionDetails) problems.push(r.exceptionDetails.exception?.description ?? r.exceptionDetails.text);
  return r.result?.value;
};
const until = async (code, ms = 8000) => {
  for (const end = Date.now() + ms; Date.now() < end; await wait(40)) if (await js(code)) return true;
  return false;
};
const shot = async name => {
  const { data } = await send('Page.captureScreenshot', { format: 'png' });
  writeFileSync(join(folder, `${name}.png`), Buffer.from(data, 'base64'));
};

/** A phone that is connected, has a long name, many photos, deep folders and transfers in every state. */
const STANDIN = `(() => {
  const real = window.fetch.bind(window), now = Date.now(), say = (v) => new Response(JSON.stringify(v), { status: 200 });
  const long = 'A file with quite a long name that somebody never shortened (final version 3).docx';
  const move = (id, state, more) => ({ id, state, title: long, out: id % 2 === 0, done: 3.4e8, total: 1.27e9, rate: 4.1e7, at: now - 9e4, got: [], again: false, note: '', err: '', ...more });
  window.__more = { phones: [{ id: 'p1', name: 'A phone with a really long name', model: 'Model', on: true, battery: { level: 100, charging: true }, notices: true, may: { photos: 'yes', files: 'yes', notices: 'yes', notes: 'no', camera: 'yes', background: 'no' } }], notices: { new: 3, all: 9 },
    moves: [move(1, 'go'), move(2, 'wait'), move(3, 'done', { got: ['C:\\\\x\\\\y.docx'], note: 'The folder you chose is gone, so it is in the usual one' }), move(4, 'failed', { err: 'Not enough space on the phone', again: true }), move(5, 'stopped', { again: true })],
    clips: [{ at: 1, kind: 'text', text: 'Some words that were copied on the phone and go on for a good while so that they cannot fit', phone: true, len: 412 }, { at: 2, kind: 'files', text: long, phone: false, len: 12 }, { at: 3, kind: 'image', text: '', phone: true, len: 1 }] };
  const icon = (a, b) => { const c = document.createElement('canvas'); c.width = c.height = 96; const g = c.getContext('2d'), l = g.createLinearGradient(0, 0, 96, 96); l.addColorStop(0, a); l.addColorStop(1, b); g.fillStyle = l; g.beginPath(); g.roundRect(4, 4, 88, 88, 24); g.fill(); return { data: c.toDataURL().split(',')[1] }; };
  const note = (n, more) => ({ n, app: 'app.' + n, name: 'Chat', title: 'Somebody', text: '', sub: '', lines: [], acts: [], reply: null, clear: true, hidden: '', why: '', code: '', face: false, pic: false, at: now - n * 7e5, new: n < 4, here: true, draft: '', err: '', sent: [], busy: false, ...more }), far = { label: 'Reply', quick: [] };
  window.__notices = [note(1, { face: true, title: 'A group with a name that somebody made rather long', lines: [{ who: 'Somebody', text: 'Are we still on for tonight?' }, { who: 'Somebody Else With A Long Name', text: 'Yes. The place is here: https://example.com/a/very/long/address/that/does/not/end/anywhere/soon?and=more' }, { who: '', me: true, text: 'On my way' }], reply: { label: 'Reply', quick: ['Yes', 'On my way', 'I can\\'t talk right now, what is it about?'] }, acts: [{ k: 'a0', n: 'Mark as read' }, { k: 'a1', n: 'Mute for the evening' }], draft: 'half an answer', err: 'The phone didn\\'t say whether it went out. Look there before you send it again' }),
    note(2, { name: 'An app with quite a long name', title: 'Your code', text: '481 920 is your code. Don\\'t tell anybody.', code: '481920' }), note(3, { name: 'Bank', hidden: 'android', title: '', why: 'Something new. Android keeps its words on the phone.' }), note(4, { name: 'Mail', sub: 'somebody@example.com', title: 'A long letter', text: 'Hello, '.repeat(200), acts: [{ k: 'a0', n: 'Archive' }] }),
    note(5, { sent: ['See you there'], lines: [{ who: 'Somebody', text: 'Dinner?' }], reply: far }), note(6, { name: 'Photos', title: 'New picture', pic: true, text: 'Somebody shared a picture' }), note(7, { here: false, name: 'Another phone\\'s app', text: 'Left behind', reply: far }), note(8, { name: 'Shop', title: 'x'.repeat(90), text: 'y'.repeat(300) }), note(9, { name: 'Weather', title: 'Rain soon' })];
  const items = Array.from({ length: 90 }, (_, i) => ({ id: i, n: 'IMG_' + i + '.jpg', m: now - i * 4e7, s: 3e6 + i, v: i % 7 === 3, dur: 75000 }));
  const answer = { photos: () => ({ items, more: false, some: true, total: 90, by: 'taken' }), ids: () => ({ ids: items.map((i) => [i.id, i.n, i.s]), more: false }), months: () => ({ months: [[2026, 12, 40], [2026, 11, 50]] }), thumb: () => ({}),
    albums: () => ({ albums: ['Camera', 'Screenshots', 'An album with a name that is too long for its tile', 'Downloads'].map((n, i) => ({ id: i, n, c: 1234, count: 1234, cover: i })) }), please: () => ({ how: 'shown' }),
    places: () => ({ all: true, places: [{ name: 'Internal storage', path: '/storage' }, { name: 'Downloads', path: '/storage/Download' }, { name: 'A memory card with a long name', path: '/sd' }] }),
    ls: () => ({ items: [{ n: 'A folder with a name that is rather long, and then some more', d: true, s: 0, m: now }, ...Array.from({ length: 30 }, (_, i) => ({ n: i + ' ' + long, d: false, s: 1.2e8, m: now - i * 1e8 }))] }) };
  window.fetch = async (u, o) => { if (u !== '/do') return real(u, o); const m = JSON.parse(o.body);
    if (m.do === 'state') { const s = await (await real(u, o)).json(); return say({ ...s, name: 'A-PC-WITH-A-VERY-LONG-NAME', ...window.__more, ...(window.__state || {}), settings: { ...s.settings, seen_guide: true, ...(window.__set || {}) } }); }
    if (m.do === 'cam:state') { const r = await real(u, o); if (!r.ok) return r; const c = await r.json(); return say({ ...c, ...(window.__cam || {}), problem: '', book: { ...c.book, met: !window.__first } }); } if (m.do.startsWith('cam:')) return say({});
    if (m.do === 'notices') { const ask = window.__asked || 0; window.__asked = 0; return say({ list: window.__notices, ask }); } if (m.do === 'notices:icon') return say(icon(...[['#25d366', '#0b8f4d'], ['#4285f4', '#1a56c4'], ['#ff9900', '#d8482a']][m.n % 3])); if (m.do === 'notices:face' || m.do === 'notices:pic') return say(icon('#9a6bff', '#35e0ff')); if (m.do.startsWith('notices:')) { if (m.do === 'notices:clear') window.__notices = m.all ? [] : window.__notices.filter((o) => o.n !== m.n); return say({}); }
    if (m.do === 'ask') return say((answer[m.q.t] || (() => ({})))(m.q)); if (['set', 'send', 'fetch', 'find_phone', 'text'].includes(m.do)) return say({}); return real(u, o); };
})()`;

/**
 * What is cut off, too small, or lies on something else. Names from outside, like files and phones, may end in dots;
 * what the app says itself may not.
 */
const FAULTS = `(() => {
  const out = [], W = innerWidth, H = innerHeight, css = (e) => getComputedStyle(e), vis = (e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && css(e).visibility !== 'hidden' && !e.closest('[hidden]') && !e.closest('[inert]') && css(e).opacity !== '0'; };
  const name = (e) => (e.innerText || e.getAttribute('aria-label') || e.title || e.placeholder || e.className || e.tagName).trim().replace(/\\s+/g, ' ').slice(0, 44);
  const scope = document.querySelector('#sheet:not([hidden]) .box') || document.body; const box = document.querySelector('#page');
  if (document.documentElement.scrollWidth > W + 1) out.push('the page is wider than the window'); if (box.scrollWidth > box.clientWidth + 1) out.push('the page can be pushed sideways');
  // what is scrolled away lies on nothing
  const part = (e) => { const r = e.getBoundingClientRect(); if (!e.closest('#page')) return r; const q = box.getBoundingClientRect(); return { left: Math.max(r.left, q.left), right: Math.min(r.right, q.right), top: Math.max(r.top, q.top), bottom: Math.min(r.bottom, q.bottom) }; };
  const tap = [...scope.querySelectorAll('button,input,select,a[href],[role=switch]')].filter(vis); let n = 0;
  for (const e of tap) { n++; const r = e.getBoundingClientRect(); const nm = name(e);
    if (r.left < -1 || r.right > W + 1) out.push('cut off at the side: ' + nm);
    if (!e.closest('#page,.box') && (r.top < -1 || r.bottom > H + 1)) out.push('out of reach: ' + nm);
    if (!['range', 'color', 'checkbox'].includes(e.type) && (r.width < 28 || r.height < 28)) out.push('small, ' + Math.round(r.width) + ' by ' + Math.round(r.height) + ': ' + nm);
    let p = e.parentElement; while (p && p !== document.body) { const c = css(p), q = p.getBoundingClientRect(); if (/hidden|clip/.test(c.overflowX) && (r.right > q.right + 1.5 || r.left < q.left - 1.5)) { out.push('cut off by what is around it: ' + nm); break; } if (/auto|scroll/.test(c.overflowX + c.overflowY)) break; p = p.parentElement; } }
  for (const e of scope.querySelectorAll('*')) { if (!vis(e) || e.closest('svg') || ![...e.childNodes].some((x) => x.nodeType === 3 && x.textContent.trim())) continue; n++; const c = css(e), nm = name(e); const own = !e.closest('[data-name],.it .t > div,#moves small,.al,.path,.who b,option,.ph,#who span,#eyes');
    if (e.scrollWidth > e.clientWidth + 1 && c.overflowX !== 'visible' && own && e.clientWidth) out.push((c.textOverflow === 'ellipsis' ? 'ends in dots: ' : 'words are cut: ') + nm);
    { const r = e.getBoundingClientRect(), words = e.textContent.trim(); if (own && words.length > 24 && r.width < 100 && r.height > 5 * parseFloat(c.fontSize) * 1.2) out.push('squeezed, ' + Math.round(r.width) + ' wide: ' + nm); }
    if (c.webkitLineClamp !== 'none' && e.scrollHeight > e.clientHeight + 2 && own) out.push('lines are cut: ' + nm);
    if (c.overflowX === 'visible') { const r = e.getBoundingClientRect(); const g = document.createRange(); g.selectNodeContents(e); const t = g.getBoundingClientRect(); if (t.right > r.right + 2 && c.display !== 'inline' && own) out.push('words stick out: ' + nm); if (t.right > W + 1) out.push('words leave the window: ' + nm); } }
  for (let i = 0; i < tap.length; i++) for (let k = i + 1; k < tap.length; k++) { const a = tap[i], b = tap[k]; if (a.contains(b) || b.contains(a) || !!a.closest('#dock,#toasts') !== !!b.closest('#dock,#toasts') || !!a.closest('.head') !== !!b.closest('.head')) continue; const r = part(a), q = part(b); if (Math.min(r.right, q.right) - Math.max(r.left, q.left) > 2 && Math.min(r.bottom, q.bottom) - Math.max(r.top, q.top) > 2) out.push('on top of each other: ' + name(a) + ' and ' + name(b)); }
  const l = document.querySelector('#who'), e = document.querySelector('#eyes'); if (l && e && vis(l) && vis(e) && l.getBoundingClientRect().right > e.getBoundingClientRect().left - 4) out.push('the labels on the preview run into each other');
  { const b = document.querySelector('#nav .me i'), g = b?.querySelector('svg'); n++; if (!g) out.push('the logo is missing'); else { const r = b.getBoundingClientRect(), q = g.getBoundingClientRect(); if (Math.abs(r.width - q.width) > 1 || Math.abs(r.height - q.height) > 1 || Math.abs(r.left - q.left) > 1 || Math.abs(r.top - q.top) > 1) out.push('the logo is ' + Math.round(q.width) + ' wide in a place of ' + Math.round(r.width)); const m = b.parentElement.getBoundingClientRect(); if (q.left < m.left || q.right > m.right + 1) out.push('the logo sticks out of the menu'); } }
  return { n, out: [...new Set(out)] };
})()`;
const SIZES = [
  ['usual', 1060, 740, 1],
  ['small', 460, 420, 1],
  ['narrow', 460, 900, 1],
  ['half', 640, 700, 1],
  ['between', 780, 620, 1],
  ['tablet', 930, 700, 1.25],
  ['wide', 1920, 1000, 1],
  ['large letters', 530, 370, 2],
  ['scaled', 853, 480, 2.25],
];
try {
  await send('Runtime.enable');
  await send('Page.enable');
  await send('Page.addScriptToEvaluateOnNewDocument', { source: STANDIN });
  // WIDE=.055 makes every letter take a little more room, as other PCs' fonts do.
  if (process.env.WIDE)
    await send('Page.addScriptToEvaluateOnNewDocument', {
      source: `addEventListener('DOMContentLoaded', () => { const s = document.createElement('style'); s.textContent = '*{letter-spacing:${+process.env.WIDE}em!important}'; document.head.append(s); })`,
    });
  for (const [size, width, height, scale] of SIZES) {
    if (only && !only.split(',').includes(size)) continue;
    await send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: scale, mobile: false });
    await send('Page.navigate', { url: address });
    await wait(300);
    await until(`typeof go === 'function' && !!S && S.phones.length === 1`);
    const look = async (what, ready) => {
      await wait(260);
      if (ready) await until(ready);
      /* what still moves isn't where it belongs yet */ await until(
        `!document.getAnimations().some((a) => a.playState === 'running' && a.effect?.getComputedTiming().iterations !== Infinity)`,
        3000,
      );
      const f = await js(FAULTS);
      seen += f?.n ?? 0;
      await shot(`${size.replace(' ', '-')}-${what}`);
      for (const x of f?.out ?? ['nothing to look at']) {
        bad++;
        console.log(`  FAIL  ${size}, ${what}: ${x}`);
      }
    };
    if (size === 'usual' || size === 'narrow') {
      for (const t of await js(`THEMES.map((t) => t[0])`)) {
        await js(`window.__set = { theme: '${t}' }; refresh()`);
        await look('look-' + t, `document.documentElement.dataset.theme === '${t}'`);
      }
      await js(`window.__set = null; refresh()`);
      await wait(150);
    }
    await look('home');
    for (const p of ['cam', 'phone', 'notices', 'moves', 'copies', 'settings', 'guide']) {
      await js(`go('${p}')`);
      await look(p);
      const more = await js(
        `(() => { const p = document.querySelector('#page'); if (p.scrollHeight < p.clientHeight + 40) return false; p.scrollTop = p.scrollHeight; return true; })()`,
      );
      if (more) await look(p + '-end');
    }
    await js(`go('phone'); document.querySelector('#area [data-k] .ck')?.click()`);
    await look('chosen', `document.querySelector('#dock.on')`);
    await js(`none(); tab('albums')`);
    await look('albums');
    await js(`document.querySelector('#area .ph')?.click()`);
    await js(`tab('photos')`);
    await until(`document.querySelector('#area [data-k]')`);
    await js(`document.querySelectorAll('#area [data-k]')[1].click()`);
    await look('photo');
    await js(`document.querySelector('#sheet [data-x]')?.click()`);
    await js(`tab('files')`);
    await look('places');
    await js(`document.querySelector('#area [data-i]')?.click()`);
    await look('files');
    await js(`document.querySelectorAll('#area [data-k]')[1]?.click()`);
    await look('files-chosen');
    await js(`none(); window.__ev({ t: 'drag', on: true, x: 400 * devicePixelRatio, y: 300 * devicePixelRatio })`);
    await look('drop-into', '1');
    await js(`window.__ev({ t: 'drag', on: false }); go('home'); window.__ev({ t: 'drag', on: true })`);
    await look('drop');
    await js(
      `window.__ev({ t: 'drag', on: false }); window.__state = { pairing: { link: 'x', size: 21, dots: '10'.repeat(230), asking: { name: 'A phone with a really long name', model: 'Model' } } }; refresh()`,
    );
    await look('asking');
    await js(
      `window.__state = { phones: [], pairing: { link: 'x', size: 21, dots: '10'.repeat(230) } }; document.querySelector('#sheet').hidden = true; refresh()`,
    );
    await look('pairing');
    // The notifications: a card's menu, one that just came, gone ones, and every reason why there are none.
    await js(
      `window.__state = null; window.__set = { notices_quiet: [['app.1', 'An app with quite a long name that never ends'], ['app.2', 'Mail'], ['app.3', 'Bank'], ['app.4', 'Shop']] }; refresh()`,
    );
    await wait(200);
    await js(`go('notices')`);
    await until(`document.querySelectorAll('#shelf>*').length === 9`);
    await js(`document.querySelector('#shelf [data-menu]').click()`);
    await look('notices-menu');
    await js(`document.querySelector('#sheet [data-x]').click(); noticesQuiet()`);
    await look('notices-quiet');
    await js(`document.querySelector('#sheet [data-x]').click()`);
    const was = await js(`document.querySelectorAll('#shelf>*').length`);
    await js(
      `window.__notices.unshift({ ...window.__notices[4], n: 77, new: true, at: Date.now(), text: 'Just came', sent: [] }); window.__ev({ t: 'notices', count: { new: 1, all: 10 } })`,
    );
    if (
      !(await until(
        `document.querySelectorAll('#shelf>*').length === 10 && document.querySelector('#shelf>*').dataset.n === '77'`,
      ))
    ) {
      bad++;
      console.log(`  FAIL  ${size}: a new one didn't come to the top`);
    }
    await look('notices-new');
    if (
      !(await js(
        `(() => { const i = document.querySelector('#shelf [data-n="1"] input'); return i?.value === 'half an answer'; })()`,
      ))
    ) {
      bad++;
      console.log(`  FAIL  ${size}: a half written answer got lost`);
    }
    await js(`window.__asked = 5; window.__ev({ t: 'notices', count: { new: 0, all: 10 } })`);
    if (
      !(await until(
        `document.activeElement?.closest('[data-n]')?.dataset.n === '5' && document.activeElement.tagName === 'INPUT'`,
      ))
    ) {
      bad++;
      console.log(`  FAIL  ${size}: a click on a pop-up didn't lead to its answer box`);
    }
    await js(`document.querySelector('#shelf [data-n="77"] [data-clear]').click()`);
    if (!(await until(`!document.querySelector('#shelf [data-n="77"]')`))) {
      bad++;
      console.log(`  FAIL  ${size}: clearing one left it there`);
    }
    await js(`document.querySelector('#n-clear').click()`);
    if (
      !(await until(
        `!document.querySelector('#shelf').children.length && document.querySelector('#n-none').innerText.includes('All quiet')`,
      ))
    ) {
      bad++;
      console.log(`  FAIL  ${size}: Clear all left something`);
    }
    await look('notices-none');
    for (const [what, how] of [
      ['old', { notices: null }],
      ['ask', { may: { notices: 'no' } }],
      ['phone-off', { notices: false }],
      ['gone', { on: false }],
    ]) {
      await js(
        `window.__state = { phones: [{ ...window.__more.phones[0], ...${JSON.stringify(how)} }], notices: { new: 0, all: 0 } }; refresh()`,
      );
      await wait(150);
      await look('notices-' + what);
    }
    await js(`window.__state = null; window.__set = { notices: false }; refresh()`);
    await wait(150);
    await look('notices-off');
    await js(`window.__set = null`);
    // The webcam's page: before the first call, with a program waiting, and live with every group of its controls.
    if (
      await js(
        `(async () => { const r = await fetch('/do', { method: 'POST', body: JSON.stringify({ do: 'cam:state' }) }); return r.ok; })()`,
      )
    ) {
      await js(`window.__state = null; refresh()`);
      await wait(150);
      const cam = (more, first) =>
          js(
            `(async () => { window.__cam = ${JSON.stringify(more)}; window.__first = ${!!first}; if (!window.__news) { window.__news = camNews; window.camNews = (v) => __news({ ...v, ...window.__cam, problem: '', book: { ...v.book, met: !window.__first } }); } Cam.state = null; go('cam'); camNews(await call('cam:state')); })()`,
          ),
        ends = async name => {
          await look(name);
          if (
            await js(
              `(() => { const p = document.querySelector('#page'); if (p.scrollHeight < p.clientHeight + 40) return false; p.scrollTop = p.scrollHeight; return true; })()`,
            )
          )
            await look(name + '-end');
        };
      await cam({ show: { built_in: false, older: false }, watching: [] }, true);
      await ends('cam-first');
      await cam({
        show: { built_in: true, older: true, can_newer: true, newer: false },
        watching: [{ name: 'A call program with a long name', w: 1280, h: 720 }],
        slow: true,
      });
      await ends('cam-asked');
      const lenses = [
        ['0', 'Back'],
        ['1', 'Front'],
        ['2', 'Wide back'],
        ['3', 'Close up'],
      ].map(([id, name]) => ({ id, name }));
      for (const scene of ['face', 'desk', 'away']) {
        await cam({
          live: 'A phone with a really long name',
          flows: true,
          scene,
          chosen: scene === 'away',
          about: {
            lens: '1',
            front: true,
            lenses,
            most: 8,
            least: 0.6,
            zoom: 1.4,
            can_torch: true,
            torch: false,
            locked: false,
            delay: 84,
          },
          card: 'A graphics card with a very long name (TM) 1234',
          numbers: { looks: 1, rate: 30, megabits: 12.4, delay: 21 },
          watching: [
            { name: 'A call program with a long name', w: 1280, h: 720 },
            { name: 'And one more', w: 640, h: 360 },
          ],
          show: { built_in: true, older: true, newer: true, renew: true },
        });
        await ends('cam-' + scene);
      }
      for (const kind of ['looks', 'back', 'light', 'style', 'frame', 'words', 'phone']) {
        await js(
          `document.querySelector('.cam [data-kind="${kind}"]').click(); (() => { const p = document.querySelector('#page'); p.scrollTop += document.querySelector('#group').getBoundingClientRect().top - p.getBoundingClientRect().top - 60; })()`,
        );
        await ends('cam-' + kind);
      }
      for (const [kind, path, value] of [
        ['back', 'backdrop', 'made'],
        ['back', 'backdrop', 'picture'],
        ['style', 'air', 'snow'],
      ]) {
        await js(
          `Cam.kind = '${kind}'; lookOf().${path} = '${value}'; drawGroup(); syncCam(); (() => { const p = document.querySelector('#page'); p.scrollTop += document.querySelector('#group').getBoundingClientRect().top - p.getBoundingClientRect().top - 60; })()`,
        );
        await ends('cam-' + kind + '-' + value);
      }
      await js(
        `document.querySelector('.cam [data-kind="looks"]').click(); document.querySelector('#savelook').click()`,
      );
      await look('cam-save');
      await js(`document.querySelector('#sheet [data-x]')?.click()`);
    } else if (process.env.WEBCAM) {
      bad++;
      console.log('  FAIL  the webcam page did not open');
    }
    await js(`window.__state = { paused: true }; refresh()`);
    await look('paused');
  }
  for (const p of new Set(problems)) {
    bad++;
    console.log(`  FAIL  the page itself: ${p}`);
  }
} catch (e) {
  bad++;
  console.log(`  FAIL  ${e.stack}`);
}
console.log(`${seen} things looked at, ${bad} problems`);
child.kill();
process.exit(bad ? 1 : 0);
