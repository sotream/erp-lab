// Contract: the shell-only screens and states of the `accessibility` spec (task 4.1). Module loading and
// unavailable, the skip link on the vehicle list and the pager use the real, unmodified Fleet remote (3001);
// remotes.json, /api/me and the APIs are stubbed. All tests are named after their scenario.
import { readFileSync } from 'node:fs';
import { type Page } from '@playwright/test';
import {
  expect,
  test,
  expectFocusNotObscured,
  expectInteractiveRoles,
  expectNoA11yViolations,
  expectNoClippedText,
  expectNoPageScroll,
  expectNonTextContrast,
  expectTargetSize,
  expectTextContrast,
  holdRoute,
} from '@erp/a11y-testing';

const fleetFixture = JSON.parse(
  readFileSync(new URL('../../screenshots/fixtures/fleet.json', import.meta.url), 'utf8'),
);
const fleet = fleetFixture.remote;
const fakeFleet = { ...fleet, url: 'http://127.0.0.1:9/mf-manifest.json' };
const fakeCustomers = {
  name: 'customers',
  url: 'http://localhost:3004/missing-c.json',
  route: '/customers',
  label: 'Customers',
  icon: 'users',
};
const FLEET_MANIFEST = '**/localhost:3001/mf-manifest.json';

const me = (name: string, roles: string[]) => ({ username: name, name, roles });
const fleetManager = me('fleet', ['fleet-manager']);
const sales = me('sales', ['sales']);
const tenantAdmin = {
  ...me('admin', ['admin']),
  tenant: { id: 'acme', name: 'Acme Leasing', accent: 'ocean', initials: 'AL' },
};

async function stub(page: Page, user: unknown, remotes: unknown[]) {
  await page.route('**/api/me', (r) => r.fulfill({ json: user }));
  await page.route('**/remotes.json', (r) => r.fulfill({ json: remotes }));
}

// 20 rows on page 0 of 45, so the pager shows.
async function stubVehicles(page: Page) {
  const base = fleetFixture.vehicles as Record<string, unknown>[];
  const items = Array.from({ length: 20 }, (_, i) => ({
    ...base[i % base.length],
    id: `0195f2a0-7c11-7a3e-9b10-${String(i).padStart(12, '0')}`,
  }));
  await page.route('**/api/fleet/**', (r) =>
    r.fulfill({ json: { items, page: 0, size: 20, total: 45 } }),
  );
}

type State = {
  name: string;
  h1: string | RegExp;
  title: string;
  live?: { role: 'alert' | 'status'; text: RegExp };
  open: (page: Page) => Promise<() => void>; // returns release (a no-op unless a route is held)
};
const nothing = () => {};

