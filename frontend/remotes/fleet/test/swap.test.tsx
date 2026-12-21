// Contract, `fleet-ui` "Swap a vehicle from the detail" (design D10, ADR 0019), detail at `/fleet/<id>` of the leased
// vehicle of `vehicle-returning.json` with list price 24000.00, handover mileage 12, version 5 and no open return;
// replacements from `vehicle-in-stock-list.json`; the swap from `vehicle-swap.json`. Assumed beyond the specs:
// - "Swap vehicle" (button) shows for fleet-manager and admin once today in Berlin >= `leaseStartDate`; before it the
//   text "A return is possible from {date}" and no button. Only `Date` is faked, timers stay real.
// - the button opens a dialog named "Swap vehicle" (h2 of that name) with "Close", "Cancel", "Continue"; inside it a
//   native select (role combobox) "Replacement vehicle" whose options are "{make} {model} · {VIN} · {listPrice}" with
//   the vehicle id as value (any placeholder option has no " · " in its name), the band as text "{lower} to {upper}",
//   the textbox "Odometer (km)" and the damage rows of the return form ("Add damage", "Damage n description",
//   "Damage n amount (EUR)", "Remove damage n").
// - the in-stock list is read with status=IN_STOCK, minListPrice, maxListPrice (plain decimals), size=100 and page=0,
//   1, ... until `total` is reached; the stub keeps only the vehicles inside the band, like the server.
// - POST /api/fleet/vehicles/<id>/swap `{version, replacementVehicleId, odometerKm (number), damages: [{description,
//   amount}]}` answered 201 with the swap; GET /api/fleet/swaps/<id> answers the same swap; afterwards the old
//   vehicle is read as IN_SERVICE.
// - "Continue" on a valid form shows the confirmation text in the same dialog with "Back" and "Confirm".
// - 422 on `replacementVehicleId` / `odometerKm` and 400 on `damages[0].amount` come as `errors: [{field, message}]`;
//   the field gets aria-invalid="true", its message by aria-describedby, and focus; 409: the dialog's alert
//   /changed meanwhile/i, the vehicle and the in-stock list are read again and the typed values stay.
// - the result is page text "Vehicle swapped. The contract now uses {VIN}." (the VIN may be a link to
//   `/fleet/<replacement id>`), then the facts: swap date, odometer "7,512 km", km driven "7,500 km", damages total.
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import inStock from '../../../fixtures/vehicle-in-stock-list.json' with { type: 'json' };
import returning from '../../../fixtures/vehicle-returning.json' with { type: 'json' };
import returned from '../../../fixtures/vehicle-return.json' with { type: 'json' };
import swap from '../../../fixtures/vehicle-swap.json' with { type: 'json' };
import {
  admin,
  dialogAlert,
  dialogEl,
  errorOf,
  escape,
  json,
  mockApi,
  pageAlertText,
  problem,
  renderApp,
  sales,
  stockCar,
  stockPage,
} from './helpers';
import type { Call, Vehicle } from './helpers';
import type { User } from '@erp/auth';

const leased = {
  ...returning,
  listPrice: '24000.00',
  leaseListPrice: '24000.00',
  mileageKm: 12,
  version: 5,
  returnId: undefined,
};
const afterSwap = {
  ...leased,
  status: 'IN_SERVICE',
  mileageKm: 7512,
  version: 6,
  contractId: null,
  leaseStartDate: null,
};
const url = `/fleet/${leased.id}`;
const api = `/api/fleet/vehicles/${leased.id}`;
const replacement = inStock.items.find((v) => v.id === swap.newVehicleId)!;
const stock = inStock.items as Vehicle[];
const accountant: User = { username: 'accountant', name: 'Accountant', roles: ['accountant'] };
const creditOfficer: User = { username: 'credit', name: 'Credit', roles: ['credit-officer'] };

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date('2027-05-10T10:00:00Z') });
});
afterEach(() => vi.useRealTimers());

