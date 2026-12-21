// Contract, `fleet-ui` "Record a return from the detail" (design D10), detail at `/fleet/<id>`. Stubs are built from
// `frontend/fixtures/vehicle-returning.json` (LEASED, lease start 2027-01-01, version 5) and `vehicle-return.json`.
// Assumed beyond the specs (exact texts and wire shapes):
// - the user comes from `/api/me`; "Record return" (button) shows for fleet-manager and admin on a LEASED vehicle
//   without `returnId` once today in Berlin >= `leaseStartDate`; before it the text "A return is possible from
//   {yyyy-MM-dd}". Only `Date` is faked (the Berlin day), timers stay real.
// - "Record return" opens a dialog named "Record return" (spec fleet-ui, ui-dialog; design D1-D4) holding the
//   textbox "Odometer (km)" and the damage rows, with buttons "Close", "Cancel" and "Continue" (submit).
// - rows: textboxes "Damage n description" and "Damage n amount (EUR)", button "Remove damage n"; the button
//   "Add damage" is disabled at 10 rows and the text "Up to 10 damages" is shown then. Amounts are typed as plain
//   decimals.
// - the live total is plain text containing the sum with two decimals ("770.55"), outside any live region.
// - "Continue" on a valid form shows, in the same dialog, the full early-termination text (see "Confirmation text")
//   in a focused element, with buttons "Back" and "Confirm". Escape on that step is the `cancel` event and steps back.
// - POST /api/fleet/vehicles/<id>/return `{version, odometerKm (number), damages: [{description, amount}]}` (amount
//   as string or number: the tests compare Number(amount)), answered 201 with the return.
// - 422 without an `errors` array (detail only) marks and focuses "Odometer (km)"; 400 with `errors` `[{field:
//   'damages[1].amount', message}]` marks and focuses "Damage 2 amount (EUR)"; field errors are elements referenced
//   by aria-describedby with aria-invalid="true".
// - 409: the dialog's alert /changed meanwhile/i and the vehicle is read again; 403: the dialog's alert "You are not
//   allowed to do that." and no recorded return. The page's own alert region stays empty while the dialog is open.
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import returned from '../../../fixtures/vehicle-return.json' with { type: 'json' };
import returning from '../../../fixtures/vehicle-returning.json' with { type: 'json' };
import {
  admin,
  backdrop,
  deferred,
  dialogAlert,
  dialogEl,
  errorOf,
  escape,
  heading,
  json,
  mockApi,
  pageAlertText,
  problem,
  renderApp,
  sales,
} from './helpers';
import type { Call } from './helpers';
import type { User } from '@erp/auth';

const leased = { ...returning, mileageKm: 12, version: 5, returnId: undefined };
const url = `/fleet/${leased.id}`;
const api = `/api/fleet/vehicles/${leased.id}`;
const accountant: User = { username: 'accountant', name: 'Accountant', roles: ['accountant'] };
const creditOfficer: User = { username: 'credit', name: 'Credit', roles: ['credit-officer'] };
const afterReturn = { ...leased, mileageKm: 11262, version: 6, returnId: returned.id };

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date('2027-08-15T10:00:00Z') });
});
afterEach(() => vi.useRealTimers());

const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');
const gets = (calls: Call[]) => calls.filter((c) => c.method === 'GET' && c.path === api);
const field = (name: string) => screen.getByRole('textbox', { name }) as HTMLInputElement;
const odometer = () => field('Odometer (km)');
const type = (name: string, value: string) => fireEvent.change(field(name), { target: { value } });
const add = () => fireEvent.click(screen.getByRole('button', { name: 'Add damage' }));
const inDlg = () => within(dialogEl());
const button = (name: string) => inDlg().getByRole('button', { name }) as HTMLButtonElement;
const cont = () => fireEvent.click(button('Continue'));
const confirmText =
  'Record the return? The contract will be closed and this cannot be undone. A return before the contract end can be an early termination: the final invoice then adds the remaining principal of the installments not yet issued and a 3 % penalty.';
const stepShown = () => screen.queryByText(confirmText) !== null;

async function openForm(user = undefined as User | undefined, vehicle: object = leased) {
  const calls = mockApi((c) => {
    if (c.method === 'POST') return json(returned, 201);
    if (c.path.startsWith('/api/fleet/returns/')) return json(returned);
    return json(calls.some((x) => x.method === 'POST') ? afterReturn : vehicle);
  }, user);
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Record return' }));
  await screen.findByRole('textbox', { name: 'Odometer (km)' });
  return calls;
}

