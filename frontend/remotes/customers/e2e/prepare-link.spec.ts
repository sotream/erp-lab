// Contract: same setup as applications.spec.ts (shell on 3000, standalone on 3002, stubbed APIs). The link is a plain
// anchor, so only its href is asserted (standalone has no contracts remote to follow it to).
import { expect, test, type Page } from '@playwright/test';

const customerId = '11111111-1111-4111-8111-111111111111';
const olena = {
  id: customerId,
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
const base = {
  customerId,
  vehicle: car,
  score: 94,
  submittedAt: '2026-03-02T10:00:00Z',
  version: 1,
  termMonths: 48,
  downPayment: '4800.00',
  monthlyIncome: '5200.00',
  monthlyObligations: '310.00',
  paymentEstimate: '400.00',
  reasons: ['Monthly burden 13.65% is within the 35% limit'],
};
const approved = {
  ...base,
  id: '44444444-4444-4444-8444-444444444444',
  status: 'APPROVED',
  decision: { reason: 'Stable employment', decidedBy: 'credit', decidedAt: '2026-03-03T11:30:00Z' },
};
const inReview = {
  ...base,
  id: '33333333-3333-4333-8333-333333333333',
  status: 'IN_REVIEW',
  decision: null,
};
const users = {
  sales: { username: 'sales', name: 'Sales Rep', roles: ['sales'] },
  admin: { username: 'admin', name: 'Admin', roles: ['admin'] },
  'credit-officer': { username: 'credit', name: 'Credit Officer', roles: ['credit-officer'] },
};

async function fixtures(page: Page, role: keyof typeof users) {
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
  await page.route('**/api/customers/*', (r) => r.fulfill({ json: olena }));
  await page.route('**/api/applications/*', (r) =>
    r.fulfill({ json: r.request().url().endsWith(approved.id) ? approved : inReview }),
  );
}

const origins = [
  ['inside the shell', 'http://localhost:3000'],
  ['standalone', 'http://localhost:3002'],
] as const;

for (const [where, origin] of origins) {
  test.describe(where, () => {
    for (const role of ['sales', 'admin'] as const)
      test(`Link on an approved application for ${role}`, async ({ page }) => {
        await fixtures(page, role);
        await page.goto(`${origin}/customers/applications/${approved.id}`);
        await expect(page.getByRole('link', { name: 'Prepare contract' })).toHaveAttribute(
          'href',
          `/contracts/new?applicationId=${approved.id}`,
        );
      });

    test('No link for sales on an application in review', async ({ page }) => {
      await fixtures(page, 'sales');
      await page.goto(`${origin}/customers/applications/${inReview.id}`);
      await expect(page.getByRole('link', { name: 'Olena Koval' })).toBeVisible();
      await expect(page.getByRole('link', { name: 'Prepare contract' })).toHaveCount(0);
    });

    test('No link for credit on an approved application', async ({ page }) => {
      await fixtures(page, 'credit-officer');
      await page.goto(`${origin}/customers/applications/${approved.id}`);
      await expect(page.getByRole('link', { name: 'Olena Koval' })).toBeVisible();
      await expect(page.getByRole('link', { name: 'Prepare contract' })).toHaveCount(0);
    });
  });
}
