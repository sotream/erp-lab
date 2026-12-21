// Contract: the shell serves the Fleet remote at /fleet/* (remotes.json intercepted to the dev remote on 3001),
// API calls go to /api/fleet/... on the page's own origin and are intercepted here.
// Same labels/roles as the Vitest suites: nav link "Fleet", table, labels VIN/Make/Model/Year/List price/Mileage,
// "Send to service", field errors referenced by aria-describedby.
import { readFileSync } from 'node:fs';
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

type Role = 'fleet-manager' | 'sales';
const users = {
  'fleet-manager': { username: 'fleet', name: 'Fleet Manager', roles: ['fleet-manager'] },
  sales: { username: 'sales', name: 'Sales Rep', roles: ['sales'] },
};

async function fixtures(page: Page, role: Role = 'fleet-manager') {
  await page.route('**/api/me', (r) => r.fulfill({ json: users[role] }));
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
    if (r.request().method() === 'POST' && pathname.endsWith('/vehicles')) {
      const body = r.request().postDataJSON() as { model: string };
      if (body.model === 'Rejected') {
        return r.fulfill({
          status: 400,
          contentType: 'application/problem+json',
          json: { status: 400, errors: [{ field: 'model', message: 'Model is not accepted' }] },
        });
      }
      return r.fulfill({ status: 201, json: vehicle });
    }
    if (pathname.endsWith(`/vehicles/${vehicle.id}`)) return r.fulfill({ json: vehicle });
    return r.fulfill({ json: { items: [vehicle], page: 0, size: 20, total: 1 } });
  });
}

async function fillForm(page: Page, model: string) {
  await page.getByLabel('VIN').fill(vehicle.vin);
  await page.getByLabel('Make').fill('Volkswagen');
  await page.getByLabel('Model').fill(model);
  await page.getByLabel('Year').fill('2024');
  await page.getByLabel('List price').fill('28990.00');
  await page.getByLabel('Mileage').fill('12');
}

test('Opened from the shell', async ({ page }) => {
  await fixtures(page);
  await page.goto('/');
  await page
    .getByRole('navigation', { name: 'Modules' })
    .getByRole('link', { name: 'Fleet' })
    .click();
  await expect(page).toHaveURL('/fleet');
  const main = page.getByRole('main');
  await expect(main.getByRole('link', { name: vehicle.vin })).toBeVisible();
  await expect(main.getByText('€28,990.00')).toBeVisible();
});

test('Remote runs on its own', async ({ page }) => {
  await fixtures(page);
  await page.goto('http://localhost:3001/fleet');
  await expect(page.getByRole('link', { name: vehicle.vin })).toBeVisible();
});

test('Register form loads directly through the shell', async ({ page }) => {
  await fixtures(page);
  await page.goto('/fleet/new');
  await expect(page.getByRole('heading', { name: 'Register a vehicle' })).toBeVisible();
  await expect(page.getByLabel('VIN')).toBeVisible();
});

test('Success opens the new vehicle', async ({ page }) => {
  await fixtures(page);
  await page.goto('/fleet/new');
  await fillForm(page, 'Golf');
  await page.getByRole('button', { name: /^register/i }).click();
  await expect(page).toHaveURL(`/fleet/${vehicle.id}`);
  await expect(page.getByText(vehicle.vin)).toBeVisible();
});

test('Server field error lands on the right field', async ({ page }) => {
  await fixtures(page);
  await page.goto('/fleet/new');
  await fillForm(page, 'Rejected');
  await page.getByRole('button', { name: /^register/i }).click();
  await expect(page.getByLabel('Model')).toHaveAccessibleDescription(/Model is not accepted/);
  await expect(page.getByLabel('Make')).not.toHaveAccessibleDescription(/not accepted/);
});

