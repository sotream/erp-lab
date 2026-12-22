// Contract, list at `/contracts` (GET /api/contracts?status=<DRAFT|CANCELLED>&page=<n>&size=20; status omitted
// for "All"):
// - A `table` named "Contracts" with a row per contract in the order given (newest first, kept as is); each row has
//   a link named by the customer name to `/contracts/<id>`, the vehicle as text "<make> <model>", the monthly
//   payment and the status label ("Draft", "Cancelled").
// - Status filter: a `combobox` named "Status" with options "All", "Draft", "Cancelled"; choosing one refetches.
// - Loading: the `table` carries aria-busy="true". Empty: "No contracts yet". Error: role `alert` + button "Retry".
import { choose } from '@erp/ui/testing';
import { fireEvent, screen, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import { deferred, json, mockApi, newer, older, page, problem, renderApp } from './helpers';

test('List newest first', async () => {
  mockApi(() => json(page([newer, older])));
  await renderApp('/contracts');
  const link = await screen.findByRole('link', { name: 'Nordlicht Logistik GmbH' });
  expect(link.getAttribute('href')).toBe(`/contracts/${newer.id}`);
  const rows = within(screen.getByRole('table', { name: 'Contracts' }))
    .getAllByRole('row')
    .slice(1);
  expect(rows).toHaveLength(2);
  expect(within(rows[0]!).getByText(/BMW i4/)).toBeTruthy();
  expect(within(rows[0]!).getByText(/512\.40/)).toBeTruthy();
  expect(within(rows[0]!).getByText('Draft')).toBeTruthy();
  expect(within(rows[1]!).getByRole('link', { name: 'Olena Koval' })).toBeTruthy();
  expect(within(rows[1]!).getByText(/Volkswagen Golf/)).toBeTruthy();
  expect(within(rows[1]!).getByText('Cancelled')).toBeTruthy();
});

test('Status filter', async () => {
  const calls = mockApi((c) =>
    json(page(c.search.get('status') === 'CANCELLED' ? [older] : [newer, older])),
  );
  await renderApp('/contracts');
  await screen.findByRole('link', { name: 'Nordlicht Logistik GmbH' });
  await choose(screen.getByRole('combobox', { name: 'Status' }), 'Cancelled');
  await screen.findByRole('link', { name: 'Olena Koval' });
  await new Promise((r) => setTimeout(r, 0));
  expect(screen.queryByRole('link', { name: 'Nordlicht Logistik GmbH' })).toBeNull();
  expect(calls.at(-1)!.search.get('status')).toBe('CANCELLED');
});

test('Empty', async () => {
  mockApi(() => json(page([])));
  await renderApp('/contracts');
  expect(await screen.findByText('No contracts yet')).toBeTruthy();
});

test('Loading and error', async () => {
  const slow = deferred<Response>();
  let n = 0;
  mockApi(() => (n++ === 0 ? slow.promise : json(page([older]))));
  await renderApp('/contracts');
  const table = await screen.findByRole('table');
  expect(table.getAttribute('aria-busy')).toBe('true');
  slow.resolve(problem(500));
  expect(await screen.findByRole('alert')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
  expect(await screen.findByRole('link', { name: 'Olena Koval' })).toBeTruthy();
});
