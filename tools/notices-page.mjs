// The PC's page of notifications in a real browser, with the real PC side behind it and a pretend phone that takes
// answers. usage: node notices-page.mjs <browser> <fake_pc> <sim> <folder for pictures>
import { spawn } from 'node:child_process';
import { mkdtempSync, mkdirSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
const [program, pc, sim, folder] = process.argv.slice(2);
mkdirSync(folder, { recursive: true });
const wait = ms => new Promise(r => setTimeout(r, ms)),
  at = process.env.AT || 47190,
  port = process.env.PORT || 9490,
  dir = mkdtempSync(join(tmpdir(), 'n-'));
let bad = 0,
  good = 0,
  told = '';
const kids = [
  spawn(pc, [join(dir, 'pc'), String(at)], {
    stdio: 'ignore',
    env: { ...process.env, LINKWAND_UI: new URL('../pc/app/ui', import.meta.url).pathname },
  }),
];
await wait(1200);
const phone = spawn(sim, [`http://127.0.0.1:${at}`, join(dir, 'phone'), 'notices'], {
  stdio: ['pipe', 'pipe', 'inherit'],
  env: { ...process.env, LC_ALL: 'C.UTF-8' },
});
phone.stdout.on('data', d => {
  told += d;
});
kids.push(phone);
kids.push(
  spawn(
    program,
    [
      '--headless=new',
      '--no-sandbox',
      '--no-first-run',
      `--remote-debugging-port=${port}`,
      `--user-data-dir=${join(dir, 'b')}`,
      'about:blank',
    ],
    { stdio: 'ignore' },
  ),
);
const until = async (f, ms = 9000) => {
  for (const end = Date.now() + ms; Date.now() < end; await wait(50)) {
    try {
      if (await f()) return true;
    } catch {}
  }
  return false;
};
let where;
await until(
  async () =>
    (where = (await (await fetch(`http://127.0.0.1:${port}/json`)).json()).find(
      t => t.type === 'page',
    ).webSocketDebuggerUrl),
  20000,
);
const line = new WebSocket(where);
await new Promise(r => (line.onopen = r));
const waiting = new Map(),
  faults = [];
let n = 0;
line.onmessage = ({ data }) => {
  const m = JSON.parse(data);
  if (m.id) {
    waiting.get(m.id)?.(m.result ?? m.error);
    waiting.delete(m.id);
  }
  if (m.method === 'Runtime.exceptionThrown')
    faults.push(m.params.exceptionDetails.exception?.description ?? m.params.exceptionDetails.text);
};
const send = (method, params = {}) =>
    new Promise(r => {
      waiting.set(++n, r);
      line.send(JSON.stringify({ id: n, method, params }));
    }),
  js = async c =>
    (await send('Runtime.evaluate', { expression: c, awaitPromise: true, returnByValue: true })).result?.value;
const check = (what, ok, more = '') => {
    ok ? good++ : bad++;
    console.log(`  ${ok ? 'ok   ' : 'FAIL '} ${what}${more ? `  (${more})` : ''}`);
  },
  shot = async name =>
    writeFileSync(
      join(folder, `${name}.png`),
      Buffer.from((await send('Page.captureScreenshot', { format: 'png' })).data, 'base64'),
    );
const key = async (k, more = {}) => {
    for (const type of ['keyDown', 'keyUp'])
      await send('Input.dispatchKeyEvent', {
        type,
        key: k,
        code: k.length === 1 ? 'Key' + k.toUpperCase() : k,
        ...(type === 'keyDown' && k.length === 1 ? { text: k } : {}),
        windowsVirtualKeyCode:
          { Enter: 13, Delete: 46, ArrowDown: 40, ArrowUp: 38, Escape: 27 }[k] || k.toUpperCase().charCodeAt(0),
        ...(k === 'Enter' && type === 'keyDown' ? { text: '\r' } : {}),
        ...more,
      });
  },
  type = t => send('Input.insertText', { text: t });
const place = q =>
  js(
    `(() => { const e = document.querySelector(${JSON.stringify(q)}); if (!e) return null; e.scrollIntoView({ block: 'center' }); const r = e.getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2]; })()`,
  );
const mouse = async (q, ...types) => {
    const p = await place(q);
    if (!p) throw new Error('nothing to click: ' + q);
    for (const t of types)
      await send('Input.dispatchMouseEvent', { type: t, x: p[0], y: p[1], button: 'left', clickCount: 1 });
    return p;
  },
  click = q => mouse(q, 'mousePressed', 'mouseReleased');
const words = () => js(`document.querySelector('#shelf')?.innerText || ''`),
  state = async () =>
    await (await fetch(`http://127.0.0.1:${at}/do`, { method: 'POST', body: '{"do":"state"}' })).json(),
  log = async () =>
    JSON.stringify(await (await fetch(`http://127.0.0.1:${at}/fake`, { method: 'POST', body: '{"t":"log"}' })).json()),
  card = async t =>
    js(
      `[...document.querySelectorAll('#shelf>[data-n]')].find((c) => c.innerText.includes(${JSON.stringify(t)}))?.dataset.n`,
    );
try {
  await until(() => told.includes('ready'), 30000);
  await send('Runtime.enable');
  await send('Page.enable');
  await send('Emulation.setFocusEmulationEnabled', { enabled: true });
  await send('Emulation.setDeviceMetricsOverride', { width: 1060, height: 740, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: `http://127.0.0.1:${at}/` });
  check(
    'the menu counts the new ones',
    await until(async () => (await js(`document.querySelector('[data-go=notices] .n')?.textContent`)) === '2'),
  );
  await shot('page-0-home');
  await click('.news');
  check('the row on the first page leads there', await until(async () => (await words()).includes('Are we still on')));
  check(
    'three cards, the newest first',
    (await js(
      `[...document.querySelectorAll('#shelf>*')].map((c) => c.querySelector('.top b').textContent).join()`,
    )) === 'Chat,Messages,Mail',
  );
  check(
    'looked at: none is new any more',
    await until(
      async () => (await state()).notices.new === 0 && !(await js(`document.querySelector('[data-go=notices] .n')`)),
    ),
  );
  check(
    'but they stay marked while the page is open',
    (await js(`document.querySelectorAll('#shelf>.new').length`)) === 2,
  );
  await shot('page-1');
  const chat = await card('Are we still on'),
    q = `#shelf [data-n="${chat}"]`;
  await click(`${q} [data-reply]`);
  check(
    'Reply opens the box, ready to type',
    await until(() => js(`document.activeElement === document.querySelector('${q} input')`)),
  );
  check('nothing to send yet', await js(`document.querySelector('${q} form .go').disabled`));
  await type('Half a thought');
  phone.stdin.write('more\n');
  check('a new message comes in while typing', await until(async () => (await words()).includes('One more thing')));
  check(
    'and what was typed is still there, with the cursor in it',
    await js(
      `(() => { const i = document.querySelector('${q} input'); return i.value === 'Half a thought' && document.activeElement === i; })()`,
    ),
  );
  await type(', done');
  await shot('page-2-typing');
  await key('Enter');
  check('Enter sends it to the phone', await until(() => told.includes('"text":"Half a thought, done"')));
  await wait(150);
  await shot('page-3-sent');
  check(
    'it joins the conversation once',
    (await until(async () => (await words()).split('Half a thought, done').length === 2)) &&
      (await wait(900), (await words()).split('Half a thought, done').length === 2),
    (await words()).split('\n').filter(l => l.includes('Half')).length + ' times',
  );
  check('and the box is closed', await js(`!document.querySelector('${q} input')`));
  await js(`document.querySelector('${q}').focus()`);
  await key('r');
  await until(() => js(`!!document.querySelector('${q} input')`));
  check('R opens the box, without an r in it', (await js(`document.querySelector('${q} input').value`)) === '');
  await type('fail');
  await key('Enter');
  check(
    'one that fails says why and keeps the words',
    await until(() =>
      js(
        `document.querySelector('${q} .err').textContent.includes("didn't take it") && document.querySelector('${q} input').value === 'fail'`,
      ),
    ),
  );
  await shot('page-4-failed');
  await click(`${q} [data-quick="1"]`);
  check('a ready answer goes out', await until(() => told.includes('"text":"On my way"')));
  await until(() => js(`!document.querySelector('${q} input')`));
  await wait(700);
  phone.stdin.write('say Look at https://example.com/held\n');
  await until(() => js(`!!document.querySelector('${q} .web')`));
  const at2 = await mouse(`${q} .web`, 'mousePressed');
  phone.stdin.write('say And one while the button is down\n');
  await wait(900);
  await send('Input.dispatchMouseEvent', {
    type: 'mouseReleased',
    x: at2[0],
    y: at2[1],
    button: 'left',
    clickCount: 1,
  });
  check(
    'a press counts even when a message lands in the middle of it',
    await until(async () => (await log()).includes('"open":"https://example.com/held"'), 2500),
  );
  check(
    'and that message shows up right after',
    await until(async () => (await words()).includes('And one while the button is down'), 2500),
  );
  await click(`${q} [data-act]`);
  check('a button of the app reaches it', await until(() => told.includes('"k":"a0"')));
  await click(`#shelf [data-code]`);
  check('the code is copied', await until(async () => (await log()).includes('"code":"554433"')));
  await click(`#shelf [data-n="${await card('Read it at')}"] .web`);
  check(
    'an address opens on the PC, without the full stop after it',
    await until(async () => (await log()).includes('"open":"https://example.com/a?b=1"')),
  );
  const code = await card('554433');
  await js(`document.querySelector('#shelf [data-n="${code}"]').focus()`);
  await key('Delete');
  check(
    'Delete clears it here and on the phone',
    await until(async () => !(await words()).includes('554433') && /notice:clear.*"code"/.test(told)),
  );
  phone.stdin.write('gone link\n');
  check('one cleared on the phone leaves the page', await until(async () => !(await words()).includes('Read it at')));
  await click('#n-clear');
  check(
    'Clear all empties it and says so',
    await until(() =>
      js(
        `!document.querySelector('#shelf').children.length && document.querySelector('#n-none').innerText.includes('All quiet')`,
      ),
    ),
  );
  await shot('page-5-quiet');
  await click('#n-set');
  check(
    'Settings open at their part',
    await until(() =>
      js(
        `page === 'settings' && (() => { const r = document.querySelector('#set-notices').getBoundingClientRect(); return r.top > 0 && r.top < 300; })()`,
      ),
    ),
  );
  await shot('page-6-settings');
  await click('#s-notices');
  check('one switch turns it off', await until(async () => (await state()).settings.notices === false));
  await js(`go('notices')`);
  check(
    'the page says so and offers it again',
    await until(() => js(`document.querySelector('#n-none').innerText.includes('Switched off on this PC')`)),
  );
  await click('[data-switch]');
  check(
    'one press brings it back',
    await until(
      async () =>
        (await state()).settings.notices === true &&
        (await js(`document.querySelector('#n-none').innerText.includes('All quiet')`)),
    ),
  );
  // At rest nothing moves.
  await wait(1500);
  check(
    'at rest nothing moves',
    await js(`document.getAnimations().filter((a) => a.playState === 'running').length === 0`),
  );
  phone.stdin.write('more\n');
  await until(async () => (await words()).includes('One more thing'));
  await wait(2500);
  check(
    'nor with a card there',
    await js(`document.getAnimations().filter((a) => a.playState === 'running').length === 0`),
  );
} catch (e) {
  bad++;
  console.log('  FAIL  ' + e.stack);
}
for (const f of new Set(faults)) {
  bad++;
  console.log('  FAIL  the page itself: ' + f);
}
console.log(`${good} passed, ${bad} failed`);
kids.forEach(k => k.kill());
process.exit(bad ? 1 : 0);