const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');
const vehicleGets = (calls: Call[]) => calls.filter((c) => c.method === 'GET' && c.path === api);
const stockGets = (calls: Call[]) =>
  calls.filter((c) => c.method === 'GET' && c.path === '/api/fleet/vehicles');
const inDlg = () => within(dialogEl());
const button = (name: string) => inDlg().getByRole('button', { name }) as HTMLButtonElement;
const field = (name: string) => screen.getByRole('textbox', { name }) as HTMLInputElement;
const choice = () =>
  screen.getByRole('combobox', { name: 'Replacement vehicle' }) as HTMLSelectElement;
const optionNames = () =>
  within(choice())
    .getAllByRole('option')
    .map((o) => o.textContent ?? '')
    .filter((t) => t.includes(' · '));
const type = (name: string, value: string) => fireEvent.change(field(name), { target: { value } });
const add = () => fireEvent.click(screen.getByRole('button', { name: 'Add damage' }));
const cont = () => fireEvent.click(button('Continue'));
const confirmText = (vin: string, goesTo = 'In service') =>
  `Swap the vehicle? The contract continues with ${vin}. The old vehicle goes to ${goesTo}, and excess km and damages are billed on a separate invoice. This cannot be undone.`;
const textOf = (text: string) =>
  screen.findByText(
    (_, el) => el?.textContent === text && ![...el.children].some((c) => c.textContent === text),
  );

type Reply = (c: Call, calls: Call[]) => Response | undefined;
function api2(
  {
    vehicle = leased,
    cars = stock,
    post,
  }: { vehicle?: object; cars?: Vehicle[]; post?: Reply } = {},
  user?: User,
) {
  let swapped = false;
  let rejected = false;
  const calls = mockApi((c) => {
    if (c.method === 'POST') {
      const reply = post?.(c, calls);
      if (reply) rejected = true;
      else swapped = true;
      return reply ?? json(swap, 201);
    }
    if (c.path.startsWith('/api/fleet/swaps/')) return json(swap);
    if (c.path === '/api/fleet/vehicles') return stockPage(c, cars);
    // after a rejected swap the car is still leased, one version later
    if (rejected) return json({ ...vehicle, version: 6 });
    return json(swapped ? afterSwap : vehicle);
  }, user);
  return calls;
}

async function openForm(opts: Parameters<typeof api2>[0] = {}) {
  const calls = api2(opts);
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Swap vehicle' }));
  await screen.findByRole('dialog', { name: 'Swap vehicle' });
  await waitFor(() => expect(stockGets(calls).length).toBeGreaterThan(0));
  return calls;
}

const pick = async (id = replacement.id) => {
  await screen.findByRole('option', { name: new RegExp(replacement.vin) });
  fireEvent.change(choice(), { target: { value: id } });
};

async function fillForm(damage = true) {
  await pick();
  type('Odometer (km)', '7512');
  if (damage) {
    add();
    type('Damage 1 description', 'Dented door');
    type('Damage 1 amount (EUR)', '420.00');
  }
}

async function toStep(opts: Parameters<typeof api2>[0] = {}, damage = true) {
  const calls = await openForm(opts);
  await fillForm(damage);
  cont();
  await screen.findByText(confirmText(replacement.vin, damage ? 'In service' : 'In stock'));
  return calls;
}

test('Swap a vehicle', async () => {
  const calls = await openForm();
  const dialog = screen.getByRole('dialog', { name: 'Swap vehicle' });
  expect(within(dialog).getByRole('heading', { level: 2, name: 'Swap vehicle' })).toBeTruthy();
  await fillForm();
  expect(
    screen.getByRole('option', {
      name: `Volkswagen Golf · ${replacement.vin} · ${replacement.listPrice}`,
    }),
  ).toBeTruthy();
  expect(posts(calls)).toHaveLength(0);
  cont();
  await screen.findByText(confirmText(replacement.vin));
  expect(posts(calls)).toHaveLength(0);
  fireEvent.click(button('Confirm'));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  await textOf(`Vehicle swapped. The contract now uses ${replacement.vin}.`);
  expect(posts(calls)).toHaveLength(1);
  const post = posts(calls)[0]!;
  expect(post.path).toBe(`${api}/swap`);
  expect(post.body!.version).toBe(5);
  expect(post.body!.replacementVehicleId).toBe(replacement.id);
  expect(post.body!.odometerKm).toBe(7512);
  const damages = post.body!.damages as { description: string; amount: string | number }[];
  expect(damages.map((d) => [d.description, Number(d.amount)])).toEqual([['Dented door', 420]]);
  const link = screen
    .getAllByRole('link')
    .find((a) => a.getAttribute('href') === `/fleet/${replacement.id}`);
  expect(link).toBeTruthy();
  for (const fact of [/2027-05-10/, /7,512 km/, /7,500 km/, /420\.00/])
    expect(screen.getAllByText(fact).length).toBeGreaterThan(0);
  expect(screen.queryByRole('button', { name: 'Swap vehicle' })).toBeNull();
});