const states: State[] = [
  {
    name: 'home loading',
    h1: 'erp-lab',
    title: 'Loading: erp-lab · erp-lab',
    live: { role: 'status', text: /Loading…/ },
    open: async (page) => {
      await stub(page, fleetManager, [fleet]);
      const release = await holdRoute(page, '**/remotes.json');
      await page.goto('/');
      return release;
    },
  },
  {
    name: 'home with modules',
    h1: /^Good (morning|afternoon|evening), /,
    title: 'Overview · erp-lab',
    open: async (page) => {
      await stub(page, fleetManager, [fakeFleet]);
      await page.goto('/');
      return nothing;
    },
  },
  {
    name: 'home without modules',
    h1: 'No modules installed',
    title: 'No modules installed · erp-lab',
    open: async (page) => {
      await stub(page, sales, []);
      await page.goto('/');
      return nothing;
    },
  },
  {
    name: 'tenant settings',
    h1: 'Tenant settings',
    title: 'Tenant settings · erp-lab',
    open: async (page) => {
      await stub(page, tenantAdmin, [fakeFleet]);
      await page.goto('/settings');
      return nothing;
    },
  },
  {
    name: 'tenant settings rejected',
    h1: 'Tenant settings',
    title: 'Tenant settings · erp-lab',
    live: { role: 'alert', text: /not saved/ },
    open: async (page) => {
      await stub(page, tenantAdmin, [fakeFleet]);
      await page.route('**/api/tenants/acme', (r) => r.fulfill({ status: 403, body: '' }));
      await page.goto('/settings');
      await page.getByRole('button', { name: 'Save' }).click();
      return nothing;
    },
  },
  {
    name: 'tenant settings custom colour',
    h1: 'Tenant settings',
    title: 'Tenant settings · erp-lab',
    open: async (page) => {
      const tenant = { ...tenantAdmin.tenant, accent: '#ffcc00' };
      await stub(page, { ...tenantAdmin, tenant }, [fakeFleet]);
      await page.goto('/settings');
      return nothing;
    },
  },
  {
    name: 'not found',
    h1: 'Page not found',
    title: 'Page not found · erp-lab',
    open: async (page) => {
      await stub(page, sales, [fakeFleet]);
      await page.goto('/nope');
      return nothing;
    },
  },
  {
    name: 'sign-in failed',
    h1: 'Sign-in failed',
    title: 'Sign-in failed · erp-lab',
    live: { role: 'alert', text: /Sign-in failed/ },
    open: async (page) => {
      await page.route('**/api/me', (r) => r.fulfill({ status: 401, body: '' }));
      await page.route('**/remotes.json', (r) => r.fulfill({ json: [] }));
      await page.goto('/?login=failed');
      return nothing;
    },
  },
  {
    name: 'module loading',
    h1: 'Fleet',
    title: 'Loading: Fleet · erp-lab',
    live: { role: 'status', text: /Loading Fleet…/ },
    open: async (page) => {
      await stub(page, fleetManager, [fleet]);
      const release = await holdRoute(page, FLEET_MANIFEST);
      await page.goto('/fleet');
      return release;
    },
  },
  {
    name: 'module unavailable',
    h1: 'Module unavailable',
    title: 'Module unavailable · erp-lab',
    live: { role: 'alert', text: /Fleet could not be loaded/ },
    open: async (page) => {
      await stub(page, fleetManager, [fleet]);
      await page.route(FLEET_MANIFEST, (r) => r.fulfill({ status: 500, body: 'boom' }));
      await page.goto('/fleet');
      return nothing;
    },
  },
];

const GREETING = /^Good (morning|afternoon|evening), /;

async function settled(page: Page, s: State) {
  await expect(page.getByRole('heading', { level: 1, name: s.h1 })).toBeVisible();
}

async function expectLandmarks(page: Page) {
  await expect(page.getByRole('main')).toHaveCount(1);
  await expect(page.getByRole('banner')).toHaveCount(1);
  await expect(page.getByRole('banner')).toHaveAccessibleName('erp-lab');
  await expect(page.getByRole('navigation', { name: 'Modules' })).toHaveCount(1);
}

const levels = (page: Page) =>
  page.evaluate(() =>
    [...document.querySelectorAll('h1,h2,h3,h4,h5,h6')].map((h) => Number(h.localName[1])),
  );

for (const s of states) {
  test.describe(s.name, () => {
    test(`Heading in every state: ${s.name} @audit`, async ({ page }) => {
      const release = await s.open(page);
      try {
        await settled(page, s);
        await expect(page.getByRole('heading', { level: 1 })).toHaveCount(1);
        const ls = await levels(page);
        expect(ls[0]).toBe(1);
        ls.forEach((l, i) => expect(l).toBeLessThanOrEqual((ls[i - 1] ?? 0) + 1));
        await expect(page).toHaveTitle(s.title);
        if (s.live)
          await expect(page.getByRole(s.live.role).filter({ hasText: s.live.text })).toHaveCount(1);
      } finally {
        release();
      }
    });

    test(`One main on every screen: ${s.name} @audit`, async ({ page }) => {
      const release = await s.open(page);
      try {
        await settled(page, s);
        await expectLandmarks(page);
      } finally {
        release();
      }
    });

    test(`No violations: ${s.name} @audit`, async ({ page }) => {
      const release = await s.open(page);
      try {
        await page.setViewportSize({ width: 1280, height: 800 });
        await settled(page, s);
        const measured = await expectTextContrast(page, 5);
        await expectNonTextContrast(page, 3);
        await expectNoA11yViolations(page, measured);
        await expectInteractiveRoles(page);
        await expectTargetSize(page, 24);
      } finally {
        release();
      }
    });

    test(`320 px wide: ${s.name} @audit`, async ({ page }) => {
      const release = await s.open(page);
      try {
        await page.setViewportSize({ width: 320, height: 800 });
        await settled(page, s);
        await expectNoPageScroll(page);
        await expectTargetSize(page, 24);
      } finally {
        release();
      }
    });

    test(`Spacing override: ${s.name} @audit`, async ({ page }) => {
      const release = await s.open(page);
      try {
        await page.setViewportSize({ width: 1280, height: 800 });
        await settled(page, s);
        await expectNoClippedText(page);
      } finally {
        release();
      }
    });
  });
}

