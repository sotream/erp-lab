// Self-test of src/color.ts (design D1). Assumed exports, all colours are strings or Rgba ({ r, g, b: 0-255, a: 0-1 }):
//   parseColor(css): Rgba          hex, rgb(), oklch() with optional alpha
//   composite(top, bottom): Rgba   gamma-encoded sRGB alpha compositing (what browsers do)
//   luminance(color): number       WCAG relative luminance
//   contrastRatio(fg, bg): number  fg alpha is composited over bg first
//   minContrast(fg, bgs): number   lowest ratio over several backgrounds (e.g. brightest and darkest field)
import { expect, test } from 'vitest';
import { composite, contrastRatio, luminance, minContrast, parseColor } from '../src/color';

test('White on black is 21:1', () => {
  expect(contrastRatio('#fff', '#000')).toBeCloseTo(21, 1);
  expect(contrastRatio('#000', '#fff')).toBeCloseTo(21, 1);
});

test('Same colour is 1:1', () => {
  expect(contrastRatio('#123456', '#123456')).toBeCloseTo(1, 5);
});

test('#767676 on white is about 4.54:1', () => {
  expect(contrastRatio('#767676', '#fff')).toBeCloseTo(4.54, 2);
});

test('Luminance of white and black', () => {
  expect(luminance('#fff')).toBeCloseTo(1, 5);
  expect(luminance('#000')).toBeCloseTo(0, 5);
});

test('oklch white and red parse to sRGB', () => {
  const white = parseColor('oklch(100% 0 0)');
  expect([white.r, white.g, white.b].every((v) => Math.abs(v - 255) < 1)).toBe(true);
  expect(white.a).toBe(1);
  const red = parseColor('oklch(62.8% 0.2577 29.23)');
  expect(red.r).toBeGreaterThan(253);
  expect(red.g).toBeLessThan(3);
  expect(red.b).toBeLessThan(3);
});

test('Translucent oklch is composited over a solid in gamma-encoded sRGB', () => {
  const c = composite('oklch(100% 0 0 / 0.5)', '#000');
  expect(Math.abs(c.r - 127.5)).toBeLessThan(1);
  expect(Math.abs(c.g - 127.5)).toBeLessThan(1);
  expect(c.a).toBe(1);
  // grey 127.5 on black: (0.2140 + 0.05) / 0.05
  expect(contrastRatio('oklch(100% 0 0 / 0.5)', '#000')).toBeCloseTo(5.28, 1);
});

test('Minimum over two extremes counts', () => {
  expect(minContrast('#fff', ['#000', '#808080'])).toBeCloseTo(contrastRatio('#fff', '#808080'), 5);
  expect(minContrast('#fff', ['#000', '#808080'])).toBeLessThan(contrastRatio('#fff', '#000'));
});