test('Only cars in the band are offered', async () => {
  const cars = [
    stockCar(1, '21600.00'),
    stockCar(2, '26400.00'),
    stockCar(3, '21599.99'),
    stockCar(4, '26400.01'),
  ];
  const calls = await openForm({ cars });
  await screen.findByRole('option', { name: new RegExp(cars[0]!.vin) });
  const request = stockGets(calls)[0]!;
  expect(request.search.get('status')).toBe('IN_STOCK');
  expect(request.search.get('minListPrice')).toBe('21600.00');
  expect(request.search.get('maxListPrice')).toBe('26400.00');
  expect(optionNames()).toHaveLength(2);
  expect(optionNames().join('|')).toContain(cars[0]!.vin);
  expect(optionNames().join('|')).toContain(cars[1]!.vin);
});

test('Band of a price with cents', async () => {
  const calls = await openForm({
    vehicle: { ...leased, listPrice: '24000.05', leaseListPrice: '24000.05' },
    cars: [
      stockCar(1, '21600.05'),
      stockCar(2, '26400.05'),
      stockCar(3, '21600.04'),
      stockCar(4, '26400.06'),
    ],
  });
  await screen.findByRole('option', { name: /WVWZZZ1JZXW000001/ });
  expect(dialogEl().textContent).toContain(
    'Price band: 21600.05 to 26400.05 EUR, from the leased price 24000.05',
  );
  const request = stockGets(calls)[0]!;
  expect(request.search.get('minListPrice')).toBe('21600.05');
  expect(request.search.get('maxListPrice')).toBe('26400.05');
  expect(optionNames()).toHaveLength(2);
});

test('Band after an earlier swap', async () => {
  const calls = await openForm({
    vehicle: { ...leased, listPrice: '26400.00', leaseListPrice: '24000.00' },
    cars: [stockCar(1, '21600.00'), stockCar(2, '26400.00'), stockCar(3, '26400.01')],
  });
  await screen.findByRole('option', { name: /WVWZZZ1JZXW000001/ });
  expect(dialogEl().textContent).toContain(
    'Price band: 21600.00 to 26400.00 EUR, from the leased price 24000.00',
  );
  const request = stockGets(calls)[0]!;
  expect(request.search.get('minListPrice')).toBe('21600.00');
  expect(request.search.get('maxListPrice')).toBe('26400.00');
  expect(optionNames()).toHaveLength(2);
});

test('Lease list price missing', async () => {
  const noPrice = { ...leased, leaseListPrice: undefined };
  const calls = api2({ vehicle: noPrice });
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Swap vehicle' }));
  await screen.findByRole('dialog', { name: 'Swap vehicle' });
  await waitFor(() =>
    expect(dialogEl().textContent).toContain('The replacement vehicles could not be loaded.'),
  );
  expect(stockGets(calls)).toHaveLength(0);
  const next = screen.queryByRole('button', { name: 'Continue' }) as HTMLButtonElement | null;
  if (next && !next.disabled) {
    type('Odometer (km)', '7512');
    fireEvent.click(next);
  }
  await new Promise((r) => setTimeout(r, 20));
  expect(screen.queryByText(/swap the vehicle\?/i)).toBeNull();
  expect(posts(calls)).toHaveLength(0);
});

