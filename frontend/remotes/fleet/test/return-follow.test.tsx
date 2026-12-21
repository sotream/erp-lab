// Contract, `fleet-ui` "Follow a return to 'back in stock'" (design D10), detail at `/fleet/<id>` of a vehicle with
// `returnId` (fixtures `vehicle-returning.json`, `vehicle-return.json`). Assumed beyond the specs:
// - GET /api/fleet/returns/<returnId> feeds the return: return date (yyyy-MM-dd), odometer and km driven as "11,262 km"
//   / "11,250 km", a table captioned "Damages" (Description, Amount) or the text "No damages recorded", the damages
//   total (two decimals) and the text "Return recorded. Waiting for the final invoice and the contract to close.".
// - Users who may read the return: fleet-manager, admin, accountant. sales and credit-officer see only the waiting
//   text and no request to /api/fleet/returns/ is made.
// - On IN_SERVICE (a return with damages) the status region holds "Vehicle sent to service" exactly once and the
//   status shows "In service"; "Vehicle back in stock" is not announced then.
// - While the vehicle is LEASED with a `returnId` the detail GETs the vehicle every second for at most 30 s, then
//   shows "Refresh" (one more GET; it goes away when the vehicle is IN_STOCK). On IN_STOCK the role `status` region
//   holds "Vehicle back in stock" exactly once and the status shows "In stock".
// Fake timers: `open` renders under fake timers; time moves with `vi.advanceTimersByTimeAsync`.
import { act, fireEvent, screen, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import returned from '../../../fixtures/vehicle-return.json' with { type: 'json' };
import returning from '../../../fixtures/vehicle-returning.json' with { type: 'json' };
import { json, mockApi, renderApp, sales } from './helpers';
import type { Call } from './helpers';
import type { User } from '@erp/auth';

afterEach(() => vi.useRealTimers());

const url = `/fleet/${returning.id}`;
const api = `/api/fleet/vehicles/${returning.id}`;
const waiting = 'Return recorded. Waiting for the final invoice and the contract to close.';
const inService = {
  ...returning,
  status: 'IN_SERVICE',
  version: 7,
  returnId: undefined,
  contractId: undefined,
};
const inStock = {
  ...returning,
  status: 'IN_STOCK',
  version: 7,
  returnId: undefined,
  contractId: undefined,
};
const vehicleGets = (calls: Call[]) => calls.filter((c) => c.method === 'GET' && c.path === api);
const returnGets = (calls: Call[]) => calls.filter((c) => c.path.startsWith('/api/fleet/returns/'));
const tick = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
const status = () => screen.getByRole('status').textContent ?? '';
const count = (text: string, part: string) => text.split(part).length - 1;
const accountant: User = { username: 'accountant', name: 'Accountant', roles: ['accountant'] };

async function open(handler: (c: Call) => Response | Promise<Response>, user?: User) {
  vi.useFakeTimers();
  const calls = mockApi(handler, user);
  const p = renderApp(url);
  await vi.advanceTimersByTimeAsync(10);
  await p;
  return calls;
}

test('Saga completes', async () => {
  let n = 0;
  await open((c) => {
    if (c.path.startsWith('/api/fleet/returns/')) return json(returned);
    return json(n++ < 4 ? returning : inService);
  });
  expect(screen.getByText(waiting)).toBeTruthy();
  await tick(6000);
  expect(screen.getByText('In service')).toBeTruthy();
  expect(screen.getAllByText(/11,262 km/).length).toBeGreaterThan(0);
  expect(count(status(), 'Vehicle sent to service')).toBe(1);
  expect(status()).not.toContain('Vehicle back in stock');
  await tick(5000);
  expect(count(status(), 'Vehicle sent to service')).toBe(1);
  expect(screen.queryByText(waiting)).toBeNull();
  expect(screen.queryByRole('button', { name: 'Refresh' })).toBeNull();
});

test('Saga completes after a return without damages', async () => {
  let n = 0;
  await open((c) => {
    if (c.path.startsWith('/api/fleet/returns/'))
      return json({ ...returned, damages: [], damagesTotal: '0.00' });
    return json(n++ < 4 ? returning : inStock);
  });
  await tick(6000);
  expect(screen.getByText('In stock')).toBeTruthy();
  expect(count(status(), 'Vehicle back in stock')).toBe(1);
  expect(status()).not.toContain('Vehicle sent to service');
  await tick(5000);
  expect(count(status(), 'Vehicle back in stock')).toBe(1);
  expect(screen.queryByText(waiting)).toBeNull();
});

test('Still waiting', async () => {
  let back = false;
  const calls = await open((c) => {
    if (c.path.startsWith('/api/fleet/returns/')) return json(returned);
    return json(back ? inStock : returning);
  });
  await tick(20_000);
  expect(screen.queryByRole('button', { name: 'Refresh' })).toBeNull();
  await tick(11_000);
  expect(screen.getByRole('button', { name: 'Refresh' })).toBeTruthy();
  const seen = vehicleGets(calls).length;
  expect(seen).toBeGreaterThan(25);
  expect(seen).toBeLessThanOrEqual(32);
  await tick(10_000);
  expect(vehicleGets(calls)).toHaveLength(seen);
  back = true;
  fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));
  await tick(0);
  expect(vehicleGets(calls)).toHaveLength(seen + 1);
  expect(screen.getByText('In stock')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Refresh' })).toBeNull();
});

