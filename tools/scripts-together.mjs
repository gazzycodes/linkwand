// The window's scripts share one scope, so the same name in two of them breaks the whole window. Reads them as one.
import { readFileSync } from 'node:fs';
import { Script } from 'node:vm';

const folder = new URL('../pc/app/ui/', import.meta.url);
const page = readFileSync(new URL('index.html', folder), 'utf8');
const names = [...page.matchAll(/<script[^>]*src="([^"]+)"/g)].map((m) => m[1].replace(/^\//, ''));
new Script(names.map((n) => readFileSync(new URL(n, folder), 'utf8')).join('\n;'));
console.log(`ok, ${names.length} scripts fit together`);
