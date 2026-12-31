// The window's scripts and styles share one page. The same name in two scripts breaks the whole window, and the same id
// in two pages lets the styles of one hide things in the other. Both have happened.
import { readFileSync } from 'node:fs';
import { Script } from 'node:vm';

const folder = new URL('../pc/app/ui/', import.meta.url);
const read = name => readFileSync(new URL(name, folder), 'utf8');
const page = read('index.html');
const scripts = [...page.matchAll(/<script[^>]*src="([^"]+)"/g)].map(m => m[1].replace(/^\//, ''));
const styles = [...page.matchAll(/<link[^>]*href="([^"]+\.css)"/g)].map(m => m[1].replace(/^\//, ''));
new Script(scripts.map(read).join('\n;'));

const ids = text => new Set([...text.matchAll(/\bid="([\w-]+)"/g)].map(m => m[1]));
// Webcam and Notifications have styles of their own. All other pages share `app.css` and take each other's place, so they
// count as one.
const own = ['cam.js', 'notices.js'];
const rest = scripts.filter(name => !own.includes(name));
const files = [
  ['index.html', ids(read('index.html'))],
  ...own.map(name => [name, ids(read(name))]),
  ['the other pages', ids(rest.map(read).join('\n'))],
];
const faults = [];
files.forEach(([name, own], i) =>
  files.slice(i + 1).forEach(([other, theirs]) => {
    for (const id of own) if (theirs.has(id)) faults.push(`#${id} is in ${name} and in ${other}`);
  }),
);
// `cam.css` belongs to `cam.js`, and `app.css` to everything else.
for (const style of styles)
  for (const [name, own] of files) {
    const theirs = scripts.includes(style.replace('.css', '.js'));
    if (theirs ? name === style.replace('.css', '.js') : name !== 'cam.js') continue;
    const text = read(style).replace(/\{[^}]*\}/g, '{}');
    for (const [, id] of text.matchAll(/#([a-zA-Z][\w-]*)/g))
      if (own.has(id)) faults.push(`${style} has a rule for #${id} of ${name}`);
  }
// The same rule written twice: the later one silently wins, which is how an old icon's size once shrank the new logo.
for (const style of styles) {
  const open = [],
    seen = new Set();
  let text = '';
  for (const c of read(style).replace(/\/\*[^]*?\*\//g, '')) {
    if (c === '{') {
      open.push(text.trim());
      text = '';
    } else if (c === '}') {
      const who = open.pop(),
        where = open.join(' ');
      if (!who.startsWith('@') && !where.includes('@keyframes'))
        for (const one of who.split(','))
          for (const line of text.split(';')) {
            const what = line.split(':')[0].trim();
            if (!what) continue;
            const key = [where, one.trim(), what].join('|');
            if (seen.has(key)) faults.push(`${style} says ${what} twice for ${one.trim()}`);
            seen.add(key);
          }
      text = '';
    } else text += c;
  }
}
// The program carries the page inside it, and knows only the files named there.
const carried = readFileSync(new URL('../src/app/window.rs', folder), 'utf8');
for (const name of [...scripts, ...styles])
  if (!carried.includes(`"${name}"`)) faults.push(`window.rs doesn't carry ${name}`);
if (!scripts.length || !styles.length) faults.push('found no scripts or no styles');
console.log(faults.join('\n') || `ok, ${scripts.length} scripts and ${styles.length} styles fit together`);
process.exit(faults.length ? 1 : 0);
