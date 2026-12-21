// Self-tests of the Playwright helpers in src/index.ts (design D2). Assumed exports:
//   expectTextContrast(page, min = 5): Promise<measured[]>   throws naming each failing element (id or text)
//   expectNoA11yViolations(page, measured?)                  axe wrapper; incompletes fail unless measured
//   expectNonTextContrast(page, 3), expectTargetSize(page, 24), expectNoClippedText(page),
//   expectFocusNotObscured(page), expectNoPageScroll(page), expectInteractiveRoles(page)
//   holdRoute(page, glob): Promise<() => void>               the returned function releases the held route
//   glassBackground(tokensCss, field | null): Rgba           brightest background the check computes for that glass
//                                                            (paper-3 + field + glass + sheen top; null = no field)
import { expect, test } from '@playwright/test';
import * as h from '../src/index';
import { brightestGlass, glassPage, greyAt, rejection } from './fixtures';

let low: string; // 4.6:1 on the brightest glass
let high: string; // 5.2:1

type C = { low: string; high: string };
async function glass(
  page: import('@playwright/test').Page,
  inner: (c: C) => string,
  css: string | ((c: C) => string) = '',
) {
  await glassPage(page, '');
  const bg = await brightestGlass(page);
  low = greyAt(bg, 4.6);
  high = greyAt(bg, 5.2);
  await glassPage(page, inner({ low, high }), typeof css === 'function' ? css({ low, high }) : css);
}
const run = (page: import('@playwright/test').Page) =>
  rejection(() => h.expectTextContrast(page, 5));

test('The check itself: 4.6:1 fails naming the text, 5.2:1 passes, both on glass', async ({
  page,
}) => {
  await glass(
    page,
    (c) =>
      `<p id="below-five" style="color:${c.low}">below-five</p><p id="above-five" style="color:${c.high}">above-five</p>`,
  );
  const msg = await run(page);
  expect(msg).toMatch(/below-five/i);
  expect(msg).not.toMatch(/above-five/i);
});

test('The check itself: 5.2:1 on glass passes', async ({ page }) => {
  await glass(page, (c) => `<p style="color:${c.high}">above five</p>`);
  expect(await run(page)).toBe('');
});

test('The check itself: text faded by an ancestor opacity fails', async ({ page }) => {
  await glass(
    page,
    (c) =>
      `<p style="color:${c.high}"><span style="display:block;opacity:.7"><span>faded-text</span></span></p><p style="color:${c.high}">solid-text</p>`,
  );
  const msg = await run(page);
  expect(msg).toMatch(/faded-text/i);
  expect(msg).not.toMatch(/solid-text/i);
});

test('The check itself: text over a gradient (the sheen) is measured with its real colours', async ({
  page,
}) => {
  await glass(page, (c) => `<p style="color:${c.high}">sheen-text</p>`);
  expect(await run(page)).toBe('');
  await page.setContent(`<!doctype html><html lang="en"><head><title>t</title></head><body style="margin:0;background:#fff">
    <div style="background:linear-gradient(90deg,#000,#fff)"><p style="color:#fff;margin:0">gradient-light-end</p></div></body></html>`);
  expect(await run(page)).toMatch(/gradient-light-end/i);
  await page.setContent(`<!doctype html><html lang="en"><head><title>t</title></head><body style="margin:0;background:#fff">
    <div style="background:linear-gradient(90deg,#000,#222)"><p style="color:#fff;margin:0">gradient-dark</p></div></body></html>`);
  expect(await run(page)).toBe('');
});

test('The check itself: -webkit-text-fill-color wins over color', async ({ page }) => {
  await glass(
    page,
    (c) => `<p style="color:${c.high};-webkit-text-fill-color:${c.low}">fill-low</p>
            <p style="color:${c.low};-webkit-text-fill-color:${c.high}">fill-high</p>`,
  );
  const msg = await run(page);
  expect(msg).toMatch(/fill-low/i);
  expect(msg).not.toMatch(/fill-high/i);
});

test('Field values: input, select and textarea values are measured', async ({ page }) => {
  await glass(
    page,
    (c) => `<p><input id="input-low" value="input-low" style="color:${c.low}">
      <select id="select-low" style="color:${c.low}"><option>select-low</option></select>
      <textarea id="textarea-low" style="color:${c.low}">textarea-low</textarea>
      <input id="input-ok" value="input-ok" style="color:${c.high}"></p>`,
    'input, select, textarea { background: transparent; border: 0 }',
  );
  const msg = await run(page);
  for (const n of ['input-low', 'select-low', 'textarea-low'])
    expect(msg).toMatch(new RegExp(n, 'i'));
  expect(msg).not.toMatch(/input-ok/i);
});

test('Field values: a placeholder is measured', async ({ page }) => {
  await glass(
    page,
    (c) => `<p><input aria-label="a" placeholder="placeholder-low" style="color:${c.high}">
      <input aria-label="b" placeholder="placeholder-ok" style="color:${c.high}"></p>`,
    (
      c,
    ) => `input { background: transparent; border: 0 } input:nth-child(1)::placeholder { color: ${c.low} }
     input:nth-child(2)::placeholder { color: ${c.high} }`,
  );
  const msg = await run(page);
  expect(msg).toMatch(/placeholder-low/i);
  expect(msg).not.toMatch(/placeholder-ok/i);
});

const transitionPage = (
  from: string,
  to: string,
) => `<!doctype html><html lang="en"><head><title>t</title><style>
  body{margin:0;background:#000} #t{transition:color 30s linear;color:${from}} #t.on{color:${to}}</style></head>
  <body><p id="t">transition-text</p></body></html>`;

test('A colour in a running transition is read at its end value (end passes)', async ({ page }) => {
  await page.setContent(transitionPage('#222', '#fff'));
  await page.evaluate(() => {
    void document.body.offsetWidth;
    document.getElementById('t')!.classList.add('on');
  });
  expect(await run(page)).toBe('');
});

test('A colour in a running transition is read at its end value (end fails)', async ({ page }) => {
  await page.setContent(transitionPage('#fff', '#222'));
  await page.evaluate(() => {
    void document.body.offsetWidth;
    document.getElementById('t')!.classList.add('on');
  });
  expect(await run(page)).toMatch(/transition-text/i);
});

const bare = (css: string, body: string) =>
  `<!doctype html><html lang="en"><head><title>t</title><style>body{margin:0;background:#14141c} ${css}</style></head><body>${body}</body></html>`;
const field = 'body::before{content:"";position:fixed;inset:0;z-index:-1;background:#c8c8d8}';

test('Muted-like text on the page background over a bright field below 5:1 fails (no backdrop-filter)', async ({
  page,
}) => {
  await page.setContent(
    bare(field, '<p id="muted-on-field" style="color:#a8a8b8;margin:20px">muted-on-field</p>'),
  );
  expect(await run(page)).toMatch(/muted-on-field/i);
});

test('The same muted-like text over plain paper passes', async ({ page }) => {
  await page.setContent(bare('', '<p style="color:#a8a8b8;margin:20px">muted-on-paper</p>'));
  expect(await run(page)).toBe('');
});

test('Visually hidden text is skipped, a visible 4.6:1 text beside it still fails', async ({
  page,
}) => {
  await glass(
    page,
    (c) =>
      `<p><span style="position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%);white-space:nowrap;color:${c.low}" id="sr-low">sr-low</span><span id="visible-low" style="color:${c.low}">visible-low</span></p>`,
  );
  const msg = await run(page);
  expect(msg).toMatch(/visible-low/i);
  expect(msg).not.toMatch(/sr-low/i);
});
