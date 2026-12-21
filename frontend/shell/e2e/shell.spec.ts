import { expect, test, type Page } from '@playwright/test';

const fleet = {
  name: 'fleet',
  url: 'http://127.0.0.1:9/mf-manifest.json',
  route: '/fleet',
  label: 'Fleet',
};
const billing = {
  name: 'billing',
  url: 'http://127.0.0.1:9/b.json',
  route: '/billing',
  label: 'Billing',
};

const me = (name: string, roles: string[]) => ({ username: name, name, roles });
const fleetUser = me('fleet', ['fleet-manager']);

// Stubs /api/me for every test; a test that needs another identity re-routes it (later routes win).
test.beforeEach(async ({ page }) => {
  await page.route('**/api/me', (r) => r.fulfill({ json: fleetUser }));
});

async function manifest(page: Page, body: unknown) {
  await page.route('**/remotes.json', (r) => r.fulfill({ json: body }));
}

test('Home page', async ({ page }) => {
  await manifest(page, []);
  await page.goto('/');
  await expect(page.getByRole('banner').getByRole('link', { name: 'erp-lab' })).toHaveAttribute(
    'href',
    '/',
  );
  await expect(page.getByRole('navigation', { name: 'Modules' })).toBeAttached();
  await expect(page.getByRole('main')).toBeVisible();
});

test('Manifest changed without rebuild', async ({ page }) => {
  await manifest(page, [fleet]);
  await page.goto('/');
  const nav = page.getByRole('navigation', { name: 'Modules' });
  await expect(nav.getByRole('link', { name: 'Fleet' })).toBeVisible();
  await expect(nav.getByRole('link', { name: 'Billing' })).toHaveCount(0);
  await page.unroute('**/remotes.json');
  await manifest(page, [fleet, billing]);
  await page.reload();
  await expect(nav.getByRole('link', { name: 'Fleet' })).toBeVisible();
  await expect(nav.getByRole('link', { name: 'Billing' })).toBeVisible();
});

test('Remote URL unreachable', async ({ page }) => {
  await manifest(page, [fleet]);
  await page.goto('/fleet');
  await expect(page.getByRole('heading', { name: 'Module unavailable' })).toBeVisible();
  await expect(page.getByRole('alert')).toContainText('Fleet could not be loaded');
  await expect(page.getByRole('banner')).toBeVisible();
  await expect(
    page.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Fleet' }),
  ).toBeVisible();
});

test('Navigate away from a failed remote', async ({ page }) => {
  await manifest(page, [fleet]);
  await page.goto('/fleet');
  await expect(page.getByRole('heading', { name: 'Module unavailable' })).toBeVisible();
  await expect(page.getByRole('alert')).toContainText('Fleet could not be loaded');
  await page.getByRole('banner').getByRole('link', { name: 'erp-lab' }).click();
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole('heading', { name: 'Module unavailable' })).toHaveCount(0);
  await expect(page.getByRole('main')).toBeVisible();
});

test('Direct load of a deep route', async ({ page }) => {
  await manifest(page, [fleet]);
  const response = await page.goto('/fleet');
  expect(response?.status()).toBe(200);
  await expect(page.getByRole('banner')).toBeVisible();
  await expect(page.getByRole('main')).toBeVisible();
});

test('Empty manifest', async ({ page }) => {
  await manifest(page, []);
  await page.goto('/');
  await expect(page.getByText('No modules installed')).toBeVisible();
});

test('Invalid manifest', async ({ page }) => {
  const logs: string[] = [];
  page.on('console', (m) => logs.push(m.text()));
  await page.route('**/remotes.json', (r) => r.fulfill({ status: 404, body: 'nope' }));
  await page.goto('/');
  await expect(page.getByText('No modules installed')).toBeVisible();
  expect(logs.length).toBeGreaterThan(0);
});

test('Unknown route', async ({ page }) => {
  await manifest(page, [fleet]);
  await page.goto('/no-such-page');
  await expect(page.getByText('Page not found')).toBeVisible();
  await expect(page.getByRole('navigation', { name: 'Modules' })).toBeVisible();
});

