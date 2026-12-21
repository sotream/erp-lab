// Contract, detail at `/billing/invoices/<id>` (GET /api/billing/invoices/<id>; specs `billing-ui`: "Invoice
// detail"). Assumed beyond the specs:
// - heading "Invoice"; the customer name, "1 of 48", issue date, due date, issuedOn, amount, late fees, paid,
//   outstanding and the status label are page text (the h1 stays "Invoice").
// - a link named "Contract" to `/contracts/<contractId>`.
// - tables "Payments" (columns Date, Amount, Recorded by) and "Late fees" (columns Date, Kind, Amount); kinds are
//   "One-off" and "Daily". Without rows the text "No payments yet" / "No late fees" replaces the table.
// - a paid invoice whose late fees are open reads "Invoice amount paid, late fees of 10.32 still open".
// - for an accountant the actions are buttons, none of their fields is on the page and no dialog is open until one
//   is pressed ("Record payment", "Waive late fees", "Issue credit note"; design D9). A 404 on the reload after a 409
//   shows the not-found view and the open dialog is gone.
// - 404: the heading "Invoice not found" and a link "Back to invoices" to `/billing`; failure: role `alert` and
//   "Retry", title prefix `Error: `.
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  accountant,
  issued,
  json,
  messages,
  mockApi,
  onlyFees,
  open,
  overdue,
  press,
  problem,
  renderApp,
  sales,
} from './helpers';

const url = `/billing/invoices/${overdue.id}`;

test('Overdue invoice', async () => {
  mockApi(() => json(overdue));
  await renderApp(url);
  expect(await screen.findByRole('heading', { level: 1, name: 'Invoice' })).toBeTruthy();
  expect(screen.getAllByText(/Nordlicht Logistik GmbH/).length).toBeGreaterThan(0);
  expect(screen.getByText('Overdue')).toBeTruthy();
  expect(screen.getByText(/1 of 48/)).toBeTruthy();
  for (const v of ['2027-02-01', '316.67', '10.32', '200.00', '126.99'])
    expect(screen.getAllByText(v).length).toBeGreaterThan(0);
  const payments = screen.getByRole('table', { name: 'Payments' });
  for (const h of ['Date', 'Amount', 'Recorded by'])
    expect(within(payments).getByRole('columnheader', { name: h })).toBeTruthy();
  const pay = within(payments).getAllByRole('row').slice(1);
  expect(pay).toHaveLength(1);
  for (const v of ['2027-02-03', '200.00', 'accountant'])
    expect(within(pay[0]!).getByText(v)).toBeTruthy();
  const fees = screen.getByRole('table', { name: 'Late fees' });
  for (const h of ['Date', 'Kind', 'Amount'])
    expect(within(fees).getByRole('columnheader', { name: h })).toBeTruthy();
  const rows = within(fees).getAllByRole('row').slice(1);
  expect(rows).toHaveLength(3);
  expect(within(rows[0]!).getByText('One-off')).toBeTruthy();
  expect(within(rows[0]!).getByText('10.00')).toBeTruthy();
  expect(within(rows[1]!).getByText('Daily')).toBeTruthy();
  expect(within(rows[1]!).getByText('2027-02-02')).toBeTruthy();
  expect(within(rows[2]!).getByText('2027-02-03')).toBeTruthy();
  expect(within(rows[2]!).getByText('0.16')).toBeTruthy();
  await waitFor(() => expect(document.title).toBe('Invoice · Billing · erp-lab'));
});

test('Only late fees are open', async () => {
  mockApi(() => json(onlyFees));
  await renderApp(url);
  expect(
    await screen.findByText('Invoice amount paid, late fees of 10.32 still open'),
  ).toBeTruthy();
});

test('The line is not shown while the amount is open', async () => {
  mockApi(() => json(overdue));
  await renderApp(url);
  await screen.findByRole('table', { name: 'Payments' });
  expect(screen.queryByText(/still open/)).toBeNull();
});

test('Link to the contract', async () => {
  mockApi(() => json(overdue));
  await renderApp(url);
  const link = await screen.findByRole('link', { name: 'Contract' });
  expect(link.getAttribute('href')).toBe(`/contracts/${overdue.contractId}`);
});

test('Nothing paid yet', async () => {
  mockApi(() => json(issued), sales);
  await renderApp(url);
  expect(await screen.findByText('No payments yet')).toBeTruthy();
  expect(screen.getByText('No late fees')).toBeTruthy();
  expect(screen.queryByRole('table', { name: 'Payments' })).toBeNull();
  expect(screen.queryByRole('table', { name: 'Late fees' })).toBeNull();
});

test('Unknown invoice', async () => {
  mockApi(() => problem(404));
  await renderApp(url);
  expect(await screen.findByRole('heading', { level: 1, name: 'Invoice not found' })).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Back to invoices' }).getAttribute('href')).toBe(
    '/billing',
  );
  await waitFor(() => expect(document.title).toBe('Invoice not found · Billing · erp-lab'));
});

test('Load fails', async () => {
  let n = 0;
  mockApi(() => (n++ === 0 ? problem(500) : json(overdue)));
  await renderApp(url);
  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(document.title).toBe('Error: Invoice · Billing · erp-lab');
  fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
  expect(await screen.findByRole('table', { name: 'Late fees' })).toBeTruthy();
});

test('Loading title', async () => {
  mockApi(() => new Promise<Response>(() => {}));
  await renderApp(url);
  expect(screen.getByRole('heading', { level: 1, name: 'Invoice' })).toBeTruthy();
  expect(document.title).toBe('Loading: Invoice · Billing · erp-lab');
});

test('Actions are openers, the fields live in dialogs', async () => {
  const withFees = {
    ...overdue,
    paid: '0.00',
    outstanding: '326.99',
    payments: [] as typeof overdue.payments,
  };
  mockApi(() => json(withFees), accountant);
  await renderApp(`/billing/invoices/${withFees.id}`);
  for (const name of ['Record payment', 'Waive late fees'])
    expect(await screen.findByRole('button', { name })).toBeTruthy();
  expect(screen.queryByRole('dialog')).toBeNull();
  for (const name of ['Amount', 'Payment date', 'Reason'])
    expect(screen.queryByLabelText(name)).toBeNull();
  const d = await open('Waive late fees');
  expect(within(d).getByRole('textbox', { name: 'Reason' })).toBeTruthy();
  expect(screen.queryByRole('dialog', { name: 'Record payment' })).toBeNull();
});

test('Not found after the invoice vanished', async () => {
  let gone = false;
  mockApi((c) => {
    if (c.method === 'POST') {
      gone = true;
      return problem(409);
    }
    return gone ? problem(404) : json(issued);
  });
  await renderApp(`/billing/invoices/${issued.id}`);
  await open('Record payment');
  press('Save');
  expect(await screen.findByRole('heading', { level: 1, name: 'Invoice not found' })).toBeTruthy();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(screen.queryByRole('button', { name: 'Record payment' })).toBeNull();
  expect(messages().every((m) => !m.closest('dialog'))).toBe(true);
});
