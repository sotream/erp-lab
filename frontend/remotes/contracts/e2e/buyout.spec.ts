// Contract: `contracts-ui` "Buy out from the detail", "Follow a buyout on the detail", the changed list filter and
// the bought-out closed view, through the shell on 3000 with the real Contracts remote on 3003; /api/me, remotes.json
// and /api/contracts are stubbed from `frontend/fixtures/contract-buying-out.json` / `contract-bought-out.json`.
// Tests are named after their scenario; texts and roles are the ones of test/buyout.test.tsx. The browser clock is
// installed (not only fixed) so the one-second poll can be driven with `page.clock.runFor`.
import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';

type Json = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any -- stub bodies
const read = (name: string) =>
  JSON.parse(readFileSync(new URL(`../../../fixtures/${name}`, import.meta.url), 'utf8')) as Json;
const buying = read('contract-buying-out.json');
const bought = read('contract-bought-out.json');
const rest = { ...bought, buyout: undefined, closedAt: undefined, finalInvoiceId: undefined };
const signed: Json = { ...rest, status: 'SIGNED', version: 3 };
const returning: Json = {
  ...rest,
  status: 'RETURNING',
  version: 5,
  returnId: '9a4e7c25-1d6b-4f38-b0a9-5e2c8d7f3b14',
  returnedAt: '2030-12-10T23:30:00Z',
};
const url = `/contracts/${buying.id}`;
const IN_WINDOW = new Date('2030-12-10T10:00:00Z');
const manifest = {
  name: 'contracts',
  url: 'http://localhost:3003/mf-manifest.json',
  route: '/contracts',
  label: 'Contracts',
};
const users = {
  sales: { username: 'sales', name: 'Sales Rep', roles: ['sales'] },
  accountant: { username: 'accountant', name: 'Accountant', roles: ['accountant'] },
  credit: { username: 'credit', name: 'Credit Officer', roles: ['credit-officer'] },
};

type Opts = {
  role?: keyof typeof users;
  now?: Date;
  // answers to GET of the detail, one per read, the last repeats
  reads: Json[];
  post?: { status: number; json: Json };
  list?: (status: string | null) => Json[];
};

async function stubs(page: Page, o: Opts) {
  const seen = { posts: [] as unknown[], reads: 0 };
  await page.clock.install({ time: o.now ?? IN_WINDOW });
  await page.route('**/api/me', (r) => r.fulfill({ json: users[o.role ?? 'sales'] }));
  await page.route('**/remotes.json', (r) => r.fulfill({ json: [manifest] }));
  await page.route('**/api/contracts**', (r) => {
    const req = r.request();
    const u = new URL(req.url());
    if (req.method() === 'POST') {
      seen.posts.push(req.postDataJSON());
      const p = o.post ?? { status: 202, json: buying };
      return r.fulfill({
        status: p.status,
        contentType: p.status < 300 ? 'application/json' : 'application/problem+json',
        json: p.json,
      });
    }
    if (u.pathname === `/api/contracts/${buying.id}`) {
      const body = o.reads[Math.min(seen.reads++, o.reads.length - 1)];
      return r.fulfill({ json: body });
    }
    const items = o.list ? o.list(u.searchParams.get('status')) : [];
    return r.fulfill({ json: { items, page: 0, size: 20, total: items.length } });
  });
  return seen;
}

const h1 = (page: Page) => page.getByRole('heading', { level: 1, name: 'Contract', exact: true });
const opener = (page: Page) => page.getByRole('button', { name: 'Buy out vehicle', exact: true });
const dialog = (page: Page) => page.getByRole('dialog', { name: 'Buy out vehicle' });
const inDialog = (page: Page, name: string) =>
  page.getByRole('dialog').getByRole('button', { name, exact: true });
const alertText = 'The buyout did not go through. Check the vehicle and try again.';

async function openDialog(page: Page, o: Opts) {
  const seen = await stubs(page, o);
  await page.goto(url);
  await expect(h1(page)).toBeVisible();
  await opener(page).click();
  await expect(dialog(page)).toBeVisible();
  return seen;
}

test('Window not open yet', async ({ page }) => {
  await stubs(page, { reads: [signed], now: new Date('2030-11-30T12:00:00Z') });
  await page.goto(url);
  await expect(page.getByText('A buyout is possible from 2030-12-01.')).toBeVisible();
  await expect(opener(page)).toHaveCount(0);
});

test('Buy out', async ({ page }) => {
  await openDialog(page, { reads: [signed] });
  const d = dialog(page);
  await expect(d.getByRole('heading', { level: 2, name: 'Buy out vehicle' })).toBeVisible();
  await expect(d).toContainText('Volkswagen');
  await expect(d).toContainText('Golf');
  await expect(d).toContainText(buying.vehicle.vin);
  await expect(d).toContainText(/Residual value\s*7200\.00/);
  await expect(d).toContainText(
    'Billing adds the principal of installments not yet issued and, after the contract end, rent per day. Unpaid invoices stay payable. The vehicle is sold and the contract closes. This cannot be undone.',
  );
  await expect(d.getByRole('textbox')).toHaveCount(0);
});

