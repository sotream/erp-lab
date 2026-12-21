// Contract, `contracts-ui` "Returning and closed contracts" and the changed list filter (D10). Assumed beyond the
// specs (exact texts and wire shapes):
// - statuses RETURNING and CLOSED are shown as "Returning" and "Closed" (own element); the filter options are
//   All, Draft, Signing, Signed, Returning, Closed, Cancelled and send status=RETURNING / status=CLOSED.
// - RETURNING detail: `returnedAt` (UTC instant) shown as a Berlin date in the text
//   "Return registered on 2027-08-15. Waiting for the final invoice."
// - CLOSED detail: `closedAt` shown as "Closed on 2027-08-15" and a plain link "Final invoice" to
//   `/billing/invoices/<finalInvoiceId>`; the schedule table stays.
// - neither offers the "Cancel contract" / "Cancel draft" button or the "Reason" textbox, also for sales.
import { screen, within, fireEvent } from '@testing-library/react';
import { expect, test } from 'vitest';
import { draft, json, mockApi, newer, older, page, renderApp } from './helpers';

const finalInvoiceId = '8e4d1a7b-2f36-4c09-b5a8-3d7c9e1f0a52';
const returning = {
  ...draft,
  status: 'RETURNING',
  version: 3,
  returnId: '9a4e7c25-1d6b-4f38-b0a9-5e2c8d7f3b14',
  returnedAt: '2027-08-14T22:30:00Z',
};
const closed = {
  ...returning,
  status: 'CLOSED',
  version: 4,
  closedAt: '2027-08-15T14:20:05Z',
  finalInvoiceId,
};
const url = `/contracts/${draft.id}`;

test('Returning contract', async () => {
  mockApi(() => json(returning));
  await renderApp(url);
  expect(await screen.findByText('Returning')).toBeTruthy();
  expect(
    screen.getByText('Return registered on 2027-08-15. Waiting for the final invoice.'),
  ).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Cancel contract' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'Cancel draft' })).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
});

test('Closed contract', async () => {
  mockApi(() => json(closed));
  await renderApp(url);
  expect(await screen.findByText('Closed')).toBeTruthy();
  expect(screen.getByText(/Closed on 2027-08-15/)).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Final invoice' }).getAttribute('href')).toBe(
    `/billing/invoices/${finalInvoiceId}`,
  );
  expect(screen.queryByRole('button', { name: 'Cancel contract' })).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
  expect(screen.queryByText(/waiting for the final invoice/i)).toBeNull();
  const table = await screen.findByRole('table', { name: 'Schedule' });
  expect(within(table).getAllByRole('row').slice(1)).toHaveLength(48);
});

test('Filter by the new statuses', async () => {
  const closedRow = { ...older, status: 'CLOSED' };
  const calls = mockApi((c) =>
    json(page(c.search.get('status') === 'CLOSED' ? [closedRow] : [newer, older])),
  );
  await renderApp('/contracts');
  await screen.findByRole('link', { name: 'Nordlicht Logistik GmbH' });
  const filter = screen.getByRole('combobox', { name: 'Status' });
  expect(
    within(filter)
      .getAllByRole('option')
      .map((o) => o.textContent),
  ).toEqual([
    'All',
    'Draft',
    'Signing',
    'Signed',
    'Buying out',
    'Returning',
    'Closed',
    'Cancelled',
  ]);
  fireEvent.change(filter, { target: { value: 'CLOSED' } });
  await screen.findByRole('link', { name: 'Olena Koval' });
  await new Promise((r) => setTimeout(r, 0));
  expect(calls.at(-1)!.search.get('status')).toBe('CLOSED');
  const rows = within(screen.getByRole('table', { name: 'Contracts' }))
    .getAllByRole('row')
    .slice(1);
  expect(rows).toHaveLength(1);
  expect(within(rows[0]!).getByText('Closed')).toBeTruthy();
});

test('Returning contract in the list', async () => {
  mockApi(() => json(page([{ ...newer, status: 'RETURNING' }])));
  await renderApp('/contracts');
  const row = (await screen.findByRole('link', { name: 'Nordlicht Logistik GmbH' })).closest('tr')!;
  expect(within(row).getByText('Returning')).toBeTruthy();
});
