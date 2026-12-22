// Contract: same setup as customers.spec.ts (shell with intercepted remotes.json, standalone on 3002, stubbed APIs).
// Labels and roles match test/apply.test.tsx and test/applications.test.tsx (see their header comments).
import { pick } from '@erp/ui/e2e';
import { expect, test, type Page } from '@playwright/test';

const olena = {
  id: '11111111-1111-4111-8111-111111111111',
  kind: 'PERSON',
  firstName: 'Olena',
  lastName: 'Koval',
  dateOfBirth: '1990-04-12',
  email: 'olena@example.com',
  registeredAt: '2026-01-10T09:00:00Z',
  version: 0,
};
const car = {
  id: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
  vin: 'WVWZZZ1KZAW000001',
  make: 'Volkswagen',
  model: 'Golf',
  listPrice: '24000.00',
  status: 'IN_STOCK',
};
const inReview = {
  id: '33333333-3333-4333-8333-333333333333',
  customerId: olena.id,
  vehicle: car,
  status: 'IN_REVIEW',
  score: 55,
  submittedAt: '2026-03-02T10:00:00Z',
  version: 0,
  termMonths: 48,
  downPayment: '4800.00',
  monthlyIncome: '5200.00',
  monthlyObligations: '310.00',
  paymentEstimate: '400.00',
  reasons: [
    'Monthly burden 13.65% is within the 35% limit',
    'Down payment is below 10% of the list price',
  ],
  decision: null,
};
const approved = {
  ...inReview,
  id: '44444444-4444-4444-8444-444444444444',
  status: 'APPROVED',
  score: 94,
  decision: { reason: 'Stable employment', decidedBy: 'credit', decidedAt: '2026-03-03T11:30:00Z' },
  version: 1,
};

const users = {
  sales: { username: 'sales', name: 'Sales Rep', roles: ['sales'] },
  'credit-officer': { username: 'credit', name: 'Credit Officer', roles: ['credit-officer'] },
};
type Role = keyof typeof users;
const paged = (items: unknown[]) => ({ items, page: 0, size: 20, total: items.length });
const problem = (status: number) => ({
  status,
  contentType: 'application/problem+json',
  json: { status },
});

function readApplication(url: URL, current: Record<string, unknown>) {
  if (url.pathname === '/api/applications') {
    const s = url.searchParams.get('status');
    return { json: paged(s === 'APPROVED' ? [approved] : [inReview, approved]) };
  }
  if (url.pathname.endsWith(inReview.id)) return { json: current };
  if (url.pathname.endsWith(approved.id)) return { json: approved };
  return problem(404);
}

type Opts = { cars?: unknown[]; submit?: number; decide?: number };

async function fixtures(page: Page, role: Role = 'sales', o: Opts = {}) {
  let current: Record<string, unknown> = inReview;
  await page.route('**/api/me', (r) => r.fulfill({ json: users[role] }));
  await page.route('**/remotes.json', (r) =>
    r.fulfill({
      json: [
        {
          name: 'customers',
          url: 'http://localhost:3002/mf-manifest.json',
          route: '/customers',
          label: 'Customers',
        },
      ],
    }),
  );
  await page.route('**/api/fleet/vehicles**', (r) => r.fulfill({ json: paged(o.cars ?? [car]) }));
  await page.route('**/api/customers/*', (r) => r.fulfill({ json: olena }));
  await page.route('**/api/applications**', (r) => {
    const url = new URL(r.request().url());
    if (r.request().method() === 'POST') {
      if (!url.pathname.endsWith('/decision')) {
        return r.fulfill(o.submit ? problem(o.submit) : { status: 201, json: inReview });
      }
      current = approved;
      return o.decide === 409 ? r.fulfill(problem(409)) : r.fulfill({ json: approved });
    }
    return r.fulfill(readApplication(url, current));
  });
}

async function fillForm(page: Page, down = '4800.00', term = '48') {
  await pick(page.getByRole('combobox', { name: 'Vehicle' }), new RegExp(car.vin));
  await page.getByLabel('Term (months)').fill(term);
  await page.getByLabel('Down payment').fill(down);
  await page.getByLabel('Monthly income').fill('5200.00');
  await page.getByLabel('Monthly obligations').fill('310.00');
}

const origins = [
  ['inside the shell', 'http://localhost:3000'],
  ['standalone', 'http://localhost:3002'],
] as const;