test('More than one page in the band', async () => {
  const cars = Array.from({ length: 150 }, (_, i) => stockCar(i + 1, '24000.00'));
  const calls = await openForm({ cars });
  await waitFor(() => expect(optionNames()).toHaveLength(150));
  const pages = stockGets(calls).map((c) => c.search.get('page') ?? '0');
  expect(pages).toContain('0');
  expect(pages).toContain('1');
  for (const c of stockGets(calls)) expect(c.search.get('size')).toBe('100');
});

test('Nothing to swap to', async () => {
  const calls = await openForm({ cars: [] });
  await waitFor(() =>
    expect(dialogEl().textContent).toContain('No vehicle in stock between 21600.00 and 26400.00'),
  );
  expect(optionNames()).toHaveLength(0);
  const next = screen.queryByRole('button', { name: 'Continue' }) as HTMLButtonElement | null;
  if (next && !next.disabled) {
    type('Odometer (km)', '7512');
    fireEvent.click(next);
  }
  await new Promise((r) => setTimeout(r, 20));
  expect(screen.queryByText(/swap the vehicle\?/i)).toBeNull();
  expect(posts(calls)).toHaveLength(0);
});

test('Confirmation text', async () => {
  await toStep();
  const text = screen.getByText(confirmText(replacement.vin));
  expect(dialogEl().contains(text)).toBe(true);
  expect(screen.getByRole('dialog', { name: 'Swap vehicle' })).toBeTruthy();
  expect(inDlg().queryAllByRole('button', { name: 'Swap vehicle' })).toHaveLength(0);
  expect(button('Back')).toBeTruthy();
  expect(button('Confirm')).toBeTruthy();
});

test('Confirmation text without damages says In stock', async () => {
  await toStep({}, false);
  expect(screen.getByText(confirmText(replacement.vin, 'In stock'))).toBeTruthy();
});

test('Cancel keeps the input', async () => {
  const calls = await toStep();
  fireEvent.click(button('Back'));
  await waitFor(() => expect(screen.queryByText(/swap the vehicle\?/i)).toBeNull());
  expect(posts(calls)).toHaveLength(0);
  expect(screen.getByRole('dialog', { name: 'Swap vehicle' })).toBeTruthy();
  expect(choice().value).toBe(replacement.id);
  expect(field('Odometer (km)').value).toBe('7512');
  expect(field('Damage 1 description').value).toBe('Dented door');
  expect(field('Damage 1 amount (EUR)').value).toBe('420.00');
});

test('Escape on the confirmation step steps back and keeps the input', async () => {
  const calls = await toStep();
  escape();
  await waitFor(() => expect(screen.queryByText(/swap the vehicle\?/i)).toBeNull());
  expect(screen.getByRole('dialog', { name: 'Swap vehicle' })).toBeTruthy();
  expect(field('Odometer (km)').value).toBe('7512');
  expect(posts(calls)).toHaveLength(0);
});

test('Invalid input is caught before sending', async () => {
  const calls = await openForm();
  await pick();
  type('Odometer (km)', '');
  cont();
  await waitFor(() => expect(field('Odometer (km)').getAttribute('aria-invalid')).toBe('true'));
  expect(errorOf(field('Odometer (km)'))).not.toBe('');
  expect(document.activeElement).toBe(field('Odometer (km)'));
  expect(screen.queryByText(/swap the vehicle\?/i)).toBeNull();
  expect(posts(calls)).toHaveLength(0);
});

test('Server rejects the swap: 422 on the replacement', async () => {
  await toStep({
    post: () =>
      problem(422, {
        errors: [{ field: 'replacementVehicleId', message: 'The replacement is outside the band' }],
      }),
  });
  fireEvent.click(button('Confirm'));
  await waitFor(() => expect(choice().getAttribute('aria-invalid')).toBe('true'));
  expect(errorOf(choice())).toMatch(/outside the band/);
  expect(document.activeElement).toBe(choice());
  expect(screen.queryByText(/swap the vehicle\?/i)).toBeNull();
  expect(screen.getByRole('dialog', { name: 'Swap vehicle' })).toBeTruthy();
  expect(pageAlertText()).toBe('');
});

