// Contract: the shell serves the Contracts remote at /contracts/* (remotes.json intercepted to the dev remote on
// 3003; the shell manifest is not updated yet), and the remote also runs standalone on 3003. API calls go to
// /api/contracts and /api/quotes on the page's own origin and are intercepted here. Contract stubs are built from
// the shared quote fixture. Same labels/roles as the Vitest suites (see test/*.test.tsx headers).
import { pick } from '@erp/ui/e2e';
import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import quote from '../../../fixtures/quote-worked-example.json' with { type: 'json' };

const draft = {
  id: '55555555-5555-4555-8555-555555555555',
  applicationId: '33333333-3333-4333-8333-333333333333',
  customerId: '11111111-1111-4111-8111-111111111111',
  customerName: 'Olena Koval',
  vehicle: {
    id: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
    vin: 'WVWZZZ1KZAW000001',
    make: 'Volkswagen',
    model: 'Golf',
    listPrice: '24000.00',
  },
  termMonths: 48,
  downPayment: '4800.00',
  residualPercent: '30.00',
  residualValue: quote.residualValue,
  kmPerYear: 15000,
  annualRate: quote.annualRate,
  monthlyPayment: quote.monthlyPayment,
  totalPayments: quote.totalPayments,
  totalInterest: quote.totalInterest,
  startDate: '2027-01-01',
  status: 'DRAFT',
  cancellation: null,
  createdBy: 'sales',
  version: 0,
};
const summary = draft;
const cancelled = {
  ...draft,
  status: 'CANCELLED',
  version: 1,
  cancellation: {
    reason: 'Customer changed the car',
    cancelledBy: 'sales',
    cancelledAt: '2026-12-16T09:30:00Z',
  },
  schedule: quote.schedule,
};
const swapped = JSON.parse(
  readFileSync(new URL('../../../fixtures/contract-swapped.json', import.meta.url), 'utf8'),
);
const unknownId = '99999999-9999-4999-8999-999999999999';

const users = {
  sales: { username: 'sales', name: 'Sales Rep', roles: ['sales'] },
  'credit-officer': { username: 'credit', name: 'Credit Officer', roles: ['credit-officer'] },
};
type Role = keyof typeof users;

const paged = (items: unknown[]) => ({ items, page: 0, size: 20, total: items.length });
const problem = (status: number, extra: object = {}) => ({
  status,
  contentType: 'application/problem+json',
  json: { status, ...extra },
});

async function fixtures(page: Page, role: Role = 'sales') {
  let isCancelled = false;
  await page.route('**/api/me', (r) => r.fulfill({ json: users[role] }));
  await page.route('**/remotes.json', (r) =>
    r.fulfill({
      json: [
        {
          name: 'contracts',
          url: 'http://localhost:3003/mf-manifest.json',
          route: '/contracts',
          label: 'Contracts',
        },
      ],
    }),
  );
  await page.route('**/api/quotes', (r) => {
    const body = r.request().postDataJSON() as { residualPercent: unknown };
    if (Number(body.residualPercent) > 90)
      return r.fulfill(
        problem(422, { errors: [{ field: 'residualPercent', message: 'Must be at most 90' }] }),
      );
    return r.fulfill({ json: quote });
  });
  await page.route('**/api/contracts**', (r) => {
    const req = r.request();
    const path = new URL(req.url()).pathname;
    if (req.method() === 'POST' && path === `/api/contracts/${draft.id}/cancel`) {
      isCancelled = true;
      return r.fulfill({ json: cancelled });
    }
    if (path === `/api/contracts/${draft.id}`)
      return r.fulfill({ json: isCancelled ? cancelled : { ...draft, schedule: quote.schedule } });
    if (path === `/api/contracts/${unknownId}`) return r.fulfill(problem(404));
    return r.fulfill({
      json: paged([isCancelled ? { ...summary, status: 'CANCELLED' } : summary]),
    });
  });
}

const origins = [
  ['inside the shell', 'http://localhost:3000'],
  ['standalone', 'http://localhost:3003'],
] as const;

