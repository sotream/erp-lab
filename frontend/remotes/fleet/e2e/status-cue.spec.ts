// Spec fleet-ui, requirement "A status change is visible", design D3/D4. Standalone remote (3001), API mocked.
// An `animationstart` listener is installed before the click and records animation names per status text.
// Playwright default is reduced motion, so the tests opt in with emulateMedia.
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

type Move = 'ok' | '403' | '409';

async function fixtures(page: Page, move: Move = 'ok') {
  let reads = 0;
  await page.route('**/api/me', (r) =>
    r.fulfill({ json: { username: 'fleet', name: 'Fleet Manager', roles: ['fleet-manager'] } }),
  );
  await page.route('**/api/fleet/**', (r) => {
    const { pathname } = new URL(r.request().url());
    if (r.request().method() === 'POST') {
      if (pathname.endsWith('/mileage'))
        return r.fulfill({ json: { ...vehicle, mileageKm: 13000, version: 1 } });
      if (move === '403')
        return r.fulfill({
          status: 403,
          contentType: 'application/problem+json',
          json: { title: 'Forbidden', status: 403 },
        });
      if (move === '409')
        return r.fulfill({
          status: 409,
          contentType: 'application/problem+json',
          json: { title: 'Conflict', status: 409 },
        });
      return r.fulfill({ json: { ...vehicle, status: 'IN_SERVICE', version: 1 } });
    }
    // After a 409 the reload returns the server's newer value.
    const reloaded = move === '409' && reads++ > 0;
    return r.fulfill({
      json: reloaded ? { ...vehicle, status: 'IN_SERVICE', version: 1 } : vehicle,
    });
  });
}

async function openDetail(page: Page, motion: 'no-preference' | 'reduce' = 'no-preference') {
  await page.emulateMedia({ reducedMotion: motion });
  await page.addInitScript(() => {
    const w = window as unknown as { __anims: string[] };
    w.__anims = [];
    document.addEventListener(
      'animationstart',
      (e) =>
        w.__anims.push(
          `${(e as AnimationEvent).animationName}@${(e.target as Element).textContent}`,
        ),
      true,
    );
  });
  await page.goto(`http://localhost:3001/fleet/${vehicle.id}`);
  await expect(page.getByRole('button', { name: 'Record mileage' })).toBeEnabled();
}

const statusAnims = (page: Page) =>
  page.evaluate(() =>
    (window as unknown as { __anims: string[] }).__anims.filter((a) =>
      a.startsWith('fleet-status-in'),
    ),
  );

test('Status animates after a move', async ({ page }) => {
  await fixtures(page);
  await openDetail(page);
  await page.getByRole('button', { name: 'Send to service' }).click();
  await expect(page.getByText('In service', { exact: true })).toBeVisible();
  await expect.poll(() => statusAnims(page)).toEqual(['fleet-status-in@In service']);
});

test('No animation on load', async ({ page }) => {
  await fixtures(page);
  await openDetail(page);
  await expect(page.getByText('In stock', { exact: true })).toBeVisible();
  await page.waitForTimeout(500);
  expect(await statusAnims(page)).toEqual([]);
});

test('No animation after a mileage reading', async ({ page }) => {
  await fixtures(page);
  await openDetail(page);
  await page.getByRole('button', { name: 'Record mileage', exact: true }).click();
  const dialog = page.getByRole('dialog', { name: 'Record mileage' });
  await dialog.getByLabel('Mileage reading').fill('13000');
  await dialog.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page.getByText('13,000 km')).toBeVisible();
  await page.waitForTimeout(500);
  expect(await statusAnims(page)).toEqual([]);
});

test('No animation after a failed move (403)', async ({ page }) => {
  await fixtures(page, '403');
  await openDetail(page);
  await page.getByRole('button', { name: 'Send to service' }).click();
  await expect(page.getByRole('alert')).toBeVisible();
  await page.waitForTimeout(500);
  expect(await statusAnims(page)).toEqual([]);
});

test('No animation after a failed move (409 reloads the vehicle)', async ({ page }) => {
  await fixtures(page, '409');
  await openDetail(page);
  await page.getByRole('button', { name: 'Send to service' }).click();
  await expect(page.getByRole('button', { name: 'Return to stock' })).toBeVisible();
  await expect(page.getByText('In service', { exact: true })).toBeVisible();
  await page.waitForTimeout(500);
  expect(await statusAnims(page)).toEqual([]);
});

test('Reduced motion for the status', async ({ page }) => {
  await fixtures(page);
  await openDetail(page, 'reduce');
  await page.getByRole('button', { name: 'Send to service' }).click();
  await expect(page.getByText('In service', { exact: true })).toBeVisible();
  await page.waitForTimeout(500);
  expect(await statusAnims(page)).toEqual([]);
});
