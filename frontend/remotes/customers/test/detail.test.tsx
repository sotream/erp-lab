// Contract, detail at `/customers/<id>`:
// - GET /api/customers/<id> and GET /api/applications?customerId=<id> (page body, newest first, kept in order).
// - Shows the display name (heading), email, and for a person the date of birth.
// - A `table` named "Applications"; a row per application in the given order with status text ("Approved",
//   "In review", "Rejected"), vehicle text "<make> <model>", score, and a link to
//   `/customers/applications/<application id>` inside the row.
// - Link "New application" (to /customers/<id>/apply) only for sales and admin.
// - 404: text /customer not found/i and link "Back to customers" to /customers.
import { screen, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  credit,
  json,
  mockApi,
  newer,
  older,
  olena,
  page,
  problem,
  renderApp,
  sales,
} from './helpers';

const url = `/customers/${olena.id}`;
const handler = (path: string) =>
  path === `/api/customers/${olena.id}` ? json(olena) : json(page([newer, older]));

test('Applications of a customer', async () => {
  const calls = mockApi((c) => handler(c.path));
  await renderApp(url);
  expect(await screen.findByRole('heading', { name: 'Olena Koval' })).toBeTruthy();
  const table = await screen.findByRole('table', { name: 'Applications' });
  const rows = within(table).getAllByRole('row').slice(1);
  expect(rows).toHaveLength(2);
  expect(within(rows[0]!).getByText('In review')).toBeTruthy();
  expect(within(rows[0]!).getByText(/Volkswagen Golf/)).toBeTruthy();
  expect(within(rows[0]!).getByRole('link').getAttribute('href')).toBe(
    `/customers/applications/${newer.id}`,
  );
  expect(within(rows[1]!).getByText('Approved')).toBeTruthy();
  expect(within(rows[1]!).getByText(/BMW i4/)).toBeTruthy();
  const list = calls.find((c) => c.path === '/api/applications')!;
  expect(list.search.get('customerId')).toBe(olena.id);
});

test('New application for sales', async () => {
  mockApi((c) => handler(c.path), sales);
  await renderApp(url);
  await screen.findByRole('heading', { name: 'Olena Koval' });
  expect(screen.getByRole('link', { name: 'New application' }).getAttribute('href')).toBe(
    `/customers/${olena.id}/apply`,
  );
});

test('New application hidden for credit', async () => {
  mockApi((c) => handler(c.path), credit);
  await renderApp(url);
  await screen.findByRole('heading', { name: 'Olena Koval' });
  await screen.findByRole('table', { name: 'Applications' });
  expect(screen.queryByRole('link', { name: 'New application' })).toBeNull();
});

test('Unknown customer', async () => {
  mockApi(() => problem(404));
  await renderApp('/customers/99999999-9999-4999-8999-999999999999');
  expect(await screen.findByText(/customer not found/i)).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Back to customers' }).getAttribute('href')).toBe(
    '/customers',
  );
});