for (const [where, origin] of origins) {
  test.describe(where, () => {
    test('Quote the worked example', async ({ page }) => {
      await fixtures(page, 'credit-officer');
      await page.goto(`${origin}/contracts/calculator`);
      await page.getByLabel(/list price/i).fill('24000.00');
      await page.getByLabel(/down payment/i).fill('4800.00');
      await page.getByLabel(/term/i).fill('48');
      await page.getByLabel(/residual percent/i).fill('30');
      await page.getByLabel(/km per year/i).fill('15000');
      await page.getByRole('button', { name: /^calculate/i }).click();
      await expect(page.getByText('Monthly payment').locator('..')).toContainText('316.67');
      await expect(page.getByRole('table', { name: 'Schedule' }).getByRole('row')).toHaveCount(49);
    });

    test('Field errors', async ({ page }) => {
      await fixtures(page);
      await page.goto(`${origin}/contracts/calculator`);
      await page.getByLabel(/list price/i).fill('24000.00');
      await page.getByLabel(/down payment/i).fill('4800.00');
      await page.getByLabel(/term/i).fill('48');
      await page.getByLabel(/residual percent/i).fill('95');
      await page.getByLabel(/km per year/i).fill('15000');
      await page.getByRole('button', { name: /^calculate/i }).click();
      await expect(page.getByLabel(/residual percent/i)).toHaveAccessibleDescription(/at most 90/);
      await expect(page.getByLabel(/list price/i)).toHaveValue('24000.00');
      await expect(page.getByLabel(/down payment/i)).not.toHaveAccessibleDescription(/at most 90/);
    });

    test('List newest first', async ({ page }) => {
      await fixtures(page);
      await page.goto(`${origin}/contracts`);
      const row = page.getByRole('table', { name: 'Contracts' }).getByRole('row').nth(1);
      await expect(row).toContainText('Olena Koval');
      await expect(row).toContainText('Volkswagen Golf');
      await expect(row).toContainText('316.67');
      await expect(row).toContainText('Draft');
    });

    test('Schedule on the detail', async ({ page }) => {
      await fixtures(page, 'credit-officer');
      await page.goto(`${origin}/contracts/${draft.id}`);
      await expect(page.getByRole('table', { name: 'Schedule' }).getByRole('row')).toHaveCount(49);
      await expect(page.getByRole('button', { name: 'Cancel draft' })).toHaveCount(0);
    });

    test('Cancel a draft', async ({ page }) => {
      await fixtures(page);
      await page.goto(`${origin}/contracts/${draft.id}`);
      await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveCount(0);
      await page.getByRole('button', { name: 'Cancel draft', exact: true }).click();
      const dialog = page.getByRole('dialog', { name: 'Cancel draft' });
      await expect(dialog).toBeVisible();
      await page.getByRole('textbox', { name: 'Reason' }).fill('Customer changed the car');
      await dialog.getByRole('button', { name: 'Confirm', exact: true }).click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByText('Cancelled', { exact: true })).toBeVisible();
      await expect(page.getByText('Customer changed the car')).toBeVisible();
      await expect(page.getByText(/cancelled by sales/i)).toBeVisible();
    });

    test('Enter does not cancel', async ({ page }) => {
      await fixtures(page);
      const posts: string[] = [];
      page.on('request', (r) => r.method() === 'POST' && posts.push(r.url()));
      await page.goto(`${origin}/contracts/${draft.id}`);
      await page.getByRole('button', { name: 'Cancel draft', exact: true }).click();
      const reason = page.getByRole('textbox', { name: 'Reason' });
      await reason.fill('Customer changed the car');
      await reason.press('Enter');
      await page.waitForTimeout(300);
      expect(posts).toHaveLength(0);
      await expect(page.getByRole('dialog', { name: 'Cancel draft' })).toBeVisible();
    });

    test('Keep the contract', async ({ page }) => {
      await fixtures(page);
      const posts: string[] = [];
      page.on('request', (r) => r.method() === 'POST' && posts.push(r.url()));
      await page.goto(`${origin}/contracts/${draft.id}`);
      const opener = page.getByRole('button', { name: 'Cancel draft', exact: true });
      await opener.click();
      await page.getByRole('textbox', { name: 'Reason' }).fill('Customer changed the car');
      await page
        .getByRole('dialog', { name: 'Cancel draft' })
        .getByRole('button', { name: 'Keep contract', exact: true })
        .click();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(opener).toBeFocused();
      await opener.click();
      await page.getByRole('textbox', { name: 'Reason' }).fill('Customer changed the car');
      await page.keyboard.press('Escape');
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(opener).toBeFocused();
      expect(posts).toHaveLength(0);
    });

    test('Reason missing', async ({ page }) => {
      await fixtures(page);
      const posts: string[] = [];
      page.on('request', (r) => r.method() === 'POST' && posts.push(r.url()));
      await page.goto(`${origin}/contracts/${draft.id}`);
      await page.getByRole('button', { name: 'Cancel draft', exact: true }).click();
      await page.getByRole('textbox', { name: 'Reason' }).fill('   ');
      await page
        .getByRole('dialog', { name: 'Cancel draft' })
        .getByRole('button', { name: 'Confirm', exact: true })
        .click();
      const reason = page.getByRole('textbox', { name: 'Reason' });
      await expect(reason).toHaveAttribute('aria-invalid', 'true');
      await expect(reason).toHaveAccessibleDescription('Enter a reason');
      await expect(reason).toBeFocused();
      await expect(page.getByRole('dialog', { name: 'Cancel draft' })).toBeVisible();
      expect(posts).toHaveLength(0);
    });

    test('Unknown contract', async ({ page }) => {
      await fixtures(page);
      await page.goto(`${origin}/contracts/${unknownId}`);
      await expect(
        page.getByRole('heading', { level: 1, name: 'Contract not found' }),
      ).toBeVisible();
      await page.getByRole('link', { name: 'Back to contracts' }).click();
      await expect(page).toHaveURL(`${origin}/contracts`);
    });
  });
}

