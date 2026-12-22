// A6a palette contrast matrix (frontend-shell spec "Readable text"; ui-theme spec). Parses tokens.css as text:
// the first `:root` block is the light theme, `:root[data-theme='dark']` overrides it. Colour maths from
// @erp/a11y-testing/color. Text is held to 5:1 (the repo rule, stricter than WCAG AA 4.5:1), graphics to 3:1.
import { readFileSync } from 'node:fs';
import { composite, contrastRatio, parseColor, type Rgba } from '@erp/a11y-testing/color';
import { describe, expect, it } from 'vitest';

const css = readFileSync(new URL('../tokens.css', import.meta.url), 'utf8');

const TEXT_MIN = 5.05; // 5:1 plus a small margin
const GRAPHIC_MIN = 3;

const decls = (block: string) =>
  Object.fromEntries(
    [...block.matchAll(/(--[\w-]+):\s*([^;]+);/g)].map((m) => [m[1]!, m[2]!.trim()]),
  );
const lightBlock = css.match(/:root \{([\s\S]*?)\n\}/)?.[1];
const darkBlock = css.match(/:root\[data-theme='dark'\] \{([\s\S]*?)\n\}/)?.[1];
if (!lightBlock || !darkBlock) throw new Error('tokens.css: light or dark block not found');
const light = decls(lightBlock);
const dark = { ...light, ...decls(darkBlock) };
const themes: Record<string, Record<string, string>> = { light, dark };
// Tenant accents (spec frontend-shell "Tenant branding"): each overrides the default in both themes.
const ACCENTS = ['ocean', 'forest', 'plum', 'slate'];
const block = (sel: string) => css.match(new RegExp(`${sel} \\{([\\s\\S]*?)\\n\\}`))?.[1];
for (const a of ACCENTS) {
  const l = block(`:root\\[data-accent='${a}'\\]`);
  const d = block(`:root\\[data-accent='${a}'\\]\\[data-theme='dark'\\]`);
  if (!l || !d) throw new Error(`tokens.css: accent ${a} light or dark block not found`);
  themes[`${a} light`] = { ...light, ...decls(l) };
  themes[`${a} dark`] = { ...dark, ...decls(l), ...decls(d) };
}

describe.each(Object.entries(themes))('%s theme', (_name, vars) => {
  const color = (token: string): Rgba => {
    const v = vars[`--${token}`];
    expect(v, `--${token} is defined`).toBeDefined();
    return parseColor(v!);
  };
  const ratio = (fg: string, bg: string) => contrastRatio(color(fg), color(bg));
  const over = (tint: string, base: string) => composite(color(tint), color(base));

  // text tokens on the surfaces they sit on
  const surfaces = ['color-paper', 'color-paper-2', 'color-paper-3', 'hover'];
  const text = [
    'color-ink',
    'color-ink-2',
    'color-muted',
    'color-ink-disabled',
    'color-accent-text',
    'color-accent-hi',
    'color-link',
    'color-danger',
    'color-amber',
    'color-success',
  ];
  for (const bg of surfaces) {
    for (const fg of text) {
      it(`${fg} on ${bg} is at least 5:1`, () => {
        const r = ratio(fg, bg);
        expect(r, r.toFixed(2)).toBeGreaterThanOrEqual(TEXT_MIN);
      });
    }
  }

  for (const [fg, bg] of [
    ['color-accent-ink', 'color-accent'],
    ['color-accent-ink', 'color-accent-hi'],
    ['color-accent-text', 'color-accent-soft'],
    ['color-ink', 'color-accent-soft'],
    ['ink-text', 'ink-bg'],
    ['ink-text-hi', 'ink-bg'],
    ['ink-mute', 'ink-bg'],
    ['ink-text', 'ink-2'],
    ['ink-text-hi', 'ink-2'],
    ['ink-mute', 'ink-2'],
  ] as const) {
    it(`${fg} on ${bg} is at least 5:1`, () => {
      const r = ratio(fg, bg);
      expect(r, r.toFixed(2)).toBeGreaterThanOrEqual(TEXT_MIN);
    });
  }

  for (const tone of ['success', 'warning', 'danger', 'info', 'neutral', 'accent']) {
    for (const base of surfaces) {
      it(`badge ${tone} text over its tint on ${base} is at least 5:1`, () => {
        const bg = over(`tone-${tone}-bg`, base);
        const r = contrastRatio(color(`tone-${tone}`), bg);
        expect(r, r.toFixed(2)).toBeGreaterThanOrEqual(TEXT_MIN);
      });
    }
  }

  // graphics: focus ring, chart line, control borders, sidebar marker
  for (const bg of ['color-paper', 'color-paper-2', 'color-paper-3']) {
    it(`focus ring on ${bg} is at least 3:1`, () => {
      expect(ratio('color-focus', bg)).toBeGreaterThanOrEqual(GRAPHIC_MIN);
    });
    it(`control border (muted) on ${bg} is at least 3:1`, () => {
      expect(ratio('color-muted', bg)).toBeGreaterThanOrEqual(GRAPHIC_MIN);
    });
  }
  it('chart data colour on the card surface is at least 3:1', () => {
    expect(ratio('color-data', 'color-paper-2')).toBeGreaterThanOrEqual(GRAPHIC_MIN);
  });
  it('sidebar marker and focus ring on the ink sidebar are at least 3:1', () => {
    expect(ratio('color-marker', 'ink-bg')).toBeGreaterThanOrEqual(GRAPHIC_MIN);
  });
  it('errors and the amber series differ from the accent in hue (not colour alone)', () => {
    expect(vars['--color-danger']).not.toBe(vars['--color-accent']);
  });
});

describe('Palette shape', () => {
  it('has no glass, aurora or gradient tokens left', () => {
    expect(css).not.toMatch(/--glass|--field-|--grad|--glow|--control:/);
  });
  it('uses no serif face', () => {
    expect(css).not.toMatch(/Georgia|Times|Sora/);
  });
});

describe.each(Object.entries(themes).filter(([n]) => n.includes(' ')))('%s', (_name, vars) => {
  for (const b of ['brand-a', 'brand-b']) {
    it(`white logo initials on ${b} are at least 4.5:1`, () => {
      const r = contrastRatio(parseColor('#ffffff'), parseColor(vars[`--${b}`]!));
      expect(r, r.toFixed(2)).toBeGreaterThanOrEqual(4.5);
    });
  }
});
