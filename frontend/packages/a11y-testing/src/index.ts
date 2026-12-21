// Rendered accessibility checks (design D2). The page only extracts (resolved colours, opacity chain, background
// layers, boxes); all compositing and luminance happen in Node with ./color.
import { AxeBuilder } from '@axe-core/playwright';
import type { Page } from '@playwright/test';
import { type Rgba, composite, contrastRatio, luminance, parseColor } from './color';

export * from './color';

type Layer = { c?: Rgba; stops?: Rgba[]; optional?: boolean }; // optional: may or may not be painted (see pgRootFields)
type Item = {
  name: string;
  fg: Rgba;
  opacity: number;
  layers: Layer[]; // outermost first
  backdrop: boolean; // an ancestor (or the element) uses backdrop-filter
  opaque: boolean; // the layers reach an opaque colour; otherwise the shell background shows through
  paper3: Rgba | null;
  fields: Rgba[];
};
export type Measured = { name: string; ratio: number };

const MARK = 'data-a11y-measured';
const WHITE: Rgba = { r: 255, g: 255, b: 255, a: 1 };

// Page-side code. These top-level functions are shipped to the browser as source (see `inPage`), so each must be
// self-contained apart from the other pg* functions it calls by name.
type Fn = (...args: never[]) => unknown;
type Raw = { label: string; fg: string; opacity: number };

function pgResolve(css: string): Rgba {
  const w = window as unknown as { __a11yCtx?: CanvasRenderingContext2D };
  const ctx = (w.__a11yCtx ??= document
    .createElement('canvas')
    .getContext('2d', { willReadFrequently: true })!);
  // An invalid colour keeps the sentinel, so two different sentinels give two different pixels.
  const read = (sentinel: string) => {
    ctx.clearRect(0, 0, 1, 1);
    ctx.fillStyle = sentinel;
    ctx.fillStyle = css;
    ctx.fillRect(0, 0, 1, 1);
    return [...ctx.getImageData(0, 0, 1, 1).data];
  };
  const d = read('#000');
  if (d.join() !== read('#fff').join()) throw new Error(`Cannot resolve colour "${css}"`);
  return { r: d[0] ?? 0, g: d[1] ?? 0, b: d[2] ?? 0, a: (d[3] ?? 0) / 255 };
}

function pgGradients(bg: string): string[] {
  const out: string[] = [];
  let depth = 0;
  let start = 0;
  for (let i = 0; i <= bg.length; i++) {
    const ch = bg[i];
    depth += ch === '(' ? 1 : ch === ')' ? -1 : 0;
    if (i === bg.length || (ch === ',' && depth === 0)) {
      out.push(bg.slice(start, i).trim());
      start = i + 1;
    }
  }
  return out.filter((l) => l.includes('gradient('));
}

function pgPaint(cs: CSSStyleDeclaration, optional: boolean): Layer[] {
  const colours =
    /(?:rgba?|hsla?|hwb|lab|lch|oklab|oklch|color-mix|color)\((?:[^()]|\([^()]*\))*\)|\btransparent\b/g;
  if (cs.backgroundImage.includes('url('))
    throw new Error('Image background under text cannot be measured');
  const layers: Layer[] = pgGradients(cs.backgroundImage).map((g) => ({
    stops: (g.match(colours) ?? []).map(pgResolve),
    optional,
  }));
  return [...layers, { c: pgResolve(cs.backgroundColor), optional }];
}

/** Painted ::before/::after of html and body (the calm fields behind everything): measured with and without. */
function pgRootFields(e: Element): Layer[] {
  if (e !== document.body && e !== document.documentElement) return [];
  return ['::before', '::after']
    .map((ps) => getComputedStyle(e, ps))
    .filter((cs) => cs.content !== 'none' && ['fixed', 'absolute'].includes(cs.position))
    .flatMap((cs) => pgPaint(cs, true));
}

function pgSurface(el: Element): { layers: Layer[]; backdrop: boolean; opaque: boolean } {
  const layers: Layer[] = [];
  let backdrop = false;
  let opaque = false;
  for (let e: Element | null = el; e && !backdrop && !opaque; e = e.parentElement) {
    const cs = getComputedStyle(e);
    const own = pgPaint(cs, false);
    layers.push(...pgRootFields(e), ...own);
    backdrop = cs.backdropFilter !== 'none' && cs.backdropFilter !== '';
    opaque = (own.at(-1)?.c?.a ?? 0) >= 1;
  }
  return { layers: layers.reverse(), backdrop, opaque };
}

