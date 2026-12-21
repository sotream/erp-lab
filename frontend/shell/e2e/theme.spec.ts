// Contract: `ui-theme` "Theme toggle" and "Readable in both themes", `ui-home` "Dashboard home". The home runs against
// stubbed list endpoints; the Fleet list uses the real Fleet remote (3001).
import { readFileSync } from 'node:fs';
import { type Page } from '@playwright/test';
import {
  expect,
  test,
  expectNoA11yViolations,
  expectNonTextContrast,
  expectTargetSize,
  expectTextContrast,
} from '@erp/a11y-testing';

const read = (f: string) =>
  JSON.parse(readFileSync(new URL(`../../screenshots/fixtures/${f}`, import.meta.url), 'utf8'));
const fleetFixture = read('fleet.json');
const invoices = read('billing.json');
const fakeFleet = { ...fleetFixture.remote, url: 'http://127.0.0.1:9/mf-manifest.json' };
const fakeBilling = {
  name: 'billing',
  url: 'http://127.0.0.1:9/mf-manifest.json',
  route: '/billing',
  label: 'Billing',
  icon: 'receipt',
};
const accountant = { username: 'acc', name: 'Accountant', roles: ['accountant'] };
const page_ = (items: unknown[]) => ({ items, page: 0, size: 100, total: items.length });

async function stub(page: Page, remotes: unknown[]) {
  await page.route('**/api/me', (r) => r.fulfill({ json: accountant }));
  await page.route('**/remotes.json', (r) => r.fulfill({ json: remotes }));
  await page.route('**/api/billing/**', (r) => r.fulfill({ json: page_(invoices) }));
  await page.route('**/api/fleet/**', (r) => r.fulfill({ json: page_(fleetFixture.vehicles) }));
}

const theme = (page: Page) => page.evaluate(() => document.documentElement.dataset.theme);
const home = (page: Page) =>
  expect(
    page.getByRole('heading', { level: 1, name: /^Good (morning|afternoon|evening), / }),
  ).toBeVisible();

test.describe('system dark', () => {
  test.use({ colorScheme: 'dark' });
  test('System preference decides without a saved choice', async ({ page }) => {
    await stub(page, [fakeFleet, fakeBilling]);
    await page.goto('/');
    await home(page);
    expect(await theme(page)).toBe('dark');
    await expect(page.getByRole('button', { name: 'Toggle dark mode' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
  });

  test('Dashboard home in the dark theme reaches the contrast and a11y bars @audit', async ({
    page,
  }) => {
    await stub(page, [fakeFleet, fakeBilling]);
    await page.goto('/');
    await home(page);
    await expect(page.getByLabel('Overdue')).toBeVisible();
    const measured = await expectTextContrast(page, 5);
    await expectNonTextContrast(page, 3);
    await expectNoA11yViolations(page, measured);
    await expectTargetSize(page, 24);
  });

  test('Remote tables follow the dark theme @audit', async ({ page }) => {
    await page.route('**/api/me', (r) => r.fulfill({ json: accountant }));
    await page.route('**/remotes.json', (r) => r.fulfill({ json: [fleetFixture.remote] }));
    await page.route('**/api/fleet/**', (r) =>
      r.fulfill({ json: { items: fleetFixture.vehicles, page: 0, size: 20, total: 6 } }),
    );
    await page.goto('/fleet');
    await expect(page.getByRole('table')).toBeVisible();
    const bg = await page
      .getByRole('table')
      .evaluate((e) => getComputedStyle(e.closest('[class$="-table-wrap"]') ?? e).backgroundColor);
    expect(bg).toBe('rgb(31, 25, 20)'); // --color-paper-2 in the dark theme
    const measured = await expectTextContrast(page, 5);
    await expectNoA11yViolations(page, measured);
  });
});

test.describe('system light', () => {
  test.use({ colorScheme: 'light' });
  test('Toggle switches the theme and the choice survives a reload', async ({ page }) => {
    await stub(page, [fakeFleet, fakeBilling]);
    await page.goto('/');
    await home(page);
    expect(await theme(page)).toBe('light');
    const toggle = page.getByRole('button', { name: 'Toggle dark mode' });
    await expect(toggle).toHaveAttribute('aria-pressed', 'false');
    await toggle.click();
    expect(await theme(page)).toBe('dark');
    await expect(toggle).toHaveAttribute('aria-pressed', 'true');
    await page.reload();
    await home(page);
    expect(await theme(page)).toBe('dark');
  });

  test('Home shows real figures from the stubbed lists', async ({ page }) => {
    await stub(page, [fakeFleet, fakeBilling]);
    await page.goto('/');
    await home(page);
    await expect(page.getByLabel('Overdue')).toContainText('126');
    await expect(page.getByRole('region', { name: 'Needs attention' })).toContainText(
      'Nordlicht Logistik GmbH',
    );
    await expect(page.getByRole('region', { name: 'Upcoming installments' })).toBeVisible();
    await expect(page.getByLabel('Fleet utilisation')).toBeVisible();
  });
});
