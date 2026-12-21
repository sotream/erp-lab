// Contract: "Remote on its own" (ui-typeface spec). Each remote is opened on its own dev port (read from its rspack
// config); APIs and /api/me are stubbed. Run from the shell's config, which starts all remotes.
import { expect, test } from '@playwright/test';
import { appPorts, isFont, offenders, remotePort } from './ports';

const user = { username: 'both', name: 'Both', roles: ['fleet-manager', 'sales'] };
const paged = { items: [], page: 0, size: 20, total: 0 };

for (const name of ['fleet', 'customers', 'contracts']) {
  test(`Remote on its own: ${name}`, async ({ page }) => {
    const port = remotePort(name);
    expect(appPorts).toContain(port);
    const urls: string[] = [];
    page.on('request', (r) => urls.push(r.url()));
    await page.route('**/api/me', (r) => r.fulfill({ json: user }));
    await page.route('**/api/**', (r) => r.fulfill({ json: paged }));
    await page.goto(`http://localhost:${port}/${name}`);
    await expect(page.getByRole('heading').first()).toBeVisible();
    await page.evaluate(() => document.fonts.ready);
    const fonts = urls.filter(isFont);
    expect(fonts).toHaveLength(2); // Inter and Sora
    expect(fonts.map((u) => new URL(u).origin)).toEqual(
      fonts.map(() => `http://localhost:${port}`),
    );
    expect(offenders(urls)).toEqual([]);
  });
}
