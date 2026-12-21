// Specs `fleet-ui` ("A sold vehicle shows its sale") through the shell on 3000 with the real Fleet remote on 3001;
// /api/me, remotes.json and /api/fleet are stubbed from `frontend/fixtures/vehicle-sold.json` and
// `vehicle-returning.json`. Texts and roles are the ones of test/sold.test.tsx.
import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';

const read = (name: string) =>
  JSON.parse(readFileSync(new URL(`../../../fixtures/${name}`, import.meta.url), 'utf8'));
const sold = read('vehicle-sold.json');
const returning = read('vehicle-returning.json');
const leased = { ...returning, mileageKm: 12, version: 5, returnId: undefined };
const soldNow = {
  ...leased,
  status: 'SOLD',
  version: 6,
  contractId: null,
  leaseStartDate: null,
  soldOn: '2030-12-10',
};
const manifest = {
  name: 'fleet',
  url: 'http://localhost:3001/mf-manifest.json',
  route: '/fleet',
  label: 'Fleet',
};

async function stubs(page: Page, vehicle: object, afterPost?: { status: number; vehicle: object }) {
  let posted = false;
  await page.clock.setFixedTime(new Date('2027-08-15T10:00:00Z'));
  await page.route('**/api/me', (r) =>
    r.fulfill({ json: { username: 'fleet', name: 'Fleet Manager', roles: ['fleet-manager'] } }),
  );
  await page.route('**/remotes.json', (r) => r.fulfill({ json: [manifest] }));
  await page.route('**/api/fleet/**', (r) => {
    const req = r.request();
    if (req.method() === 'POST') {
      posted = true;
      return r.fulfill({
        status: afterPost!.status,
        contentType: 'application/problem+json',
        json: { title: 'Problem', status: afterPost!.status },
      });
    }
    return r.fulfill({ json: posted ? afterPost!.vehicle : vehicle });
  });
}

test('Sold vehicle detail', async ({ page }) => {
  await stubs(page, sold);
  await page.goto(`/fleet/${sold.id}`);
  await expect(page.getByText('Sold on 2030-12-10 (buyout)')).toBeVisible();
  await expect(page.getByText('Sold', { exact: true })).toBeVisible();
  await expect(page.getByRole('main').getByRole('button')).toHaveCount(0);
});

test('A vehicle set to sold by hand shows only Sold', async ({ page }) => {
  await stubs(page, sold);
  await page.goto(`/fleet/${sold.id}`);
  await expect(page.getByText('Sold on 2030-12-10 (buyout)')).toBeVisible(); // the same car, sold by a buyout
  await page.route('**/api/fleet/**', (r) => r.fulfill({ json: { ...sold, soldOn: null } })); // later routes win
  await page.reload();
  await expect(page.getByText('Sold', { exact: true })).toBeVisible();
  await expect(page.getByText(/Sold on/)).toHaveCount(0);
});

test('Return after the sale', async ({ page }) => {
  await stubs(page, leased, { status: 409, vehicle: soldNow });
  await page.goto(`/fleet/${leased.id}`);
  await page.getByRole('button', { name: 'Record return', exact: true }).click();
  await page.getByRole('textbox', { name: 'Odometer (km)' }).fill('11262');
  await page.getByRole('dialog').getByRole('button', { name: 'Continue', exact: true }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Confirm', exact: true }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(page.getByText('Sold on 2030-12-10 (buyout)')).toBeVisible();
  await expect(page.getByRole('alert').filter({ hasText: /changed meanwhile/i })).toHaveCount(1);
  await expect(page.getByRole('main').getByRole('button')).toHaveCount(0);
});
