// Contract, register form at `/fleet/new` (labels VIN, Make, Model, Year, List price, Mileage):
// - Heading "Register a vehicle"; one submit button named /^register/i that is the only button on the page.
// - POST /api/fleet/vehicles with JSON {vin, make, model, year, listPrice, mileageKm} (numbers as numbers).
// - Field errors: via aria-describedby (see helpers). 409 -> VIN error /already registered/i.
//   400 problem body {errors:[{field,message}]} -> message on the field.
// - 5xx / network failure: role `alert` /not registered/i, values kept, submit enabled again.
// - Success: 201 + vehicle body -> location /fleet/<id>, detail shows the VIN.
import { fireEvent, screen } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  deferred,
  errorOf,
  golf,
  json,
  mockApi,
  problem,
  renderApp,
  where,
  type Call,
} from './helpers';

const fill = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });

function fillValid() {
  fill('VIN', 'WVWZZZ1KZAW000001');
  fill('Make', 'Volkswagen');
  fill('Model', 'Golf');
  fill('Year', '2024');
  fill('List price', '28990.00');
  fill('Mileage', '12');
}

const submit = () => screen.getByRole('button', { name: /^register/i });
const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');

test('Client-side validation', async () => {
  const calls = mockApi(() => json({}));
  await renderApp('/fleet/new');
  fillValid();
  fill('VIN', 'WVWZZZ1KZA');
  fill('Model', '');
  fireEvent.click(submit());
  expect(calls).toHaveLength(0);
  const vin = screen.getByLabelText('VIN');
  const model = screen.getByLabelText('Model');
  expect(vin.getAttribute('aria-invalid')).toBe('true');
  expect(errorOf(vin)).not.toBe('');
  expect(model.getAttribute('aria-invalid')).toBe('true');
  expect(errorOf(model)).not.toBe('');
});

test('Duplicate VIN from the API', async () => {
  mockApi(() => problem(409, { detail: 'VIN WVWZZZ1KZAW000001 exists' }));
  await renderApp('/fleet/new');
  fillValid();
  fireEvent.click(submit());
  await screen.findByText(/already registered/i);
  expect(errorOf(screen.getByLabelText('VIN'))).toMatch(/already registered/i);
  expect((screen.getByLabelText('Model') as HTMLInputElement).value).toBe('Golf');
  expect((screen.getByLabelText('List price') as HTMLInputElement).value).toBe('28990.00');
});

test('API field errors land on their field', async () => {
  mockApi(() => problem(400, { errors: [{ field: 'make', message: 'Make is not accepted' }] }));
  await renderApp('/fleet/new');
  fillValid();
  fireEvent.click(submit());
  await screen.findByText('Make is not accepted');
  expect(errorOf(screen.getByLabelText('Make'))).toBe('Make is not accepted');
});

test('Success', async () => {
  const calls = mockApi((c) => (c.method === 'POST' ? json(golf, 201) : json(golf)));
  await renderApp('/fleet/new');
  fillValid();
  fireEvent.click(submit());
  expect(await screen.findByText(golf.vin)).toBeTruthy();
  expect(where()).toBe(`/fleet/${golf.id}`);
  expect(posts(calls)[0]!.path).toBe('/api/fleet/vehicles');
  expect(posts(calls)[0]!.body).toEqual({
    vin: 'WVWZZZ1KZAW000001',
    make: 'Volkswagen',
    model: 'Golf',
    year: 2024,
    listPrice: '28990.00',
    mileageKm: 12,
  });
});

test('Server error keeps the values', async () => {
  mockApi(() => problem(503));
  await renderApp('/fleet/new');
  fillValid();
  fireEvent.click(submit());
  expect((await screen.findByRole('alert')).textContent).toMatch(/not registered/i);
  expect((screen.getByLabelText('Model') as HTMLInputElement).value).toBe('Golf');
  expect((submit() as HTMLButtonElement).disabled).toBe(false);
});

test('No network keeps the values', async () => {
  mockApi(() => Promise.reject(new TypeError('Failed to fetch')));
  await renderApp('/fleet/new');
  fillValid();
  fireEvent.click(submit());
  expect((await screen.findByRole('alert')).textContent).toMatch(/not registered/i);
  expect((screen.getByLabelText('VIN') as HTMLInputElement).value).toBe('WVWZZZ1KZAW000001');
  expect((submit() as HTMLButtonElement).disabled).toBe(false);
});

test('No double submit', async () => {
  const pending = deferred<Response>();
  const calls = mockApi(() => pending.promise);
  await renderApp('/fleet/new');
  fillValid();
  fireEvent.click(submit());
  fireEvent.click(submit());
  expect(posts(calls)).toHaveLength(1);
  expect((submit() as HTMLButtonElement).disabled).toBe(true);
  pending.resolve(problem(500));
  await screen.findByRole('alert');
});