test('Confirm the buyout', async ({ page }) => {
  const seen = await openDialog(page, { reads: [signed, buying, buying, bought] });
  await inDialog(page, 'Confirm').click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  expect(seen.posts).toEqual([{ version: 3 }]);
  await expect(h1(page)).toBeFocused();
  await expect(page.getByText('Buying out', { exact: true }).first()).toBeVisible();
  await expect(
    page.getByText('Buyout requested on 2030-12-10. Waiting for Fleet and Billing.'),
  ).toBeVisible();
  await page.clock.runFor(5000);
  await expect(page.getByRole('status').filter({ hasText: 'Contract bought out' })).toHaveCount(1);
  await expect(page.getByText('Closed', { exact: true })).toBeVisible();
});

test('Keep the lease', async ({ page }) => {
  const seen = await openDialog(page, { reads: [signed] });
  await inDialog(page, 'Keep lease').click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await opener(page).click();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(0);
  expect(seen.posts).toEqual([]);
});

test('Conflict while still offered', async ({ page }) => {
  await openDialog(page, {
    reads: [signed, { ...signed, version: 4 }],
    post: { status: 409, json: { title: 'Problem', status: 409 } },
  });
  await inDialog(page, 'Confirm').click();
  await expect(page.getByRole('dialog').getByRole('alert')).toContainText(/changed/i);
  await expect(dialog(page)).toBeVisible();
});

test('Conflict after the action is gone', async ({ page }) => {
  await openDialog(page, {
    reads: [signed, buying],
    post: { status: 409, json: { title: 'Problem', status: 409 } },
  });
  await inDialog(page, 'Confirm').click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(page.getByRole('alert').filter({ hasText: /changed/i })).toHaveCount(1);
});

for (const role of ['accountant', 'credit'] as const)
  test(`Readers do not buy out: ${role}`, async ({ page }) => {
    await stubs(page, { reads: [signed] });
    await page.goto(url);
    await expect(opener(page)).toBeVisible(); // sales is offered it on the same contract
    await page.route('**/api/me', (r) => r.fulfill({ json: users[role] })); // later routes win
    await page.reload();
    await expect(page.getByText('Signed', { exact: true })).toBeVisible();
    await expect(opener(page)).toHaveCount(0);
  });

test('Rejected buyout', async ({ page }) => {
  await stubs(page, { reads: [buying, buying, signed] });
  await page.goto(url);
  await expect(opener(page)).toHaveCount(0);
  await page.clock.runFor(3000);
  await expect(page.getByRole('alert').filter({ hasText: alertText })).toHaveCount(1);
  await expect(opener(page)).toBeVisible();
});

test('Returned during the buyout', async ({ page }) => {
  await stubs(page, { reads: [buying, buying, returning] });
  await page.goto(url);
  await page.clock.runFor(3000);
  await expect(
    page
      .getByRole('alert')
      .filter({ hasText: 'The buyout did not go through: the vehicle was returned.' }),
  ).toHaveCount(1);
  await expect(
    page.getByText('Return registered on 2030-12-11. Waiting for the final invoice.'),
  ).toBeVisible();
});

test('Poll runs out', async ({ page }) => {
  await stubs(page, { reads: [buying] });
  await page.goto(url);
  await expect(page.getByText(/Waiting for Fleet and Billing/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Refresh' })).toHaveCount(0);
  await page.clock.runFor(31_000);
  await expect(page.getByRole('button', { name: 'Refresh' })).toBeVisible();
});

test('Bought-out contract', async ({ page }) => {
  await stubs(page, { reads: [bought], role: 'accountant' });
  await page.goto(url);
  await expect(page.getByText('Closed', { exact: true })).toBeVisible();
  await expect(page.getByText(/Bought out on 2030-12-10/)).toBeVisible();
  await expect(page.getByRole('link', { name: 'Buyout invoice' })).toHaveAttribute(
    'href',
    `/billing/invoices/${bought.finalInvoiceId}`,
  );
  await expect(page.getByRole('link', { name: 'Final invoice' })).toHaveCount(0);
  await expect(page.getByRole('table', { name: 'Schedule' }).getByRole('row')).toHaveCount(49);
});

test('Filter by Buying out', async ({ page }) => {
  const summary = { ...buying, status: 'BUYING_OUT' };
  await stubs(page, { reads: [buying], list: (s) => (s === 'BUYING_OUT' ? [summary] : []) });
  await page.goto('/contracts');
  const filter = page.getByRole('combobox', { name: 'Status' });
  await expect(filter.getByRole('option', { name: 'Buying out' })).toHaveCount(1);
  const request = page.waitForRequest((r) => r.url().includes('status=BUYING_OUT'));
  await filter.selectOption({ label: 'Buying out' });
  await request;
  await expect(
    page.getByRole('table', { name: 'Contracts' }).getByText('Buying out', { exact: true }),
  ).toBeVisible();
});
