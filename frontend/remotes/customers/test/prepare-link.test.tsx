// Application detail `/customers/applications/<id>`: link "Prepare contract" (role link) whose href is exactly
// /contracts/new?applicationId=<id> (a plain link into the contracts remote, not a router link under /customers).
// Shown only when the application is APPROVED and the user is sales or admin.
import { screen } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  accountant,
  admin,
  credit,
  decidedApp,
  fullApp,
  json,
  mockApi,
  olena,
  problem,
  renderApp,
  sales,
} from './helpers';
import type { User } from '@erp/auth';

async function open(app: typeof fullApp | typeof decidedApp, user: User) {
  mockApi((c) => {
    if (c.path === `/api/applications/${fullApp.id}`) return json(app);
    if (c.path === `/api/customers/${olena.id}`) return json(olena);
    return problem(404);
  }, user);
  await renderApp(`/customers/applications/${fullApp.id}`);
  await screen.findByRole('link', { name: 'Olena Koval' });
}

for (const [name, user] of [
  ['sales', sales],
  ['admin', admin],
] as const)
  test(`Link on an approved application for ${name}`, async () => {
    await open(decidedApp, user);
    const link = screen.getByRole('link', { name: 'Prepare contract' });
    expect(link.getAttribute('href')).toBe(`/contracts/new?applicationId=${fullApp.id}`);
  });

test('No link for sales on an application in review', async () => {
  await open(fullApp, sales);
  expect(screen.queryByRole('link', { name: 'Prepare contract' })).toBeNull();
});

for (const [name, user] of [
  ['credit', credit],
  ['accountant', accountant],
] as const)
  test(`No link for ${name} on an approved application`, async () => {
    await open(decidedApp, user);
    expect(screen.queryByRole('link', { name: 'Prepare contract' })).toBeNull();
  });
