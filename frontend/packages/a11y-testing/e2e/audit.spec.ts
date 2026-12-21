// Self-tests of the axe wrapper, layout checks and holdRoute. Assumed exports: see text-contrast.spec.ts header.
import { expect, test } from '@playwright/test';
import * as h from '../src/index';
import { rejection, serve } from './fixtures';

const doc = (body: string, css = '') =>
  `<!doctype html><html lang="en"><head><title>fixture</title><style>body{margin:0;background:#fff;color:#000} ${css}</style></head><body><main><h1>Fixture</h1>${body}</main></body></html>`;

test('Axe wrapper: a clean page passes', async ({ page }) => {
  await page.setContent(doc('<p>Hello</p><button>Save</button>'));
  expect(await rejection(() => h.expectNoA11yViolations(page))).toBe('');
});

test('Unresolved contrast fails unless measured: unmeasured', async ({ page }) => {
  await page.setContent(
    doc(
      '<div style="background:linear-gradient(90deg,#000,#222)"><p id="gradient-text" style="color:#fff;margin:0">gradient-text</p></div>',
    ),
  );
  expect(await rejection(() => h.expectNoA11yViolations(page))).toMatch(/gradient-text/i);
});

test('Unresolved contrast fails unless measured: measured', async ({ page }) => {
  await page.setContent(
    doc(
      '<div style="background:linear-gradient(90deg,#000,#222)"><p id="gradient-text" style="color:#fff;margin:0">gradient-text</p></div>',
    ),
  );
  const measured = await h.expectTextContrast(page, 5);
  expect(await rejection(() => h.expectNoA11yViolations(page, measured))).toBe('');
});

test('Names: label-content-name-mismatch is on', async ({ page }) => {
  await page.setContent(doc('<button aria-label="Save">Submit order</button>'));
  expect(await rejection(() => h.expectNoA11yViolations(page))).toMatch(
    /label-content-name-mismatch/,
  );
});

test('Target size: a link alone in a table cell is checked', async ({ page }) => {
  await page.setContent(
    doc(
      '<table><caption>T</caption><tr><td><a href="#x" style="display:inline-block;width:12px;height:12px;font-size:8px;line-height:12px" id="alone-link">x</a></td></tr></table>',
    ),
  );
  expect(await rejection(() => h.expectTargetSize(page, 24))).toMatch(/alone-link|<a/i);
});

test('Target size: a link in a sentence is exempt', async ({ page }) => {
  await page.setContent(
    doc('<p>Read the <a href="#x" style="font-size:8px">small link</a> in this sentence.</p>'),
  );
  expect(await rejection(() => h.expectTargetSize(page, 24))).toBe('');
});

test('Target size: a row of short links in a nav with no other text is checked', async ({
  page,
}) => {
  await page.setContent(
    doc(
      '<nav aria-label="Pages"><a href="#a" id="nav-link-a" style="font-size:8px">a</a> <a href="#b" style="font-size:8px">b</a></nav>',
    ),
  );
  expect(await rejection(() => h.expectTargetSize(page, 24))).toMatch(/nav-link-a|<a/i);
});

test('Target size: buttons, fields and radios are checked', async ({ page }) => {
  await page.setContent(
    doc(
      '<button style="width:30px;height:30px">ok</button><input aria-label="a" type="checkbox" style="width:12px;height:12px" id="tiny-box">',
    ),
  );
  expect(await rejection(() => h.expectTargetSize(page, 24))).toMatch(/tiny-box|checkbox|input/i);
});

test('Clipped text: text clipped by its container after the spacing override fails', async ({
  page,
}) => {
  await page.setContent(
    doc(
      '<div style="height:20px;overflow:hidden;line-height:1;font-size:16px" id="clip-me">clipped-text</div>',
    ),
  );
  expect(await rejection(() => h.expectNoClippedText(page))).toMatch(/clipped-text|clip-me/i);
});

test('Clipped text: text that fits passes', async ({ page }) => {
  await page.setContent(doc('<div style="overflow:hidden">fits-text</div><p>other</p>'));
  expect(await rejection(() => h.expectNoClippedText(page))).toBe('');
});

test('Clipped text: visually hidden text is skipped, a clipped visible box beside it still fails', async ({
  page,
}) => {
  const sr =
    'position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%);white-space:nowrap';
  await page.setContent(doc(`<span style="${sr}">hidden <b>label text</b></span><p>ok</p>`));
  expect(await rejection(() => h.expectNoClippedText(page))).toBe('');
  await page.setContent(
    doc(
      `<span style="${sr}">hidden</span><div style="height:20px;overflow:hidden;line-height:1;font-size:16px" id="clip-me">clipped-text</div>`,
    ),
  );
  expect(await rejection(() => h.expectNoClippedText(page))).toMatch(/clipped-text|clip-me/i);
});