function pgOpacity(el: Element): number {
  let o = 1;
  for (let e: Element | null = el; e; e = e.parentElement)
    o *= parseFloat(getComputedStyle(e).opacity);
  return o;
}

function pgVisible(el: Element): boolean {
  const r = el.getBoundingClientRect();
  return (
    r.width > 0 &&
    r.height > 0 &&
    getComputedStyle(el).visibility === 'visible' &&
    !el.closest('[aria-hidden="true"]')
  );
}

/** Intentionally hidden text (sr-only: a box of at most 1px cut by clip-path or clip, or inside one) is not visible text. */
function pgSrOnly(el: Element): boolean {
  for (let e: Element | null = el; e; e = e.parentElement) {
    const c = getComputedStyle(e);
    const r = e.getBoundingClientRect();
    if (r.width <= 1 && r.height <= 1 && (c.clipPath !== 'none' || c.clip !== 'auto')) return true;
  }
  return false;
}

function pgName(el: Element, text?: string): string {
  const t = (text ?? el.textContent ?? el.getAttribute('aria-label') ?? '')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 40);
  return `${el.id ? `#${el.id}` : `<${el.localName}>`} "${t}"`;
}

type FormControl = HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement;
function pgIsField(el: Element): el is FormControl {
  return (
    el instanceof HTMLInputElement ||
    el instanceof HTMLSelectElement ||
    el instanceof HTMLTextAreaElement
  );
}

function pgFieldText(el: FormControl): Raw[] {
  const noText = [
    'checkbox',
    'radio',
    'button',
    'submit',
    'reset',
    'image',
    'file',
    'range',
    'color',
    'hidden',
  ];
  if (el instanceof HTMLInputElement && noText.includes(el.type)) return [];
  const cs = getComputedStyle(el);
  const value = el instanceof HTMLSelectElement ? (el.selectedOptions[0]?.text ?? '') : el.value;
  if (value)
    return [{ label: pgName(el, value), fg: cs.webkitTextFillColor, opacity: pgOpacity(el) }];
  if (el instanceof HTMLSelectElement || !el.placeholder) return [];
  const ph = getComputedStyle(el, '::placeholder');
  return [
    {
      label: pgName(el, el.placeholder),
      fg: ph.webkitTextFillColor,
      opacity: pgOpacity(el) * parseFloat(ph.opacity),
    },
  ];
}

function pgText(el: Element): Raw[] {
  if (['SCRIPT', 'STYLE', 'NOSCRIPT', 'TITLE', 'OPTION', 'TEMPLATE', 'HEAD'].includes(el.tagName))
    return [];
  if (pgIsField(el)) return pgFieldText(el);
  const own = [...el.childNodes]
    .filter((n) => n.nodeType === 3)
    .map((n) => n.textContent)
    .join('');
  return own.trim()
    ? [
        {
          label: pgName(el, own),
          fg: getComputedStyle(el).webkitTextFillColor,
          opacity: pgOpacity(el),
        },
      ]
    : [];
}

function pgBorder(el: Element): Raw[] {
  if (!pgIsField(el) || (el instanceof HTMLInputElement && el.type === 'hidden')) return [];
  const cs = getComputedStyle(el);
  const side = (['Top', 'Right', 'Bottom', 'Left'] as const).find(
    (s) => parseFloat(cs[`border${s}Width`]) > 0 && cs[`border${s}Style`] !== 'none',
  );
  return side
    ? [
        {
          label: pgName(el, el.getAttribute('aria-label') ?? el.id),
          fg: cs[`border${side}Color`],
          opacity: pgOpacity(el),
        },
      ]
    : [];
}

function pgTokens(): { paper3: Rgba | null; fields: Rgba[] } {
  const root = getComputedStyle(document.documentElement);
  const tok = (n: string) => root.getPropertyValue(n).trim();
  const paper3 = tok('--color-paper-3') ? pgResolve(tok('--color-paper-3')) : null;
  return {
    paper3,
    fields: [...root].filter((n) => n.startsWith('--field-')).map((n) => pgResolve(tok(n))),
  };
}

