// Contract, `billing-ui` "Buyout invoices in the list and detail" (design D10), stubs built from
// `frontend/fixtures/invoice-buyout.json` (in the window, issued 2030-12-10, 7479.97, installment 48 voided) and
// `invoice-buyout-late.json` (after the contract end, 7305.56, contractEnd 2031-01-01, daysLate 10, lateUseCharge
// 105.56). The Billing implementer generates both from a real test; until then they do not exist, so they are read
// at run time inside each test (a missing file fails that test on its own, and typechecking does not depend on it).
// Assumed beyond the specs:
// - list row of a buyout invoice shows "Buyout" in the installment column (no "n of m"), due date, amount, status.
// - detail: the text "Buyout invoice" (h1 stays "Invoice"; no "n of m"), a heading "Buyout" and, next to their
//   labels (case-insensitive regexps, the wording of the optional labels is not fixed by the spec): /buyout date/,
//   /residual value/, "Installments voided" and "Remaining principal" (only when set), /contract end/, a label with
//   "days" and a label with "rent" (only when set); values as plain text (dates yyyy-MM-dd, money two decimals).
// - no km, damage or late-use rows on an in-window invoice; no "Return" heading and no early-termination text.
// - the text "Unpaid invoices of this contract stay payable." is shown on every buyout invoice.
// - an invoice with amount 0.00 says "Nothing to pay" and has no "Record payment", as any PAID invoice.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { screen, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import { json, mockApi, page, renderApp } from './helpers';

const load = (name: string) =>
  JSON.parse(readFileSync(join(__dirname, '../../../fixtures', name), 'utf8')) as Record<
    string,
    any // eslint-disable-line @typescript-eslint/no-explicit-any -- fixture body
  >;
const summaryOf = (i: object) =>
  Object.fromEntries(
    Object.entries(i).filter(([k]) => !['payments', 'fees', 'buyout', 'final'].includes(k)),
  );
const rowOf = (label: RegExp) => within(screen.getByText(label).closest('div')!);

test('Buyout invoice in the list', async () => {
  const invoice = load('invoice-buyout.json');
  mockApi(() => json(page([summaryOf(invoice)])));
  await renderApp('/billing');
  const link = await screen.findByRole('link', { name: invoice.customerName });
  expect(link.getAttribute('href')).toBe(`/billing/invoices/${invoice.id}`);
  const row = within(screen.getByRole('table', { name: 'Invoices' })).getAllByRole('row')[1]!;
  expect(within(row).getByText('Buyout')).toBeTruthy();
  expect(within(row).getByText('2030-12-24')).toBeTruthy();
  expect(within(row).getAllByText('7479.97').length).toBeGreaterThan(0);
  expect(within(row).getByText('Issued')).toBeTruthy();
  expect(within(row).queryByText(/ of /)).toBeNull();
});

test('Buyout invoice detail', async () => {
  const invoice = load('invoice-buyout.json');
  mockApi(() => json(invoice));
  await renderApp(`/billing/invoices/${invoice.id}`);
  expect(await screen.findByRole('heading', { level: 1, name: 'Invoice' })).toBeTruthy();
  expect(screen.getByText('Buyout invoice')).toBeTruthy();
  expect(screen.queryByText(/\d+ of \d+/)).toBeNull();
  expect(screen.getByRole('heading', { name: 'Buyout' })).toBeTruthy();
  expect(rowOf(/buyout date/i).getByText('2030-12-10')).toBeTruthy();
  expect(rowOf(/residual value/i).getByText('7200.00')).toBeTruthy();
  expect(rowOf(/^installments voided$/i).getByText('1')).toBeTruthy();
  expect(rowOf(/^remaining principal$/i).getByText('279.97')).toBeTruthy();
  for (const absent of [
    /km driven/i,
    /excess km/i,
    /excess mileage/i,
    /rate per km/i,
    /contract end/i,
    /rent/i,
  ])
    expect(screen.queryByText(absent)).toBeNull();
  expect(screen.queryByRole('table', { name: 'Damages' })).toBeNull();
  expect(screen.queryByRole('heading', { name: 'Return' })).toBeNull();
  expect(screen.getByText('Unpaid invoices of this contract stay payable.')).toBeTruthy();
  expect(screen.getAllByText('7479.97').length).toBeGreaterThan(0);
  expect(screen.getByRole('button', { name: 'Record payment' })).toBeTruthy();
});

test('Buyout after the contract end', async () => {
  const invoice = load('invoice-buyout-late.json');
  mockApi(() => json(invoice));
  await renderApp(`/billing/invoices/${invoice.id}`);
  await screen.findByText('Buyout invoice');
  expect(rowOf(/buyout date/i).getByText('2031-01-11')).toBeTruthy();
  expect(rowOf(/contract end/i).getByText('2031-01-01')).toBeTruthy();
  expect(rowOf(/days/i).getByText('10')).toBeTruthy();
  expect(rowOf(/rent/i).getByText('105.56')).toBeTruthy();
  expect(screen.queryByText(/installments voided/i)).toBeNull();
  expect(screen.queryByText(/remaining principal/i)).toBeNull();
  expect(screen.getAllByText('7305.56').length).toBeGreaterThan(0);
});

test('A buyout invoice of 0.00', async () => {
  const invoice: ReturnType<typeof load> = {
    ...load('invoice-buyout.json'),
    amount: '0.00',
    outstanding: '0.00',
    status: 'PAID',
    version: 1,
  };
  invoice.buyout = { ...invoice.buyout, residualValue: '0.00' };
  mockApi(() => json(invoice));
  await renderApp(`/billing/invoices/${invoice.id}`);
  expect(await screen.findByText('Nothing to pay')).toBeTruthy();
  expect(screen.getByText('Buyout invoice')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Record payment' })).toBeNull();
});
