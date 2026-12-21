// Contract: the shell serves the Customers remote at /customers/* (remotes.json intercepted to the dev remote on
// 3002; the shell manifest is not updated yet), and the remote also runs standalone on 3002. API calls go to
// /api/customers and /api/applications on the page's own origin and are intercepted here.
// Same labels/roles as the Vitest suites.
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
const nordlicht = {
  id: '22222222-2222-4222-8222-222222222222',
  kind: 'COMPANY',
  companyName: 'Nordlicht Logistik GmbH',
  registrationNumber: 'HRB 123456',
  email: 'fleet@nordlicht.example',
  registeredAt: '2026-01-11T09:00:00Z',
  version: 0,
};
const vehicle = {
  id: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
  vin: 'WVWZZZ1KZAW000001',
  make: 'Volkswagen',
  model: 'Golf',
  listPrice: '24000.00',
};
const applications = [
  {
    id: '33333333-3333-4333-8333-333333333333',
    customerId: olena.id,
    vehicle,
    status: 'IN_REVIEW',
    score: 55,
    submittedAt: '2026-03-02T10:00:00Z',
    version: 0,
  },
  {
    id: '44444444-4444-4444-8444-444444444444',
    customerId: olena.id,
    vehicle: { ...vehicle, make: 'BMW', model: 'i4' },
    status: 'APPROVED',
    score: 94,
    submittedAt: '2026-02-01T10:00:00Z',
    version: 0,
  },
];

type Role = 'sales' | 'credit-officer';
const users = {
  sales: { username: 'sales', name: 'Sales Rep', roles: ['sales'] },
  'credit-officer': { username: 'credit', name: 'Credit Officer', roles: ['credit-officer'] },
};

const paged = (items: unknown[]) => ({ items, page: 0, size: 20, total: items.length });

async function fixtures(page: Page, role: Role = 'sales') {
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
  await page.route('**/api/applications**', (r) => r.fulfill({ json: paged(applications) }));
  await page.route('**/api/customers**', (r) => {
    const req = r.request();
    const url = new URL(req.url());
    if (req.method() === 'POST') {
      const body = req.postDataJSON() as { lastName: string };
      if (body.lastName === 'Young') {
        return r.fulfill({
          status: 422,
          contentType: 'application/problem+json',
          json: {
            status: 422,
            errors: [{ field: 'dateOfBirth', message: 'Must be at least 18 years old' }],
          },
        });
      }
      return r.fulfill({ status: 201, json: olena });
    }
    if (url.pathname.endsWith(`/customers/${olena.id}`)) return r.fulfill({ json: olena });
    if (/\/customers\/[0-9a-f-]{36}$/.test(url.pathname))
      return r.fulfill({
        status: 404,
        contentType: 'application/problem+json',
        json: { status: 404 },
      });
    const q = url.searchParams.get('q');
    return r.fulfill({ json: paged(q === 'kov' ? [olena] : [olena, nordlicht]) });
  });
}

async function fillPerson(page: Page, lastName: string) {
  await page.getByLabel('First name').fill('Olena');
  await page.getByLabel('Last name').fill(lastName);
  await page.getByLabel('Date of birth').fill('1990-04-12');
  await page.getByLabel('Email').fill('olena@example.com');
}

const origins = [
  ['inside the shell', 'http://localhost:3000'],
  ['standalone', 'http://localhost:3002'],
] as const;

for (const [where, origin] of origins) {
  test.describe(where, () => {
    test('Search', async ({ page }) => {
      await fixtures(page);
      await page.goto(`${origin}/customers`);
      await expect(page.getByRole('link', { name: 'Nordlicht Logistik GmbH' })).toBeVisible();
      await page.getByRole('searchbox', { name: 'Search' }).fill('kov');
      await expect(page.getByRole('link', { name: 'Olena Koval' })).toBeVisible();
      await expect(page.getByRole('link', { name: 'Nordlicht Logistik GmbH' })).toHaveCount(0);
    });

    test('Register a person', async ({ page }) => {
      await fixtures(page);
      await page.goto(`${origin}/customers`);
      await page.getByRole('link', { name: 'Register customer' }).click();
      await fillPerson(page, 'Koval');
      await page.getByRole('button', { name: /^register/i }).click();
      await expect(page).toHaveURL(`${origin}/customers/${olena.id}`);
      await expect(page.getByRole('heading', { name: 'Olena Koval' })).toBeVisible();
    });

    test('Field errors', async ({ page }) => {
      await fixtures(page);
      await page.goto(`${origin}/customers/new`);
      await fillPerson(page, 'Young');
      await page.getByRole('button', { name: /^register/i }).click();
      await expect(page.getByLabel('Date of birth')).toHaveAccessibleDescription(/at least 18/);
      await expect(page.getByLabel('Last name')).toHaveValue('Young');
      await expect(page.getByLabel('Email')).not.toHaveAccessibleDescription(/at least 18/);
    });

    test('Read-only users', async ({ page }) => {
      await fixtures(page, 'credit-officer');
      await page.goto(`${origin}/customers`);
      await expect(page.getByRole('link', { name: 'Olena Koval' })).toBeVisible();
      await expect(page.getByRole('link', { name: 'Register customer' })).toHaveCount(0);
    });

    test('Applications of a customer', async ({ page }) => {
      await fixtures(page);
      await page.goto(`${origin}/customers/${olena.id}`);
      const rows = page.getByRole('table', { name: 'Applications' }).getByRole('row');
      await expect(rows).toHaveCount(3);
      await expect(rows.nth(1)).toContainText('In review');
      await expect(rows.nth(1)).toContainText('Volkswagen Golf');
      await expect(rows.nth(2)).toContainText('Approved');
      await expect(page.getByRole('link', { name: 'New application' })).toBeVisible();
    });

    test('New application only for submitters', async ({ page }) => {
      await fixtures(page, 'credit-officer');
      await page.goto(`${origin}/customers/${olena.id}`);
      await expect(page.getByRole('table', { name: 'Applications' })).toBeVisible();
      await expect(page.getByRole('link', { name: 'New application' })).toHaveCount(0);
    });

    test('Unknown customer', async ({ page }) => {
      await fixtures(page);
      await page.goto(`${origin}/customers/99999999-9999-4999-8999-999999999999`);
      await expect(page.getByText(/customer not found/i)).toBeVisible();
      await page.getByRole('link', { name: 'Back to customers' }).click();
      await expect(page).toHaveURL(`${origin}/customers`);
    });
  });
}
