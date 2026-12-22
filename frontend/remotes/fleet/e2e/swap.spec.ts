// Specs `fleet-ui` ("Swap a vehicle from the detail"), `accessibility` and ADR 0019, design D10, through the shell on
// 3000 with the real Fleet remote on 3001; /api/me, remotes.json and /api/fleet are stubbed. Tests are named after
// their scenario. Stubs come from frontend/fixtures/vehicle-returning.json (leased, list price overridden to
// 24000.00), vehicle-in-stock-list.json and vehicle-swap.json. Assumed texts and shapes are the ones in
// test/swap.test.tsx. The dialog is opened with "Swap vehicle", then "Continue", "Back" / "Confirm".
import { pick } from '@erp/ui/e2e';
import { readFileSync } from 'node:fs';
import type { Page } from '@playwright/test';
import { expect, test } from '@erp/a11y-testing';

const read = (path: string) => JSON.parse(readFileSync(new URL(path, import.meta.url), 'utf8'));
const returning = read('../../../fixtures/vehicle-returning.json');
const stock = read('../../../fixtures/vehicle-in-stock-list.json').items as Car[];
const swap = read('../../../fixtures/vehicle-swap.json');
type Car = { id: string; vin: string; listPrice: string } & Record<string, unknown>;
const leased = {
  ...returning,
  listPrice: '24000.00',
  leaseListPrice: '24000.00',
  mileageKm: 12,
  version: 5,
  returnId: undefined,
};
const afterSwap = {
  ...leased,
  status: 'IN_SERVICE',
  mileageKm: 7512,
  version: 6,
  contractId: null,
  leaseStartDate: null,
};
const replacement = stock.find((v) => v.id === swap.newVehicleId)!;
const url = `/fleet/${leased.id}`;
const NOW = new Date('2027-05-10T10:00:00Z');
const confirmText = (vin: string, to = 'In service') =>
  `Swap the vehicle? The contract continues with ${vin}. The old vehicle goes to ${to}, and excess km and damages are billed on a separate invoice. This cannot be undone.`;

const cents = (v: string | null) => {
  if (v === null) return null;
  const [i = '0', f = ''] = v.split('.');
  return Number(i) * 100 + Number(f.padEnd(2, '0'));
};
const car = (n: number, listPrice: string): Car => ({
  ...stock[0]!,
  id: `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`,
  vin: `WVWZZZ1JZXW${String(n).padStart(6, '0')}`,
  listPrice,
});

type Opts = {
  vehicle?: object;
  cars?: Car[];
  role?: 'fleet-manager' | 'sales';
  post?: { status: number; json: object };
};

async function stubs(page: Page, o: Opts = {}) {
  const seen = { posts: [] as unknown[], lists: [] as URL[], reads: 0, done: false };
  const cars = o.cars ?? stock;
  const role = o.role ?? 'fleet-manager';
  await page.clock.setFixedTime(NOW);
  await page.route('**/api/me', (r) =>
    r.fulfill({
      json: { username: role === 'sales' ? 'sales' : 'fleet', name: 'User', roles: [role] },
    }),
  );
  await page.route('**/remotes.json', (r) =>
    r.fulfill({
      json: [
        {
          name: 'fleet',
          url: 'http://localhost:3001/mf-manifest.json',
          route: '/fleet',
          label: 'Fleet',
        },
      ],
    }),
  );
  await page.route('**/api/fleet/**', (r) => {
    const req = r.request();
    const u = new URL(req.url());
    if (req.method() === 'POST') {
      seen.posts.push(req.postDataJSON());
      const p = o.post ?? { status: 201, json: swap };
      if (p.status === 201) seen.done = true;
      return r.fulfill({
        status: p.status,
        contentType: p.status === 201 ? 'application/json' : 'application/problem+json',
        json: p.json,
      });
    }
    if (u.pathname.includes('/swaps/')) return r.fulfill({ json: swap });
    if (u.pathname === '/api/fleet/vehicles') {
      seen.lists.push(u);
      const min = cents(u.searchParams.get('minListPrice'));
      const max = cents(u.searchParams.get('maxListPrice'));
      const size = Number(u.searchParams.get('size') ?? 20);
      const n = Number(u.searchParams.get('page') ?? 0);
      const band = cars.filter(
        (c) =>
          (min === null || cents(c.listPrice)! >= min) &&
          (max === null || cents(c.listPrice)! <= max),
      );
      return r.fulfill({
        json: { items: band.slice(n * size, (n + 1) * size), page: n, size, total: band.length },
      });
    }
    seen.reads++;
    return r.fulfill({ json: seen.done ? afterSwap : (o.vehicle ?? leased) });
  });
  return seen;
}

