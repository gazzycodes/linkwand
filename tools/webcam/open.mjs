// Opens a page in a real browser and waits for what the page has to say.
import { createServer } from 'node:http';
import { spawn } from 'node:child_process';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const FOR_TESTS = [
  'user_pref("media.navigator.permission.disabled", true);',
  'user_pref("media.navigator.streams.fake", false);',
  'user_pref("browser.shell.checkDefaultBrowser", false);',
  'user_pref("datareporting.policy.dataSubmissionEnabled", false);',
].join('');

/** `say({...})` in the page's script is the answer. `hold` keeps the browser open that much longer. */
export async function open(program, page, { seconds = 70, more = [], shown = false, hold = 0 } = {}) {
  const profile = mkdtempSync(join(tmpdir(), 'browser-'));
  const firefox = /firefox/i.test(program);
  if (firefox) writeFileSync(join(profile, 'user.js'), FOR_TESTS);
  let tell;
  const answer = new Promise((r) => (tell = r));
  const server = createServer((q, r) => {
    if (q.method !== 'POST') return r.writeHead(200, { 'Content-Type': 'text/html' }).end(page);
    let body = '';
    q.on('data', (d) => (body += d));
    q.on('end', () => { r.end('ok'); tell(JSON.parse(body)); });
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const url = `http://localhost:${server.address().port}/`;
  const flags = firefox
    ? [...(shown ? [] : ['-headless']), '-no-remote', '-profile', profile, url]
    : [...(shown ? [`--app=${url}`] : ['--headless=new']), '--no-first-run', '--no-default-browser-check', '--test-type', '--use-fake-ui-for-media-stream', '--autoplay-policy=no-user-gesture-required', `--user-data-dir=${profile}`, ...more, ...(shown ? [] : [url])];
  const child = spawn(program, flags, { stdio: 'ignore' });
  setTimeout(() => tell({ error: `no answer in ${seconds} seconds` }), seconds * 1000);
  const said = await answer;
  if (hold) await new Promise((r) => setTimeout(r, hold * 1000));
  child.kill();
  server.close();
  return said;
}
export const SAY = `const say = (o) => fetch('/result', { method: 'POST', body: JSON.stringify(o) }); const wait = (ms) => new Promise((r) => setTimeout(r, ms));`;