function pgItems(el: Element, kind: string, tokens: ReturnType<typeof pgTokens>): Item[] {
  if (!pgVisible(el) || (kind === 'text' && pgSrOnly(el))) return [];
  return (kind === 'text' ? pgText(el) : pgBorder(el)).flatMap((raw) => {
    const fg = pgResolve(raw.fg);
    if (kind === 'border' && fg.a === 0) return []; // transparent border: forced-colours only
    // A border sits on its parent's surface, text on its own.
    const surface = pgSurface(kind === 'border' ? (el.parentElement ?? el) : el);
    return [{ name: raw.label, fg, opacity: raw.opacity, ...surface, ...tokens }];
  });
}

function pgScan([kind, mark]: readonly ['text' | 'border', string]): Item[] {
  // Contrast is read at the end value of any running animation or transition. Finishing them is enough; a
  // temporary `animation:none` sheet would restart finished animations (the dialog fade) when it is lifted.
  for (const a of document.getAnimations())
    try {
      a.finish();
    } catch {
      // infinite animation (spinner): no end value to read
    }
  const tokens = pgTokens();
  if (kind === 'text')
    for (const old of document.querySelectorAll(`[${mark}]`)) old.removeAttribute(mark);
  const items = [...document.body.querySelectorAll('*')].flatMap((el) => {
    const found = pgItems(el, kind, tokens);
    if (found.length && kind === 'text') el.setAttribute(mark, '');
    return found;
  });
  return items;
}

/** Runs `body(arg)` in the page with the given pg* helpers defined next to it. */
function inPage<T>(page: Page, helpers: Fn[], body: Fn, arg?: unknown): Promise<T> {
  const src = `(async () => { ${helpers.map(String).join(';\n')};\n return (${body})(${JSON.stringify(arg)}); })()`;
  return page.evaluate(src) as Promise<T>;
}

const SCAN = [
  pgTokens,
  pgResolve,
  pgGradients,
  pgPaint,
  pgRootFields,
  pgSurface,
  pgItems,
  pgOpacity,
  pgVisible,
  pgSrOnly,
  pgName,
  pgIsField,
  pgFieldText,
  pgText,
  pgBorder,
];
const extract = (page: Page, kind: 'text' | 'border') =>
  inPage<Item[]>(page, SCAN, pgScan, [kind, MARK]);

/**
 * What can show through the item's layers: nothing when they reach an opaque colour, else the shell background
 * (paper-3 alone, and each field over paper-3), the same set for glass and for text on the page background.
 */
function shellBases(it: Item): Rgba[] {
  if (it.opaque) return [WHITE];
  if (!it.paper3) {
    if (it.backdrop)
      throw new Error(`${it.name}: on glass, but --color-paper-3 is not defined on :root`);
    return [WHITE]; // no tokens on the page: the browser canvas
  }
  const paper = it.paper3;
  return [paper, ...it.fields.map((f) => composite(f, paper))];
}

/** Every background the item can sit on: lightest and darkest gradient stops, with and without the optional fields. */
function backgrounds(it: Item): Rgba[] {
  const out: Rgba[] = [];
  for (const base of shellBases(it)) {
    for (const pick of [1, -1]) {
      for (const withOptional of [false, true]) {
        out.push(
          it.layers.reduce((acc, l) => {
            if (l.optional && !withOptional) return acc;
            if (l.c) return composite(l.c, acc);
            const over = (l.stops ?? []).map((s) => composite(s, acc));
            return over.length
              ? over.reduce((a, b) => (pick * (luminance(b) - luminance(a)) > 0 ? b : a))
              : acc;
          }, base),
        );
      }
    }
  }
  return out;
}

function measure(items: Item[]): Measured[] {
  return items.map((it) => {
    const fg = { ...it.fg, a: it.fg.a * it.opacity };
    return {
      name: it.name,
      ratio: Math.min(...backgrounds(it).map((bg) => contrastRatio(fg, bg))),
    };
  });
}

function check(what: string, measured: Measured[], min: number) {
  const bad = measured.filter((m) => m.ratio < min);
  if (bad.length)
    throw new Error(
      `${what} below ${min}:1:\n${bad.map((m) => `  ${m.name}: ${m.ratio.toFixed(2)}:1`).join('\n')}`,
    );
}

/**
 * Text contrast of every visible text element; throws naming the failing ones, returns all that were measured.
 * Known limits: an ancestor's opacity fades the text but not that ancestor's own background; a `<dialog>`'s
 * `::backdrop` is not seen (its text is measured over the shell set); `display: contents` wrappers are skipped
 * (no box); `url()` backgrounds throw.
 */
