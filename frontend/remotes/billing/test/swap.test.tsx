// Contract, `billing-ui` "Swap invoices in the list and detail" (design D10), stubs built from
// `frontend/fixtures/invoice-swap.json` and `invoice-final-after-swap.json`. Assumed beyond the specs:
// - list row of a swap invoice shows the text "Swap" in the installment column (no "n of m").
// - detail: the text "Swap invoice" (the h1 stays "Invoice"; no "n of m" text), a heading "Swap" and the facts of
//   `swap` as plain text values (dates yyyy-MM-dd, km with a thousands separator, rate "0.15", money with two
//   decimals) next to their labels (case-insensitive): "Months of use", "Km per year", "Km allowance", "Km driven",
//   "Excess km billed before" (only when `kmExcessBilled` > 0), "Excess km", "Rate per km", "Excess mileage charge".
// - Damages: a table captioned "Damages" (Description, Amount) or the text "No damages recorded".
// - a final invoice with `final.kmExcessBilled` set shows the label "Excess km billed at swaps" and its value in the
//   Return section; without it the label is absent.
import { screen, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import finalAfterSwap from '../../../fixtures/invoice-final-after-swap.json' with { type: 'json' };
import swapInvoice from '../../../fixtures/invoice-swap.json' with { type: 'json' };
import { json, mockApi, page, renderApp } from './helpers';

const url = `/billing/invoices/${swapInvoice.id}`;
const summaryOf = (i: object) =>
  Object.fromEntries(
    Object.entries(i).filter(([k]) => !['payments', 'fees', 'swap', 'final'].includes(k)),
  );
const rowOf = (label: string) => within(screen.getByText(label, { exact: true }).closest('div')!);

test('Swap invoice in the list', async () => {
  mockApi(() => json(page([summaryOf(swapInvoice)])));
  await renderApp('/billing');
  await screen.findByRole('link', { name: swapInvoice.customerName });
  const row = within(screen.getByRole('table', { name: 'Invoices' })).getAllByRole('row')[1]!;
  expect(within(row).getByText('Swap')).toBeTruthy();
  expect(within(row).getByText('2027-05-24')).toBeTruthy();
  expect(within(row).getAllByText('607.50').length).toBeGreaterThan(0);
  expect(within(row).getByText('Issued')).toBeTruthy();
  expect(within(row).queryByText(/ of /)).toBeNull();
});

test('Swap invoice detail', async () => {
  mockApi(() => json(swapInvoice));
  await renderApp(url);
  expect(await screen.findByRole('heading', { level: 1, name: 'Invoice' })).toBeTruthy();
  expect(screen.getByText('Swap invoice')).toBeTruthy();
  expect(screen.queryByText(/\d+ of \d+/)).toBeNull();
  expect(screen.getByRole('heading', { name: 'Swap' })).toBeTruthy();
  for (const label of [
    /months of use/i,
    /km per year/i,
    /km allowance/i,
    /km driven/i,
    /^excess km$/i,
    /rate per km/i,
    /excess mileage charge/i,
  ])
    expect(screen.getAllByText(label).length).toBeGreaterThan(0);
  for (const v of ['2027-05-10', '5', '15,000', '6,250', '7,500', '1,250', '0.15', '187.50'])
    expect(screen.getAllByText(v).length).toBeGreaterThan(0);
  expect(screen.queryByText(/excess km billed before/i)).toBeNull();
  const rows = within(screen.getByRole('table', { name: 'Damages' }))
    .getAllByRole('row')
    .slice(1);
  expect(rows).toHaveLength(1);
  expect(within(rows[0]!).getByText('Dented door')).toBeTruthy();
  expect(within(rows[0]!).getByText('420.00')).toBeTruthy();
  expect(screen.getAllByText('607.50').length).toBeGreaterThan(0);
  expect(screen.queryByText('No damages recorded')).toBeNull();
});

test('Swap invoice with excess km billed before', async () => {
  mockApi(() =>
    json({ ...swapInvoice, swap: { ...swapInvoice.swap, kmExcessBilled: 400, kmExcess: 850 } }),
  );
  await renderApp(url);
  await screen.findByText('Swap invoice');
  expect(rowOf('Excess km billed before').getByText('400')).toBeTruthy();
});

test('Swap invoice without damages', async () => {
  mockApi(() =>
    json({ ...swapInvoice, swap: { ...swapInvoice.swap, damages: [], damagesTotal: '0.00' } }),
  );
  await renderApp(url);
  await screen.findByText('Swap invoice');
  expect(screen.getByText('No damages recorded')).toBeTruthy();
  expect(screen.queryByRole('table', { name: 'Damages' })).toBeNull();
});

test('Final invoice after a billed swap', async () => {
  mockApi(() => json(finalAfterSwap));
  await renderApp(`/billing/invoices/${finalAfterSwap.id}`);
  expect(await screen.findByText('Final invoice')).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Return' })).toBeTruthy();
  expect(rowOf('Excess km billed at swaps').getByText('1,250')).toBeTruthy();
});

test('Final invoice without excess km billed at swaps', async () => {
  const final: Record<string, unknown> = { ...finalAfterSwap.final };
  delete final.kmExcessBilled;
  mockApi(() => json({ ...finalAfterSwap, final }));
  await renderApp(`/billing/invoices/${finalAfterSwap.id}`);
  await screen.findByText('Final invoice');
  expect(screen.queryByText(/excess km billed at swaps/i)).toBeNull();
});