const h1 = (page: Page) => page.getByRole('heading', { level: 1 });
const dialog = (page: Page) => page.getByRole('dialog', { name: 'Swap vehicle' });
const opener = (page: Page) => page.getByRole('button', { name: 'Swap vehicle', exact: true });
const inDialog = (page: Page, name: string) =>
  page.getByRole('dialog').getByRole('button', { name, exact: true });
// the options exist only while the list is open
const openList = (page: Page) => choice(page).click();
const choice = (page: Page) => page.getByRole('combobox', { name: 'Replacement vehicle' });

async function openSwap(page: Page) {
  await page.goto(url);
  await expect(h1(page)).toContainText('Volkswagen Golf'); // the remote's heading, not the shell fallback
  await opener(page).click();
  await expect(dialog(page)).toBeVisible();
  await expect(choice(page)).toBeVisible();
}

async function fill(page: Page, damage = true) {
  await pick(choice(page), new RegExp(replacement.vin));
  await page.getByRole('textbox', { name: 'Odometer (km)' }).fill('7512');
  if (damage) {
    await page.getByRole('button', { name: 'Add damage' }).click();
    await page.getByRole('textbox', { name: 'Damage 1 description' }).fill('Dented door');
    await page.getByRole('textbox', { name: 'Damage 1 amount (EUR)' }).fill('420.00');
  }
}

// Two calm frames in a row at the expected viewport width, with the dialog box unchanged (the sheet animation and a
// resize both move it). A synchronous predicate polled on every frame.
async function settle(page: Page, width: number) {
  await page.waitForFunction(
    (w) => {
      const s = ((window as unknown as { __calm?: { key: string; n: number } }).__calm ??= {
        key: '',
        n: 0,
      });
      const d = document.querySelector('dialog[open]');
      const r = d?.getBoundingClientRect();
      const key = `${window.innerWidth}|${r ? [r.x, r.y, r.width, r.height].join(',') : ''}`;
      s.n = window.innerWidth === w && r && key === s.key ? s.n + 1 : 0;
      s.key = key;
      return s.n >= 2;
    },
    width,
    { polling: 'raf' },
  );
}

test('Swap a vehicle', async ({ page }) => {
  const seen = await stubs(page);
  await openSwap(page);
  await expect(page.getByRole('dialog').getByRole('heading', { level: 2 })).toHaveText(
    'Swap vehicle',
  );
  await fill(page);
  await inDialog(page, 'Continue').click();
  await expect(dialog(page)).toContainText(confirmText(replacement.vin));
  await expect(page.getByRole('dialog').getByRole('button', { name: 'Swap vehicle' })).toHaveCount(
    0,
  );
  expect(seen.posts).toHaveLength(0);
  await inDialog(page, 'Confirm').click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(
    page.getByText(`Vehicle swapped. The contract now uses ${replacement.vin}.`),
  ).toBeVisible();
  await expect(page.locator(`a[href="/fleet/${replacement.id}"]`).first()).toBeVisible();
  expect(seen.posts).toHaveLength(1);
  expect(seen.posts[0]).toMatchObject({
    version: 5,
    replacementVehicleId: replacement.id,
    odometerKm: 7512,
  });
  for (const fact of ['2027-05-10', '7,512 km', '7,500 km', '420.00'])
    await expect(page.getByText(fact).first()).toBeVisible();
  await expect(opener(page)).toHaveCount(0);
});

test('Only cars in the band are offered', async ({ page }) => {
  const cars = [car(1, '21600.00'), car(2, '26400.00'), car(3, '21599.99'), car(4, '26400.01')];
  const seen = await stubs(page, { cars });
  await openSwap(page);
  await openList(page);
  await expect(page.getByRole('option', { name: new RegExp(cars[0]!.vin) })).toHaveCount(1);
  await expect(page.getByRole('option', { name: / · / })).toHaveCount(2);
  expect(seen.lists[0]!.searchParams.get('minListPrice')).toBe('21600.00');
  expect(seen.lists[0]!.searchParams.get('maxListPrice')).toBe('26400.00');
});

test('Band of a price with cents', async ({ page }) => {
  const seen = await stubs(page, {
    vehicle: { ...leased, listPrice: '24000.05', leaseListPrice: '24000.05' },
    cars: [car(1, '21600.05'), car(2, '26400.05'), car(3, '21600.04'), car(4, '26400.06')],
  });
  await openSwap(page);
  await expect(dialog(page)).toContainText(
    'Price band: 21600.05 to 26400.05 EUR, from the leased price 24000.05',
  );
  await openList(page);
  await expect(page.getByRole('option', { name: / · / })).toHaveCount(2);
  expect(seen.lists[0]!.searchParams.get('minListPrice')).toBe('21600.05');
  expect(seen.lists[0]!.searchParams.get('maxListPrice')).toBe('26400.05');
});

