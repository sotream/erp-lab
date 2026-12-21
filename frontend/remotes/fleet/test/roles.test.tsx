// Contract, `fleet-ui` "Write actions follow the user's roles" (design D5/D7):
// - the user comes from `/api/me` (answered by mockApi, default fleet-manager) through `@erp/auth`.
// - only fleet-manager and admin see "Add vehicle", "Register a vehicle", the register form, status actions and
//   the "Record mileage" button. Others see the same data read-only.
// - `/fleet/new` for others: text /only fleet managers can register vehicles/i, no form.
// - API 403 on an action: text "You are not allowed to do that." and the vehicle stays as it was.
// - API 401: `login()` from `@erp/auth` runs (sessionStorage return path).
import { RETURN_TO_KEY } from '@erp/auth';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test } from 'vitest';
import {
  admin,
  dialogAlert,
  golf,
  json,
  mockApi,
  openMileage,
  page,
  pageAlertText,
  problem,
  renderApp,
  sales,
  save,
} from './helpers';

const detail = `/fleet/${golf.id}`;
const writeControl = /add vehicle|register a vehicle/i;

beforeEach(() => sessionStorage.clear());

test('Read-only for sales (list)', async () => {
  mockApi(() => json(page([golf])), sales);
  await renderApp('/fleet');
  expect(await screen.findByRole('link', { name: golf.vin })).toBeTruthy();
  expect(screen.queryByRole('link', { name: writeControl })).toBeNull();
  expect(screen.queryByRole('button', { name: writeControl })).toBeNull();
});

test('Read-only for sales (empty list has no register link)', async () => {
  mockApi(() => json(page([])), sales);
  await renderApp('/fleet');
  await screen.findByText(/no vehicles yet/i);
  expect(screen.queryByRole('link', { name: writeControl })).toBeNull();
});

test('Read-only for sales (detail)', async () => {
  mockApi(() => json(golf), sales);
  await renderApp(detail);
  expect(await screen.findByText(golf.vin)).toBeTruthy();
  expect(screen.queryAllByRole('button')).toHaveLength(0);
  expect(screen.queryByRole('button', { name: 'Record mileage' })).toBeNull();
  expect(screen.queryByLabelText('Mileage reading')).toBeNull();
});

test('Fleet manager sees the add action', async () => {
  mockApi(() => json(page([golf])));
  await renderApp('/fleet');
  await screen.findByRole('link', { name: golf.vin });
  expect(screen.getByRole('link', { name: /add vehicle/i })).toBeTruthy();
});

test('Admin implies write access', async () => {
  mockApi(() => json(golf), admin);
  await renderApp(detail);
  expect(await screen.findByRole('button', { name: 'Send to service' })).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Record mileage' })).toBeTruthy();
});

test('Register form forbidden', async () => {
  const calls = mockApi(() => json({}), sales);
  await renderApp('/fleet/new');
  expect(await screen.findByText(/only fleet managers can register vehicles/i)).toBeTruthy();
  expect(screen.queryByLabelText('VIN')).toBeNull();
  expect(screen.queryByRole('button', { name: /^register/i })).toBeNull();
  expect(calls).toHaveLength(0);
});

test('API forbids anyway (status move)', async () => {
  mockApi((c) => (c.method === 'POST' ? problem(403) : json(golf)));
  await renderApp(detail);
  fireEvent.click(await screen.findByRole('button', { name: 'Send to service' }));
  expect(await screen.findByText('You are not allowed to do that.')).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Send to service' })).toBeTruthy();
  expect(screen.getByText('In stock')).toBeTruthy();
});

test('API forbids anyway (mileage)', async () => {
  mockApi((c) => (c.method === 'POST' ? problem(403) : json(golf)));
  await renderApp(detail);
  fireEvent.change(await openMileage(), { target: { value: '13000' } });
  save();
  await waitFor(() => expect(dialogAlert()).toBe('You are not allowed to do that.'));
  expect(pageAlertText()).toBe('');
  expect(screen.queryByText('13,000 km')).toBeNull();
  expect((screen.getByLabelText('Mileage reading') as HTMLInputElement).value).toBe('13000');
});

test('API forbids anyway (register)', async () => {
  mockApi((c) => (c.method === 'POST' ? problem(403) : json(golf)));
  await renderApp('/fleet/new');
  for (const [label, value] of [
    ['VIN', 'WVWZZZ1KZAW000001'],
    ['Make', 'Volkswagen'],
    ['Model', 'Golf'],
    ['Year', '2024'],
    ['List price', '28990.00'],
    ['Mileage', '12'],
  ] as const)
    fireEvent.change(screen.getByLabelText(label), { target: { value } });
  fireEvent.click(screen.getByRole('button', { name: /^register/i }));
  expect(await screen.findByText('You are not allowed to do that.')).toBeTruthy();
  expect((screen.getByLabelText('Model') as HTMLInputElement).value).toBe('Golf');
});

test('Session expired during work', async () => {
  history.pushState({}, '', detail);
  mockApi((c) => (c.method === 'POST' ? problem(401) : json(golf)));
  await renderApp(detail);
  fireEvent.click(await screen.findByRole('button', { name: 'Send to service' }));
  await screen.findByRole('button', { name: 'Send to service' });
  await new Promise((r) => setTimeout(r, 0));
  expect(sessionStorage.getItem(RETURN_TO_KEY)).toBe(detail);
});