const accountantOnly = { ...billing, roles: ['accountant'] };

test('Deep link while signed out', async ({ page }) => {
  let signedIn = false;
  await page.route('**/api/me', (r) =>
    signedIn ? r.fulfill({ json: fleetUser }) : r.fulfill({ status: 401, body: '' }),
  );
  await page.route('**/oauth2/authorization/keycloak', (r) => {
    signedIn = true;
    return r.fulfill({ status: 302, headers: { location: '/' } });
  });
  await manifest(page, [fleet]);
  await page.goto('/fleet/abc');
  await expect(page).toHaveURL(/\/fleet\/abc$/);
  await expect(page.getByRole('banner').getByText('fleet', { exact: true })).toBeVisible();
});

async function stubSignedOut(page: Page) {
  let logins = 0;
  await page.route('**/api/me', (r) => r.fulfill({ status: 401, body: '' }));
  await page.route('**/oauth2/authorization/keycloak', (r) => {
    logins++;
    // Like Keycloak: stay on the login page until the user acts (the gateway never bounces back without a marker).
    return r.fulfill({ status: 200, contentType: 'text/html', body: '<h1>Login page</h1>' });
  });
  await manifest(page, []);
  return () => logins;
}

test('Sign-in does not loop', async ({ page }) => {
  const logins = await stubSignedOut(page);
  await page.goto('/?login=ok');
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.getByRole('button', { name: /retry/i })).toBeVisible();
  await expect(page).toHaveURL(/localhost:3000\/$/);
  expect(logins()).toBe(0);
});

test('Failed sign-in reported', async ({ page }) => {
  const logins = await stubSignedOut(page);
  await page.goto('/?login=failed');
  await expect(page.getByRole('heading', { name: 'Sign-in failed' })).toBeVisible();
  await expect(page).toHaveURL(/localhost:3000\/$/);
  expect(logins()).toBe(0);
  await page.getByRole('button', { name: /retry/i }).click();
  await expect.poll(logins).toBe(1);
});

test('Abandoned login', async ({ page }) => {
  const logins = await stubSignedOut(page);
  const loginUrl = /\/oauth2\/authorization\/keycloak$/;
  const failed = page.getByRole('heading', { name: 'Sign-in failed' });
  await page.goto('/');
  await expect.poll(logins).toBe(1);
  await expect(page).toHaveURL(loginUrl);
  await expect(failed).toHaveCount(0);
  await page.goBack();
  await expect.poll(logins).toBe(2);
  await expect(page).toHaveURL(loginUrl);
  await expect(failed).toHaveCount(0);
  await page.goBack();
  await expect.poll(logins).toBe(3);
  await expect(page).toHaveURL(loginUrl);
  await expect(failed).toHaveCount(0);
});

test('Marker while signed in', async ({ page }) => {
  await manifest(page, []);
  await page.goto('/?login=failed');
  await expect(page.getByRole('banner').getByText('fleet', { exact: true })).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
  await expect(page).toHaveURL(/localhost:3000\/$/);
});

test('Shell HTML is served no-store', async ({ request }) => {
  const res = await request.get('/');
  expect(res.headers()['cache-control']).toContain('no-store');
});

test('Unsafe return path ignored', async ({ page }) => {
  await manifest(page, [fleet]);
  await page.addInitScript(() => sessionStorage.setItem('erp.auth.returnTo', '//evil.example'));
  await page.goto('/fleet');
  await expect(page).toHaveURL(/localhost:3000\/$/);
});

test('Header shows the user', async ({ page }) => {
  await manifest(page, []);
  await page.goto('/');
  const header = page.getByRole('banner');
  await expect(header.getByText('fleet', { exact: true })).toBeVisible();
  await expect(header.getByRole('button', { name: 'Sign out' })).toBeVisible();
});