test('Sign a draft through the shell', async ({ page }) => {
  let signedYet = false;
  let polls = 0;
  await fixtures(page);
  await page.route('**/api/contracts/*/sign', (r) => {
    signedYet = true;
    return r.fulfill({ status: 202, json: { ...draft, status: 'SIGNING', version: 1 } });
  });
  await page.route(`**/api/contracts/${draft.id}`, (r) => {
    if (!signedYet) return r.fallback();
    polls++;
    return r.fulfill({
      json: {
        ...draft,
        status: polls < 2 ? 'SIGNING' : 'SIGNED',
        version: 2,
        schedule: quote.schedule,
      },
    });
  });
  await page.goto(`http://localhost:3000/contracts/${draft.id}`);
  await page.getByRole('button', { name: 'Sign contract' }).click();
  await expect(page.getByText('Signing', { exact: true })).toBeVisible();
  await expect(page.getByText('Signed', { exact: true })).toBeVisible({ timeout: 10_000 });
  await expect(page.getByRole('status').filter({ hasText: 'Contract signed' })).toHaveCount(1);
});

test.describe('Returning and closed contracts', () => {
  const finalInvoiceId = '8e4d1a7b-2f36-4c09-b5a8-3d7c9e1f0a52';
  const returning = {
    ...draft,
    status: 'RETURNING',
    version: 3,
    returnId: '9a4e7c25-1d6b-4f38-b0a9-5e2c8d7f3b14',
    returnedAt: '2027-08-14T22:30:00Z',
    schedule: quote.schedule,
  };
  const closed = {
    ...returning,
    status: 'CLOSED',
    version: 4,
    closedAt: '2027-08-15T14:20:05Z',
    finalInvoiceId,
  };

  test('Returning contract', async ({ page }) => {
    await fixtures(page);
    await page.route(`**/api/contracts/${draft.id}`, (r) => r.fulfill({ json: returning }));
    await page.goto(`http://localhost:3000/contracts/${draft.id}`);
    await expect(page.getByText('Returning', { exact: true })).toBeVisible();
    await expect(
      page.getByText('Return registered on 2027-08-15. Waiting for the final invoice.'),
    ).toBeVisible();
    await expect(page.getByRole('button', { name: 'Cancel contract' })).toHaveCount(0);
  });

  test('Closed contract', async ({ page }) => {
    await fixtures(page);
    await page.route(`**/api/contracts/${draft.id}`, (r) => r.fulfill({ json: closed }));
    await page.goto(`http://localhost:3000/contracts/${draft.id}`);
    await expect(page.getByText('Closed', { exact: true })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Final invoice' })).toHaveAttribute(
      'href',
      `/billing/invoices/${finalInvoiceId}`,
    );
    await expect(page.getByRole('table', { name: 'Schedule' }).getByRole('row')).toHaveCount(49);
  });

  test('Filter by the new statuses', async ({ page }) => {
    await fixtures(page);
    const asked: string[] = [];
    await page.route(/\/api\/contracts\?.*status=CLOSED/, (r) => {
      asked.push(r.request().url());
      return r.fulfill({ json: paged([{ ...summary, status: 'CLOSED' }]) });
    });
    await page.goto('http://localhost:3000/contracts');
    await pick(page.getByRole('combobox', { name: 'Status' }), 'Closed');
    const row = page.getByRole('table', { name: 'Contracts' }).getByRole('row').nth(1);
    await expect(row).toContainText('Closed');
    expect(asked.length).toBeGreaterThan(0);
  });
});

test.describe('Swap history on the contract detail', () => {
  test('Contract with one swap', async ({ page }) => {
    await fixtures(page);
    await page.route(`**/api/contracts/${swapped.id}`, (r) => r.fulfill({ json: swapped }));
    await page.goto(`http://localhost:3000/contracts/${swapped.id}`);
    await expect(page.getByRole('heading', { level: 1, name: 'Contract' })).toBeVisible();
    await expect(page.getByText('Leased at list price', { exact: true })).toBeVisible();
    await expect(page.getByText(swapped.vehicle.vin).first()).toBeVisible();
    const rows = page.getByRole('table', { name: 'Vehicle swaps' }).getByRole('row');
    await expect(rows).toHaveCount(2);
    const cells = rows.nth(1).getByRole('cell');
    await expect(cells).toHaveText([
      '2027-05-10',
      swapped.swaps[0].oldVehicle.vin,
      swapped.swaps[0].newVehicle.vin,
      '7,512',
      '300',
    ]);
  });

  test('Contract without swaps', async ({ page }) => {
    await fixtures(page);
    await page.route(`**/api/contracts/${swapped.id}`, (r) =>
      r.fulfill({ json: { ...swapped, swaps: [] } }),
    );
    await page.goto(`http://localhost:3000/contracts/${swapped.id}`);
    await expect(page.getByRole('heading', { level: 1, name: 'Contract' })).toBeVisible();
    await expect(page.getByRole('table', { name: 'Vehicle swaps' })).toHaveCount(0);
  });
});