test('Detail loads directly through the shell', async ({ page }) => {
  await fixtures(page);
  await page.goto(`/fleet/${vehicle.id}`);
  await expect(page.getByText(vehicle.vin)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Send to service' })).toBeVisible();
});

test('Read-only for sales', async ({ page }) => {
  await fixtures(page, 'sales');
  await page.goto('/fleet');
  await expect(page.getByRole('link', { name: vehicle.vin })).toBeVisible();
  await expect(page.getByRole('link', { name: /add vehicle|register a vehicle/i })).toHaveCount(0);
  await page.getByRole('link', { name: vehicle.vin }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Volkswagen Golf' })).toBeVisible();
  await expect(page.getByRole('main').getByRole('button')).toHaveCount(0);
});

test('Register form forbidden', async ({ page }) => {
  await fixtures(page, 'sales');
  await page.goto('/fleet/new');
  await expect(page.getByText(/only fleet managers can register vehicles/i)).toBeVisible();
  await expect(page.getByLabel('VIN')).toHaveCount(0);
});

test('API forbids anyway', async ({ page }) => {
  await fixtures(page);
  await page.route('**/api/fleet/vehicles/*/status', (r) =>
    r.fulfill({ status: 403, contentType: 'application/problem+json', json: { status: 403 } }),
  );
  await page.goto(`/fleet/${vehicle.id}`);
  await page.getByRole('button', { name: 'Send to service' }).click();
  await expect(page.getByText('You are not allowed to do that.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Send to service' })).toBeVisible();
});

test('Session expired during work', async ({ page }) => {
  await fixtures(page);
  await page.route('**/api/fleet/vehicles/*/status', (r) =>
    r.fulfill({ status: 401, contentType: 'application/problem+json', json: { status: 401 } }),
  );
  await page.route('**/oauth2/authorization/keycloak', (r) =>
    r.fulfill({ contentType: 'text/html', body: '<h1>Keycloak login</h1>' }),
  );
  await page.goto(`/fleet/${vehicle.id}`);
  await page.getByRole('button', { name: 'Send to service' }).click();
  await expect(page).toHaveURL(/\/oauth2\/authorization\/keycloak$/);
  await expect(page.getByRole('heading', { name: 'Keycloak login' })).toBeVisible();
});

// ---- Vehicle return (specs `fleet-ui`: "Record a return from the detail", "Follow a return to 'back in stock'") ----
// Stubs come from frontend/fixtures/vehicle-returning.json and vehicle-return.json. Assumed texts and shapes are the
// ones listed in test/return.test.tsx and test/return-follow.test.tsx. The browser clock is controlled with
// `page.clock`; the return dialog is opened with "Record return", then "Continue" and "Confirm" (specs ui-dialog, fleet-ui).
const read = (path: string) => JSON.parse(readFileSync(new URL(path, import.meta.url), 'utf8'));
const returning = read('../../../fixtures/vehicle-returning.json');
const returned = read('../../../fixtures/vehicle-return.json');
const leased = { ...returning, mileageKm: 12, version: 5, returnId: undefined };
const inStock = { ...returning, status: 'IN_STOCK', version: 7, returnId: undefined };
const inService = { ...returning, status: 'IN_SERVICE', version: 7, returnId: undefined };
const waiting = 'Return recorded. Waiting for the final invoice and the contract to close.';
const returnUrl = `/fleet/${returning.id}`;

async function returnStubs(
  page: Page,
  role: Role,
  vehicle: object,
  extra: { after?: object[]; post?: { status: number; json?: object } } = {},
) {
  await fixtures(page, role);
  const seen = { gets: 0, returnGets: 0, posts: [] as unknown[] };
  await page.route('**/api/fleet/returns/*', (r) => {
    seen.returnGets++;
    return r.fulfill({ json: returned });
  });
  await page.route(`**/api/fleet/vehicles/${returning.id}`, (r) => {
    const n = seen.gets++;
    const list = [vehicle, ...(extra.after ?? [])];
    return r.fulfill({ json: list[Math.min(n, list.length - 1)] });
  });
  await page.route(`**/api/fleet/vehicles/${returning.id}/return`, (r) => {
    seen.posts.push(r.request().postDataJSON());
    const post = extra.post ?? { status: 201, json: returned };
    return r.fulfill({
      status: post.status,
      contentType: post.status === 201 ? 'application/json' : 'application/problem+json',
      json: post.json ?? { status: post.status },
    });
  });
  return seen;
}

async function fillReturn(page: Page) {
  await page.getByRole('button', { name: 'Record return', exact: true }).click();
  await expect(page.getByRole('dialog', { name: 'Record return' })).toBeVisible();
  await page.getByRole('textbox', { name: 'Odometer (km)' }).fill('11262');
  await page.getByRole('button', { name: 'Add damage' }).click();
  await page
    .getByRole('textbox', { name: 'Damage 1 description' })
    .fill('Scratch on the rear bumper');
  await page.getByRole('textbox', { name: 'Damage 1 amount (EUR)' }).fill('350.00');
  await page.getByRole('button', { name: 'Add damage' }).click();
  await page.getByRole('textbox', { name: 'Damage 2 description' }).fill('Cracked windscreen');
  await page.getByRole('textbox', { name: 'Damage 2 amount (EUR)' }).fill('420.55');
}

test('Record a return', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2027-08-15T10:00:00Z'));
  const seen = await returnStubs(page, 'fleet-manager', leased, {
    after: [{ ...leased, version: 6, returnId: returned.id, mileageKm: 11262 }],
  });
  await page.goto(returnUrl);
  await fillReturn(page);
  await expect(page.getByText('770.55').first()).toBeVisible();
  const dialog = page.getByRole('dialog', { name: 'Record return' });
  await dialog.getByRole('button', { name: 'Continue', exact: true }).click();
  await expect(dialog).toContainText(
    'Record the return? The contract will be closed and this cannot be undone.',
  );
  expect(seen.posts).toHaveLength(0);
  await dialog.getByRole('button', { name: 'Confirm', exact: true }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(page.getByRole('heading', { level: 1 })).toBeFocused();
  await expect(page.getByText(waiting)).toBeVisible();
  expect(seen.posts).toHaveLength(1);
  expect(seen.posts[0]).toMatchObject({ version: 5, odometerKm: 11262 });
  await expect(page.getByRole('table', { name: 'Damages' }).getByRole('row')).toHaveCount(3);
});

test('Lease not started', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-12-31T22:30:00Z'));
  await returnStubs(page, 'fleet-manager', leased);
  await page.goto(returnUrl);
  await expect(page.getByText('A return is possible from 2027-01-01')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Record return' })).toHaveCount(0);
});

test('On the start date in Berlin', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-12-31T23:30:00Z'));
  await returnStubs(page, 'fleet-manager', leased);
  await page.goto(returnUrl);
  await expect(page.getByRole('button', { name: 'Record return' })).toBeVisible();
});