test('Open a vehicle that is being returned (fleet manager)', async () => {
  const calls = await open((c) =>
    c.path.startsWith('/api/fleet/returns/') ? json(returned) : json(returning),
  );
  expect(returnGets(calls)).toHaveLength(1);
  expect(returnGets(calls)[0]!.path).toBe(`/api/fleet/returns/${returned.id}`);
  expect(screen.getByText(waiting)).toBeTruthy();
  expect(screen.getAllByText(/2027-08-15/).length).toBeGreaterThan(0);
  expect(screen.getAllByText(/11,262 km/).length).toBeGreaterThan(0);
  expect(screen.getAllByText(/11,250 km/).length).toBeGreaterThan(0);
  const table = screen.getByRole('table', { name: 'Damages' });
  const rows = within(table).getAllByRole('row').slice(1);
  expect(rows).toHaveLength(2);
  expect(within(rows[0]!).getByText('Scratch on the rear bumper')).toBeTruthy();
  expect(within(rows[0]!).getByText(/350\.00/)).toBeTruthy();
  expect(within(rows[1]!).getByText('Cracked windscreen')).toBeTruthy();
  expect(within(rows[1]!).getByText(/420\.55/)).toBeTruthy();
  expect(screen.getAllByText(/770\.55/).length).toBeGreaterThan(0);
  expect(screen.queryByRole('button', { name: 'Record return' })).toBeNull();
});

test('Open a vehicle that is being returned (accountant)', async () => {
  await open(
    (c) => (c.path.startsWith('/api/fleet/returns/') ? json(returned) : json(returning)),
    accountant,
  );
  expect(screen.getByText(waiting)).toBeTruthy();
  expect(screen.getByRole('table', { name: 'Damages' })).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Record return' })).toBeNull();
});

test('Return without damages', async () => {
  await open((c) =>
    c.path.startsWith('/api/fleet/returns/')
      ? json({ ...returned, damages: [], damagesTotal: '0.00' })
      : json(returning),
  );
  expect(screen.getByText('No damages recorded')).toBeTruthy();
  expect(screen.queryByRole('table', { name: 'Damages' })).toBeNull();
});

test('Users who may not read the return', async () => {
  const calls = await open(
    (c) => (c.path.startsWith('/api/fleet/returns/') ? json(returned) : json(returning)),
    sales,
  );
  expect(screen.getByText(waiting)).toBeTruthy();
  expect(returnGets(calls)).toHaveLength(0);
  expect(screen.queryByRole('table', { name: 'Damages' })).toBeNull();
  expect(screen.queryByText(/770\.55/)).toBeNull();
  expect(screen.queryByRole('button', { name: 'Record return' })).toBeNull();
  await tick(3000);
  expect(vehicleGets(calls).length).toBeGreaterThan(2); // the poll runs for them too
});
