// Opens real browsers on a page that uses the webcam the way a video call does, and checks what they see.
// usage: node browser.mjs <name> <program> [more arguments]
import { createServer } from 'node:http';
import { spawn } from 'node:child_process';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const page = `<!doctype html><video id=v autoplay muted playsinline></video><canvas id=c></canvas><script>
const say = (o) => fetch('/result', { method: 'POST', body: JSON.stringify(o) });
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
(async () => {
  await navigator.mediaDevices.getUserMedia({ video: true }).then((s) => s.getTracks().forEach((t) => t.stop())).catch(() => {});
  const all = (await navigator.mediaDevices.enumerateDevices()).filter((d) => d.kind === 'videoinput');
  const ours = all.filter((d) => d.label.includes('Sidekick'));
  const out = { seen: all.map((d) => d.label), tries: [] };
  for (const d of ours) for (const [width, height] of [[1280, 720], [1920, 1080], [640, 480]]) {
    const t = { label: d.label, wanted: width + 'x' + height };
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ video: { deviceId: { exact: d.deviceId }, width, height, frameRate: 30 } });
      v.srcObject = stream; await v.play(); await wait(1200);
      const x = c.getContext('2d', { willReadFrequently: true }); c.width = v.videoWidth; c.height = v.videoHeight;
      t.got = c.width + 'x' + c.height; t.rate = stream.getVideoTracks()[0].getSettings().frameRate;
      const ages = []; let last = 0, fresh = 0; const began = performance.now(); let count = 0;
      while (performance.now() - began < 3000) {
        await new Promise((r) => v.requestVideoFrameCallback ? v.requestVideoFrameCallback(r) : setTimeout(r, 15));
        x.drawImage(v, 0, 0); count++;
        // Pictures of another shape have bars above and below.
        const tall = c.width * 9 / 16, y = Math.round((c.height - tall) / 2 + tall / 20), block = c.width / 40;
        const row = x.getImageData(0, y, c.width, 1).data; let stamp = 0;
        for (let i = 39; i >= 0; i--) stamp = stamp * 2 + (row[Math.floor(i * block + block / 2) * 4 + 1] > 128 ? 1 : 0);
        const age = (Date.now() + 11644473600000) % 2 ** 40 - stamp;
        if (stamp !== last) { fresh++; last = stamp; if (age > -20 && age < 5000) ages.push(age); }
      }
      ages.sort((a, b) => a - b); t.perSecond = +(fresh / 3).toFixed(1); t.readable = ages.length; t.age = Math.round(ages[ages.length >> 1] ?? -1);
      t.picture = c.toDataURL('image/jpeg', .7); stream.getTracks().forEach((t) => t.stop());
    } catch (e) { t.error = e.name + ' ' + e.message; }
    out.tries.push(t);
  }
  await say(out);
})().catch((e) => say({ error: String(e) }));
</script>`;

const [name, program, ...more] = process.argv.slice(2);
const profile = mkdtempSync(join(tmpdir(), 'browser-'));
const firefox = /firefox/i.test(program);
if (firefox) writeFileSync(join(profile, 'user.js'), 'user_pref("media.navigator.permission.disabled", true);user_pref("media.navigator.streams.fake", false);user_pref("browser.shell.checkDefaultBrowser", false);user_pref("datareporting.policy.dataSubmissionEnabled", false);');
const server = createServer((q, r) => {
  if (q.method !== 'POST') return r.writeHead(200, { 'Content-Type': 'text/html' }).end(page);
  let body = ''; q.on('data', (d) => (body += d)); q.on('end', () => { r.end('ok'); done(JSON.parse(body)); });
});
server.listen(0, '127.0.0.1', () => {
  const url = `http://localhost:${server.address().port}/`;
  const flags = firefox ? ['-headless', '-no-remote', '-profile', profile, url]
    : ['--headless=new', '--no-first-run', '--no-default-browser-check', '--use-fake-ui-for-media-stream', '--autoplay-policy=no-user-gesture-required', `--user-data-dir=${profile}`, ...more, url];
  child = spawn(program, flags, { stdio: 'ignore' });
});
let child; setTimeout(() => done({ error: 'no answer in 70 seconds' }), 70000);
let ended = false;
function done(result) {
  if (ended) return; ended = true; let bad = !!result.error || !result.tries?.length;
  if (result.error) console.log(`  FAIL  ${name}: ${result.error}`);
  else console.log(`  ${result.tries.length ? 'ok  ' : 'FAIL'}  ${name} lists: ${result.seen.join(', ') || 'nothing'}`);
  for (const [i, t] of (result.tries ?? []).entries()) {
    const good = !t.error && t.perSecond > 20 && t.readable > 30; bad ||= !good;
    if (t.picture) writeFileSync(`shots/${name}-${i}.jpg`, Buffer.from(t.picture.split(',')[1], 'base64'));
    console.log(`  ${good ? 'ok  ' : 'FAIL'}  ${name}, ${t.label}, asked ${t.wanted}: ${t.error ?? `${t.got}, ${t.perSecond} new pictures a second, ${t.age} ms old`}`);
  }
  child?.kill(); setTimeout(() => process.exit(bad ? 1 : 0), 500);
}