test('Module hidden by role', async ({ page }) => {
  await page.route('**/api/me', (r) => r.fulfill({ json: me('sales', ['sales']) }));
  await manifest(page, [fleet, accountantOnly]);
  await page.goto('/billing');
  await expect(page.getByText('Page not found')).toBeVisible();
  const nav = page.getByRole('navigation', { name: 'Modules' });
  await expect(nav.getByRole('link', { name: 'Fleet' })).toBeVisible();
  await expect(nav.getByRole('link', { name: 'Billing' })).toHaveCount(0);
});

test('Admin sees everything', async ({ page }) => {
  await page.route('**/api/me', (r) => r.fulfill({ json: me('admin', ['admin']) }));
  await manifest(page, [fleet, accountantOnly]);
  await page.goto('/');
  await expect(page.getByRole('banner').getByText('admin', { exact: true })).toBeVisible();
  await expect(
    page.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Billing' }),
  ).toBeVisible();
  await page.goto('/billing');
  await expect(page.getByText('Page not found')).toHaveCount(0);
});

test('Customers entry in the real manifest is role-filtered', async ({ page, request }) => {
  const res = await request.get('/remotes.json');
  const entries = (await res.json()) as { name: string; route: string; roles?: string[] }[];
  const customers = entries.find((e) => e.name === 'customers');
  expect(customers).toMatchObject({
    route: '/customers',
    label: 'Customers',
    roles: ['sales', 'credit-officer', 'accountant'],
  });
  const real = [fleet, customers];
  const nav = page.getByRole('navigation', { name: 'Modules' });
  await manifest(page, real); // fleet-manager from beforeEach
  await page.goto('/');
  await expect(nav.getByRole('link', { name: 'Fleet' })).toBeVisible();
  await expect(nav.getByRole('link', { name: 'Customers' })).toHaveCount(0);
  await page.route('**/api/me', (r) => r.fulfill({ json: me('sales', ['sales']) }));
  await page.reload();
  await expect(nav.getByRole('link', { name: 'Customers' })).toBeVisible();
});

test('Contracts entry in the real manifest is role-filtered', async ({ page, request }) => {
  const res = await request.get('/remotes.json');
  const entries = (await res.json()) as { name: string; route: string; roles?: string[] }[];
  const contracts = entries.find((e) => e.name === 'contracts');
  expect(contracts).toMatchObject({
    route: '/contracts',
    label: 'Contracts',
    icon: 'document',
    roles: ['sales', 'credit-officer', 'accountant'],
  });
  const nav = page.getByRole('navigation', { name: 'Modules' });
  await manifest(page, [fleet, contracts]); // fleet-manager from beforeEach
  await page.goto('/');
  await expect(nav.getByRole('link', { name: 'Fleet' })).toBeVisible();
  await expect(nav.getByRole('link', { name: 'Contracts' })).toHaveCount(0);
  await page.route('**/api/me', (r) => r.fulfill({ json: me('sales', ['sales']) }));
  await page.reload();
  await expect(nav.getByRole('link', { name: 'Contracts' })).toBeVisible();
});

test('Billing entry in the real manifest is role-filtered', async ({ page, request }) => {
  const res = await request.get('/remotes.json');
  const entries = (await res.json()) as { name: string; route: string; roles?: string[] }[];
  const real = entries.find((e) => e.name === 'billing');
  expect(real).toMatchObject({
    url: 'http://localhost:3004/mf-manifest.json',
    route: '/billing',
    label: 'Billing',
    icon: 'receipt',
    roles: ['sales', 'credit-officer', 'accountant'],
  });
  const nav = page.getByRole('navigation', { name: 'Modules' });
  await manifest(page, [fleet, real]); // fleet-manager from beforeEach
  await page.goto('/');
  await expect(nav.getByRole('link', { name: 'Fleet' })).toBeVisible();
  await expect(nav.getByRole('link', { name: 'Billing' })).toHaveCount(0);
  await page.route('**/api/me', (r) => r.fulfill({ json: me('accountant', ['accountant']) }));
  await page.reload();
  await expect(nav.getByRole('link', { name: 'Billing' })).toBeVisible();
  await page.route('**/api/me', (r) => r.fulfill({ json: me('admin', ['admin']) }));
  await page.reload();
  await expect(nav.getByRole('link', { name: 'Billing' })).toBeVisible();
});
