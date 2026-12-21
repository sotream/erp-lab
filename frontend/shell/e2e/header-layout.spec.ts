// Contract: `frontend-shell` "Header fits narrow screens" and `ui-home` "Shell chrome" (task 1.1, design D5). Layout is measured in
// Chromium; /api/me, remotes.json and the Fleet API are stubbed. Tests are named after their scenario.
import { readFileSync } from 'node:fs';
import { expect, test, type Locator, type Page } from '@playwright/test';

const fleetFixture = JSON.parse(
  readFileSync(new URL('../../screenshots/fixtures/fleet.json', import.meta.url), 'utf8'),
);
const fleet = fleetFixture.remote;
const fakeFleet = { ...fleet, url: 'http://127.0.0.1:9/mf-manifest.json' };

async function open(page: Page, name: string, size: { width: number; height: number }, path = '/') {
  await page.setViewportSize(size);
  await page.route('**/api/me', (r) =>
    r.fulfill({ json: { username: 'u', name, roles: ['admin'] } }),
  );
  await page.route('**/remotes.json', (r) =>
    r.fulfill({ json: [path === '/' ? fakeFleet : fleet] }),
  );
  if (path !== '/') {
    const base = fleetFixture.vehicles as Record<string, unknown>[];
    const items = Array.from({ length: 20 }, (_, i) => ({
      ...base[i % base.length],
      id: `0195f2a0-7c11-7a3e-9b10-${String(i).padStart(12, '0')}`,
    }));
    await page.route('**/api/fleet/**', (r) =>
      r.fulfill({ json: { items, page: 0, size: 20, total: 45 } }),
    );
  }
  await page.goto(path);
}

const header = (page: Page) => page.getByRole('banner');
const nameOf = (page: Page, name: string) => header(page).getByText(name, { exact: true });
const signOut = (page: Page) => header(page).getByRole('button', { name: 'Sign out' });
const brand = (page: Page) => header(page).getByRole('link', { name: 'erp-lab' });

// the distinct line tops of an element's text (one entry per rendered line)
const lines = (el: Locator) =>
  el.evaluate((e) => {
    const tops = new Set<number>();
    const w = document.createTreeWalker(e, NodeFilter.SHOW_TEXT);
    for (let n = w.nextNode(); n; n = w.nextNode()) {
      if (!n.textContent?.trim()) continue;
      const r = document.createRange();
      r.selectNodeContents(n);
      for (const x of r.getClientRects()) if (x.width > 0) tops.add(Math.round(x.top));
    }
    return tops.size;
  });

async function expectFullName(page: Page, name: string) {
  const el = nameOf(page, name);
  await expect(el).toBeVisible();
  const m = await el.evaluate((e) => {
    const h = e.closest('header')!.getBoundingClientRect();
    const r = document.createRange();
    r.selectNodeContents(e);
    const rects = [...r.getClientRects()];
    return {
      ellipsis: getComputedStyle(e).textOverflow === 'ellipsis' && e.scrollWidth > e.clientWidth,
      overflow: e.scrollWidth > e.clientWidth,
      inside: rects.every(
        (x) => x.left >= h.left && x.right <= h.right && x.bottom <= h.bottom + 0.5,
      ),
    };
  });
  expect(m.overflow, 'name is cut off').toBe(false);
  expect(m.ellipsis, 'name has an ellipsis').toBe(false);
  expect(m.inside, 'name text outside the header box').toBe(true);
}

async function expectSignOutOneLine(page: Page) {
  expect(await lines(signOut(page)), 'Sign out wraps').toBe(1);
  expect((await signOut(page).boundingBox())!.height).toBeLessThanOrEqual(40.5);
}

async function expectSignOutAtRight(page: Page) {
  const gap = await header(page).evaluate((h) => {
    const b = h.querySelector('.user-menu button')!.getBoundingClientRect();
    const inner = h.getBoundingClientRect().right - parseFloat(getComputedStyle(h).paddingRight);
    return inner - b.right;
  });
  expect(Math.abs(gap), 'Sign out at the right edge of row 1').toBeLessThanOrEqual(4);
}

