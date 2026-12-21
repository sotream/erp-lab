// "Readable text on glass" (frontend-shell spec) and the token matrix of design D1.
// Parses tokens.css as text; colour maths from @erp/a11y-testing/color (gamma-encoded sRGB compositing).
// Over glass every ratio is taken against the brightest and the darkest field and the lower one counts.
import { readFileSync } from 'node:fs';
import { composite, contrastRatio, minContrast, parseColor } from '@erp/a11y-testing/color';
import { describe, expect, it } from 'vitest';

const css = readFileSync(new URL('../tokens.css', import.meta.url), 'utf8');

const TEXT_MIN = 5.05; // 5:1 rule plus a small margin (design: test detail)
const FOCUS_MIN = 3;

function token(name: string): string {
  const m = css.match(new RegExp(`${name}:\\s*([^;]+);`));
  expect(m, `${name} is defined in tokens.css`).not.toBeNull();
  return m![1].trim();
}

const color = (name: string) => parseColor(token(name));

// first stop of the sheen gradient: the lightest layer at the top of a glass pane
const sheenTop = () =>
  parseColor(
    token('--glass-sheen')
      .replace(/^linear-gradient\(/, '')
      .split(/,\s*(?=oklch)/)[1],
  );

// backgrounds under glass: each field over paper-3, and bare paper-3 (darkest)
const bases = () => [
  color('--color-paper-3'),
  ...['--field-a', '--field-b', '--field-c'].map((f) =>
    composite(color(f), color('--color-paper-3')),
  ),
];
const glassOver = (base: ReturnType<typeof color>, token = '--glass') =>
  composite(sheenTop(), composite(color(token), base));

const glass = () => bases().map((b) => glassOver(b));
const controlOnGlass = () => glass().map((g) => composite(color('--control'), g));
// header/nav glass over what scrolls under it
const stickyGlass = () =>
  [
    color('--color-accent-hi'),
    composite(color('--control'), color('--color-paper-3')),
    ...bases(),
    color('--color-paper'),
  ].map((b) => glassOver(b, '--glass-bar'));
// the dialog is opaque paper-2; its backdrop (shade 60%) and the field behind never show through
const dialog = () =>
  bases().map((b) => composite(color('--color-paper-2'), composite(color('--color-shade'), b)));

const controlOnDialog = () => dialog().map((d) => composite(color('--control'), d));

const surfaces: Record<string, { bgs: () => ReturnType<typeof color>[]; text: string[] }> = {
  'glass (brightest and darkest field, with sheen)': {
    bgs: glass,
    text: [
      'ink',
      'ink-2',
      'muted',
      'accent',
      'accent-hi',
      'accent-2',
      'dusk',
      'grad-a',
      'grad-b',
      'amber',
    ],
  },
  'control over glass': {
    bgs: controlOnGlass,
    text: ['ink', 'ink-2', 'muted', 'accent', 'accent-hi', 'accent-2', 'dusk'],
  },
  'sticky header and nav glass over what scrolls under it': {
    bgs: stickyGlass,
    text: ['ink', 'ink-2', 'accent-hi', 'accent-2', 'grad-a', 'grad-b'],
  },
  'dialog surface over its backdrop': {
    bgs: dialog,
    text: ['ink', 'ink-2', 'muted', 'accent-2', 'accent-hi'],
  },
  'control over the dialog surface': {
    bgs: controlOnDialog,
    text: ['ink', 'ink-2', 'muted', 'accent-2', 'ink-disabled'],
  },
  well: { bgs: () => [color('--color-well')], text: ['well-ink', 'well-muted'] },
  card: { bgs: () => [color('--color-card')], text: ['well-ink', 'well-muted'] },
  'day surface (fog)': { bgs: () => [color('--color-fog')], text: ['day-ink', 'day-muted'] },
  'accent fill': { bgs: () => [color('--color-accent')], text: ['accent-ink'] },
  'accent-hi fill': { bgs: () => [color('--color-accent-hi')], text: ['accent-ink'] },
  'gradient stop a (button fill)': { bgs: () => [color('--color-grad-a')], text: ['accent-ink'] },
  'gradient stop b (button fill)': { bgs: () => [color('--color-grad-b')], text: ['accent-ink'] },
  'disabled control fill over glass': { bgs: controlOnGlass, text: ['ink-disabled'] },
};

describe('Text contrast is at least 5:1', () => {
  for (const [surface, { bgs, text }] of Object.entries(surfaces)) {
    for (const t of text) {
      it(`${t} on ${surface}`, () => {
        const fg = color(`--color-${t}`);
        const ratio = minContrast(fg, bgs());
        expect(ratio, `${t} on ${surface}: ${ratio.toFixed(2)}`).toBeGreaterThanOrEqual(TEXT_MIN);
      });
    }
  }
});

describe('Status badge text is at least 5:1 over its own tint', () => {
  const tones = ['success', 'warning', 'danger', 'info', 'neutral', 'accent'];
  const bases: Record<string, () => ReturnType<typeof color>[]> = { glass, dialog };
  for (const tone of tones) {
    for (const [name, bgs] of Object.entries(bases)) {
      it(`${tone} on ${name}`, () => {
        const tint = color(`--tone-${tone}-bg`);
        const fg = color(`--tone-${tone}`);
        const ratio = minContrast(
          fg,
          bgs().map((b) => composite(tint, b)),
        );
        expect(ratio, `${tone} on ${name}: ${ratio.toFixed(2)}`).toBeGreaterThanOrEqual(TEXT_MIN);
      });
    }
  }
});

type Bgs = () => ReturnType<typeof color>[];

describe('Focus indicator is a two-ring pair, each at least 3:1 where it must read', () => {
  const inner: Record<string, Bgs> = {
    'glass (brightest and darkest field)': glass,
    paper: () => [color('--color-paper')],
    'control over glass': controlOnGlass,
    'dialog surface (paper-2)': () => [color('--color-paper-2')],
  };
  for (const [name, bgs] of Object.entries(inner)) {
    it(`inner focus ring on ${name}`, () => {
      const ratio = minContrast(color('--color-focus'), bgs());
      expect(ratio, `inner focus on ${name}: ${ratio.toFixed(2)}`).toBeGreaterThanOrEqual(
        FOCUS_MIN,
      );
    });
  }

  const outer: Record<string, Bgs> = {
    'primary button fill (accent)': () => [color('--color-accent')],
    'accent-hi fill': () => [color('--color-accent-hi')],
  };
  for (const [name, bgs] of Object.entries(outer)) {
    it(`outer focus ring on ${name}`, () => {
      const ratio = minContrast(color('--color-focus-outer'), bgs());
      expect(ratio, `outer focus on ${name}: ${ratio.toFixed(2)}`).toBeGreaterThanOrEqual(
        FOCUS_MIN,
      );
    });
  }

  it('inner focus ring against outer focus ring', () => {
    const ratio = contrastRatio(color('--color-focus'), color('--color-focus-outer'));
    expect(ratio, `inner vs outer: ${ratio.toFixed(2)}`).toBeGreaterThanOrEqual(FOCUS_MIN);
  });
});

describe('Glass stays translucent', () => {
  it('--glass alpha is at most 0.5', () => {
    expect(color('--glass').a).toBeLessThanOrEqual(0.5);
  });
  it('--glass-bar alpha is at most 0.9', () => {
    expect(color('--glass-bar').a).toBeLessThanOrEqual(0.9);
  });
});