test('Focus after adding and removing damages', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2027-08-15T10:00:00Z'));
  await returnStubs(page, 'fleet-manager', leased);
  await page.goto(returnUrl);
  await page.getByRole('button', { name: 'Record return', exact: true }).click();
  await expect(page.getByRole('textbox', { name: 'Odometer (km)' })).toBeFocused();
  await page.getByRole('button', { name: 'Add damage' }).click();
  await expect(page.getByRole('textbox', { name: 'Damage 1 description' })).toBeFocused();
  await page.getByRole('button', { name: 'Add damage' }).click();
  await expect(page.getByRole('textbox', { name: 'Damage 2 description' })).toBeFocused();
  await page.getByRole('button', { name: 'Remove damage 1' }).click();
  await expect(page.getByRole('textbox', { name: 'Damage 1 description' })).toBeFocused();
  await page.getByRole('button', { name: 'Remove damage 1' }).click();
  await expect(page.getByRole('button', { name: 'Add damage' })).toBeFocused();
});

test('Server rejects the return with 422 on the reading', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2027-08-15T10:00:00Z'));
  await returnStubs(page, 'fleet-manager', leased, {
    post: {
      status: 422,
      json: { status: 422, detail: 'Odometer 11262 is below the recorded mileage 20000' },
    },
  });
  await page.goto(returnUrl);
  await fillReturn(page);
  const dialog = page.getByRole('dialog', { name: 'Record return' });
  await dialog.getByRole('button', { name: 'Continue', exact: true }).click();
  await dialog.getByRole('button', { name: 'Confirm', exact: true }).click();
  const field = page.getByRole('textbox', { name: 'Odometer (km)' });
  await expect(field).toHaveAttribute('aria-invalid', 'true');
  await expect(field).toHaveAccessibleDescription(/below/i);
  await expect(field).toBeFocused();
});

test('Saga completes', async ({ page }) => {
  await page.clock.install({ time: new Date('2027-08-15T10:00:00Z') });
  await returnStubs(page, 'fleet-manager', returning, { after: [returning, returning, inService] });
  await page.goto(returnUrl);
  await expect(page.getByText(waiting)).toBeVisible();
  await page.clock.runFor(5000);
  await expect(page.getByText('In service', { exact: true })).toBeVisible();
  await expect(page.getByRole('status').filter({ hasText: 'Vehicle sent to service' })).toHaveCount(
    1,
  );
  await expect(page.getByRole('status').filter({ hasText: 'Vehicle back in stock' })).toHaveCount(
    0,
  );
});

test('Saga completes after a return without damages', async ({ page }) => {
  await page.clock.install({ time: new Date('2027-08-15T10:00:00Z') });
  await returnStubs(page, 'fleet-manager', returning, { after: [returning, returning, inStock] });
  await page.route('**/api/fleet/returns/*', (r) =>
    r.fulfill({ json: { ...returned, damages: [], damagesTotal: '0.00' } }),
  );
  await page.goto(returnUrl);
  await expect(page.getByText(waiting)).toBeVisible();
  await page.clock.runFor(5000);
  await expect(page.getByText('In stock', { exact: true })).toBeVisible();
  await expect(page.getByRole('status').filter({ hasText: 'Vehicle back in stock' })).toHaveCount(
    1,
  );
});