// Per-role navigation, from the real manifest.
for (const role of ['fleet-manager', 'sales', 'credit-officer', 'accountant', 'admin']) {
  test(`Home per role: ${role} @audit`, async ({ page, request }) => {
    const all = (await (await request.get('/remotes.json')).json()) as {
      label: string;
      roles?: string[];
    }[];
    const visible = all.filter((e) => !e.roles || role === 'admin' || e.roles.includes(role));
    await stub(page, me(role, [role]), all);
    await page.goto('/');
    await expect(page.getByRole('heading', { level: 1, name: GREETING })).toBeVisible();
    await expect(page.getByRole('navigation', { name: 'Modules' }).getByRole('link')).toHaveText([
      'Overview',
      ...visible.map((e) => e.label),
      ...(role === 'admin' ? ['Settings'] : []),
    ]);
    await expectLandmarks(page);
    const measured = await expectTextContrast(page, 5);
    await expectNonTextContrast(page, 3);
    await expectNoA11yViolations(page, measured);
    await expectTargetSize(page, 24);
  });
}

test('Skip to content @audit', async ({ page }) => {
  await stub(page, fleetManager, [fleet]);
  await stubVehicles(page);
  await page.goto('/fleet');
  await expect(page.getByRole('heading', { level: 1, name: 'Vehicles' })).toBeVisible();
  await expect(page.getByText('Golf').first()).toBeVisible();
  const url = page.url();
  const mainBefore = await page.getByRole('main').boundingBox();
  await page.keyboard.press('Tab');
  const skip = page.getByRole('link', { name: 'Skip to content' });
  await expect(skip).toBeFocused();
  await expect(skip).toBeVisible();
  const box = await skip.boundingBox();
  expect(box?.width).toBeGreaterThanOrEqual(24);
  expect(box?.height).toBeGreaterThanOrEqual(24);
  await expectTextContrast(page, 5);
  expect(await page.getByRole('main').boundingBox()).toEqual(mainBefore);
  await page.keyboard.press('Enter');
  await expect(page.getByRole('main')).toBeFocused();
  expect(page.url()).toBe(url);
  await expect(page.getByRole('heading', { level: 1 })).not.toBeFocused();
});

test('Nested path @audit', async ({ page }) => {
  await stub(page, sales, [fakeFleet, fakeCustomers]);
  await page.goto('/customers/0195f2a0-7c11-7a3e-9b10-000000000001');
  const nav = page.getByRole('navigation', { name: 'Modules' });
  await expect(nav.getByRole('link', { name: 'Customers' })).toHaveAttribute(
    'aria-current',
    'page',
  );
  await expect(page.locator('a[aria-current="page"]')).toHaveCount(1);
  await expect(page.getByRole('banner').getByRole('link', { name: 'erp-lab' })).not.toHaveAttribute(
    'aria-current',
    /.*/,
  );
});

test('Home @audit', async ({ page }) => {
  await stub(page, sales, [fakeFleet, fakeCustomers]);
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1, name: GREETING })).toBeVisible();
  await expect(
    page.getByRole('navigation', { name: 'Modules' }).getByRole('link').first(),
  ).toBeVisible();
  // only the Overview link is current on the home
  await expect(page.locator('[aria-current]')).toHaveCount(1);
  await expect(page.locator('a[aria-current="page"]')).toHaveText('Overview');
});

