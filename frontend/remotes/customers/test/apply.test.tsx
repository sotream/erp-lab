// New application form at `/customers/<id>/apply`. UI assumptions (implementation must match):
// - Loads GET /api/fleet/vehicles?status=IN_STOCK&size=100 (page body of {id,vin,make,model,listPrice,...}).
// - Heading "New application". A select (combobox) labelled "Vehicle" with a placeholder option and one option per
//   vehicle whose text contains VIN, make, model and list price; option value is the vehicle id. Nothing preselected.
// - Number inputs labelled "Term (months)", "Down payment", "Monthly income", "Monthly obligations".
// - The estimate is an <output> (role status) named "Monthly estimate" with the value text (e.g. "400.00"); it is
//   absent while the term is outside 12..60, or any field or the vehicle is empty.
// - Button "Submit application". POST /api/applications with {customerId, vehicleId, termMonths: number, amounts}
//   (amount values compared via Number()). On 201 the location becomes /customers/applications/<id>.
// - No vehicle: text /no vehicle is available/i and the submit button is disabled.
// - 409: role alert with "This vehicle is no longer in stock", entered values kept.
// - 422 {errors:[{field,message}]}: message next to the field (aria-describedby, aria-invalid).
import { choose, open as openSelect } from '@erp/ui/testing';
import { fireEvent, screen } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  decidedApp,
  errorOf,
  fullApp,
  inStockCar,
  json,
  mockApi,
  olena,
  page,
  problem,
  renderApp,
  where,
  type Call,
} from './helpers';

const url = `/customers/${olena.id}/apply`;
const fill = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');

function api(post: () => Response = () => json(fullApp, 201), cars: unknown[] = [inStockCar]) {
  return mockApi((c) => {
    if (c.method === 'POST') return post();
    if (c.path === '/api/fleet/vehicles') return json(page(cars));
    if (c.path === `/api/customers/${olena.id}`) return json(olena);
    if (c.path === `/api/applications/${fullApp.id}`) return json(fullApp);
    return problem(404);
  });
}

async function open() {
  await renderApp(url);
  await screen.findByRole('combobox', { name: 'Vehicle' });
}

async function fillAll(down = '4800.00', term = '48') {
  await choose(screen.getByRole('combobox', { name: 'Vehicle' }), new RegExp(inStockCar.vin));
  fill('Term (months)', term);
  fill('Down payment', down);
  fill('Monthly income', '5200.00');
  fill('Monthly obligations', '310.00');
}

test('Submit and see the decision', async () => {
  const calls = api();
  await open();
  await fillAll();
  fireEvent.click(screen.getByRole('button', { name: 'Submit application' }));
  expect(await screen.findByText(/Monthly burden 13\.65%/)).toBeTruthy();
  expect(where()).toBe(`/customers/applications/${fullApp.id}`);
  const body = posts(calls)[0]!.body!;
  expect(posts(calls)[0]!.path).toBe('/api/applications');
  expect(body.customerId).toBe(olena.id);
  expect(body.vehicleId).toBe(inStockCar.id);
  expect(body.termMonths).toBe(48);
  expect(Number(body.downPayment)).toBe(4800);
  expect(Number(body.monthlyIncome)).toBe(5200);
  expect(Number(body.monthlyObligations)).toBe(310);
});

test('Vehicle picker lists in-stock vehicles', async () => {
  const calls = api();
  await open();
  openSelect(screen.getByRole('combobox', { name: 'Vehicle' }));
  const opt = await screen.findByRole('option', { name: /WVWZZZ1KZAW000001/ });
  expect(opt.textContent).toMatch(/Volkswagen/);
  expect(opt.textContent).toMatch(/Golf/);
  expect(opt.textContent).toMatch(/24,?000\.00/);
  const list = calls.find((c) => c.path === '/api/fleet/vehicles')!;
  expect(list.search.get('status')).toBe('IN_STOCK');
  expect(list.search.get('size')).toBe('100');
});

test('Estimate while typing', async () => {
  api();
  await open();
  const estimate = () => screen.queryByRole('status', { name: 'Monthly estimate' });
  await fillAll();
  expect(estimate()?.textContent).toMatch(/400\.00/);
  fill('Term (months)', '11');
  expect(estimate()).toBeNull();
  fill('Term (months)', '61');
  expect(estimate()).toBeNull();
  fill('Term (months)', '48');
  expect(estimate()?.textContent).toMatch(/400\.00/);
  fill('Down payment', '');
  expect(estimate()).toBeNull();
});

test('No vehicle in stock', async () => {
  const calls = api(undefined, []);
  await renderApp(url);
  expect(await screen.findByText(/no vehicle is available/i)).toBeTruthy();
  const submit = screen.getByRole('button', { name: 'Submit application' });
  expect((submit as HTMLButtonElement).disabled).toBe(true);
  fireEvent.click(submit);
  expect(posts(calls)).toHaveLength(0);
});

test('Vehicle taken meanwhile', async () => {
  api(() => problem(409));
  await open();
  await fillAll();
  fireEvent.click(screen.getByRole('button', { name: 'Submit application' }));
  const alert = await screen.findByRole('alert');
  expect(alert.textContent).toContain('This vehicle is no longer in stock');
  expect((screen.getByLabelText('Down payment') as HTMLInputElement).value).toBe('4800.00');
  expect((screen.getByLabelText('Term (months)') as HTMLInputElement).value).toBe('48');
  expect(screen.getByRole('combobox', { name: 'Vehicle' }).textContent).toContain(inStockCar.vin);
});

test('Field errors', async () => {
  api(() =>
    problem(422, { errors: [{ field: 'downPayment', message: 'Must not exceed the list price' }] }),
  );
  await open();
  await fillAll('30000.00');
  fireEvent.click(screen.getByRole('button', { name: 'Submit application' }));
  await screen.findByText(/must not exceed the list price/i);
  const down = screen.getByLabelText('Down payment');
  expect(errorOf(down)).toMatch(/must not exceed/i);
  expect(down.getAttribute('aria-invalid')).toBe('true');
  expect(errorOf(screen.getByLabelText('Monthly income'))).toBe('');
  expect((down as HTMLInputElement).value).toBe('30000.00');
});

test('Submit and see an approved decision', async () => {
  mockApi((c) => {
    if (c.method === 'POST') return json({ ...decidedApp, decision: null, version: 0 }, 201);
    if (c.path === '/api/fleet/vehicles') return json(page([inStockCar]));
    if (c.path === `/api/applications/${decidedApp.id}`)
      return json({ ...decidedApp, decision: null, version: 0 });
    return json(olena);
  });
  await open();
  await fillAll();
  fireEvent.click(screen.getByRole('button', { name: 'Submit application' }));
  expect((await screen.findAllByText('Approved')).length).toBeGreaterThan(0);
});
