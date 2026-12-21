// Contract: the vehicle row link and "Back to list" start document.startViewTransition (React Router
// `viewTransition`); `vehicle-<id>` is the view-transition-name of the row (old/new of back) and the detail card.
// An init script wraps document.startViewTransition, calls through, and records the names present before and
// after the DOM update. Reduced motion and a missing API mean no transition and no error.
import { expect, test, type Page } from '@playwright/test';

const vehicle = {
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
const name = `vehicle-${vehicle.id}`;

type Rec = { before: string[]; after: string[] };
declare global {
  interface Window {
    __vt: Rec[];
  }
}

async function fixtures(page: Page) {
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
    const { pathname } = new URL(r.request().url());
    if (pathname.endsWith(`/vehicles/${vehicle.id}`)) return r.fulfill({ json: vehicle });
    return r.fulfill({ json: { items: [vehicle], page: 0, size: 20, total: 1 } });
  });
}

async function recordTransitions(page: Page) {
  await page.addInitScript(() => {
    window.__vt = [];
    const orig = document.startViewTransition?.bind(document);
    if (!orig) return;
    const names = () =>
      [...document.querySelectorAll('*')]
        .map((e) => getComputedStyle(e).getPropertyValue('view-transition-name').trim())
        .filter((n) => n && n !== 'none');
    document.startViewTransition = ((arg: unknown) => {
      const rec = { before: names(), after: [] as string[] };
      window.__vt.push(rec);
      const update = typeof arg === 'function' ? arg : (arg as { update?: () => unknown })?.update;
      const wrapped = async () => {
        await update?.();
        rec.after = names();
      };
      return orig(wrapped);
    }) as typeof document.startViewTransition;
  });
}

const calls = (page: Page) => page.evaluate(() => window.__vt);

const origins = [
  ['inside the shell', '/fleet'],
  ['standalone', 'http://localhost:3001/fleet'],
] as const;

for (const [where, start] of origins) {
  test.describe(where, () => {
    test.beforeEach(async ({ page }) => {
      await page.emulateMedia({ reducedMotion: 'no-preference' });
      await fixtures(page);
      await recordTransitions(page);
    });

    test(`Opening a vehicle morphs its row (${where})`, async ({ page }) => {
      await page.goto(start);
      await page.getByRole('link', { name: vehicle.vin }).click();
      await expect(page.getByRole('link', { name: 'Back to list' })).toBeVisible();
      await expect(page.getByText(vehicle.vin)).toBeVisible();
      const all = await calls(page);
      expect(all).toHaveLength(1);
      const rec = all[0]!;
      expect(rec.before).toContain(name);
      expect(rec.after).toContain(name);
    });

    test(`Going back morphs the card (${where})`, async ({ page }) => {
      await page.goto(start);
      await page.getByRole('link', { name: vehicle.vin }).click();
      await page.getByRole('link', { name: 'Back to list' }).click();
      await expect(page.getByRole('link', { name: vehicle.vin })).toBeVisible();
      const all = await calls(page);
      expect(all).toHaveLength(2);
      expect(all[1]!.before).toContain(name);
      expect(all[1]!.after).toContain(name);
    });

    test(`Clicks during the transition (${where})`, async ({ page }) => {
      await page.goto(start);
      await page.getByRole('link', { name: vehicle.vin }).click();
      await page.getByRole('link', { name: 'Back to list' }).click();
      await expect(page.getByRole('link', { name: vehicle.vin })).toBeVisible();
      expect(await calls(page)).toHaveLength(2);
    });

    test(`Focus after navigation (${where})`, async ({ page }) => {
      await page.goto(start);
      await page.getByRole('link', { name: vehicle.vin }).focus();
      await page.keyboard.press('Enter');
      await expect(page.getByRole('link', { name: 'Back to list' })).toBeVisible();
      await expect(page.getByRole('heading', { level: 1 })).toBeFocused();
      await page.getByRole('link', { name: 'Back to list' }).focus();
      await page.keyboard.press('Enter');
      await expect(page.getByRole('link', { name: vehicle.vin })).toBeVisible();
      await expect(page.getByRole('heading', { level: 1, name: 'Vehicles' })).toBeFocused();
      expect(await calls(page)).toHaveLength(2);
    });

    test(`Reduced motion (${where})`, async ({ page }) => {
      await page.emulateMedia({ reducedMotion: 'reduce' });
      await page.goto(start);
      await page.getByRole('link', { name: vehicle.vin }).click();
      await expect(page.getByText(vehicle.vin)).toBeVisible();
      await page.getByRole('link', { name: 'Back to list' }).click();
      await expect(page.getByRole('link', { name: vehicle.vin })).toBeVisible();
      expect(await calls(page)).toEqual([]);
    });
  });
}

test.describe('standalone routes', () => {
  test.beforeEach(async ({ page }) => {
    await page.emulateMedia({ reducedMotion: 'no-preference' });
    await fixtures(page);
    await recordTransitions(page);
  });

  test('Running standalone, register form unchanged', async ({ page }) => {
    await page.goto('http://localhost:3001/fleet/new');
    await expect(page.getByRole('heading', { name: 'Register a vehicle' })).toBeVisible();
    await expect(page.getByLabel('VIN')).toBeVisible();
  });

  test('Running standalone, unknown path goes to the list', async ({ page }) => {
    await page.goto('http://localhost:3001/nowhere');
    await expect(page).toHaveURL('http://localhost:3001/fleet');
    await expect(page.getByRole('link', { name: vehicle.vin })).toBeVisible();
  });

  test('Vehicle not on the list page (direct URL)', async ({ page }) => {
    await page.goto(`http://localhost:3001/fleet/${vehicle.id}`);
    await expect(page.getByText(vehicle.vin)).toBeVisible();
    await expect(page.getByRole('alert')).toHaveCount(0);
    expect(await calls(page)).toEqual([]);
  });
});

test('No View Transitions API', async ({ page }) => {
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await page.emulateMedia({ reducedMotion: 'no-preference' });
  await fixtures(page);
  await page.addInitScript(() => {
    delete (document as { startViewTransition?: unknown }).startViewTransition;
    delete (Document.prototype as { startViewTransition?: unknown }).startViewTransition;
  });
  await page.goto('http://localhost:3001/fleet');
  expect(await page.evaluate(() => 'startViewTransition' in document)).toBe(false);
  await page.getByRole('link', { name: vehicle.vin }).click();
  await expect(page.getByText(vehicle.vin)).toBeVisible();
  await page.getByRole('link', { name: 'Back to list' }).click();
  await expect(page.getByRole('link', { name: vehicle.vin })).toBeVisible();
  expect(errors).toEqual([]);
});