for (const size of [
  { width: 1280, height: 800 },
  { width: 640, height: 800 },
]) {
  test(`Tab through a long list at ${size.width}x${size.height} @audit`, async ({ page }) => {
    await page.setViewportSize(size);
    await stub(page, fleetManager, [fleet]);
    await stubVehicles(page);
    await page.goto('/fleet');
    await expect(page.getByText('Golf').first()).toBeVisible();
    await expectFocusNotObscured(page);
  });
}

test('Pagers scroll with the page @audit', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 800 });
  await stub(page, fleetManager, [fleet]);
  await stubVehicles(page);
  await page.goto('/fleet');
  const pager = page.getByRole('navigation', { name: 'Pages' });
  await expect(pager).toBeVisible();
  await pager.scrollIntoViewIfNeeded();
  const position = await pager.evaluate((e) => getComputedStyle(e).position);
  expect(['sticky', 'fixed']).not.toContain(position);
  const header = page.getByRole('banner');
  const top = async () => (await pager.boundingBox())!.y;
  const headerTop = (await header.boundingBox())!.y;
  await page.evaluate(() => window.scrollTo(0, 0));
  const before = await top();
  await page.evaluate(() => window.scrollBy(0, 150));
  const scrolled = await page.evaluate(() => window.scrollY);
  expect(scrolled).toBeGreaterThan(0);
  expect(before - (await top())).toBe(scrolled);
  expect((await header.boundingBox())!.y).toBe(headerTop);
});

for (const size of [
  { width: 390, height: 844 },
  { width: 320, height: 800 },
]) {
  test(`Signed-in header on a phone at ${size.width}x${size.height} @audit`, async ({ page }) => {
    await page.setViewportSize(size);
    await stub(page, me('Sales Representative', ['sales']), [fakeFleet]);
    await page.goto('/');
    await expect(page.getByRole('heading', { level: 1, name: GREETING })).toBeVisible();
    const banner = page.getByRole('banner', { name: 'erp-lab' });
    await expect(banner.getByText('Sales Representative', { exact: true })).toBeVisible();
    const signOut = banner.getByRole('button', { name: 'Sign out', exact: true });
    await expect(signOut).toBeVisible();
    const measured = await expectTextContrast(page, 5);
    await expectNonTextContrast(page, 3);
    await expectNoA11yViolations(page, measured);
    await expectTargetSize(page, 24);
    await expectNoPageScroll(page);
    await expectNoClippedText(page);
    for (let i = 0; i < 20 && !(await signOut.evaluate((e) => e === document.activeElement)); i++)
      await page.keyboard.press('Tab');
    await expect(signOut).toBeFocused();
    const outline = await signOut.evaluate((e) => {
      const s = getComputedStyle(e);
      return { w: parseFloat(s.outlineWidth), style: s.outlineStyle };
    });
    expect(outline.w).toBeGreaterThan(0);
    expect(outline.style).not.toBe('none');
  });
}

test('Language set (regression guard, green on arrival) @audit', async ({ page }) => {
  await stub(page, fleetManager, []);
  await page.goto('/');
  await expect(page.locator('html')).toHaveAttribute('lang', 'en');
});

test('Forced colours @forced', async ({ page }) => {
  await stub(page, fleetManager, [fakeFleet]);
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1, name: GREETING })).toBeVisible();
  const signOut = page.getByRole('button', { name: 'Sign out' });
  const border = await signOut.evaluate((e) => {
    const s = getComputedStyle(e);
    return { w: parseFloat(s.borderTopWidth), style: s.borderTopStyle };
  });
  expect(border.w).toBeGreaterThanOrEqual(1);
  expect(border.style).not.toBe('none');
  await signOut.focus();
  const outline = await signOut.evaluate((e) => {
    const s = getComputedStyle(e);
    return { w: parseFloat(s.outlineWidth), style: s.outlineStyle };
  });
  expect(outline.w).toBeGreaterThan(0);
  expect(outline.style).not.toBe('none');
});
