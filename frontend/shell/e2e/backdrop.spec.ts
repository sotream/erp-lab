// Contract: "Calm background" and "Glass surfaces" of the frontend-shell spec. The shell opens the real Fleet
// (3001) and Customers (3002) dev remotes; remotes.json, /api/me and the APIs are stubbed.
import { readFileSync } from 'node:fs';
import { expect, test, type Locator, type Page } from '@playwright/test';

const read = (f: string) =>
  JSON.parse(readFileSync(new URL(`../../screenshots/fixtures/${f}`, import.meta.url), 'utf8'));
const fleet = read('fleet.json');
const customers = read('customers.json');
const user = { username: 'both', name: 'Both', roles: ['fleet-manager', 'sales'] };

async function open(page: Page, path: string, fleetTotal = fleet.vehicles.length) {
  await page.route('**/api/me', (r) => r.fulfill({ json: user }));
  await page.route('**/remotes.json', (r) => r.fulfill({ json: [fleet.remote, customers.remote] }));
  await page.route('**/api/fleet/**', (r) =>
    r.fulfill({
      json: {
        items: fleetTotal ? fleet.vehicles : [],
        page: 0,
        size: 20,
        total: fleetTotal,
      },
    }),
  );
  await page.route('**/api/customers**', (r) =>
    r.fulfill({
      json: {
        items: customers.customers,
        page: 0,
        size: 20,
        total: customers.customers.length,
      },
    }),
  );
  await page.goto(path);
}

const style = (page: Page, pseudo: string | null) =>
  page.evaluate((p) => {
    const s = getComputedStyle(document.body, p);
    return {
      image: s.backgroundImage,
      animation: s.animationName,
      left: parseFloat(s.left),
      top: parseFloat(s.top),
      width: parseFloat(s.width),
      height: parseFloat(s.height),
    };
  }, pseudo);

// Alpha of a computed colour: `... / a)`, `rgba(r, g, b, a)`; no alpha means opaque.
function alpha(color: string): number {
  const slash = color.match(/\/\s*([\d.]+)(%?)\s*\)/);
  if (slash) return Number(slash[1]) / (slash[2] ? 100 : 1);
  const rgba = color.match(/^rgba\(\s*[^,]+,[^,]+,[^,]+,\s*([\d.]+)\s*\)/);
  return rgba ? Number(rgba[1]) : 1;
}

async function computed(el: Locator) {
  await expect(el.first()).toBeVisible();
  return el.first().evaluate((e) => {
    const s = getComputedStyle(e);
    return { blur: s.backdropFilter, bg: s.backgroundColor, radius: s.borderRadius };
  });
}

async function expectGlass(el: Locator, maxAlpha = 0.5) {
  const s = await computed(el);
  expect(s.blur).toContain('blur(18px)');
  expect(alpha(s.bg)).toBeLessThanOrEqual(maxAlpha);
  expect(s.radius).toBe('12px');
}

async function expectControl(el: Locator) {
  const s = await computed(el);
  expect(alpha(s.bg)).toBeGreaterThanOrEqual(0.8);
  expect(s.radius).toBe('6px');
}

for (const size of [
  { width: 1440, height: 900 },
  { width: 375, height: 800 },
]) {
  test(`No ruled lines at ${size.width}x${size.height}`, async ({ page }) => {
    await page.setViewportSize(size);
    await open(page, '/');
    await expect(page.getByRole('banner')).toBeVisible();
    for (const pseudo of [null, '::before']) {
      expect((await style(page, pseudo)).image).not.toContain('repeating-');
    }
  });
}

test('Nine evenly placed fields', async ({ page }) => {
  const vw = 1440;
  const vh = 900;
  await page.setViewportSize({ width: vw, height: vh });
  await open(page, '/');
  await expect(page.getByRole('banner')).toBeVisible();
  const layer = await style(page, '::before');
  const centres = [...layer.image.matchAll(/at\s+([\d.]+)%\s+([\d.]+)%/g)].map((m) => ({
    x: layer.left + (Number(m[1]) / 100) * layer.width,
    y: layer.top + (Number(m[2]) / 100) * layer.height,
  }));
  expect(centres).toHaveLength(9);
  const cells = centres.map((c) => `${Math.floor((c.x / vw) * 3)},${Math.floor((c.y / vh) * 3)}`);
  expect(new Set(cells).size).toBe(9);
  for (const c of cells) expect(c).toMatch(/^[0-2],[0-2]$/);
});

test('Static', async ({ page }) => {
  await open(page, '/');
  await expect(page.getByRole('banner')).toBeVisible();
  expect((await style(page, '::before')).animation).toBe('none');
  expect((await style(page, null)).animation).toBe('none');
  const targets = await page.evaluate(() =>
    document
      .getAnimations()
      .filter((a) => (a.effect as KeyframeEffect | null)?.target === document.body)
      .map((a) => a.id),
  );
  expect(targets).toEqual([]);
});

test('Header and navigation are glass', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await open(page, '/');
  await expect(
    page.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Fleet' }),
  ).toBeVisible();
  await expectGlass(page.getByRole('banner'), 0.9);
  await expectGlass(page.getByRole('navigation', { name: 'Modules' }), 0.9);
});

test('Remote panels follow: Fleet table', async ({ page }) => {
  await open(page, '/fleet');
  await expectGlass(page.locator('.fleet-table-wrap'));
});

test('Remote panels follow: Fleet empty state', async ({ page }) => {
  await open(page, '/fleet', 0);
  await expect(page.getByText('No vehicles yet')).toBeVisible();
  await expectGlass(page.locator('.fleet-panel'));
});

test('Remote panels follow: Customers table', async ({ page }) => {
  await open(page, '/customers');
  await expectGlass(page.locator('.customers-table-wrap'));
});

test('Controls stay readable: Fleet status filter', async ({ page }) => {
  await open(page, '/fleet');
  await expectControl(page.getByLabel('Status'));
});

test('Controls stay readable: Customers search field', async ({ page }) => {
  await open(page, '/customers');
  await expectControl(page.getByRole('searchbox', { name: 'Search' }));
});
