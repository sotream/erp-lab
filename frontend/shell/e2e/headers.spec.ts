// Contract: the shell-origin scenarios of the `security-headers` spec (harden-platform task 2.2), against the dev
// servers (3000 shell, 3001-3003 remotes). Each test is named after its scenario. Nothing sends a policy yet, so
// every header assertion is red until task 2.6.
import { readFileSync } from 'node:fs';
import { type Page } from '@playwright/test';
import { expect, test } from '@erp/a11y-testing';

const fleetFixture = JSON.parse(
  readFileSync(new URL('../../screenshots/fixtures/fleet.json', import.meta.url), 'utf8'),
);
const committed: { url: string }[] = JSON.parse(
  readFileSync(new URL('../public/remotes.json', import.meta.url), 'utf8'),
);
const R = [...new Set(committed.map((r) => new URL(r.url).origin))];
const WS_R = R.map((o) => o.replace('http://', 'ws://'));

// Directive values are compared as written, except connect-src, whose `ws://` entries have no stated order.
const policy = (connect: string[]) =>
  [
    "default-src 'self'",
    `script-src 'self' ${R.join(' ')}`,
    `style-src 'self' ${R.join(' ')}`,
    "font-src 'self'",
    "img-src 'self'",
    `connect-src ${connect.join(' ')}`,
    "object-src 'none'",
    "base-uri 'none'",
    "form-action 'self'",
    "frame-ancestors 'none'",
  ].join('; ');

function directives(csp: string) {
  return csp.split(/;\s*/).map((d) => {
    const [name, ...tokens] = d.split(/\s+/);
    return [name, name === 'connect-src' ? tokens.sort() : tokens] as const;
  });
}
const expectPolicy = (actual: string | undefined, expected: string) =>
  expect(directives(actual ?? '')).toEqual(directives(expected));

const SHELL_DEV_POLICY = policy(["'self'", ...R, 'ws://localhost:3000', ...WS_R]);

type Res = { headersArray(): { name: string; value: string }[] };
const all = (res: Res, name: string) =>
  res
    .headersArray()
    .filter((h) => h.name.toLowerCase() === name)
    .map((h) => h.value);

function expectOtherHeaders(res: Res) {
  expect(all(res, 'x-content-type-options')).toEqual(['nosniff']);
  expect(all(res, 'referrer-policy')).toEqual(['same-origin']);
  expect(all(res, 'permissions-policy')).toEqual([
    'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
  ]);
  expect(all(res, 'strict-transport-security')).toEqual([]);
}

async function stubMe(page: Page) {
  await page.route('**/api/me', (r) =>
    r.fulfill({ json: { username: 'fleet', name: 'Fleet', roles: ['fleet-manager', 'sales'] } }),
  );
}

test('Policy in dev', async ({ request }) => {
  const res = await request.get('/');
  const csp = all(res, 'content-security-policy');
  expect(csp).toHaveLength(1);
  expectPolicy(csp[0], SHELL_DEV_POLICY);
});

test('Headers in dev: shell', async ({ request }) => {
  expectOtherHeaders(await request.get('/'));
});

test('Assets and the manifest carry the same policy', async ({ request }) => {
  const root = await request.get('/');
  const expected = all(root, 'content-security-policy');
  expect(expected).toHaveLength(1);
  const html = await root.text();
  const src = /<script[^>]*\ssrc="([^"]+)"/.exec(html)?.[1];
  expect(src, 'the shell HTML has a script').toBeTruthy();
  for (const path of ['/remotes.json', src!]) {
    const res = await request.get(path);
    expect(all(res, 'content-security-policy'), path).toEqual(expected);
    expectOtherHeaders(res);
  }
});

test.describe('refused by the policy', () => {
  test.use({ allowCspViolations: true });

  test('Injected inline script is refused', async ({ page }) => {
    await stubMe(page);
    await page.goto('/');
    const result = await page.evaluate(
      () =>
        new Promise<{ ran: boolean; directive: string | null }>((resolve) => {
          const w = window as unknown as { __ran?: boolean };
          document.addEventListener('securitypolicyviolation', (e) =>
            resolve({ ran: !!w.__ran, directive: e.violatedDirective }),
          );
          const s = document.createElement('script');
          s.textContent = 'window.__ran = true';
          document.head.append(s);
          setTimeout(() => resolve({ ran: !!w.__ran, directive: null }), 2000);
        }),
    );
    expect(result.ran).toBe(false);
    expect(result.directive).toMatch(/^script-src/);
  });

  test('Framing is refused', async ({ page }) => {
    await stubMe(page);
    await page.route('http://other.test/', (r) =>
      r.fulfill({
        contentType: 'text/html',
        body: '<!doctype html><iframe id="f" src="http://localhost:3000/"></iframe>',
      }),
    );
    await page.goto('http://other.test/');
    const frame = page.frameLocator('#f');
    // A refused frame never gets the shell document.
    await page.waitForTimeout(1500);
    await expect(frame.locator('#root')).toHaveCount(0);
  });

  test('Remote on an origin outside the policy', async ({ page }) => {
    const origin = 'http://localhost:3999';
    const vehicles = (fleetFixture.vehicles as Record<string, unknown>[]).slice(0, 3);
    await stubMe(page);
    await page.route('**/remotes.json', (r) =>
      r.fulfill({
        json: [
          fleetFixture.remote,
          {
            name: 'customers',
            url: `${origin}/mf-manifest.json`,
            route: '/customers',
            label: 'Customers',
            icon: 'users',
          },
        ],
      }),
    );
    await page.route('**/api/fleet/**', (r) =>
      r.fulfill({ json: { items: vehicles, page: 0, size: 20, total: vehicles.length } }),
    );
    // Connection refused on 3999 also shows the error state, so the proof is the policy event.
    await page.addInitScript((o) => {
      const w = window as unknown as { __blocked: string[] };
      w.__blocked = [];
      document.addEventListener('securitypolicyviolation', (e) => {
        if (e.blockedURI.startsWith(o)) w.__blocked.push(e.violatedDirective);
      });
    }, origin);
    await page.goto('/customers');
    await expect(
      page.getByRole('alert').filter({ hasText: /Customers could not be loaded/ }),
    ).toBeVisible();
    expect(
      await page.evaluate(() => (window as unknown as { __blocked: string[] }).__blocked),
    ).toEqual(expect.arrayContaining([expect.stringMatching(/^connect-src/)]));
    await page
      .getByRole('navigation', { name: 'Modules' })
      .getByRole('link', { name: 'Fleet' })
      .click();
    await expect(page.getByRole('heading', { level: 1, name: 'Vehicles' })).toBeVisible();
  });
});
