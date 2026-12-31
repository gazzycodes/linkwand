// Goes through the Webcam page the way a person does, in a real browser, and takes pictures of it.
// usage: node window.mjs <browser> <address of the PC side> <folder for pictures> <the pretend phone>
import { spawn } from 'node:child_process';
import { mkdtempSync, mkdirSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const [program, address, folder, phone] = process.argv.slice(2);
mkdirSync(folder, { recursive: true });
const wait = ms => new Promise(r => setTimeout(r, ms));
const child = spawn(
  program,
  [
    '--headless=new',
    '--no-sandbox',
    '--no-first-run',
    '--remote-debugging-port=9333',
    `--user-data-dir=${mkdtempSync(join(tmpdir(), 'w-'))}`,
    'about:blank',
  ],
  { stdio: 'ignore' },
);
let bad = 0;
const check = (what, ok, more = '') => {
  if (!ok) bad++;
  console.log(`  ${ok ? 'ok  ' : 'FAIL'}  ${what}${more ? `  (${more})` : ''}`);
  return ok;
};

async function tab() {
  for (let i = 0; i < 300; i++) {
    try {
      return (await (await fetch('http://127.0.0.1:9333/json')).json()).find(t => t.type === 'page')
        .webSocketDebuggerUrl;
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
  if (m.method === 'Runtime.consoleAPICalled' && m.params.type === 'error')
    problems.push(m.params.args.map(a => a.value ?? a.description).join(' '));
};
const send = (method, params = {}) =>
  new Promise(r => {
    waiting.set(++number, r);
    line.send(JSON.stringify({ id: number, method, params }));
  });
const js = async code =>
  (await send('Runtime.evaluate', { expression: code, awaitPromise: true, returnByValue: true })).result?.value;
const until = async (code, ms = 8000) => {
  for (const end = Date.now() + ms; Date.now() < end; await wait(60)) if (await js(code)) return true;
  return false;
};
const size = (width, height, scale = 1) =>
  send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: scale, mobile: false });
const shot = async name => {
  const { data } = await send('Page.captureScreenshot', { format: 'png' });
  writeFileSync(join(folder, `${name}.png`), Buffer.from(data, 'base64'));
};
const click = async which => {
  const at = await js(
    `(() => { const b = document.querySelector(${JSON.stringify(which)}); if (!b) return null; b.scrollIntoView({ block: 'nearest' }); const r = b.getBoundingClientRect(); const x = r.x + r.width / 2, y = r.y + r.height / 2; return [x, y, b.contains(document.elementFromPoint(x, y))]; })()`,
  );
  if (!at) return check(`there is ${which}`, false);
  if (!at[2]) return check(`${which} can be reached`, false);
  for (const type of ['mousePressed', 'mouseReleased'])
    await send('Input.dispatchMouseEvent', { type, x: at[0], y: at[1], button: 'left', clickCount: 1 });
  await wait(120);
};
const state = path => js(`call('cam:state').then((s) => s.${path})`);

/** What is too wide, too small to hit, or has no name. */
const FAULTS = `(() => {
  const out = [], seen = (e) => { const r = e.getBoundingClientRect(); return r.width && r.height && getComputedStyle(e).visibility !== 'hidden'; };
  if (document.documentElement.scrollWidth > innerWidth + 1) out.push('the page is wider than the window');
  for (const e of document.querySelectorAll('#page button, #page input, #page [role=switch]')) {
    if (!seen(e)) continue;
    const r = e.getBoundingClientRect(), name = (e.innerText || e.getAttribute('aria-label') || e.title || e.placeholder || '').trim();
    if (!name && !e.querySelector('img')) out.push('no name: ' + e.outerHTML.slice(0, 90));
    if (e.type !== 'range' && e.type !== 'color' && (r.height < 27 || r.width < 27)) out.push('small, ' + Math.round(r.width) + 'x' + Math.round(r.height) + ': ' + name);
    if (r.right > innerWidth + 1 || r.left < -1) out.push('cut off: ' + name);
    if (e.scrollWidth > e.clientWidth + 2 && getComputedStyle(e).overflow !== 'visible' && e.tagName === 'BUTTON') out.push('words cut: ' + name);
  }
  return [...new Set(out)];
})()`;
const faults = async where => {
  const f = await js(FAULTS);
  check(`${where}: everything fits and has a name`, f?.length === 0, f?.slice(0, 6).join('; '));
};

/**
 * How many colours there are where this is on the screen. A picture that is hidden, covered or black has next to none.
 */
async function colours(which) {
  const clip = await js(
    `(() => { const r = document.querySelector(${JSON.stringify(which)})?.getBoundingClientRect(); return r?.width ? { x: r.x + r.width * .3, y: r.y + r.height * .3, width: r.width * .4, height: r.height * .4, scale: .5 } : null; })()`,
  );
  if (!clip) return 0;
  const { data } = await send('Page.captureScreenshot', { format: 'png', clip });
  return js(
    `(async () => { const p = new Image(); p.src = 'data:image/png;base64,${data}'; await p.decode(); const c = new OffscreenCanvas(p.width, p.height).getContext('2d'); c.drawImage(p, 0, 0); const d = c.getImageData(0, 0, p.width, p.height).data, all = new Set(); for (let i = 0; i < d.length; i += 4) all.add((d[i] >> 4) << 8 | (d[i + 1] >> 4) << 4 | d[i + 2] >> 4); return all.size; })()`,
  );
}
const visible = async (which, ms) => {
  for (const end = Date.now() + ms; Date.now() < end; await wait(200)) if ((await colours(which)) > 20) return true;
  return false;
};
const smallOnes = ms =>
  until(
    `(() => { const all = [...document.querySelectorAll('#group [data-small]')].filter((x) => x.getBoundingClientRect().top < innerHeight - 20); return all.length > 0 && all.every((x) => { const c = x.firstChild; if (!c?.width || c.width < 300) return false; const d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data; return d.some((v, i) => i % 4 < 3 && v > 60); }); })()`,
    ms,
  );

/** Counts how often the pictures change. This machine has no graphics card, so not much is asked of it. */
async function moves() {
  const large = await js(
    `(async () => { const old = draw; let n = 0; draw = (c, ...rest) => { if (c?.id === 'camview') n++; old(c, ...rest); }; await new Promise((r) => setTimeout(r, 3000)); draw = old; return n / 3; })()`,
  );
  const small = await state('numbers.looks');
  check(
    'both keep moving',
    large > 1 && small > 0.05,
    `large ${large.toFixed(1)} a second, each small one ${small.toFixed(2)}`,
  );
}

const mouse = (type, x, y) =>
  send('Input.dispatchMouseEvent', {
    type,
    x,
    y,
    button: 'left',
    buttons: type === 'mouseReleased' ? 0 : 1,
    clickCount: 1,
  });

/**
 * Presses the zoom slider at its left end and pulls it to the right for seven seconds, while the phone says something
 * new every second. The slider has to stay the very same one, and to follow the hand all the way.
 */
async function pullZoom() {
  const r = await js(
    `(() => { const z = window.pulled = document.querySelector('#zoom'); z.scrollIntoView({ block: 'center' }); const { x, y, width, height } = z.getBoundingClientRect(); return { x, y, width, height }; })()`,
  );
  const y = r.y + r.height / 2,
    at = part => r.x + 8 + (r.width - 16) * part;
  const seen = [],
    heard = new Set();
  await mouse('mousePressed', at(0), y);
  for (let step = 1; step <= 28; step++) {
    await mouse('mouseMoved', at((step / 28) * 0.8), y);
    await wait(250);
    const [same, value, delay] = await js(
      `[document.querySelector('#zoom') === pulled, +pulled.value, Cam.state.about?.delay]`,
    );
    seen.push(same ? value : 'gone');
    heard.add(delay);
  }
  check('the phone kept talking meanwhile', heard.size > 2, [...heard].join(', '));
  check(
    'a held slider follows the hand all the way',
    seen.every((v, i) => v !== 'gone' && (!i || v >= seen[i - 1])) && seen.at(-1) > seen[0] + 1.5,
    seen.join(' '),
  );
  await mouse('mouseReleased', at(0.8), y);
  await wait(1500);
  const after = await js(`+document.querySelector('#zoom').value`),
    known = await state('zoom.at');
  check(
    'let go, it stays there, and the PC knows',
    Math.abs(after - seen.at(-1)) < 0.05 && Math.abs(known - after) < 0.05,
    `${after}, ${known}`,
  );
}

/** What was typed, and a button that is held for a while, while the phone comes and goes. */
async function withPhone() {
  const dir = mkdtempSync(join(tmpdir(), 'p-'));
  const man = spawn(phone, [address, dir, 'stream', 'tools/webcam/figure.h264', '100', join(folder, 'sent.txt')], {
    stdio: 'ignore',
  });
  try {
    if (!check('a phone films', await until(`call('cam:state').then((s) => s.flows)`, 30000))) return;
    await js(`go('cam')`);
    await click('[data-kind=phone]');
    await until(`!!document.querySelector('#zoom')`);
    await shot('10-phone');
    await faults('a phone that films');
    await pullZoom();
    await shot('10-pulled');
    const b = await js(
      `(() => { const b = window.pulled = document.querySelector('#hold'); b.scrollIntoView({ block: 'center' }); b.addEventListener('click', () => { window.hit = true; }); const r = b.getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2]; })()`,
    );
    await mouse('mousePressed', ...b);
    await wait(2500);
    await mouse('mouseReleased', ...b);
    check('a button that is pressed for long still counts', await until(`window.hit === true`, 1000));
    await js(`go('home')`);
    await click('#text');
    await send('Input.insertText', { text: 'half a sentence' });
    const h = `document.querySelector('#page').dataset.h`,
      old = await js(h);
    man.kill();
    check('the page notices when the phone leaves', await until(`${h} !== ${JSON.stringify(old)}`, 20000));
    check(
      'and what was typed is still there',
      await js(`document.querySelector('#text').value === 'half a sentence' && document.activeElement.id === 'text'`),
    );
  } finally {
    man.kill();
  }
}

try {
  await send('Runtime.enable');
  await send('Page.enable');
  await size(1280, 820);
  await send('Page.navigate', { url: address });
  await until(`typeof go === 'function' && !!S`);
  await js(`go('cam')`);
  check(
    'the page opens',
    await until(`!!document.querySelector('#camview')`),
    await js(`document.querySelector('#page').innerText.slice(0, 80)`),
  );
  check('the large picture is there to be seen', await visible('#camview', 15000), await js(`Cam.trouble`));
  check('and so is every small one', await smallOnes(45000));
  await shot('01-looks');
  await moves();
  await faults('looks');
  await click('#metcam');
  check('the first words go away', await until(`!document.querySelector('#metcam')`));
  await click('[data-look=aurora]');
  check('a tapped look is used', await until(`call('cam:state').then((s) => s.book.studio.from === 'aurora')`));
  for (const kind of ['back', 'light', 'style', 'frame', 'words', 'phone', 'sound']) {
    await click(`[data-kind=${kind}]`);
    if (kind === 'back') check('every scene shows', await smallOnes(45000));
    await wait(300);
    await shot(`02-${kind}`);
    await faults(kind);
  }
  check(
    'with a cable, Microphone says what to choose',
    await until(
      `document.querySelector('#group').innerText.includes('CABLE Output') && !!document.querySelector('#micto')`,
    ),
  );
  // In one piece, because the next true word from the PC side takes this pretended one away.
  check(
    "while it is on, that can't be missed, and Mute is beside it",
    await js(
      `Cam.state.live = 'My phone'; Cam.state.mic.on = true; Cam.state.flows = true; paintCam(document.querySelector('#page')); document.querySelector('#micon')?.getBoundingClientRect().top < innerHeight && !!document.querySelector('#mutemic')`,
    ),
  );
  await shot('02-sound-on');
  await js(`call('cam:show', { v: { watch: [], cable: false } })`);
  check(
    'without a cable it says what is missing, and that nothing has to be done',
    await until(
      `document.querySelector('#group').innerText.includes('virtual audio cable') && document.querySelector('#group').innerText.includes('own microphone')`,
    ),
  );
  await wait(300);
  await shot('02-sound-none');
  await faults('sound without a cable');
  await js(`call('cam:show', { v: { watch: [], cable: true } })`);
  await click('[data-kind=light]');
  await js(
    `(() => { const r = document.querySelector('[data-r="studio.look.lamp"]'); r.value = .8; r.dispatchEvent(new Event('input', { bubbles: true })); r.dispatchEvent(new Event('change', { bubbles: true })); })()`,
  );
  check(
    'a slider reaches the picture',
    await until(`call('cam:state').then((s) => Math.abs(s.book.studio.look.lamp - .8) < .01)`),
  );
  await click('[data-kind=words]');
  await click('[data-w="studio.tag.name"]');
  await send('Input.insertText', { text: 'Sam Rivers' });
  await click('[data-w="studio.tag.line"]');
  await send('Input.insertText', { text: 'Product design' });
  check(
    'a typed name is on the picture',
    await until(`call('cam:state').then((s) => s.words.tag && s.book.studio.tag.on)`),
  );
  await wait(900);
  check(
    'typing is not disturbed',
    await js(`document.querySelector('[data-w="studio.tag.line"]').value === 'Product design'`),
  );
  await shot('03-name');
  await click('[data-scene=desk]');
  check(
    'Desk says what it is for',
    await until(`document.querySelector('#scenehint').innerText.includes('looks down at your table')`),
  );
  await shot('04-desk');
  await click('[data-scene=away]');
  check('the away card', await until(`call('cam:state').then((s) => s.scene === 'away')`));
  check(
    'it says how to come back',
    await until(`document.querySelector('#scenehint').innerText.includes('press Face')`),
  );
  await wait(900);
  await shot('04-away');
  await click('[data-scene=face]');
  await click('[data-react=hearts]');
  await wait(700);
  await shot('05-hearts');
  await click('[data-kind=looks]');
  await click('#savelook');
  await until(`!!document.querySelector('#lookname')`);
  await send('Input.insertText', { text: 'Friday call' });
  await shot('06-save');
  await click('#keeplook');
  check(
    "a look of one's own",
    await until(`call('cam:state').then((s) => s.looks.some((l) => l.name === 'Friday call'))`),
  );
  await wait(1200);
  await shot('07-mine');
  await faults('own looks');
  for (const [name, w, h] of [
    ['narrow', 860, 640],
    ['small', 700, 560],
    ['large', 1700, 1000],
  ]) {
    await size(w, h);
    await wait(700);
    await shot(`08-${name}`);
    await faults(name);
    if (w < 1000) {
      await js(`document.querySelector('.kinds').scrollIntoView({ block: 'center' })`);
      await wait(300);
      check(
        `${name}: the picture stays in view while scrolling`,
        await js(
          `(() => { const r = document.querySelector('#screen').getBoundingClientRect(); return r.top >= 0 && r.bottom < innerHeight * .75; })()`,
        ),
      );
      await shot(`08-${name}-scrolled`);
    }
  }
  await size(1100, 560);
  await wait(400);
  await click('#notes .card:last-child .t');
  check(
    'low: the last note can be reached, and the picture stays',
    await js(`document.querySelector('#screen').getBoundingClientRect().top >= 0`),
  );
  await shot('08-low');
  await size(1280, 820);
  for (const theme of ['ink', 'paper']) {
    await js(`call('set', { key: 'theme', value: '${theme}' }).then(refresh)`);
    await wait(900);
    await shot(`09-${theme}`);
  }
  // On a slow start the page is open before anything is known about the camera.
  const slowly = await js(`(async () => {
    const known = Cam.state;
    Cam.state = null;
    const watching = watchSound(++Cam.turn).then(() => 'fine', String);
    await new Promise((done) => setTimeout(done, 500));
    Cam.state = known;
    Cam.turn++;
    return watching;
  })()`);
  check('the sound meter waits for a PC that answers slowly', slowly === 'fine', slowly);
  if (phone) await withPhone();
  const before = await state('numbers');
  check('nothing went wrong on the way', problems.length === 0, problems.slice(0, 3).join(' | '));
  console.log(`  numbers: ${JSON.stringify(before)}, card: ${await state('card')}`);
} catch (e) {
  check(`it got to the end`, false, String(e));
}
child.kill();
console.log(`${bad} problems`);
setTimeout(() => process.exit(bad ? 1 : 0), 300);
