// The window's scripts share one scope, so the same name in two of them breaks the whole window. Reads them as one.
import { readFileSync } from 'node:fs';
import { Script } from 'node:vm';

const folder = new URL('../pc/app/ui/', import.meta.url);
const page = readFileSync(new URL('index.html', folder), 'utf8');
const names = [...page.matchAll(/<script[^>]*src="([^"]+)"/g)].map((m) => m[1].replace(/^\//, ''));
new Script(names.map((n) => readFileSync(new URL(n, folder), 'utf8')).join('\n;'));
console.log(`ok, ${names.length} scripts fit together`);

// The styles are shared too. An id used by two pages puts the rules of one onto the other, and can hide what is there.
const owners = new Map();
for (const n of [...names, 'index.html']) for (const m of readFileSync(new URL(n, folder), 'utf8').matchAll(/\bid=["']([\w-]+)["']/g)) owners.set(m[1], (owners.get(m[1]) ?? new Set()).add(n));
const twice = [...owners].filter(([, files]) => files.size > 1).map(([id, files]) => `${id} in ${[...files].join(' and ')}`);
if (twice.length) { console.error(`the same id in two pages: ${twice.join(', ')}`); process.exit(1); }
console.log(`ok, ${owners.size} ids, each with one owner`);