export async function expectTextContrast(page: Page, min = 5): Promise<Measured[]> {
  const measured = measure(await extract(page, 'text'));
  check('Text contrast', measured, min);
  return measured;
}

/** Borders of inputs, selects and textareas against their parent's surface (native, borderless or transparent-border controls are not seen). */
export async function expectNonTextContrast(page: Page, min = 3): Promise<Measured[]> {
  const measured = measure(await extract(page, 'border'));
  check('Control border contrast', measured, min);
  return measured;
}

async function unmeasured(
  page: Page,
  nodes: { target: unknown[]; html: string }[],
): Promise<string[]> {
  const open: string[] = [];
  for (const n of nodes) {
    const sel = n.target.length === 1 && typeof n.target[0] === 'string' ? n.target[0] : null;
    const done =
      sel &&
      (await page.evaluate(([s, m]) => document.querySelector(s)?.hasAttribute(m) ?? false, [
        sel,
        MARK,
      ] as const));
    if (!done) open.push(n.html);
  }
  return open;
}

/**
 * axe at WCAG 2.2 AA plus label-content-name-mismatch. Its color-contrast incompletes (gradients, glass) fail unless
 * `measured` (from expectTextContrast) shows we measured the element ourselves.
 */
export async function expectNoA11yViolations(page: Page, measured?: Measured[]): Promise<void> {
  const r = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    // preload: false, because axe's preload builds <style> nodes under the page CSP. Cost: css-orientation-lock
    // cannot evaluate (nothing locks orientation).
    .options({ preload: false, rules: { 'label-content-name-mismatch': { enabled: true } } })
    .analyze();
  const problems = r.violations.map((v) => ({
    id: v.id,
    help: v.help,
    nodes: v.nodes.map((n) => n.html),
  }));
  for (const inc of r.incomplete.filter((i) => i.id === 'color-contrast')) {
    const nodes = measured ? await unmeasured(page, inc.nodes) : inc.nodes.map((n) => n.html);
    if (nodes.length)
      problems.push({ id: 'color-contrast (unresolved, not measured)', help: inc.help, nodes });
  }
  const text = problems
    .map((p) => `  ${p.id}: ${p.help}\n${p.nodes.map((h) => `    ${h}`).join('\n')}`)
    .join('\n');
  if (problems.length) throw new Error(`axe found problems:\n${text}`);
}

const fail = (what: string, names: string[]) => {
  if (names.length) throw new Error(`${what}:\n${names.map((n) => `  ${n}`).join('\n')}`);
};

function pgInSentence(el: Element): boolean {
  let block = el.parentElement ?? el;
  while (getComputedStyle(block).display.startsWith('inline') && block.parentElement)
    block = block.parentElement;
  // Other links and controls are not prose: a row of links is not a sentence.
  const rest = block.cloneNode(true) as Element;
  for (const c of rest.querySelectorAll('a, button, [role=button], input, select, textarea'))
    c.remove();
  return !!(rest.textContent ?? '').trim();
}

function pgTargets(min: number): string[] {
  const sel = 'button, input:not([type=hidden]), select, textarea, a[href], [role=button]';
  return [...document.querySelectorAll(sel)].flatMap((el) => {
    const r = el.getBoundingClientRect();
    if (!pgVisible(el) || (el.localName === 'a' && pgInSentence(el))) return [];
    return r.width < min || r.height < min
      ? [`${pgName(el)} is ${Math.round(r.width)}x${Math.round(r.height)}`]
      : [];
  });
}

/** Every button, input, select, textarea and link is at least min x min px; a link inside a sentence is exempt. */
export async function expectTargetSize(page: Page, min = 24): Promise<void> {
  const bad = await inPage<string[]>(page, [pgVisible, pgName, pgInSentence], pgTargets, min);
  fail(`Targets smaller than ${min}x${min}`, bad);
}

function pgClipped(): string[] {
  const s = new CSSStyleSheet();
  s.replaceSync(
    '*{line-height:1.5!important;letter-spacing:.12em!important;word-spacing:.16em!important}p{margin-bottom:2em!important}',
  );
  document.adoptedStyleSheets = [...document.adoptedStyleSheets, s];
  const clipped = [...document.body.querySelectorAll('*')].filter((el) => {
    if (pgSrOnly(el)) return false;
    const cs = getComputedStyle(el);
    const clips = [cs.overflowX, cs.overflowY].some((o) => o === 'hidden' || o === 'clip');
    return (
      clips &&
      el.textContent?.trim() &&
      (el.scrollHeight > el.clientHeight + 1 || el.scrollWidth > el.clientWidth + 1)
    );
  });
  document.adoptedStyleSheets = document.adoptedStyleSheets.filter((x) => x !== s);
  return clipped.map((el) => pgName(el));
}

