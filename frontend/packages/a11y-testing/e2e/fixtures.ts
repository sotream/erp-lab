// Shared fixtures for the self-tests. Independent of src/ on purpose: the maths here is a canvas and a few lines.
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import type { Page } from '@playwright/test';

const read = (rel: string) => readFileSync(new URL(rel, import.meta.url), 'utf8');
export const tokensCss = read('../../tokens/tokens.css');
export const baseCss = read('../../tokens/base.css');

export const shellPage = (
  inner: string,
  css = '',
) => `<!doctype html><html lang="en"><head><meta charset="utf-8">
<title>fixture</title><style>${tokensCss}\n${baseCss}\nmain > p { background: var(--color-paper-2); }
main { padding: 40px; } main > p { margin: 0 0 16px; padding: 16px; } ${css}</style></head>
<body><main>${inner}</main></body></html>`;

/** A page of cards: each `main > p` is a surface (--color-paper-2) on the sand page. */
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

/** The card surface (--color-paper-2) as rgb. */
export async function brightestGlass(page: Page): Promise<number[]> {
  return page.evaluate(() => {
    const ctx = document.createElement('canvas').getContext('2d', { willReadFrequently: true })!;
    ctx.fillStyle = getComputedStyle(document.documentElement)
      .getPropertyValue('--color-paper-2')
      .trim();
    ctx.fillRect(0, 0, 1, 1);
    return [...ctx.getImageData(0, 0, 1, 1).data.slice(0, 3)];
  });
}

/** An opaque grey that has contrast `ratio`:1 with bg (darker on a light bg, lighter on a dark one). */
export function greyAt(bg: number[], ratio: number): string {
  let best = 255;
  let err = Infinity;
  for (let g = 0; g <= 255; g++) {
    const a = lum([g, g, g]) + 0.05;
    const b = lum(bg) + 0.05;
    const e = Math.abs(Math.max(a, b) / Math.min(a, b) - ratio);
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
