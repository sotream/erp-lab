// Contract: "Typeface tokens and features" and "Fonts load from the app's own origin" (ui-typeface spec).
// The shell opens the real dev remotes; remotes.json, /api/me and the APIs are stubbed. Rspack hashes emitted file
// names, so the Inter file is recognised as the only font-file request, not by name.
import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { offenders, isFont, shellPort } from './ports';

const read = (f: string) =>
  JSON.parse(readFileSync(new URL(`../../screenshots/fixtures/${f}`, import.meta.url), 'utf8'));
const fleet = read('fleet.json');
const manifest = JSON.parse(
  readFileSync(new URL('../public/remotes.json', import.meta.url), 'utf8'),
);
const user = { username: 'both', name: 'Both', roles: ['fleet-manager', 'sales'] };
const paged = (items: unknown[]) => ({ items, page: 0, size: 20, total: items.length });

async function open(page: Page, path = '/') {
  await page.route('**/api/me', (r) => r.fulfill({ json: user }));
  await page.route('**/remotes.json', (r) => r.fulfill({ json: manifest }));
  await page.route('**/api/fleet/**', (r) => r.fulfill({ json: paged(fleet.vehicles) }));
  await page.route('**/api/customers**', (r) => r.fulfill({ json: paged([]) }));
  await page.route('**/api/applications**', (r) => r.fulfill({ json: paged([]) }));
  await page.route('**/api/contracts**', (r) => r.fulfill({ json: paged([]) }));
  await page.route('**/api/billing/**', (r) => r.fulfill({ json: paged([]) }));
  await page.goto(path);
}

const interStatus = (page: Page) =>
  page.evaluate(async () => {
    await document.fonts.ready;
    return [...document.fonts]
      .filter((f) => f.family.replace(/"/g, '') === 'Inter')
      .map((f) => f.status);
  });

const family = (page: Page, selector: string) =>
  page
    .locator(selector)
    .first()
    .evaluate((e) => getComputedStyle(e).fontFamily);

test('Rendered with Inter body and Sora headings', async ({ page }) => {
  await open(page);
  await expect(page.getByRole('heading').first()).toBeVisible();
  expect(await family(page, 'h1')).toMatch(/^"?Sora"?, "?Inter"?,/);
  await page.getByRole('link', { name: 'Fleet', exact: true }).click();
  await expect(page.getByRole('table')).toBeVisible();
  expect(await family(page, 'td')).toMatch(/^"?Inter"?,/);
  expect(await interStatus(page)).toContain('loaded');
});

test('Distinct look-alike characters', async ({ page }) => {
  await open(page, '/fleet');
  await expect(page.getByRole('table')).toBeVisible();
  const features = await page.evaluate(() => {
    const body = document.createElement('p');
    body.textContent = 'VIN 0O1lI';
    const input = document.createElement('input');
    const select = document.createElement('select');
    const area = document.createElement('textarea');
    document.body.append(body, input, select, area);
    const of = (e: Element) => getComputedStyle(e).fontFeatureSettings;
    const out = {
      body: of(document.body),
      p: of(body),
      td: of(document.querySelector('td')!),
      input: of(input),
      select: of(select),
      textarea: of(area),
    };
    body.remove();
    input.remove();
    select.remove();
    area.remove();
    return out;
  });
  for (const [name, value] of Object.entries(features)) expect(value, name).toMatch(/"ss02"/);
});

test('Fallback when the font is blocked', async ({ page }) => {
  await page.route(
    (u) => isFont(u.href),
    (r) => r.abort(),
  );
  await open(page, '/fleet');
  await expect(page.getByRole('heading').first()).toBeVisible();
  await expect(page.getByRole('table').getByRole('row').nth(1)).toBeVisible();
  expect(await interStatus(page)).toEqual(['error']);
  expect(await family(page, 'h1')).toMatch(/ui-sans-serif.*system-ui.*sans-serif/);
  expect(await family(page, 'td')).toMatch(/ui-sans-serif.*system-ui.*sans-serif/);
});

test('Inside the shell', async ({ page }) => {
  const urls: string[] = [];
  page.on('request', (r) => urls.push(r.url()));
  await open(page);
  for (const name of ['Fleet', 'Customers', 'Contracts']) {
    await page.getByRole('link', { name, exact: true }).click();
    await expect(page).toHaveURL(new RegExp(`/${name.toLowerCase()}`));
    await page.waitForLoadState('networkidle');
  }
  expect(offenders(urls)).toEqual([]);
  const fonts = urls.filter(isFont);
  expect(fonts.map((u) => new URL(u).origin)).toEqual(
    fonts.map(() => `http://localhost:${shellPort}`),
  );
  expect(fonts).toHaveLength(2); // Inter and Sora, each fetched once
});