async function fillTwoDamages() {
  type('Odometer (km)', '11262');
  add();
  type('Damage 1 description', 'Scratch on the rear bumper');
  type('Damage 1 amount (EUR)', '350.00');
  add();
  type('Damage 2 description', 'Cracked windscreen');
  type('Damage 2 amount (EUR)', '420.55');
}

test('Record a return', async () => {
  const calls = await openForm();
  await fillTwoDamages();
  expect(screen.getAllByText(/770\.55/).length).toBeGreaterThan(0);
  expect(posts(calls)).toHaveLength(0);
  cont();
  await screen.findByText(confirmText);
  expect(posts(calls)).toHaveLength(0);
  fireEvent.click(button('Confirm'));
  await screen.findByText(
    'Return recorded. Waiting for the final invoice and the contract to close.',
  );
  expect(screen.queryByRole('dialog')).toBeNull();
  await waitFor(() => expect(document.activeElement).toBe(heading()));
  expect(posts(calls)).toHaveLength(1);
  const post = posts(calls)[0]!;
  expect(post.path).toBe(`${api}/return`);
  expect(post.body!.version).toBe(5);
  expect(post.body!.odometerKm).toBe(11262);
  const damages = post.body!.damages as { description: string; amount: string | number }[];
  expect(damages.map((d) => [d.description, Number(d.amount)])).toEqual([
    ['Scratch on the rear bumper', 350],
    ['Cracked windscreen', 420.55],
  ]);
  expect(screen.queryByRole('button', { name: 'Record return' })).toBeNull();
});

test('Record a return without damages', async () => {
  const calls = await openForm();
  type('Odometer (km)', '11262');
  cont();
  await screen.findByText(confirmText);
  fireEvent.click(button('Confirm'));
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  expect(posts(calls)[0]!.body!.damages).toEqual([]);
});

