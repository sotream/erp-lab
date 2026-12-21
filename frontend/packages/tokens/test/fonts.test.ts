// "Vendored typeface" (ui-typeface spec): files match the recorded release; no font package. Format of SOURCE.md:
// `key: value` lines, then `sha256 <hex> <file name>` lines (design D1).
import { createHash } from 'node:crypto';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

const tokens = join(dirname(fileURLToPath(import.meta.url)), '..');
const fonts = join(tokens, 'fonts');
const sha256 = (file: string) => createHash('sha256').update(readFileSync(file)).digest('hex');

describe('Vendored typeface', () => {
  it('Files match the recorded release', () => {
    const lines = readFileSync(join(fonts, 'SOURCE.md'), 'utf8').split(/\r?\n/);
    const keys = Object.fromEntries(
      lines.flatMap((l) => {
        const m = l.match(/^(\w+):\s*(.+)$/);
        return m ? [[m[1], m[2].trim()]] : [];
      }),
    );
    const sums = Object.fromEntries(
      lines.flatMap((l) => {
        const m = l.match(/^sha256\s+([0-9a-f]{64})\s+(\S+)\s*$/);
        return m ? [[m[2], m[1]]] : [];
      }),
    );
    expect(keys.version).toBe('4.1');
    expect(keys.url).toMatch(/^https:\/\/github\.com\/rsms\/inter\/releases\/tag\/v4\.1$/);
    for (const name of ['InterVariable.woff2', 'LICENSE.txt']) {
      expect(sums[name], `${name} has a sha256 line`).toBeDefined();
      expect(sha256(join(fonts, name)), name).toBe(sums[name]);
    }
    expect(readFileSync(join(fonts, 'LICENSE.txt'), 'utf8')).toContain(
      'SIL OPEN FONT LICENSE Version 1.1',
    );
  });

  it('Sora is gone: one typeface, no serif', () => {
    expect(readFileSync(join(tokens, 'fonts.css'), 'utf8')).not.toContain('Sora');
    expect(readdirSync(fonts).sort()).toEqual(['InterVariable.woff2', 'LICENSE.txt', 'SOURCE.md']);
    expect(readFileSync(join(tokens, 'tokens.css'), 'utf8')).not.toMatch(
      /serif(?!\s*;|\s*\))|Georgia|Times/,
    );
  });

  it('No font package', () => {
    for (const file of [join(tokens, 'package.json'), join(tokens, '..', '..', 'pnpm-lock.yaml')]) {
      expect(readFileSync(file, 'utf8'), file).not.toContain('@fontsource');
    }
  });
});