test('Server rejects the swap: 422 on the odometer', async () => {
  await toStep({
    post: () =>
      problem(422, {
        errors: [{ field: 'odometerKm', message: 'Odometer 7512 is below the recorded mileage' }],
      }),
  });
  fireEvent.click(button('Confirm'));
  await waitFor(() => expect(field('Odometer (km)').getAttribute('aria-invalid')).toBe('true'));
  expect(errorOf(field('Odometer (km)'))).toMatch(/below/);
  expect(document.activeElement).toBe(field('Odometer (km)'));
  expect(screen.getByRole('dialog', { name: 'Swap vehicle' })).toBeTruthy();
});

test('Server rejects the swap: 400 on a damage field', async () => {
  await toStep({
    post: () =>
      problem(400, {
        errors: [{ field: 'damages[0].amount', message: 'Amount must be at most 20000.00' }],
      }),
  });
  fireEvent.click(button('Confirm'));
  await waitFor(() =>
    expect(field('Damage 1 amount (EUR)').getAttribute('aria-invalid')).toBe('true'),
  );
  expect(errorOf(field('Damage 1 amount (EUR)'))).toMatch(/at most 20000/);
  expect(document.activeElement).toBe(field('Damage 1 amount (EUR)'));
  expect(screen.getByRole('dialog', { name: 'Swap vehicle' })).toBeTruthy();
});

test('Server rejects the swap: 409 reloads the vehicle and the replacements', async () => {
  const calls = await toStep({ post: () => problem(409) });
  const vehicleBefore = vehicleGets(calls).length;
  const stockBefore = stockGets(calls).length;
  fireEvent.click(button('Confirm'));
  await waitFor(() => expect(dialogAlert()).toMatch(/changed meanwhile/i));
  expect(pageAlertText()).toBe('');
  await waitFor(() => expect(vehicleGets(calls).length).toBeGreaterThan(vehicleBefore));
  await waitFor(() => expect(stockGets(calls).length).toBeGreaterThan(stockBefore));
  expect(screen.getByRole('dialog', { name: 'Swap vehicle' })).toBeTruthy();
  expect(field('Odometer (km)').value).toBe('7512');
});

test('Lease not started', async () => {
  vi.setSystemTime(new Date('2026-12-31T22:30:00Z')); // 23:30 on 2026-12-31 in Berlin
  api2();
  await renderApp(url);
  expect(await screen.findByText('A return is possible from 2027-01-01')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Swap vehicle' })).toBeNull();
});

test('On the start date in Berlin', async () => {
  vi.setSystemTime(new Date('2026-12-31T23:30:00Z')); // 00:30 on 2027-01-01 in Berlin
  api2();
  await renderApp(url);
  expect(await screen.findByRole('button', { name: 'Swap vehicle' })).toBeTruthy();
});

test('Admin may swap', async () => {
  mockApi((c) => (c.path === '/api/fleet/vehicles' ? stockPage(c, stock) : json(leased)), admin);
  await renderApp(url);
  expect(await screen.findByRole('button', { name: 'Swap vehicle' })).toBeTruthy();
});

test.each([
  ['sales', sales],
  ['accountant', accountant],
  ['credit-officer', creditOfficer],
])('Read-only users: %s', async (_name, user) => {
  mockApi(() => json(leased), user);
  await renderApp(url);
  await screen.findByText(leased.vin);
  expect(screen.queryByRole('button', { name: 'Swap vehicle' })).toBeNull();
  expect(screen.queryByRole('combobox', { name: 'Replacement vehicle' })).toBeNull();
});

test('Open returns: no Swap vehicle', async () => {
  mockApi((c) => (c.path.startsWith('/api/fleet/returns/') ? json(returned) : json(returning)));
  await renderApp(url);
  await screen.findByText(/Return recorded/);
  expect(screen.queryByRole('button', { name: 'Swap vehicle' })).toBeNull();
});
