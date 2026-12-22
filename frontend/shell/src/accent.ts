/**
 * A tenant's own accent (ADR 0028). Any hex is accepted; per theme it is pushed towards black (light) or white (dark)
 * just far enough to read on the hardest surface of tokens.css, so every derived token passes the 5:1 matrix.
 */
type Rgb = [number, number, number];

const BLACK: Rgb = [0, 0, 0];
const WHITE: Rgb = [255, 255, 255];
const LIGHT_SURFACE: Rgb = [0xf1, 0xeb, 0xe0]; // --color-paper, the darkest light surface
const DARK_SURFACE: Rgb = [0x26, 0x1f, 0x19]; // --color-paper-3, the lightest dark surface
const DARK_INK = '#14100c';
const MIN = 5.1; // the repo's 5:1 floor plus a margin

export const HEX = /^#[0-9a-f]{6}$/i;

const parse = (hex: string): Rgb => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16)) as Rgb;
const format = (c: Rgb) => `#${c.map((v) => v.toString(16).padStart(2, '0')).join('')}`;
const mix = (a: Rgb, b: Rgb, t: number) => a.map((v, i) => Math.round(v + (b[i]! - v) * t)) as Rgb;
const lin = (v: number) => ((v /= 255) <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
const lum = ([r, g, b]: Rgb) => 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
const ratio = (a: Rgb, b: Rgb) =>
  (Math.max(lum(a), lum(b)) + 0.05) / (Math.min(lum(a), lum(b)) + 0.05);

/** The first mix of `from` towards `to` that satisfies `ok`; `to` itself must. */
function towards(from: Rgb, to: Rgb, ok: (c: Rgb) => boolean): Rgb {
  for (let t = 0; t < 1; t += 0.01) {
    const c = mix(from, to, t);
    if (ok(c)) return c;
  }
  return to;
}

/** The accent tokens of one hex, for the light and the dark theme. */
export function deriveAccent(hex: string) {
  const picked = parse(hex);
  const light = towards(picked, BLACK, (c) => ratio(c, LIGHT_SURFACE) >= MIN);
  const dark = towards(picked, WHITE, (c) => ratio(c, DARK_SURFACE) >= MIN);
  const tokens = (accent: Rgb, ink: string, hi: Rgb, soft: Rgb) => {
    const a = format(accent);
    const s = format(soft);
    return {
      '--color-accent': a,
      '--color-accent-ink': ink,
      '--color-accent-hi': format(hi),
      '--color-accent-soft': s,
      '--color-accent-text': a,
      '--color-focus': a,
      '--color-data': a,
      '--color-link': a,
      '--tone-accent': a,
      '--tone-accent-bg': s,
    };
  };
  // The brand tile carries white initials and the marker sits on the ink sidebar, the same in both themes.
  const fixed = {
    '--color-marker': format(dark),
    '--brand-a': format(light),
    '--brand-b': format(mix(light, BLACK, 0.25)),
  };
  return {
    light: {
      ...tokens(
        light,
        '#ffffff',
        mix(light, BLACK, 0.15),
        towards(picked, WHITE, (c) => lum(c) >= lum(LIGHT_SURFACE)),
      ),
      ...fixed,
    },
    dark: {
      ...tokens(
        dark,
        DARK_INK,
        mix(dark, WHITE, 0.15),
        towards(picked, BLACK, (c) => lum(c) <= lum(DARK_SURFACE)),
      ),
      ...fixed,
    },
  };
}

const sheets = new Map<string, CSSStyleSheet>();

/**
 * Sets custom properties on the root from a constructed stylesheet (CSSOM): no style element or attribute, so the
 * strict CSP holds. `null` removes them.
 */
export function setRootVars(key: string, vars: Record<string, string> | null): void {
  if (!('adoptedStyleSheets' in document)) return; // jsdom
  let sheet = sheets.get(key);
  if (!sheet) {
    if (!vars) return;
    sheet = new CSSStyleSheet();
    // three times :root: beats the theme and preset blocks of tokens.css
    sheet.insertRule(':root:root:root {}');
    sheets.set(key, sheet);
  }
  const { style } = sheet.cssRules[0] as CSSStyleRule;
  style.cssText = '';
  for (const [name, value] of Object.entries(vars ?? {})) style.setProperty(name, value);
  if (!document.adoptedStyleSheets.includes(sheet))
    document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
}