/** Text clipped by an overflow-hidden container once the 1.4.12 text spacing is applied. */
export async function expectNoClippedText(page: Page): Promise<void> {
  fail(
    'Text clipped under 1.4.12 spacing',
    await inPage<string[]>(page, [pgSrOnly, pgName], pgClipped),
  );
}

type Seen = { __seen?: Set<Element> };
function pgFocusStep(): { done: boolean; bad?: string } {
  const w = window as unknown as Seen;
  const seen = (w.__seen ??= new Set());
  const el = document.activeElement;
  if (!el || el === document.body || seen.has(el)) return { done: true };
  seen.add(el);
  const r = el.getBoundingClientRect();
  const points = [0.1, 0.5, 0.9].flatMap((fy) =>
    [0.1, 0.5, 0.9].map((fx) => [r.left + r.width * fx, r.top + r.height * fy] as const),
  );
  const seeable = points.some(([x, y]) => {
    const top = document.elementFromPoint(x, y);
    return !!top && el.contains(top);
  });
  return seeable ? { done: false } : { done: false, bad: pgName(el) };
}

/** Tab through the page; every focused element must keep at least one visible point (2.4.11). */
export async function expectFocusNotObscured(page: Page): Promise<void> {
  await page.evaluate(() => {
    (document.activeElement as HTMLElement | null)?.blur();
    (window as unknown as Seen).__seen = new Set();
  });
  const bad: string[] = [];
  let done = false;
  for (let i = 0; i < 500 && !done; i++) {
    await page.keyboard.press('Tab');
    const step = await inPage<{ done: boolean; bad?: string }>(page, [pgName], pgFocusStep);
    done = step.done;
    if (step.bad) bad.push(step.bad);
  }
  if (!done) throw new Error('Tab loop did not return to the start within 500 presses');
  fail('Focused elements hidden by other content', bad);
}

export async function expectNoPageScroll(page: Page): Promise<void> {
  const { sw, iw } = await page.evaluate(() => ({
    sw: document.documentElement.scrollWidth,
    iw: window.innerWidth,
  }));
  if (sw > iw) throw new Error(`Page scrolls horizontally: scrollWidth ${sw} > viewport ${iw}`);
}

function pgRoles(): string[] {
  const controls = ['button', 'input', 'select', 'textarea', 'summary'];
  return [...document.querySelectorAll('a:not([href]), [role=button], [onclick]')]
    .filter(
      (el) =>
        !controls.includes(el.localName) && !(el.localName === 'a' && el.hasAttribute('href')),
    )
    .map((el) => pgName(el));
}

/** Anchors need href; no role=button or onclick attribute on a non-button. */
export async function expectInteractiveRoles(page: Page): Promise<void> {
  fail(
    'Non-interactive elements acting as controls',
    await inPage<string[]>(page, [pgName], pgRoles),
  );
}

/**
 * Holds every request matching glob until the returned function is called (a stable loading state). Register it
 * after the stubs: it falls back to earlier handlers once released.
 */
export async function holdRoute(page: Page, glob: string | RegExp): Promise<() => void> {
  let release = () => {};
  const gate = new Promise<void>((r) => (release = r));
  await page.route(glob, async (route) => {
    await gate;
    await route.fallback();
  });
  return release;
}

/**
 * Brightest background the glass check computes: paper-3, then the field (null: none), glass, and the top of the
 * sheen. backdrop-filter saturate(1.4) is not modelled; the calibration test shows it never exceeds this (no safety
 * factor was needed).
 */
export function glassBackground(tokensCss: string, field: string | null): Rgba {
  const vars = Object.fromEntries(
    [...tokensCss.matchAll(/(--[\w-]+):\s*([^;]+);/g)].map((m) => [m[1], (m[2] ?? '').trim()]),
  );
  const paper = parseColor(vars['--color-paper-3']);
  const base = field ? composite(vars[field], paper) : paper;
  const glass = composite(vars['--glass'], base);
  return composite(vars['--glass-sheen'].match(/oklch\([^)]*\)/)![0], glass);
}
export { expect, test } from './csp-guard';