test('Damage lines', async () => {
  await openForm();
  const addButton = () => screen.getByRole('button', { name: 'Add damage' }) as HTMLButtonElement;
  for (let i = 0; i < 9; i++) add();
  expect(addButton().disabled).toBe(false);
  expect(screen.queryByText('Up to 10 damages')).toBeNull();
  add();
  expect(addButton().disabled).toBe(true);
  expect(screen.getByText('Up to 10 damages')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Remove damage 4' }));
  expect(addButton().disabled).toBe(false);
  expect(screen.queryByText('Up to 10 damages')).toBeNull();
  expect(screen.getAllByRole('button', { name: /^Remove damage/ })).toHaveLength(9);
});

test('Damage rows have their own names', async () => {
  await openForm();
  for (let i = 0; i < 3; i++) add();
  for (const n of [1, 2, 3]) {
    expect(screen.getByRole('textbox', { name: `Damage ${n} description` })).toBeTruthy();
    expect(screen.getByRole('textbox', { name: `Damage ${n} amount (EUR)` })).toBeTruthy();
    expect(screen.getByRole('button', { name: `Remove damage ${n}` })).toBeTruthy();
  }
  type('Damage 1 amount (EUR)', '350.00');
  type('Damage 2 amount (EUR)', '420.55');
  const total = screen.getAllByText(/770\.55/)[0]!;
  expect(total.closest('[role="status"], [role="alert"], [aria-live], output')).toBeNull();
});

test('Focus after adding and removing', async () => {
  await openForm();
  add();
  await waitFor(() => expect(document.activeElement).toBe(field('Damage 1 description')));
  add();
  await waitFor(() => expect(document.activeElement).toBe(field('Damage 2 description')));
  fireEvent.click(screen.getByRole('button', { name: 'Remove damage 1' }));
  await waitFor(() => expect(document.activeElement).toBe(field('Damage 1 description')));
  expect(screen.queryByRole('textbox', { name: 'Damage 2 description' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'Remove damage 1' }));
  await waitFor(() =>
    expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Add damage' })),
  );
});

test('Confirmation text', async () => {
  await openForm();
  type('Odometer (km)', '11262');
  cont();
  const text = await screen.findByText(confirmText);
  expect(dialogEl().contains(text)).toBe(true);
  expect(screen.getByRole('dialog', { name: 'Record return' })).toBeTruthy();
  expect(button('Back')).toBeTruthy();
  expect(button('Confirm')).toBeTruthy();
  expect(document.activeElement).toBe(text);
});

test.each([
  ['empty odometer', 'Odometer (km)', '', undefined],
  ['fractional odometer', 'Odometer (km)', '11262.5', undefined],
  ['odometer above 2,000,000', 'Odometer (km)', '2000001', undefined],
  ['odometer below the current mileage', 'Odometer (km)', '11', undefined],
  ['blank damage description', 'Damage 1 description', '   ', 'description'],
  ['amount of 20000.01', 'Damage 1 amount (EUR)', '20000.01', 'amount'],
  ['amount of 0', 'Damage 1 amount (EUR)', '0', 'amount'],
  ['amount with three decimals', 'Damage 1 amount (EUR)', '10.005', 'amount'],
  ['amount that is not a number', 'Damage 1 amount (EUR)', 'abc', 'amount'],
])('Invalid input is caught before sending: %s', async (_name, label, value, row) => {
  const calls = await openForm();
  type('Odometer (km)', '11262');
  if (row) {
    add();
    type('Damage 1 description', 'Scratch');
    type('Damage 1 amount (EUR)', '10.00');
  }
  type(label, value);
  cont();
  await waitFor(() => expect(field(label).getAttribute('aria-invalid')).toBe('true'));
  expect(errorOf(field(label))).not.toBe('');
  expect(stepShown()).toBe(false);
  expect(document.activeElement).toBe(field(label));
  expect(posts(calls)).toHaveLength(0);
});

test('Lease not started', async () => {
  vi.setSystemTime(new Date('2026-12-31T22:30:00Z')); // 23:30 on 2026-12-31 in Berlin
  mockApi(() => json(leased));
  await renderApp(url);
  expect(await screen.findByText('A return is possible from 2027-01-01')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Record return' })).toBeNull();
});

test('On the start date in Berlin', async () => {
  vi.setSystemTime(new Date('2026-12-31T23:30:00Z')); // 00:30 on 2027-01-01 in Berlin
  mockApi(() => json(leased));
  await renderApp(url);
  expect(await screen.findByRole('button', { name: 'Record return' })).toBeTruthy();
  expect(screen.queryByText(/a return is possible from/i)).toBeNull();
});

async function toStep() {
  const calls = await openForm();
  await fillTwoDamages();
  cont();
  await screen.findByText(confirmText);
  return calls;
}

function expectFieldsKept() {
  expect(odometer().value).toBe('11262');
  expect(field('Damage 1 description').value).toBe('Scratch on the rear bumper');
  expect(field('Damage 2 amount (EUR)').value).toBe('420.55');
}

test.each([
  ['Back', () => fireEvent.click(button('Back'))],
  ['Escape', () => escape()],
])('Cancel the confirmation with %s', async (_name, back) => {
  const calls = await toStep();
  back();
  await waitFor(() => expect(stepShown()).toBe(false));
  expect(screen.getByRole('dialog', { name: 'Record return' })).toBeTruthy();
  expect(posts(calls)).toHaveLength(0);
  expectFieldsKept();
  expect(document.activeElement).toBe(button('Continue'));
});

test('Escape on the form step closes the dialog and focuses Record return', async () => {
  const calls = await openForm();
  type('Odometer (km)', '11262');
  escape();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(posts(calls)).toHaveLength(0);
  await waitFor(() =>
    expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Record return' })),
  );
  fireEvent.click(screen.getByRole('button', { name: 'Record return' }));
  expect(
    ((await screen.findByRole('textbox', { name: 'Odometer (km)' })) as HTMLInputElement).value,
  ).toBe('');
});

test('Record return opens a named dialog with focus on the odometer', async () => {
  await openForm();
  const dialog = screen.getByRole('dialog', { name: 'Record return' });
  expect(within(dialog).getByRole('heading', { level: 2, name: 'Record return' })).toBeTruthy();
  expect(within(dialog).getByRole('button', { name: 'Close' })).toBeTruthy();
  expect(within(dialog).getByRole('button', { name: 'Cancel' })).toBeTruthy();
  expect(document.activeElement).toBe(odometer());
});

test('Backdrop keeps a return form with typed values, closes an untouched one', async () => {
  await openForm();
  backdrop();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  fireEvent.click(screen.getByRole('button', { name: 'Record return' }));
  await screen.findByRole('textbox', { name: 'Odometer (km)' });
  type('Odometer (km)', '11262');
  backdrop();
  expect(screen.getByRole('dialog', { name: 'Record return' })).toBeTruthy();
  expect(odometer().value).toBe('11262');
});

test('Confirmation stays while sending and returns to the fields on failure', async () => {
  const pending = deferred<Response>();
  const calls = mockApi((c) => (c.method === 'POST' ? pending.promise : json(leased)));
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Record return' }));
  await screen.findByRole('textbox', { name: 'Odometer (km)' });
  await fillTwoDamages();
  cont();
  await screen.findByText(confirmText);
  fireEvent.click(button('Confirm'));
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  expect(stepShown()).toBe(true);
  expect(button('Back').disabled).toBe(true);
  expect(button('Confirm').disabled).toBe(true);
  expect(escape().defaultPrevented).toBe(true);
  backdrop();
  expect(stepShown()).toBe(true);
  pending.resolve(problem(500));
  await waitFor(() => expect(stepShown()).toBe(false));
  expectFieldsKept();
  expect(dialogAlert()).not.toBe('');
  expect(pageAlertText()).toBe('');
  expect(document.activeElement).toBe(button('Continue'));
});

async function confirmWith(response: Response) {
  const calls = mockApi((c) => (c.method === 'POST' ? response : json(leased)));
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Record return' }));
  await screen.findByRole('textbox', { name: 'Odometer (km)' });
  await fillTwoDamages();
  cont();
  await screen.findByText(confirmText);
  fireEvent.click(button('Confirm'));
  return calls;
}

test('Server rejects the return: 422 on the reading', async () => {
  await confirmWith(problem(422, { detail: 'Odometer 11262 is below the recorded mileage 20000' }));
  await waitFor(() => expect(odometer().getAttribute('aria-invalid')).toBe('true'));
  expect(errorOf(odometer())).toMatch(/below/i);
  expect(document.activeElement).toBe(odometer());
  expect(stepShown()).toBe(false);
  expect(screen.getByRole('dialog', { name: 'Record return' })).toBeTruthy();
  expect(dialogAlert()).toBe('');
  expect(pageAlertText()).toBe('');
});

test('Server rejects the return: 400 on a damage field', async () => {
  await confirmWith(
    problem(400, {
      errors: [{ field: 'damages[1].amount', message: 'Amount must be at most 20000.00' }],
    }),
  );
  await waitFor(() =>
    expect(field('Damage 2 amount (EUR)').getAttribute('aria-invalid')).toBe('true'),
  );
  expect(errorOf(field('Damage 2 amount (EUR)'))).toMatch(/at most 20000/);
  expect(document.activeElement).toBe(field('Damage 2 amount (EUR)'));
  expect(field('Damage 1 amount (EUR)').getAttribute('aria-invalid')).toBeNull();
});

test('Server rejects the return: 409 reloads', async () => {
  const calls = await confirmWith(problem(409));
  await waitFor(() => expect(dialogAlert()).toMatch(/changed meanwhile/i));
  expect(pageAlertText()).toBe('');
  await waitFor(() => expect(gets(calls).length).toBeGreaterThanOrEqual(2));
  expect(screen.getByRole('dialog', { name: 'Record return' })).toBeTruthy();
  expectFieldsKept();
});

test('Server rejects the return: 403', async () => {
  await confirmWith(problem(403));
  await waitFor(() => expect(dialogAlert()).toContain('You are not allowed to do that.'));
  expect(pageAlertText()).toBe('');
  expect(screen.queryByText(/return recorded/i)).toBeNull();
  expect(document.activeElement).toBe(button('Continue'));
  expectFieldsKept();
});

test('Admin may record a return', async () => {
  mockApi(() => json(leased), admin);
  await renderApp(url);
  expect(await screen.findByRole('button', { name: 'Record return' })).toBeTruthy();
});

test.each([
  ['sales', sales],
  ['accountant', accountant],
  ['credit-officer', creditOfficer],
])('Read-only users: %s', async (_name, user) => {
  mockApi(() => json(leased), user);
  await renderApp(url);
  await screen.findByText(leased.vin);
  expect(screen.queryByRole('button', { name: 'Record return' })).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Odometer (km)' })).toBeNull();
  expect(screen.queryByText(/a return is possible from/i)).toBeNull();
});

test('Lease start unknown: a return is possible at any time', async () => {
  vi.setSystemTime(new Date('2020-01-01T10:00:00Z')); // long before any lease start
  const legacy = { ...leased, leaseStartDate: null };
  const calls = await openForm(undefined, legacy);
  expect(screen.queryByText(/a return is possible from/i)).toBeNull();
  type('Odometer (km)', '11262');
  cont();
  await screen.findByText(confirmText);
  fireEvent.click(button('Confirm'));
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  expect(posts(calls)[0]!.path).toBe(`${api}/return`);
  expect(posts(calls)[0]!.body!.odometerKm).toBe(11262);
});
