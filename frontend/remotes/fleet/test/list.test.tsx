// Contract (see helpers.tsx for the shared part), vehicle list at `/fleet`:
// - GET /api/fleet/vehicles?status=<S>&page=<n>&size=20 (status omitted when "all"; page is 0-based, same as URL).
// - A `table` with a row per vehicle; each row has a link named by the VIN to `/fleet/<id>`.
// - Status filter: `combobox` named "Status", option values ALL-less: '' (all), IN_STOCK, LEASED, IN_SERVICE, SOLD.
// - Empty: "No vehicles yet" + link "Register a vehicle" (to /fleet/new). Empty with filter or page past the end:
//   text /no vehicles match/i; filter case has link/button "Clear filter"; page case has link "First page".
// - Loading: the `table` carries aria-busy="true". Error: role `alert` + button "Retry".
import { choose } from '@erp/ui/testing';
import { fireEvent, screen, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import { deferred, golf, json, mockApi, page, passat, problem, renderApp, where } from './helpers';

test('List with data', async () => {
  mockApi(() => json(page([golf, passat])));
  await renderApp('/fleet');
  expect(await screen.findByRole('link', { name: golf.vin })).toBeTruthy();
  expect(screen.getByRole('link', { name: passat.vin })).toBeTruthy();
  const rows = screen.getAllByRole('row').slice(1);
  expect(rows).toHaveLength(2);
  expect(within(rows[0]!).getByText('€28,990.00')).toBeTruthy();
  expect(within(rows[0]!).getByText('12,500 km')).toBeTruthy();
  expect(screen.getByRole('link', { name: golf.vin }).getAttribute('href')).toBe(
    `/fleet/${golf.id}`,
  );
});

test('Filter in the URL', async () => {
  const calls = mockApi(() => json(page([])));
  await renderApp('/fleet');
  const select = await screen.findByRole('combobox', { name: 'Status' });
  await choose(select, 'In service');
  expect(where()).toBe('/fleet?status=IN_SERVICE');
  await screen.findByText(/no vehicles match/i);
  expect(calls.at(-1)!.search.get('status')).toBe('IN_SERVICE');
});

test('Filter in the URL survives a reload', async () => {
  const calls = mockApi(() => json(page([golf])));
  await renderApp('/fleet?status=IN_SERVICE');
  const select = await screen.findByRole('combobox', { name: 'Status' });
  expect(select.textContent).toBe('In service');
  expect(calls[0]!.search.get('status')).toBe('IN_SERVICE');
});

test('Empty register', async () => {
  mockApi(() => json(page([])));
  await renderApp('/fleet');
  expect(await screen.findByText('No vehicles yet')).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Register a vehicle' }).getAttribute('href')).toBe(
    '/fleet/new',
  );
});

test('Empty filter result', async () => {
  mockApi(() => json(page([])));
  await renderApp('/fleet?status=SOLD');
  expect(await screen.findByText(/no vehicles match/i)).toBeTruthy();
  const clear = screen.getByRole(/** link or button */ 'button', { name: 'Clear filter' });
  fireEvent.click(clear);
  expect(where()).toBe('/fleet');
});

test('Page beyond the last', async () => {
  mockApi(() => json(page([], { page: 5, total: 25 })));
  await renderApp('/fleet?page=5');
  expect(await screen.findByText(/no vehicles match/i)).toBeTruthy();
  const first = screen.getByRole('link', { name: /first page/i });
  expect(['/fleet', '/fleet?page=0']).toContain(first.getAttribute('href'));
});

test('Loading and error', async () => {
  const slow = deferred<Response>();
  let n = 0;
  mockApi(() => (n++ === 0 ? slow.promise : json(page([golf]))));
  await renderApp('/fleet');
  const table = await screen.findByRole('table');
  expect(table.getAttribute('aria-busy')).toBe('true');
  slow.resolve(problem(500));
  const alert = await screen.findByRole('alert');
  expect(alert).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
  expect(await screen.findByRole('link', { name: golf.vin })).toBeTruthy();
});
