// Contract, `billing-ui` "Final invoices in the list and detail" (design D10), stubs built from
// `frontend/fixtures/invoice-final.json` (the damage descriptions are read from the fixture, not retyped). Assumed
// beyond the specs:
// - list row of a final invoice shows the text "Final" in the installment column (no "n of m"), due date, amount and
//   the status label.
// - detail: the text "Final invoice" (the h1 stays "Invoice"; no "n of m" text), the facts of `final` shown as plain
//   text values (dates as yyyy-MM-dd, km with a thousands separator "15,000", rate "0.15", money with two
//   decimals) next to their labels (case-insensitive): "Months of use", "Km allowance", "Km driven", "Excess km",
//   "Rate per km", "Excess mileage charge"; the section is a heading "Return".
// - Damages: a table captioned "Damages" (columns Description, Amount) or the text "No damages recorded".
// - the button "Record payment" opens a dialog whose textbox "Amount" is prefilled with the outstanding amount for an
//   accountant; an invoice with outstanding 0.00 says "Nothing to pay" and has no button, as any PAID invoice.
// - `/billing/invoices/<id>` opened directly renders the same detail.
import { screen, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import lateFixture from '../../../fixtures/invoice-final-late.json' with { type: 'json' };
import finalFixture from '../../../fixtures/invoice-final.json' with { type: 'json' };
import { json, mockApi, open, page, renderApp, sales } from './helpers';

const finalInvoice = finalFixture;
const url = `/billing/invoices/${finalInvoice.id}`;
const [scratch, windscreen] = finalInvoice.final.damages;
const free = {
  ...finalInvoice,
  amount: '0.00',
  outstanding: '0.00',
  status: 'PAID',
  version: 1,
  final: {
    ...finalInvoice.final,
    kmDriven: 9000,
    kmExcess: 0,
    excessCharge: '0.00',
    damages: [] as typeof finalInvoice.final.damages,
    damagesTotal: '0.00',
    earlyTermination: undefined, // a 0.00 invoice has no early-termination part
  },
};
const summaryOf = (i: typeof finalInvoice) =>
  Object.fromEntries(Object.entries(i).filter(([k]) => !['payments', 'fees', 'final'].includes(k)));

test('Final invoice in the list', async () => {
  mockApi(() => json(page([summaryOf(finalInvoice)])));
  await renderApp('/billing');
  const link = await screen.findByRole('link', { name: finalInvoice.customerName });
  expect(link.getAttribute('href')).toBe(`/billing/invoices/${finalInvoice.id}`);
  const row = within(screen.getByRole('table', { name: 'Invoices' })).getAllByRole('row')[1]!;
  expect(within(row).getByText('Final')).toBeTruthy();
  expect(within(row).getByText('2027-08-29')).toBeTruthy();
  expect(within(row).getAllByText('11691.66').length).toBeGreaterThan(0);
  expect(within(row).getByText('Issued')).toBeTruthy();
  expect(within(row).queryByText(/ of /)).toBeNull();
});

test('Final invoice detail', async () => {
  mockApi(() => json(finalInvoice));
  await renderApp(url);
  expect(await screen.findByRole('heading', { level: 1, name: 'Invoice' })).toBeTruthy();
  expect(screen.getByText('Final invoice')).toBeTruthy();
  expect(screen.queryByText(/\d+ of \d+/)).toBeNull();
  expect(screen.getByRole('heading', { name: 'Return' })).toBeTruthy();
  for (const label of [
    /months of use/i,
    /km allowance/i,
    /km driven/i,
    /excess km/i,
    /rate per km/i,
    /excess mileage charge/i,
  ])
    expect(screen.getAllByText(label).length).toBeGreaterThan(0);
  for (const v of ['2027-08-15', '8', '15,000', '10,000', '11,250', '1,250', '0.15', '187.50'])
    expect(screen.getAllByText(v).length).toBeGreaterThan(0);
  const damages = screen.getByRole('table', { name: 'Damages' });
  const rows = within(damages).getAllByRole('row').slice(1);
  expect(rows).toHaveLength(2);
  expect(within(rows[0]!).getByText(scratch!.description)).toBeTruthy();
  expect(within(rows[0]!).getByText('350.00')).toBeTruthy();
  expect(within(rows[1]!).getByText(windscreen!.description)).toBeTruthy();
  expect(within(rows[1]!).getByText('420.55')).toBeTruthy();
  expect(screen.getAllByText('11691.66').length).toBeGreaterThan(0);
  expect(screen.queryByText('No damages recorded')).toBeNull();
  // "Record payment" opens a dialog whose "Amount" is prefilled with the outstanding amount.
  expect(screen.queryByRole('textbox', { name: 'Amount' })).toBeNull();
  await open('Record payment');
  expect((screen.getByRole('textbox', { name: 'Amount' }) as HTMLInputElement).value).toBe(
    '11691.66',
  );
});

test('Nothing to pay', async () => {
  mockApi(() => json(free));
  await renderApp(url);
  expect(await screen.findByText('Paid')).toBeTruthy();
  expect(screen.getByText('No damages recorded')).toBeTruthy();
  expect(screen.getByText('Nothing to pay')).toBeTruthy();
  expect(screen.queryByRole('table', { name: 'Damages' })).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Amount' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'Record payment' })).toBeNull();
});

test('Paid final invoice', async () => {
  const paidFinal = {
    ...finalInvoice,
    amount: '958.05',
    paid: '958.05',
    outstanding: '0.00',
    status: 'PAID',
    version: 3,
    payments: [
      {
        amount: '958.05',
        paidOn: '2027-09-01',
        recordedBy: 'accountant',
        recordedAt: '2027-09-01T09:00:00Z',
        source: 'CASH',
      },
    ],
  };
  mockApi(() => json(paidFinal));
  await renderApp(url);
  expect(await screen.findByText('Paid')).toBeTruthy();
  expect(screen.getByText('Final invoice')).toBeTruthy();
  expect(screen.queryByText('Nothing to pay')).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Amount' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'Record payment' })).toBeNull();
});

test('Final invoice opened by its address', async () => {
  mockApi(() => json(finalInvoice), sales);
  await renderApp(url);
  expect(await screen.findByText('Final invoice')).toBeTruthy();
  expect(screen.getByRole('table', { name: 'Damages' })).toBeTruthy();
  expect(screen.queryByRole('textbox', { name: 'Amount' })).toBeNull();
});

const rowOf = (label: string) => within(screen.getByText(label, { exact: true }).closest('div')!);

test('Early termination in the detail', async () => {
  mockApi(() => json(finalInvoice));
  await renderApp(url);
  expect(await screen.findByRole('heading', { name: 'Return' })).toBeTruthy();
  expect(rowOf('Installments voided').getByText('41')).toBeTruthy();
  expect(rowOf('Remaining principal').getByText('10420.98')).toBeTruthy();
  expect(rowOf('Early termination penalty (3 %)').getByText('312.63')).toBeTruthy();
  expect(screen.getAllByText('11691.66').length).toBeGreaterThan(0);
});

test('Early termination penalty label is fixed text', async () => {
  const other = {
    ...finalInvoice,
    final: {
      ...finalInvoice.final,
      earlyTermination: { ...finalInvoice.final.earlyTermination, penaltyRate: '0.05' },
    },
  };
  mockApi(() => json(other));
  await renderApp(url);
  expect(await screen.findByText('Early termination penalty (3 %)')).toBeTruthy();
});

test.each([
  ['a final invoice without the part', lateFixture],
  ['a final invoice of 0.00', free],
])('Final invoice without early termination: %s', async (_name, inv) => {
  mockApi(() => json(inv));
  await renderApp(`/billing/invoices/${inv.id}`);
  expect(await screen.findByRole('heading', { name: 'Return' })).toBeTruthy();
  for (const label of ['Installments voided', 'Remaining principal', /Early termination penalty/])
    expect(screen.queryByText(label)).toBeNull();
});