const header =
  '<div style="position:fixed;top:0;left:0;right:0;height:60px;background:#333;z-index:9">header</div>';

test('Obscured focus: a focusable element under the sticky header fails', async ({ page }) => {
  await page.setContent(
    doc(
      `${header}<button id="covered" style="position:absolute;top:10px;left:10px">covered</button><button style="margin-top:100px">next</button>`,
    ),
  );
  expect(await rejection(() => h.expectFocusNotObscured(page))).toMatch(/covered/i);
});

test('Obscured focus: a long list with room for the header passes', async ({ page }) => {
  const items = Array.from(
    { length: 30 },
    (_, i) => `<li><a href="#i${i}">Item ${i}</a></li>`,
  ).join('');
  await page.setContent(
    doc(`${header}<ul style="padding-top:80px">${items}</ul>`, 'html{scroll-padding-top:80px}'),
  );
  expect(await rejection(() => h.expectFocusNotObscured(page))).toBe('');
});

test('Page scroll: a page wider than the viewport fails, a fitting page passes', async ({
  page,
}) => {
  await page.setViewportSize({ width: 320, height: 600 });
  await page.setContent(
    doc('<div style="width:600px">wide</div>', 'html,body{overflow-x:visible}'),
  );
  expect(await rejection(() => h.expectNoPageScroll(page))).not.toBe('');
  await page.setContent(doc('<p>narrow</p>'));
  expect(await rejection(() => h.expectNoPageScroll(page))).toBe('');
});

test('Interactive roles: an anchor without href fails', async ({ page }) => {
  await page.setContent(doc('<a id="no-href">nowhere</a>'));
  expect(await rejection(() => h.expectInteractiveRoles(page))).toMatch(/no-href|nowhere/i);
});

test('Interactive roles: role=button on a non-button fails', async ({ page }) => {
  await page.setContent(doc('<div id="fake-button" role="button" tabindex="0">fake</div>'));
  expect(await rejection(() => h.expectInteractiveRoles(page))).toMatch(/fake-button|fake/i);
});

test('Interactive roles: an onclick attribute on a non-button fails', async ({ page }) => {
  await page.setContent(doc('<span id="clicky" onclick="1">clicky</span>'));
  expect(await rejection(() => h.expectInteractiveRoles(page))).toMatch(/clicky/i);
});

test('Interactive roles: links with href and real buttons pass', async ({ page }) => {
  await page.setContent(doc('<a href="/x">link</a><button>real</button>'));
  expect(await rejection(() => h.expectInteractiveRoles(page))).toBe('');
});

test('holdRoute: the request waits until released', async ({ page }) => {
  const srv = await serve(
    '<!doctype html><title>t</title><p id="s">loading</p><script>fetch("/api/data").then(()=>{document.getElementById("s").textContent="loaded"})</script>',
  );
  try {
    let release: () => void = () => {};
    await page.route('**/*', (r) => r.fallback()); // no-op, keeps order explicit
    release = await h.holdRoute(page, '**/api/data');
    await page.goto(srv.url);
    await page.waitForTimeout(500);
    await expect(page.locator('#s')).toHaveText('loading');
    release();
    await expect(page.locator('#s')).toHaveText('loaded');
  } finally {
    await srv.close();
  }
});

const field = (border: string, id = 'f') =>
  doc(
    `<input aria-label="x" id="${id}" style="background:#fff;border:2px solid ${border};padding:8px">`,
  );

test('Non-text contrast: an opaque-fill input border below 3:1 against the parent surface fails', async ({
  page,
}) => {
  await page.setContent(field('#ddd', 'pale-border'));
  expect(await rejection(() => h.expectNonTextContrast(page, 3))).toMatch(/pale-border|input/i);
});

test('Non-text contrast: an opaque-fill input border at 3:1 or more passes', async ({ page }) => {
  await page.setContent(field('#595959'));
  expect(await rejection(() => h.expectNonTextContrast(page, 3))).toBe('');
});

test('Non-text contrast: a transparent border is skipped', async ({ page }) => {
  await page.setContent(field('transparent'));
  expect(await rejection(() => h.expectNonTextContrast(page, 3))).toBe('');
});
