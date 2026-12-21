// Contract, `contracts-ui` "Swap history on the contract detail" (design D10), detail at `/contracts/<id>` built from
// `frontend/fixtures/contract-swapped.json`. Assumed beyond the specs:
// - the vehicle block shows "<make> <model>", the VIN of the current vehicle and the label "Leased at list price"
//   (the old label "List price" is gone) with the value 24000.00.
// - a table captioned "Vehicle swaps" with the columns Date, From, To, Odometer at swap, Handover km of new vehicle;
//   one row per swap in the order given (oldest first); date as yyyy-MM-dd, VINs as text, km with the number
//   formatter ("7,512"); a contract with `swaps: []` (or without the field) shows no such table.
import { screen, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import swapped from '../../../fixtures/contract-swapped.json' with { type: 'json' };
import { json, mockApi, renderApp, sales } from './helpers';

const url = `/contracts/${swapped.id}`;
const [swap] = swapped.swaps;

test('Contract with one swap', async () => {
  mockApi(() => json(swapped), sales);
  await renderApp(url);
  expect(await screen.findByRole('heading', { level: 1, name: 'Contract' })).toBeTruthy();
  expect(screen.getAllByText(/Volkswagen Golf/).length).toBeGreaterThan(0);
  expect(screen.getAllByText(swapped.vehicle.vin).length).toBeGreaterThan(0);
  expect(screen.getByText('Leased at list price')).toBeTruthy();
  expect(screen.queryByText('List price')).toBeNull();
  expect(screen.getAllByText('24000.00').length).toBeGreaterThan(0);
  const table = screen.getByRole('table', { name: 'Vehicle swaps' });
  for (const h of ['Date', 'From', 'To', 'Odometer at swap', 'Handover km of new vehicle'])
    expect(within(table).getByRole('columnheader', { name: h })).toBeTruthy();
  const rows = within(table).getAllByRole('row').slice(1);
  expect(rows).toHaveLength(1);
  const cells = within(rows[0]!)
    .getAllByRole('cell')
    .map((c) => c.textContent);
  expect(cells).toEqual([
    swap!.swapDate,
    swap!.oldVehicle.vin,
    swap!.newVehicle.vin,
    '7,512',
    '300',
  ]);
});

test('Contract with two swaps lists them oldest first', async () => {
  const second = {
    ...swap!,
    swapId: 'b1111111-0b4d-4f26-8d7a-3e5b9c1f6d08',
    swapDate: '2027-09-01',
    oldVehicle: swap!.newVehicle,
    newVehicle: { id: 'd2222222-6e28-4b7a-9f10-84d2e6b0a5c7', vin: 'WVWZZZ1JZXW000777' },
    odometerKm: 12000,
    newStartKm: 50,
  };
  mockApi(() => json({ ...swapped, swaps: [swap, second] }), sales);
  await renderApp(url);
  const table = await screen.findByRole('table', { name: 'Vehicle swaps' });
  const rows = within(table).getAllByRole('row').slice(1);
  expect(rows).toHaveLength(2);
  expect(within(rows[0]!).getByText('2027-05-10')).toBeTruthy();
  expect(within(rows[1]!).getByText('2027-09-01')).toBeTruthy();
  expect(within(rows[1]!).getByText('12,000')).toBeTruthy();
  expect(within(rows[1]!).getByText('50')).toBeTruthy();
});

test('Contract without swaps', async () => {
  mockApi(() => json({ ...swapped, swaps: [] }), sales);
  await renderApp(url);
  await screen.findByRole('heading', { level: 1, name: 'Contract' });
  expect(screen.getByText('Leased at list price')).toBeTruthy();
  expect(screen.queryByRole('table', { name: 'Vehicle swaps' })).toBeNull();
});