test('Band after an earlier swap', async ({ page }) => {
  const seen = await stubs(page, {
    vehicle: { ...leased, listPrice: '26400.00', leaseListPrice: '24000.00' },
    cars: [car(1, '21600.00'), car(2, '26400.00'), car(3, '26400.01')],
  });
  await openSwap(page);
  await expect(dialog(page)).toContainText(
    'Price band: 21600.00 to 26400.00 EUR, from the leased price 24000.00',
  );
  await openList(page);
  await expect(page.getByRole('option', { name: / · / })).toHaveCount(2);
  expect(seen.lists[0]!.searchParams.get('minListPrice')).toBe('21600.00');
  expect(seen.lists[0]!.searchParams.get('maxListPrice')).toBe('26400.00');
});

test('Lease list price missing', async ({ page }) => {
  const noPrice = { ...leased, leaseListPrice: undefined };
  const seen = await stubs(page, { vehicle: noPrice });
  await page.goto(url);
  await expect(h1(page)).toContainText('Volkswagen Golf');
  await opener(page).click();
  await expect(dialog(page)).toContainText('The replacement vehicles could not be loaded.');
  expect(seen.lists).toHaveLength(0);
  const next = inDialog(page, 'Continue');
  if (await next.isEnabled()) await next.click();
  await expect(page.getByText(/swap the vehicle\?/i)).toHaveCount(0);
  await expect(
    dialog(page)
      .getByRole('alert')
      .filter({ hasText: 'The replacement vehicles could not be loaded.' }),
  ).toBeVisible();
  expect(seen.posts).toHaveLength(0);
});

test('More than one page in the band', async ({ page }) => {
  const cars = Array.from({ length: 150 }, (_, i) => car(i + 1, '24000.00'));
  const seen = await stubs(page, { cars });
  await openSwap(page);
  await openList(page);
  await expect(page.getByRole('option', { name: / · / })).toHaveCount(150);
  expect(seen.lists.map((u) => u.searchParams.get('page') ?? '0')).toEqual(
    expect.arrayContaining(['0', '1']),
  );
});

test('Nothing to swap to', async ({ page }) => {
  const seen = await stubs(page, { cars: [] });
  await page.goto(url);
  await expect(h1(page)).toContainText('Volkswagen Golf');
  await opener(page).click();
  await expect(dialog(page)).toContainText('No vehicle in stock between 21600.00 and 26400.00');
  const next = inDialog(page, 'Continue');
  if (await next.isEnabled()) await next.click();
  await expect(page.getByText(/swap the vehicle\?/i)).toHaveCount(0);
  expect(seen.posts).toHaveLength(0);
});

test('Confirmation text without damages says In stock', async ({ page }) => {
  await stubs(page);
  await openSwap(page);
  await fill(page, false);
  await inDialog(page, 'Continue').click();
  await expect(dialog(page)).toContainText(confirmText(replacement.vin, 'In stock'));
});

for (const [how, back] of [
  ['Back', (page: Page) => inDialog(page, 'Back').click()],
  ['Escape', (page: Page) => page.keyboard.press('Escape')],
] as const) {
  test(`Cancel keeps the input: ${how}`, async ({ page }) => {
    const seen = await stubs(page);
    await openSwap(page);
    await fill(page);
    await inDialog(page, 'Continue').click();
    await expect(dialog(page)).toContainText('This cannot be undone');
    await back(page);
    await expect(dialog(page)).toBeVisible();
    await expect(choice(page)).toContainText(replacement.vin);
    await expect(page.getByRole('textbox', { name: 'Odometer (km)' })).toHaveValue('7512');
    await expect(page.getByRole('textbox', { name: 'Damage 1 amount (EUR)' })).toHaveValue(
      '420.00',
    );
    await expect(inDialog(page, 'Continue')).toBeFocused();
    expect(seen.posts).toHaveLength(0);
  });
}

test('Server rejects the swap: 422 on the replacement', async ({ page }) => {
  await stubs(page, {
    post: {
      status: 422,
      json: {
        status: 422,
        errors: [{ field: 'replacementVehicleId', message: 'Outside the band' }],
      },
    },
  });
  await openSwap(page);
  await fill(page);
  await inDialog(page, 'Continue').click();
  await inDialog(page, 'Confirm').click();
  await expect(choice(page)).toHaveAttribute('aria-invalid', 'true');
  await expect(choice(page)).toHaveAccessibleDescription(/outside the band/i);
  await expect(choice(page)).toBeFocused();
  await expect(dialog(page)).toBeVisible();
});

