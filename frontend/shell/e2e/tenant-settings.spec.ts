// Spec frontend-shell "Tenant branding": the accent comes from the stylesheet (data-accent), never from an
// injected style, and both themes keep the saved accent. /api/me and the tenant API are stubbed.
import { expect, expectTextContrast, test } from '@erp/a11y-testing';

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

test('a custom colour is adjusted, previewed, saved and applied in both themes', async ({
  page,
}) => {
  let sent: unknown;
  await page.route('**/api/tenants/acme', async (r) => {
    sent = r.request().postDataJSON().accent;
    admin.tenant = { ...admin.tenant, accent: sent as string };
    await r.fulfill({ json: admin.tenant });
  });
  await page.goto('/settings');
  await page.getByRole('combobox', { name: 'Accent' }).click();
  await page.getByRole('option', { name: 'Custom colour' }).click();
  await page.getByLabel('Custom colour', { exact: true }).fill('#ffff00');
  await expect(page.getByText(/^Light #[0-9a-f]{6}$/)).not.toHaveText('Light #ffff00');
  await expect(page.getByText(/^Dark #/)).toHaveText('Dark #ffff00');
  await expectTextContrast(page, 5);
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('status')).toHaveText('Settings saved');
  expect(sent).toBe('#ffff00');
  await expect(page.locator('html')).toHaveAttribute('data-accent', 'custom');

  const button = page.getByRole('button', { name: 'Save' });
  const light = await button.evaluate((e) => getComputedStyle(e).backgroundColor);
  await expectTextContrast(page, 5);
  await page.getByRole('button', { name: 'Toggle dark mode' }).click();
  await expect(button).toHaveCSS('background-color', 'rgb(255, 255, 0)');
  expect(light).not.toBe('rgb(255, 255, 0)');
  await expectTextContrast(page, 5);
  // the shared Select positions its popup through CSSOM; the accent itself styles no element
  await expect(page.locator('html[style], style, .settings-swatch[style]')).toHaveCount(0);
});
