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

test('Mark uses the dusk colour', async ({ page }) => {
  await open(page);
  const mark = page.locator('header .logo').first();
  await expect(mark).toBeVisible();
  const { fill, dusk } = await page.evaluate(() => {
    const probe = document.createElement('span');
    probe.style.color = 'var(--color-dusk)';
    document.body.append(probe);
    const dusk = getComputedStyle(probe).color;
    probe.remove();
    const el =
      document.querySelector('header .logo path') ?? document.querySelector('header .logo')!;
    return { fill: getComputedStyle(el).fill, dusk };
  });
  expect(dusk).not.toBe('');
  expect(fill).toBe(dusk);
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
