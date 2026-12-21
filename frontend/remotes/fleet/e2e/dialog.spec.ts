// Specs `ui-dialog` (all requirements) and `fleet-ui`, design D7 and D10, through the shell on 3000 with the real
// Fleet remote on 3001; /api/me, remotes.json and /api/fleet are stubbed. Tests are named after their scenario.
// Layout, scroll lock and motion need a real browser, so they live here and not in jsdom. Class names used for
// geometry come from design D1/D7: `.ui-dialog-frame` (scroll container) and `.ui-dialog-actions` (action row).
// Headless Chromium hides scrollbars; the layout-shift test needs them, so `--hide-scrollbars` is dropped.
import { readFileSync } from 'node:fs';
import type { Page } from '@playwright/test';
import { expect, holdRoute, test } from '@erp/a11y-testing';

test.use({ launchOptions: { ignoreDefaultArgs: ['--hide-scrollbars'] } });

const read = (path: string) => JSON.parse(readFileSync(new URL(path, import.meta.url), 'utf8'));
const golf = {
  id: '11111111-1111-4111-8111-111111111111',
  vin: 'WVWZZZ1KZAW000001',
  make: 'Volkswagen',
  model: 'Golf',
  year: 2024,
  listPrice: '28990.00',
  mileageKm: 12500,
  status: 'IN_STOCK',
  version: 0,
};
const returning = read('../../../fixtures/vehicle-returning.json');
const returned = read('../../../fixtures/vehicle-return.json');
const leased = { ...returning, mileageKm: 12, version: 5, returnId: undefined };
const afterReturn = { ...leased, version: 6, returnId: returned.id, mileageKm: 11262 };
const golfUrl = `/fleet/${golf.id}`;
const leasedUrl = `/fleet/${leased.id}`;

type Stub = { posts: unknown[]; reads: () => number };

// `post`: status of the answer to every POST (default 200 with the updated vehicle / 201 with the return).
async function stubs(page: Page, vehicle: object = golf, post?: number): Promise<Stub> {
  const seen = { posts: [] as unknown[], reads: 0, done: false };
  await page.clock.setFixedTime(new Date('2027-08-15T10:00:00Z'));
  await page.route('**/api/me', (r) =>
    r.fulfill({ json: { username: 'fleet', name: 'Fleet Manager', roles: ['fleet-manager'] } }),
  );
  await page.route('**/remotes.json', (r) =>
    r.fulfill({
      json: [
        {
          name: 'fleet',
          url: 'http://localhost:3001/mf-manifest.json',
          route: '/fleet',
          label: 'Fleet',
        },
      ],
    }),
  );
  await page.route('**/api/fleet/**', (r) => {
    const req = r.request();
    const { pathname } = new URL(req.url());
    if (req.method() === 'POST') {
      seen.posts.push(req.postDataJSON());
      if (post)
        return r.fulfill({
          status: post,
          contentType: 'application/problem+json',
          json: { title: 'Problem', status: post },
        });
      seen.done = true;
      if (pathname.endsWith('/return')) return r.fulfill({ status: 201, json: returned });
      return r.fulfill({ json: { ...golf, mileageKm: 13000, version: 1 } });
    }
    if (pathname.includes('/returns/')) return r.fulfill({ json: returned });
    seen.reads++;
    const body = seen.done && vehicle === leased ? afterReturn : vehicle;
    if (pathname.endsWith(`/vehicles/${(vehicle as { id: string }).id}`))
      return r.fulfill({ json: body });
    return r.fulfill({ json: { items: [golf], page: 0, size: 20, total: 1 } });
  });
  return { posts: seen.posts, reads: () => seen.reads };
}

const h1 = (page: Page) => page.getByRole('heading', { level: 1 });
const dialog = (page: Page, name?: string) => page.getByRole('dialog', { name });
const opener = (page: Page, name: string) => page.getByRole('button', { name, exact: true });
const inDialog = (page: Page, name: string) =>
  dialog(page).getByRole('button', { name, exact: true });

async function openMileage(page: Page) {
  await page.goto(golfUrl);
  await opener(page, 'Record mileage').click();
  await expect(dialog(page, 'Record mileage')).toBeVisible();
  return page.getByLabel('Mileage reading');
}

