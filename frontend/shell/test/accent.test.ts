// @vitest-environment node
// The custom accent keeps the same contrast matrix as the presets (tokens/test/contrast.test.ts), for any hex.
import { readFileSync } from 'node:fs';
import { contrastRatio, parseColor } from '@erp/a11y-testing/color';
import { describe, expect, it } from 'vitest';
import { deriveAccent } from '../src/accent';

const css = readFileSync(new URL('../../packages/tokens/tokens.css', import.meta.url), 'utf8');
const decls = (selector: string) =>
  Object.fromEntries(
    [
      ...css
        .match(new RegExp(`${selector} \\{([\\s\\S]*?)\\n\\}`))![1]!
        .matchAll(/(--[\w-]+):\s*([^;]+);/g),
    ].map((m) => [m[1]!, m[2]!.trim()]),
  );
const base = { light: decls(':root'), dark: decls(":root\\[data-theme='dark'\\]") };

// extremes and a coarse walk over the colour cube
const steps = ['00', '40', '80', 'c0', 'ff'];
const hexes = steps.flatMap((r) => steps.flatMap((g) => steps.map((b) => `#${r}${g}${b}`)));

describe.each(['light', 'dark'] as const)('%s theme', (theme) => {
  it.each(hexes)('%s passes the matrix', (hex) => {
    const vars: Record<string, string> = {
      ...base.light,
      ...base[theme],
      ...deriveAccent(hex)[theme],
    };
    const check = (fg: string, bg: string, min = 5) => {
      const r = contrastRatio(parseColor(vars[`--${fg}`]!), parseColor(vars[`--${bg}`]!));
      expect(r, `${fg} on ${bg}`).toBeGreaterThanOrEqual(min);
    };
    for (const bg of ['color-paper', 'color-paper-2', 'color-paper-3', 'hover']) {
      for (const fg of ['color-accent-text', 'color-accent-hi', 'color-link', 'tone-accent'])
        check(fg, bg);
      check('color-focus', bg, 3);
      check('color-data', bg, 3);
    }
    check('color-accent-ink', 'color-accent');
    check('color-accent-ink', 'color-accent-hi');
    check('color-accent-text', 'color-accent-soft');
    check('color-ink', 'color-accent-soft');
    check('tone-accent', 'tone-accent-bg');
    check('color-marker', 'ink-bg', 3);
    for (const brand of ['brand-a', 'brand-b']) {
      const r = contrastRatio(parseColor('#ffffff'), parseColor(vars[`--${brand}`]!));
      expect(r, `white on ${brand}`).toBeGreaterThanOrEqual(5);
    }
  });
});

it('a hex that already passes is kept', () => {
  expect(deriveAccent('#235d97').light['--color-accent']).toBe('#235d97');
});
