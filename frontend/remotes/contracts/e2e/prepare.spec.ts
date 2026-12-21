// Contract: same setup as contracts.spec.ts (shell on 3000 with intercepted remotes.json, standalone on 3003, stubbed
// APIs). Labels and roles match test/prepare.test.tsx (see its header comment).
import { expect, test, type Page } from '@playwright/test';
import quote from '../../../fixtures/quote-worked-example.json' with { type: 'json' };

const vehicle = {
  id: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
  vin: 'WVWZZZ1KZAW000001',
  make: 'Volkswagen',
  model: 'Golf',
  listPrice: '24000.00',
};
const applicationId = '33333333-3333-4333-8333-333333333333';
const customerId = '11111111-1111-4111-8111-111111111111';
const draft = {
  id: '55555555-5555-4555-8555-555555555555',
  applicationId,
  customerId,
  customerName: 'Olena Koval',
  vehicle,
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
  schedule: quote.schedule,
};
const application = {
  id: applicationId,
  customerId,
  vehicle,
  status: 'APPROVED',
  termMonths: 48,
  downPayment: '4800.00',
  score: 94,
  version: 1,
};
const customer = {
  id: customerId,
  kind: 'PERSON',
  firstName: 'Olena',
  lastName: 'Koval',
  email: 'olena@example.com',
};
const users = {
  sales: { username: 'sales', name: 'Sales Rep', roles: ['sales'] },
  'credit-officer': { username: 'credit', name: 'Credit Officer', roles: ['credit-officer'] },
};
type Role = keyof typeof users;

async function fixtures(page: Page, role: Role = 'sales', submit: 201 | 409 | 422 = 201) {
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
  await page.route('**/api/applications/**', (r) => r.fulfill({ json: application }));
  await page.route('**/api/customers/**', (r) => r.fulfill({ json: customer }));
  await page.route('**/api/quotes', (r) => r.fulfill({ json: quote }));
  await page.route('**/api/contracts**', (r) => {
    const req = r.request();
    if (req.method() === 'POST') {
      if (submit === 409)
        return r.fulfill({
          status: 409,
          contentType: 'application/problem+json',
          json: { status: 409 },
        });
      if (submit === 422)
        return r.fulfill({
          status: 422,
          contentType: 'application/problem+json',
          json: {
            status: 422,
            errors: [{ field: 'startDate', message: 'Must not be in the past' }],
          },
        });
      return r.fulfill({ status: 201, json: draft });
    }
    return r.fulfill({ json: draft });
  });
}

async function fillForm(page: Page) {
  await expect(page.getByText('Olena Koval')).toBeVisible();
  await page.getByLabel(/residual percent/i).fill('30');
  await page.getByLabel(/km per year/i).fill('15000');
  await page.getByLabel(/start date/i).fill('2027-01-01');
}

const origins = [
  ['inside the shell', 'http://localhost:3000'],
  ['standalone', 'http://localhost:3003'],
] as const;

for (const [where, origin] of origins) {
  test.describe(where, () => {
    const url = `${origin}/contracts/new?applicationId=${applicationId}`;

    test('Prepare and open the draft', async ({ page }) => {
      await fixtures(page);
      await page.goto(url);
      await expect(page.getByText('Volkswagen Golf')).toBeVisible();
      await fillForm(page);
      await expect(page.getByText('Monthly payment').locator('..')).toContainText('316.67');
      await page.getByRole('button', { name: /^prepare contract/i }).click();
      await expect(page).toHaveURL(`${origin}/contracts/${draft.id}`);
      await expect(page.getByText('Draft', { exact: true })).toBeVisible();
    });

    test('Already has a contract', async ({ page }) => {
      await fixtures(page, 'sales', 409);
      await page.goto(url);
      await fillForm(page);
      await page.getByRole('button', { name: /^prepare contract/i }).click();
      await expect(page.getByRole('alert')).toContainText(
        /not approved or already has a contract/i,
      );
      await expect(page.getByLabel(/km per year/i)).toHaveValue('15000');
    });

    test('Start date in the past', async ({ page }) => {
      await fixtures(page, 'sales', 422);
      await page.goto(url);
      await fillForm(page);
      await page.getByLabel(/start date/i).fill('2020-01-01');
      await page.getByRole('button', { name: /^prepare contract/i }).click();
      const start = page.getByLabel(/start date/i);
      await expect(start).toHaveAccessibleDescription(/must not be in the past/i);
      await expect(start).toBeFocused();
      await expect(page.getByLabel(/residual percent/i)).toHaveValue('30');
    });

    test('Not allowed', async ({ page }) => {
      await fixtures(page, 'credit-officer');
      await page.goto(url);
      await expect(page.getByText(/not allowed to prepare contracts/i)).toBeVisible();
      await expect(page.getByLabel(/residual percent/i)).toHaveCount(0);
    });
  });
}