async function openReturn(page: Page, damages: number) {
  await page.goto(leasedUrl);
  await opener(page, 'Record return').click();
  await expect(dialog(page, 'Record return')).toBeVisible();
  await page.getByRole('textbox', { name: 'Odometer (km)' }).fill('11262');
  for (let n = 1; n <= damages; n++) {
    await page.getByRole('button', { name: 'Add damage' }).click();
    await page.getByRole('textbox', { name: `Damage ${n} description` }).fill(`Dent ${n}`);
    await page.getByRole('textbox', { name: `Damage ${n} amount (EUR)` }).fill('10.00');
  }
}

test('Named by its title', async ({ page }) => {
  await stubs(page);
  await openMileage(page);
  await expect(dialog(page, 'Record mileage').getByRole('heading', { level: 2 })).toHaveText(
    'Record mileage',
  );
  await expect(inDialog(page, 'Close')).toBeVisible();
});

test('Focus stays inside', async ({ page }) => {
  await stubs(page);
  await openMileage(page);
  const d = dialog(page);
  // A native modal dialog hands focus to the browser UI (activeElement is the body) at its ends; that is not an escape.
  const inside = () =>
    d.evaluate(
      (el) =>
        el.contains(document.activeElement) ||
        document.activeElement === document.body ||
        document.activeElement === document.documentElement,
    );
  expect(await inside()).toBe(true);
  for (let i = 0; i < 8; i++) {
    await page.keyboard.press('Tab');
    expect(await inside()).toBe(true);
  }
  for (let i = 0; i < 8; i++) {
    await page.keyboard.press('Shift+Tab');
    expect(await inside()).toBe(true);
  }
});

test('Page behind is out of reach', async ({ page }) => {
  await stubs(page);
  const field = await openMileage(page);
  await field.fill('13000'); // dirty, so a click on the backdrop leaves the dialog open
  const link = page
    .getByRole('navigation', { name: 'Modules' })
    .getByRole('link', { name: 'Fleet' });
  const box = (await link.boundingBox())!;
  const x = box.x + box.width / 2;
  const y = box.y + box.height / 2;
  const hit = await link.evaluate(
    (a, [px, py]) => {
      const el = document.elementFromPoint(px!, py!);
      return el === a || a.contains(el);
    },
    [x, y],
  );
  expect(hit).toBe(false);
  const url = page.url();
  await page.mouse.click(x, y);
  expect(page.url()).toBe(url);
  await expect(dialog(page, 'Record mileage')).toBeVisible();
});

test('Dialog without fields', async ({ page }) => {
  await stubs(page);
  await page.goto(golfUrl);
  await opener(page, 'Mark as sold').click();
  await expect(inDialog(page, 'Cancel')).toBeFocused();
});

test('First field', async ({ page }) => {
  await stubs(page);
  const field = await openMileage(page);
  await expect(field).toBeFocused();
});

for (const [how, dismiss] of [
  ['Escape', (page: Page) => page.keyboard.press('Escape')],
  ['Close', (page: Page) => inDialog(page, 'Close').click()],
  ['Cancel', (page: Page) => inDialog(page, 'Cancel').click()],
] as const) {
  test(`Dismissed with ${how}`, async ({ page }) => {
    await stubs(page);
    await openMileage(page);
    await dismiss(page);
    await expect(dialog(page)).toHaveCount(0);
    await expect(opener(page, 'Record mileage')).toBeFocused();
  });
}

test('Escape discards', async ({ page }) => {
  const seen = await stubs(page);
  const field = await openMileage(page);
  await field.fill('13000');
  await page.keyboard.press('Escape');
  await expect(dialog(page)).toHaveCount(0);
  await opener(page, 'Record mileage').click();
  await expect(page.getByLabel('Mileage reading')).toHaveValue('');
  expect(seen.posts).toHaveLength(0);
});