async function expectNoHScroll(page: Page) {
  const { sw, iw } = await page.evaluate(() => ({
    sw: document.documentElement.scrollWidth,
    iw: window.innerWidth,
  }));
  expect(sw).toBeLessThanOrEqual(iw);
}

async function rows(page: Page, name: string) {
  const [b, s, n] = await Promise.all([
    brand(page).boundingBox(),
    signOut(page).boundingBox(),
    nameOf(page, name).boundingBox(),
  ]);
  return { b: b!, s: s!, n: n! };
}

test('Header on a 390 px phone', async ({ page }) => {
  await open(page, 'Accountant', { width: 390, height: 844 });
  await expectFullName(page, 'Accountant');
  await expectSignOutOneLine(page);
  const { b, s, n } = await rows(page, 'Accountant');
  expect(
    Math.abs(b.y + b.height / 2 - (s.y + s.height / 2)),
    'brand and Sign out on one row',
  ).toBeLessThan(8);
  expect(n.y, 'name below them').toBeGreaterThanOrEqual(
    Math.max(b.y + b.height, s.y + s.height) - 0.5,
  );
  await expectSignOutAtRight(page);
  await expectNoHScroll(page);
});

test('Header at 320 px', async ({ page }) => {
  await open(page, 'Sales Representative', { width: 320, height: 800 });
  await expectFullName(page, 'Sales Representative');
  await expectSignOutOneLine(page);
  const { b, s, n } = await rows(page, 'Sales Representative');
  expect(
    Math.abs(b.y + b.height / 2 - (s.y + s.height / 2)),
    'Sign out on the brand row',
  ).toBeLessThan(8);
  expect(n.y, 'name on its own row').toBeGreaterThanOrEqual(s.y + s.height - 0.5);
  expect(await lines(nameOf(page, 'Sales Representative'))).toBe(1);
  await expectSignOutAtRight(page);
  await expectNoHScroll(page);
});

test('Long name at 320 px', async ({ page }) => {
  const long = 'Maximiliane Theodora Hohenzollern-Sigmaringen';
  await open(page, long, { width: 320, height: 800 });
  await expectFullName(page, long);
  expect(await lines(nameOf(page, long)), 'name wraps').toBeGreaterThan(1);
  await expectSignOutOneLine(page);
  await expectNoHScroll(page);
});

test('Header scrolls with the page on a phone', async ({ page }) => {
  const top = async () => (await header(page).boundingBox())!.y;
  const scrolled = async () => {
    await page.evaluate(() => window.scrollTo(0, 0));
    const before = await top();
    await page.evaluate(() => window.scrollBy(0, 150));
    expect(await page.evaluate(() => window.scrollY)).toBeGreaterThanOrEqual(150);
    return { before, after: await top() };
  };

  await open(page, 'Sales Representative', { width: 390, height: 844 }, '/fleet');
  await expect(page.getByText('Golf').first()).toBeVisible();
  const phone = await scrolled();
  expect(phone.after, 'header leaves the top at 390').toBeLessThan(phone.before);

  await page.setViewportSize({ width: 1280, height: 800 });
  const desktop = await scrolled();
  expect(desktop.before).toBe(0);
  expect(desktop.after, 'sidebar stays sticky at 1280').toBe(0);
});

test('Desktop sidebar: brand on top, user card at the bottom, full height', async ({ page }) => {
  await open(page, 'Sales Representative', { width: 1280, height: 800 });
  await expect(nameOf(page, 'Sales Representative')).toBeVisible();
  const { b, s, n } = await rows(page, 'Sales Representative');
  const box = (await header(page).boundingBox())!;
  expect(box.height, 'sidebar fills the viewport').toBe(800);
  expect(box.width, 'sidebar is 248px wide').toBe(248);
  expect(b.y, 'brand at the top').toBeLessThan(60);
  expect(n.y, 'user name below the brand').toBeGreaterThan(b.y + 300);
  expect(s.y, 'Sign out under the name').toBeGreaterThan(n.y);
  expect(s.y + s.height, 'Sign out inside the sidebar').toBeLessThanOrEqual(800);
  expect(await lines(signOut(page))).toBe(1);
});
