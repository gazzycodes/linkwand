// A video call in a real browser: it opens LinkWand Webcam, reads the number that every picture of the film carries,
// and works out how long each took from the phone to here.
// usage: node call.mjs <name> <program> <file with "number time" lines from the phone> [--shown | --words <picture>]
// With --words it reads the away card instead: are the words of that picture there, and which way round?
import { readFileSync, writeFileSync } from 'node:fs';
import { open, SAY } from './open.mjs';

const [name, program, times, how, words] = process.argv.slice(2);
const shown = how === '--shown';
const card = how === '--words' ? `data:image/png;base64,${readFileSync(words).toString('base64')}` : '';
const page = `<!doctype html><title>Video call</title><style>body{margin:0;background:#111;height:100vh;display:grid;place-items:center}video{width:100vw;height:100vh;object-fit:contain}canvas{display:none}</style>
<video id=v autoplay muted playsinline></video><canvas id=c></canvas><script>${SAY}
/**
 * How well the words fit what the camera gave, as they are and turned around, from -1 to 1. Nothing here flips a
 * picture.
 */
async function readWords(x, card) {
  const w = 480, h = 270, small = Object.assign(document.createElement('canvas'), { width: w, height: h }).getContext('2d', { willReadFrequently: true });
  const read = (picture, of) => { small.clearRect(0, 0, w, h); small.drawImage(picture, 0, 0, w, h); const d = small.getImageData(0, 0, w, h).data; return Array.from({ length: w * h }, (_, i) => of(d, i * 4)); };
  const words = new Image(); words.src = card; await words.decode();
  const wanted = read(words, (d, i) => d[i + 3] * d[i] / 255);
  x.drawImage(v, 0, 0);
  // Only the letters are white. The bright sky behind them would count for either way round.
  const got = read(v, (d, i) => Math.min(d[i], d[i + 1], d[i + 2]) > 190 ? 255 : 0);
  const fit = (a, b) => { const mean = (l) => l.reduce((s, n) => s + n, 0) / l.length, ma = mean(a), mb = mean(b); let ab = 0, aa = 0, bb = 0; a.forEach((n, i) => { ab += (n - ma) * (b[i] - mb); aa += (n - ma) ** 2; bb += (b[i] - mb) ** 2; }); return ab / Math.sqrt(aa * bb); };
  const turned = wanted.map((_, i) => wanted[Math.floor(i / w) * w + w - 1 - i % w]);
  return { right: fit(got, wanted), backwards: fit(got, turned), picture: c.toDataURL('image/jpeg', .8) };
}
(async () => {
  await navigator.mediaDevices.getUserMedia({ video: true }).then((s) => s.getTracks().forEach((t) => t.stop())).catch(() => {});
  const ours = (await navigator.mediaDevices.enumerateDevices()).find((d) => d.kind === 'videoinput' && d.label.includes('LinkWand'));
  if (!ours) return say({ error: 'LinkWand Webcam is not on the list' });
  const stream = await navigator.mediaDevices.getUserMedia({ video: { deviceId: { exact: ours.deviceId }, width: 1920, height: 1080, frameRate: 30 } });
  v.srcObject = stream; await v.play(); await wait(3000);
  const x = c.getContext('2d', { willReadFrequently: true }); c.width = v.videoWidth; c.height = v.videoHeight;
  if ('${card}') return say(await readWords(x, '${card}'));
  const seen = []; let last = -1; const began = performance.now();
  while (performance.now() - began < 8000) {
    await new Promise((r) => v.requestVideoFrameCallback ? v.requestVideoFrameCallback(r) : setTimeout(r, 10));
    const at = Date.now();
    x.drawImage(v, 0, 0, c.width, Math.ceil(c.height / 20), 0, 0, c.width, Math.ceil(c.height / 20));
    const row = x.getImageData(0, Math.floor(c.height / 25), c.width, 1).data; let number = 0;
    for (let i = 15; i >= 0; i--) number = number * 2 + (row[Math.floor((i + .5) * c.width / 40) * 4 + 1] > 128 ? 1 : 0);
    if (number !== last) { last = number; seen.push([number, at]); }
  }
  x.drawImage(v, 0, 0);
  await say({ seen, size: c.width + 'x' + c.height, picture: c.toDataURL('image/jpeg', .8) });
})().catch((e) => say({ error: String(e) }));
</script>`;

const result = await open(program, page, {
  shown,
  hold: shown ? 6 : 0,
  more: shown ? ['--window-size=1120,700', '--window-position=60,60'] : [],
});
if (result.error) {
  console.log(`  FAIL  ${name}: ${result.error}`);
  process.exit(1);
}
if (card) {
  writeFileSync(`shots/${name}.jpg`, Buffer.from(result.picture.split(',')[1], 'base64'));
  const good = result.right > 0.6 && result.right > result.backwards + 0.2;
  console.log(
    `  ${good ? 'ok  ' : 'FAIL'}  ${name}: the words on the away card reach the call the right way round (fit ${result.right.toFixed(2)}, backwards ${result.backwards.toFixed(2)})`,
  );
  process.exit(good ? 0 : 1);
}
const sent = readFileSync(times, 'utf8')
  .trim()
  .split('\n')
  .map(l => l.split(' ').map(Number));
const ages = [];
for (const [number, at] of result.seen) {
  const from = sent.findLast(([n, t]) => n === number && t <= at);
  if (from && at - from[1] < 2900) ages.push(at - from[1]);
}
ages.sort((a, b) => a - b);
const perSecond = result.seen.length / 8,
  middle = ages[ages.length >> 1],
  slow = ages[Math.floor(ages.length * 0.95)];
writeFileSync(`shots/${name}.jpg`, Buffer.from(result.picture.split(',')[1], 'base64'));
if (shown) {
  // The look it shows covers the numbers, so this call is only for the picture of it.
  console.log(`  ok    ${name}: ${result.size}, on the screen for a picture`);
  process.exit(0);
}
// Without a graphics card a machine can't draw as fast as the phone films. The caller knows, and says what to expect.
const least = Number(process.env.LEAST ?? 20);
const good = perSecond >= least && ages.length > least * 5 && middle < (least < 20 ? 700 : 250);
console.log(
  `  ${good ? 'ok  ' : 'FAIL'}  ${name}: ${result.size}, ${perSecond.toFixed(1)} new pictures a second, ${middle} ms from phone to call, 95 of 100 within ${slow} ms`,
);
process.exit(good ? 0 : 1);
