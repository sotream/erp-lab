// Shared fixtures for the self-tests. Independent of src/ on purpose: the maths here is a canvas and a few lines.
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import type { Page } from '@playwright/test';

const read = (rel: string) => readFileSync(new URL(rel, import.meta.url), 'utf8');
export const tokensCss = read('../../tokens/tokens.css');
export const baseCss = read('../../tokens/base.css');
export const shellCss = read('../../../shell/src/shell.css');
// The shell scopes the glass rule to `#root > header`, `#root > nav`; the fixture has no #root, so drop the scope.
const glass = shellCss.match(/#root > header,[^{]*main > p\s*\{[^}]*\}/)?.[0];
if (!glass)
  throw new Error('Glass rule not found in shell.css; update the pattern in e2e/fixtures.ts');
export const glassBlock = glass.replace(/#root > /g, '');

export const shellPage = (
  inner: string,
  css = '',
) => `<!doctype html><html lang="en"><head><meta charset="utf-8">
<title>fixture</title><style>${tokensCss}\n${baseCss}\n${glassBlock}
main { padding: 40px; } main > p { margin: 0 0 16px; padding: 16px; } ${css}</style></head>
<body><main>${inner}</main></body></html>`;

export async function glassPage(page: Page, inner: string, css = '') {
  await page.setContent(shellPage(inner, css));
}

/** Runs fn and returns its error message, or '' when it resolves (so a missing export is an assertion failure). */
export async function rejection(fn: () => Promise<unknown>): Promise<string> {
  try {
    await fn();
    return '';
  } catch (e) {
    return String((e as Error).message ?? e);
  }
}

const lin = (v: number) => ((v /= 255) <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
export const lum = ([r, g, b]: number[]) => 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);

/** The brightest glass background (field over paper-3, glass, sheen top) painted on a canvas. */
export async function brightestGlass(page: Page): Promise<number[]> {
  const all = await page.evaluate(() => {
    const cs = getComputedStyle(document.documentElement);
    const v = (n: string) => cs.getPropertyValue(n).trim();
    const sheen = v('--glass-sheen').match(/oklch\([^)]*\)/)![0];
    const ctx = document.createElement('canvas').getContext('2d', { willReadFrequently: true })!;
    return ['--field-a', '--field-b', '--field-c'].map((f) => {
      ctx.clearRect(0, 0, 1, 1);
      for (const c of [v('--color-paper-3'), v(f), v('--glass'), sheen]) {
        ctx.fillStyle = c;
        ctx.fillRect(0, 0, 1, 1);
      }
      return [...ctx.getImageData(0, 0, 1, 1).data.slice(0, 3)];
    });
  });
  return all.sort((a, b) => lum(b) - lum(a))[0];
}

/** An opaque grey that is `ratio`:1 lighter than bg. */
export function greyAt(bg: number[], ratio: number): string {
  let best = 255;
  let err = Infinity;
  for (let g = 0; g <= 255; g++) {
    const e = Math.abs((lum([g, g, g]) + 0.05) / (lum(bg) + 0.05) - ratio);
    if (e < err) [best, err] = [g, e];
  }
  return `rgb(${best},${best},${best})`;
}

/** Local server so holdRoute has real requests; `/` serves html, `/api/data` serves JSON. */
export async function serve(html: string) {
  const server = createServer((req, res) => {
    const api = req.url === '/api/data';
    res.setHeader('content-type', api ? 'application/json' : 'text/html');
    res.end(api ? '{"ok":true}' : html);
  });
  await new Promise<void>((r) => server.listen(0, '127.0.0.1', r));
  const { port } = server.address() as { port: number };
  return { url: `http://127.0.0.1:${port}/`, close: () => new Promise((r) => server.close(r)) };
}
