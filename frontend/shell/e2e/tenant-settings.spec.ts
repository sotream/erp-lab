// Spec frontend-shell "Tenant branding": the accent comes from the stylesheet (data-accent), never from an
// injected style, and both themes keep the saved accent. /api/me and the tenant API are stubbed.
import { expect, test } from '@playwright/test';

const admin = {
  username: 'admin',
  name: 'Ada Admin',
  roles: ['admin'],
  tenant: { id: 'acme', name: 'Acme Leasing', accent: 'ocean', initials: 'AL' },
};

test.beforeEach(async ({ page }) => {
  await page.route('**/api/me', (r) => r.fulfill({ json: admin }));
  await page.route('**/remotes.json', (r) => r.fulfill({ json: [] }));
});

test('accent restyles the page from the stylesheet with no inline style', async ({ page }) => {
  const violations: string[] = [];
  page.on('console', (m) => {
    if (/content security policy/i.test(m.text())) violations.push(m.text());
  });
  await page.goto('/settings');
  await expect(page.locator('html')).toHaveAttribute('data-accent', 'ocean');
  await expect(page.locator('.brand-mark')).toHaveText('AL');
  const accent = await page.evaluate(() =>
    getComputedStyle(document.documentElement).getPropertyValue('--color-accent').trim(),
  );
  expect(accent).toBe('#235d97');
  expect(await page.locator('html').getAttribute('style')).toBeNull();
  expect(violations).toEqual([]);
});

test('saving a new accent applies it at once', async ({ page }) => {
  await page.route('**/api/tenants/acme', async (r) => {
    const b = r.request().postDataJSON();
    admin.tenant = { ...admin.tenant, ...b, initials: b.initials.toUpperCase() };
    await r.fulfill({ json: admin.tenant });
  });
  await page.goto('/settings');
  await page.getByRole('combobox', { name: 'Accent' }).click();
  await page.getByRole('option', { name: 'Plum' }).click();
  await page.getByRole('textbox', { name: 'Logo initials' }).fill('ac');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('status')).toHaveText('Settings saved');
  await expect(page.locator('html')).toHaveAttribute('data-accent', 'plum');
  await expect(page.locator('.brand-mark')).toHaveText('AC');
});