test('Still waiting', async ({ page }) => {
  await page.clock.install({ time: new Date('2027-08-15T10:00:00Z') });
  await returnStubs(page, 'fleet-manager', returning);
  await page.goto(returnUrl);
  await expect(page.getByText(waiting)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Refresh' })).toHaveCount(0);
  await page.clock.runFor(31_000);
  await expect(page.getByRole('button', { name: 'Refresh' })).toBeVisible();
});

test('Users who may not read the return', async ({ page }) => {
  await page.clock.install({ time: new Date('2027-08-15T10:00:00Z') });
  const seen = await returnStubs(page, 'sales', returning);
  await page.goto(returnUrl);
  await expect(page.getByText(waiting)).toBeVisible();
  await expect(page.getByRole('table', { name: 'Damages' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Record return' })).toHaveCount(0);
  expect(seen.returnGets).toBe(0);
});

test('Read-only users get no return form', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2027-08-15T10:00:00Z'));
  await returnStubs(page, 'sales', leased);
  await page.goto(returnUrl);
  await expect(page.getByText(leased.vin)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Record return' })).toHaveCount(0);
});

test('Lease start unknown: a return is possible at any time', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2020-01-01T10:00:00Z'));
  const legacy = { ...leased, leaseStartDate: null };
  const seen = await returnStubs(page, 'fleet-manager', legacy, {
    after: [{ ...legacy, version: 6, returnId: returned.id, mileageKm: 11262 }],
  });
  await page.goto(returnUrl);
  await expect(page.getByText(/a return is possible from/i)).toHaveCount(0);
  await page.getByRole('button', { name: 'Record return', exact: true }).click();
  await page.getByRole('textbox', { name: 'Odometer (km)' }).fill('11262');
  const dialog = page.getByRole('dialog', { name: 'Record return' });
  await dialog.getByRole('button', { name: 'Continue', exact: true }).click();
  await dialog.getByRole('button', { name: 'Confirm', exact: true }).click();
  await expect(page.getByText(waiting)).toBeVisible();
  expect(seen.posts).toHaveLength(1);
});

for (const [how, back] of [
  ['Escape', (page: Page) => page.keyboard.press('Escape')],
  [
    'Back',
    (page: Page) =>
      page.getByRole('dialog').getByRole('button', { name: 'Back', exact: true }).click(),
  ],
] as const) {
  test(`${how} on the return confirmation puts focus back on Continue`, async ({ page }) => {
    await page.clock.setFixedTime(new Date('2027-08-15T10:00:00Z'));
    const seen = await returnStubs(page, 'fleet-manager', leased);
    await page.goto(returnUrl);
    await page.getByRole('button', { name: 'Record return', exact: true }).click();
    await page.getByRole('textbox', { name: 'Odometer (km)' }).fill('11262');
    const next = page.getByRole('button', { name: 'Continue', exact: true });
    await next.click();
    await expect(page.getByRole('dialog')).toContainText('this cannot be undone');
    await back(page);
    await expect(page.getByRole('dialog', { name: 'Record return' })).toBeVisible();
    await expect(page.getByRole('textbox', { name: 'Odometer (km)' })).toHaveValue('11262');
    await expect(next).toBeFocused();
    expect(seen.posts).toHaveLength(0);
  });
}

for (const [how, close] of [
  ['Escape', (page: Page) => page.keyboard.press('Escape')],
  [
    'Cancel',
    (page: Page) =>
      page.getByRole('dialog').getByRole('button', { name: 'Cancel', exact: true }).click(),
  ],
] as const) {
  test(`${how} on the return form closes it and puts focus back on Record return`, async ({
    page,
  }) => {
    await page.clock.setFixedTime(new Date('2027-08-15T10:00:00Z'));
    const seen = await returnStubs(page, 'fleet-manager', leased);
    await page.goto(returnUrl);
    const opener = page.getByRole('button', { name: 'Record return', exact: true });
    await opener.click();
    await page.getByRole('textbox', { name: 'Odometer (km)' }).fill('11262');
    await close(page);
    await expect(page.getByRole('dialog')).toHaveCount(0);
    await expect(opener).toBeFocused();
    expect(seen.posts).toHaveLength(0);
  });
}