test('Backdrop closes an untouched dialog', async ({ page }) => {
  const seen = await stubs(page);
  await page.goto(golfUrl);
  await opener(page, 'Mark as sold').click();
  await expect(dialog(page)).toBeVisible();
  await page.mouse.click(5, 5);
  await expect(dialog(page)).toHaveCount(0);
  await expect(opener(page, 'Mark as sold')).toBeFocused();
  expect(seen.posts).toHaveLength(0);
});

test('Backdrop keeps a dialog with typed values', async ({ page }) => {
  await stubs(page);
  const field = await openMileage(page);
  await field.fill('13000');
  await page.mouse.click(5, 5);
  await expect(dialog(page, 'Record mileage')).toBeVisible();
  await expect(field).toHaveValue('13000');
});

test('Nothing closes it while sending', async ({ page }) => {
  const seen = await stubs(page);
  const field = await openMileage(page);
  await field.fill('13000');
  const release = await holdRoute(page, /\/api\/fleet\/vehicles\/[^/]+\/mileage$/);
  await inDialog(page, 'Save').click();
  await expect(inDialog(page, 'Close')).toBeDisabled();
  await expect(inDialog(page, 'Cancel')).toBeDisabled();
  await page.keyboard.press('Escape'); // once: a second press may pass through in Chromium (design Risks)
  await page.mouse.click(5, 5);
  await expect(dialog(page, 'Record mileage')).toBeVisible();
  release();
  await expect(dialog(page)).toHaveCount(0);
  expect(seen.posts).toHaveLength(1);
});

test('Success after the opener is gone', async ({ page }) => {
  const seen = await stubs(page, leased);
  await openReturn(page, 1);
  await inDialog(page, 'Continue').click();
  await inDialog(page, 'Confirm').click();
  await expect(dialog(page)).toHaveCount(0);
  await expect(opener(page, 'Record return')).toHaveCount(0);
  await expect(h1(page)).toBeFocused();
  expect(seen.posts).toHaveLength(1);
});

test('Desktop', async ({ page }) => {
  await stubs(page, leased);
  await page.setViewportSize({ width: 1280, height: 800 });
  await openReturn(page, 2);
  const box = (await dialog(page, 'Record return').boundingBox())!;
  const probe = await page.evaluate(() => {
    // The width a fixed, inset-0 box gets (a reserved scrollbar gutter is not part of it).
    const p = document.createElement('div');
    p.style.cssText = 'position:fixed;inset:0;visibility:hidden';
    document.body.append(p);
    const r = p.getBoundingClientRect();
    p.remove();
    return { left: r.left, width: r.width };
  });
  expect(box.width).toBeLessThanOrEqual(576.5);
  expect(
    Math.abs(box.x - probe.left - (probe.left + probe.width - box.x - box.width)),
  ).toBeLessThanOrEqual(1);
  expect(box.x).toBeGreaterThanOrEqual(0);
  expect(box.y).toBeGreaterThanOrEqual(0);
  expect(box.y + box.height).toBeLessThanOrEqual(800);
});

test('Long content', async ({ page }) => {
  await stubs(page, leased);
  await page.setViewportSize({ width: 320, height: 800 });
  await openReturn(page, 10);
  const d = dialog(page, 'Record return');
  expect((await d.boundingBox())!.height).toBeLessThanOrEqual(800);
  await d.locator('.ui-dialog-frame').evaluate((el) => (el.scrollTop = el.scrollHeight / 2));
  await expect(inDialog(page, 'Cancel')).toBeInViewport({ ratio: 1 });
  await expect(inDialog(page, 'Continue')).toBeInViewport({ ratio: 1 });
});

test('Error visible in long content', async ({ page }) => {
  await stubs(page, leased, 409);
  await page.setViewportSize({ width: 320, height: 800 });
  await openReturn(page, 10);
  await inDialog(page, 'Continue').click();
  await inDialog(page, 'Confirm').click();
  const alert = dialog(page).getByRole('alert');
  await expect(alert).toContainText(/changed meanwhile/i);
  await dialog(page)
    .locator('.ui-dialog-frame')
    .evaluate((el) => (el.scrollTop = 0));
  await expect(alert).toBeInViewport({ ratio: 1 });
  const a = (await alert.boundingBox())!;
  const cancel = (await inDialog(page, 'Cancel').boundingBox())!;
  expect(a.y + a.height).toBeLessThanOrEqual(cancel.y + 1); // just above the buttons
  const row = (await dialog(page).locator('.ui-dialog-actions').boundingBox())!;
  expect(row.y + row.height).toBeLessThanOrEqual(800);
});

