// Colour maths for the contrast checks (design D1): parsing, gamma-encoded sRGB alpha compositing (what browsers do),
// WCAG relative luminance and contrast ratio. No browser, no dependencies.
export type Rgba = { r: number; g: number; b: number; a: number };
export type Color = string | Rgba;

const num = (s: string, pct = 1): number =>
  s === 'none' ? 0 : s.endsWith('%') ? (parseFloat(s) / 100) * pct : parseFloat(s);

const encode = (v: number): number => {
  const c = Math.min(1, Math.max(0, v));
  return 255 * (c <= 0.0031308 ? 12.92 * c : 1.055 * c ** (1 / 2.4) - 0.055);
};

function oklch(L: number, C: number, hDeg: number, a: number): Rgba {
  const h = (hDeg * Math.PI) / 180;
  const A = C * Math.cos(h);
  const B = C * Math.sin(h);
  const l = (L + 0.3963377774 * A + 0.2158037573 * B) ** 3;
  const m = (L - 0.1055613458 * A - 0.0638541728 * B) ** 3;
  const s = (L - 0.0894841775 * A - 1.291485548 * B) ** 3;
  return {
    r: encode(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s),
    g: encode(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s),
    b: encode(-0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s),
    a,
  };
}

const hex = (s: string): Rgba => {
  let h = s.slice(1);
  if (h.length <= 4) h = [...h].map((c) => c + c).join('');
  const v = (i: number) => parseInt(h.slice(i, i + 2), 16);
  return { r: v(0), g: v(2), b: v(4), a: h.length === 8 ? v(6) / 255 : 1 };
};

/** hex, rgb()/rgba() (comma or space syntax), oklch() and `transparent`, each with optional alpha. */
export function parseColor(css: Color): Rgba {
  if (typeof css !== 'string') return css;
  const s = css.trim().toLowerCase();
  if (s === 'transparent') return { r: 0, g: 0, b: 0, a: 0 };
  if (s.startsWith('#')) return hex(s);
  const m = s.match(/^(rgba?|oklch)\((.*)\)$/);
  if (!m) throw new Error(`parseColor: unsupported colour "${css}"`);
  const [body = '', alpha] = (m[2] ?? '').split('/');
  const p = body.trim().split(/[\s,]+/);
  const at = (i: number, pct = 1) => num(p[i] ?? '0', pct);
  const a = alpha === undefined ? (p[3] ? num(p[3]) : 1) : num(alpha.trim());
  return m[1] === 'oklch'
    ? oklch(at(0), at(1, 0.4), at(2, 360), a)
    : { r: at(0, 255), g: at(1, 255), b: at(2, 255), a };
}

/** `top` over `bottom` in gamma-encoded sRGB. */
export function composite(top: Color, bottom: Color): Rgba {
  const t = parseColor(top);
  const b = parseColor(bottom);
  const a = t.a + b.a * (1 - t.a);
  if (a === 0) return { r: 0, g: 0, b: 0, a: 0 };
  const mix = (x: number, y: number) => (x * t.a + y * b.a * (1 - t.a)) / a;
  return { r: mix(t.r, b.r), g: mix(t.g, b.g), b: mix(t.b, b.b), a };
}

const lin = (v: number) => ((v /= 255) <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);

/** WCAG relative luminance of the colour's rgb (alpha ignored). */
export function luminance(color: Color): number {
  const { r, g, b } = parseColor(color);
  return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
}

/** Ratio of fg to bg; a translucent fg is composited over bg first. */
export function contrastRatio(fg: Color, bg: Color): number {
  const l1 = luminance(composite(fg, bg));
  const l2 = luminance(bg);
  return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
}

/** Lowest ratio over several backgrounds (e.g. brightest and darkest field). */
export const minContrast = (fg: Color, bgs: Color[]): number =>
  Math.min(...bgs.map((bg) => contrastRatio(fg, bg)));
