// Contract: "Brand mark" and "Favicon" of the frontend-shell spec. /api/me and remotes.json are stubbed.
import { expect, test, type Page } from '@playwright/test';

const user = { username: 'fleet', name: 'Fleet Manager', roles: ['fleet-manager'] };

async function open(page: Page) {
  await page.route('**/api/me', (r) => r.fulfill({ json: user }));
  await page.route('**/remotes.json', (r) => r.fulfill({ json: [] }));
  await page.goto('/');
}

test('Mark in the header', async ({ page }) => {
  await open(page);
  const link = page.getByRole('banner').getByRole('link', { name: 'erp-lab', exact: true });
  await expect(link).toBeVisible();
  await expect(link.locator('svg.logo')).toHaveAttribute('aria-hidden', 'true');
  expect((await link.boundingBox())!.height).toBeGreaterThanOrEqual(24);
});

test('Mark is white on the terracotta brand tile', async ({ page }) => {
  await open(page);
  const mark = page.locator('header .logo').first();
  await expect(mark).toBeVisible();
  const { fill, tile } = await page.evaluate(() => {
    const el =
      document.querySelector('header .logo path') ?? document.querySelector('header .logo')!;
    const tile = document.querySelector('header .brand-mark')!;
    return { fill: getComputedStyle(el).fill, tile: getComputedStyle(tile).backgroundImage };
  });
  expect(fill).toBe('rgb(255, 255, 255)');
  expect(tile).toContain('linear-gradient');
});

test('Favicon is linked and served', async ({ page, request }) => {
  await open(page);
  const icon = page.locator('link[rel="icon"]');
  await expect(icon).toHaveAttribute('type', 'image/svg+xml');
  await expect(icon).toHaveAttribute('href', '/favicon.svg');
  const res = await request.get('/favicon.svg');
  expect(res.status()).toBe(200);
  expect(res.headers()['content-type']).toContain('image/svg+xml');
  const body = await res.text();
  expect(body).toContain('<path');
  expect(body).toContain('prefers-color-scheme: dark');
});