// Dialogs open on the detail, so a scrollbar is produced with a short viewport and none with a tall one.
for (const [name, height, scrolls] of [
  ['a page with a scrollbar', 200, true],
  ['a page without a scrollbar', 1400, false],
] as const) {
  test(`No layout shift on ${name}`, async ({ page }) => {
    await stubs(page);
    await page.setViewportSize({ width: 1280, height });
    await page.goto(golfUrl);
    await expect(page.getByRole('heading', { level: 1, name: 'Volkswagen Golf' })).toBeVisible();
    const overflow = await page.evaluate(
      () => document.documentElement.scrollHeight > document.documentElement.clientHeight,
    );
    expect(overflow).toBe(scrolls);
    const x = () => h1(page).evaluate((el) => el.getBoundingClientRect().x);
    const before = await x();
    await opener(page, 'Record mileage').click();
    await expect(dialog(page, 'Record mileage')).toBeVisible();
    expect(await x()).toBe(before);
    await page.keyboard.press('Escape');
    await expect(dialog(page)).toHaveCount(0);
    expect(await x()).toBe(before);
  });
}

test('Reduced motion', async ({ page }) => {
  await stubs(page);
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.addInitScript(() => {
    const w = window as unknown as { __anims: string[] };
    w.__anims = [];
    document.addEventListener(
      'animationstart',
      (e) => w.__anims.push((e as AnimationEvent).animationName),
      true,
    );
  });
  await openMileage(page);
  const style = await dialog(page).evaluate((el) => {
    const s = getComputedStyle(el);
    return { name: s.animationName, transform: s.transform };
  });
  expect(style.name).toBe('none');
  expect(['none', 'matrix(1, 0, 0, 1, 0, 0)']).toContain(style.transform);
  const anims = await page.evaluate(() => (window as unknown as { __anims: string[] }).__anims);
  expect(anims.filter((n) => n.startsWith('ui-'))).toEqual([]);
});

test('Motion allowed', async ({ page, browser }) => {
  await stubs(page);
  await page.emulateMedia({ reducedMotion: 'no-preference' });
  await page.addInitScript(() => {
    const w = window as unknown as { __anims: { name: string; ms: number }[] };
    w.__anims = [];
    document.addEventListener(
      'animationstart',
      (e) => {
        const t = e.target as Element;
        const s = getComputedStyle(t);
        w.__anims.push({
          name: (e as AnimationEvent).animationName,
          ms: parseFloat(s.animationDuration) * (s.animationDuration.endsWith('ms') ? 1 : 1000),
        });
      },
      true,
    );
  });
  await openMileage(page);
  const short = await page.evaluate(() => {
    const raw = getComputedStyle(document.documentElement).getPropertyValue('--dur-short').trim();
    return parseFloat(raw) * (raw.endsWith('ms') ? 1 : 1000);
  });
  await expect
    .poll(() =>
      page.evaluate(() =>
        (window as unknown as { __anims: { name: string }[] }).__anims.map((a) => a.name),
      ),
    )
    .toContain('ui-dialog-in');
  const anims = await page.evaluate(
    () => (window as unknown as { __anims: { name: string; ms: number }[] }).__anims,
  );
  for (const a of anims.filter((x) => x.name.startsWith('ui-'))) {
    expect(a.ms).toBeGreaterThan(0);
    expect(a.ms).toBeLessThanOrEqual(short);
  }
  await dialog(page).evaluate((el) => Promise.all(el.getAnimations().map((a) => a.finished)));
  const moving = (await dialog(page).boundingBox())!;

  // Same final position as with reduced motion.
  const ctx = await browser.newContext({ reducedMotion: 'reduce' });
  const still = await ctx.newPage();
  await stubs(still);
  await openMileage(still);
  const rest = (await dialog(still).boundingBox())!;
  await ctx.close();
  expect(moving).toEqual(rest);
});