test('Server rejects the swap: 422 on the odometer', async ({ page }) => {
  await stubs(page, {
    post: {
      status: 422,
      json: {
        status: 422,
        errors: [{ field: 'odometerKm', message: 'Below the recorded mileage' }],
      },
    },
  });
  await openSwap(page);
  await fill(page);
  await inDialog(page, 'Continue').click();
  await inDialog(page, 'Confirm').click();
  const f = page.getByRole('textbox', { name: 'Odometer (km)' });
  await expect(f).toHaveAttribute('aria-invalid', 'true');
  await expect(f).toHaveAccessibleDescription(/below/i);
  await expect(f).toBeFocused();
});

test('Server rejects the swap: 400 on a damage field', async ({ page }) => {
  await stubs(page, {
    post: {
      status: 400,
      json: {
        status: 400,
        errors: [{ field: 'damages[0].amount', message: 'Amount must be at most 20000.00' }],
      },
    },
  });
  await openSwap(page);
  await fill(page);
  await inDialog(page, 'Continue').click();
  await inDialog(page, 'Confirm').click();
  const f = page.getByRole('textbox', { name: 'Damage 1 amount (EUR)' });
  await expect(f).toHaveAttribute('aria-invalid', 'true');
  await expect(f).toBeFocused();
});

test('Server rejects the swap: 409 reloads', async ({ page }) => {
  const seen = await stubs(page, { post: { status: 409, json: { status: 409 } } });
  await openSwap(page);
  await fill(page);
  await inDialog(page, 'Continue').click();
  const lists = seen.lists.length;
  const reads = seen.reads;
  await inDialog(page, 'Confirm').click();
  await expect(page.getByRole('dialog').getByRole('alert')).toContainText(/changed meanwhile/i);
  await expect.poll(() => seen.lists.length).toBeGreaterThan(lists);
  await expect.poll(() => seen.reads).toBeGreaterThan(reads);
  await expect(page.getByRole('textbox', { name: 'Odometer (km)' })).toHaveValue('7512');
});

test('Lease not started', async ({ page }) => {
  await stubs(page);
  await page.clock.setFixedTime(new Date('2026-12-31T22:30:00Z'));
  await page.goto(url);
  await expect(page.getByText('A return is possible from 2027-01-01')).toBeVisible();
  await expect(opener(page)).toHaveCount(0);
});

test('On the start date in Berlin', async ({ page }) => {
  await stubs(page);
  await page.clock.setFixedTime(new Date('2026-12-31T23:30:00Z'));
  await page.goto(url);
  await expect(opener(page)).toBeVisible();
});

test('Read-only users and open returns', async ({ page }) => {
  await stubs(page, { role: 'sales' });
  await page.goto(url);
  await expect(page.getByText(leased.vin)).toBeVisible();
  await expect(opener(page)).toHaveCount(0);
});

test('Open returns offer no swap', async ({ page }) => {
  await stubs(page, { vehicle: returning });
  await page.route('**/api/fleet/returns/*', (r) =>
    r.fulfill({ json: read('../../../fixtures/vehicle-return.json') }),
  );
  await page.goto(url);
  await expect(page.getByText(/Return recorded\. Waiting/)).toBeVisible();
  await expect(opener(page)).toHaveCount(0);
});

for (const width of [1280, 320]) {
  test(`The swap dialog fits at ${width} px`, async ({ page }) => {
    await stubs(page);
    await page.setViewportSize({ width, height: 800 });
    await openSwap(page);
    await fill(page);
    await settle(page, width);
    const box = (await dialog(page).boundingBox())!;
    const probe = await page.evaluate(() => {
      // The width a fixed, inset-0 box gets (a reserved scrollbar gutter is not part of it).
      const p = document.createElement('div');
      p.style.cssText = 'position:fixed;inset:0;visibility:hidden';
      document.body.append(p);
      const r = p.getBoundingClientRect();
      p.remove();
      return { left: r.left, width: r.width };
    });
    expect(box.x).toBeGreaterThanOrEqual(0);
    expect(box.x + box.width).toBeLessThanOrEqual(probe.left + probe.width + 0.5);
    expect(box.y + box.height).toBeLessThanOrEqual(800);
    if (width === 1280) expect(box.width).toBeLessThanOrEqual(576.5);
    await expect(inDialog(page, 'Continue')).toBeInViewport({ ratio: 1 });
  });
}