for (const [where, origin] of origins) {
  test.describe(where, () => {
    const apply = `${origin}/customers/${olena.id}/apply`;
    const detail = `${origin}/customers/applications/${inReview.id}`;

    test('Submit and see the decision', async ({ page }) => {
      await fixtures(page);
      await page.goto(apply);
      await fillForm(page);
      await page.getByRole('button', { name: 'Submit application' }).click();
      await expect(page).toHaveURL(detail);
      await expect(page.getByText('In review').first()).toBeVisible();
      await expect(page.getByText(/Monthly burden 13\.65%/)).toBeVisible();
    });

    test('Estimate while typing', async ({ page }) => {
      await fixtures(page);
      await page.goto(apply);
      await fillForm(page);
      const estimate = page.getByRole('status', { name: 'Monthly estimate' });
      await expect(estimate).toContainText('400.00');
      await page.getByLabel('Term (months)').fill('72');
      await expect(estimate).toHaveCount(0);
    });

    test('No vehicle in stock', async ({ page }) => {
      await fixtures(page, 'sales', { cars: [] });
      await page.goto(apply);
      await expect(page.getByText(/no vehicle is available/i)).toBeVisible();
      await expect(page.getByRole('button', { name: 'Submit application' })).toBeDisabled();
    });

    test('Vehicle taken meanwhile', async ({ page }) => {
      await fixtures(page, 'sales', { submit: 409 });
      await page.goto(apply);
      await fillForm(page);
      await page.getByRole('button', { name: 'Submit application' }).click();
      await expect(page.getByRole('alert')).toContainText('This vehicle is no longer in stock');
      await expect(page.getByLabel('Down payment')).toHaveValue('4800.00');
    });

    test('Review queue for a credit officer', async ({ page }) => {
      await fixtures(page, 'credit-officer');
      await page.goto(`${origin}/customers/applications`);
      await expect(page.getByRole('combobox', { name: 'Status' })).toHaveText('In review');
      await pick(page.getByRole('combobox', { name: 'Status' }), 'Approved');
      const rows = page.getByRole('table', { name: 'Applications' }).getByRole('row');
      await expect(rows).toHaveCount(2);
      await expect(rows.nth(1)).toContainText('Approved');
    });

    test('Credit officer approves', async ({ page }) => {
      await fixtures(page, 'credit-officer');
      await page.goto(detail);
      await expect(page.getByRole('link', { name: 'Olena Koval' })).toBeVisible();
      await page.getByRole('button', { name: 'Decide', exact: true }).click();
      const dialog = page.getByRole('dialog', { name: 'Decide application' });
      await expect(dialog.getByRole('textbox', { name: 'Reason' })).toBeFocused();
      await dialog.getByRole('textbox', { name: 'Reason' }).fill('Stable employment');
      await dialog.getByRole('button', { name: 'Approve', exact: true }).click();
      await expect(dialog).toBeHidden();
      await expect(page.getByRole('heading', { level: 1 })).toBeFocused();
      await expect(page.getByText('Approved').first()).toBeVisible();
      await expect(page.getByText('Stable employment')).toBeVisible();
      await expect(page.getByText('credit', { exact: true })).toBeVisible();
      await expect(page.locator('time[datetime="2026-03-03T11:30:00Z"]')).toBeVisible();
    });

    test('Others cannot decide', async ({ page }) => {
      await fixtures(page, 'sales');
      await page.goto(detail);
      await expect(page.getByRole('link', { name: 'Olena Koval' })).toBeVisible();
      await expect(page.getByRole('button', { name: /decide|approve|reject/i })).toHaveCount(0);
    });

    test('Decided meanwhile', async ({ page }) => {
      await fixtures(page, 'credit-officer', { decide: 409 });
      await page.goto(detail);
      await page.getByRole('button', { name: 'Decide', exact: true }).click();
      const dialog = page.getByRole('dialog', { name: 'Decide application' });
      await dialog.getByRole('textbox', { name: 'Reason' }).fill('Fine');
      await dialog.getByRole('button', { name: 'Approve', exact: true }).click();
      // the reload shows the application decided, so the dialog closes and the page says so
      await expect(dialog).toBeHidden();
      await expect(page.getByRole('alert').filter({ hasText: /./ })).toHaveText(
        /changed by someone else/i,
      );
      await expect(page.getByRole('button', { name: 'Decide', exact: true })).toHaveCount(0);
    });

    test('Unknown application', async ({ page }) => {
      await fixtures(page);
      await page.goto(`${origin}/customers/applications/99999999-9999-4999-8999-999999999999`);
      await expect(page.getByText(/application not found/i)).toBeVisible();
      await page.getByRole('link', { name: 'Back to applications' }).click();
      await expect(page).toHaveURL(`${origin}/customers/applications`);
    });
  });
}
