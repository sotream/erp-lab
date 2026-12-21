// Configured app ports, read from the rspack configs (shell: `port: N`; remotes: `?? N` default).
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const read = (p: string) => readFileSync(join(root, p, 'rspack.config.ts'), 'utf8');

export const shellPort = Number(read('shell').match(/port:\s*(\d+)/)![1]);
export const remotePort = (name: string) =>
  Number(read(`remotes/${name}`).match(/\?\?\s*(\d+)/)![1]);
export const appPorts = [shellPort, ...['fleet', 'customers', 'contracts'].map(remotePort)];

export const isFont = (url: string) => /\.woff2?$/.test(new URL(url).pathname);

// requests of any type that do not go to localhost on a configured port
export function offenders(urls: string[]) {
  const bad = urls.filter((u) => {
    const x = new URL(u);
    if (x.protocol === 'data:' || x.protocol === 'blob:') return false;
    return x.hostname !== 'localhost' || !appPorts.includes(Number(x.port));
  });
  return bad;
}
