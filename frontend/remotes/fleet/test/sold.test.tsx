// Contract, `fleet-ui` "A sold vehicle shows its sale" (design D10), detail at `/fleet/<id>`, stubs built from
// `frontend/fixtures/vehicle-sold.json` (SOLD, `soldOn` 2030-12-10) and `vehicle-returning.json` (LEASED).
// Assumed beyond the specs:
// - a SOLD vehicle with `soldOn` shows the status "Sold" and the text "Sold on 2030-12-10 (buyout)"; without `soldOn`
//   (set to sold by hand) only "Sold" and no "Sold on" text. A sold vehicle has no button at all (as before).
// - a return or swap dialog open when the car was sold meanwhile: the 409 reloads the vehicle, which is SOLD now, so
//   the action is gone and the dialog closes (ADR 0019 "the dialog follows its screen"); the conflict message
//   (/changed meanwhile/i) then sits in the page's alert region, outside any dialog. Only `Date` is faked.
import { choose } from '@erp/ui/testing';
import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import inStock from '../../../fixtures/vehicle-in-stock-list.json' with { type: 'json' };
import returning from '../../../fixtures/vehicle-returning.json' with { type: 'json' };
import sold from '../../../fixtures/vehicle-sold.json' with { type: 'json' };
import { dialogEl, json, mockApi, pageAlertText, problem, renderApp, stockPage } from './helpers';
import type { Vehicle } from './helpers';

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date('2027-08-15T10:00:00Z') });
});
afterEach(() => vi.useRealTimers());

const leased = {
  ...returning,
  listPrice: '24000.00',
  leaseListPrice: '24000.00',
  mileageKm: 12,
  version: 5,
  returnId: undefined,
};
const soldNow = {
  ...leased,
  status: 'SOLD',
  version: 6,
  contractId: null,
  leaseStartDate: null,
  soldOn: '2030-12-10',
};
const url = `/fleet/${leased.id}`;
const field = (name: string) => screen.getByRole('textbox', { name });
const button = (name: string) => within(dialogEl()).getByRole('button', { name });

test('Sold vehicle detail', async () => {
  mockApi(() => json(sold));
  await renderApp(`/fleet/${sold.id}`);
  expect(await screen.findByText('Sold on 2030-12-10 (buyout)')).toBeTruthy();
  expect(screen.getByText('Sold', { exact: true })).toBeTruthy();
  expect(screen.queryAllByRole('button')).toHaveLength(0);
});

test('A vehicle set to sold by hand shows only Sold', async () => {
  mockApi(() => json(sold));
  await renderApp(`/fleet/${sold.id}`);
  expect(await screen.findByText('Sold on 2030-12-10 (buyout)')).toBeTruthy(); // the same car, sold by a buyout
  cleanup();
  mockApi(() => json({ ...sold, soldOn: null }));
  await renderApp(`/fleet/${sold.id}`);
  expect(await screen.findByText('Sold', { exact: true })).toBeTruthy();
  expect(screen.queryByText(/Sold on/)).toBeNull();
});

test('Return after the sale', async () => {
  let posted = false;
  mockApi((c) => {
    if (c.method === 'POST') {
      posted = true;
      return problem(409);
    }
    return json(posted ? soldNow : leased);
  });
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Record return' }));
  await screen.findByRole('textbox', { name: 'Odometer (km)' });
  fireEvent.change(field('Odometer (km)'), { target: { value: '11262' } });
  fireEvent.click(button('Continue'));
  fireEvent.click(await within(dialogEl()).findByRole('button', { name: 'Confirm' }));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(await screen.findByText('Sold on 2030-12-10 (buyout)')).toBeTruthy();
  expect(pageAlertText()).toMatch(/changed meanwhile/i);
  expect(screen.queryByRole('button', { name: 'Record return' })).toBeNull();
  expect(screen.queryAllByRole('button')).toHaveLength(0);
});

test('Swap after the sale', async () => {
  const stock = inStock.items as Vehicle[];
  let posted = false;
  mockApi((c) => {
    if (c.method === 'POST') {
      posted = true;
      return problem(409);
    }
    if (c.path === '/api/fleet/vehicles') return stockPage(c, stock);
    return json(posted ? soldNow : leased);
  });
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Swap vehicle' }));
  const choice = await screen.findByRole('combobox', { name: 'Replacement vehicle' });
  const replacement = stock[0]!;
  await waitFor(() => expect(choice.textContent).toBe('Choose a vehicle'));
  await choose(choice, new RegExp(replacement.vin));
  fireEvent.change(field('Odometer (km)'), { target: { value: '7512' } });
  fireEvent.click(button('Continue'));
  fireEvent.click(await within(dialogEl()).findByRole('button', { name: 'Confirm' }));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(await screen.findByText('Sold on 2030-12-10 (buyout)')).toBeTruthy();
  expect(pageAlertText()).toMatch(/changed meanwhile/i);
  expect(screen.queryAllByRole('button')).toHaveLength(0);
});
