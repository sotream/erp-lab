// Contract, detail at `/fleet/<id>`:
// - GET /api/fleet/vehicles/<id>; shows VIN, make/model and status text (e.g. "In stock", "In service").
// - Buttons (accessible names): "Send to service" (IN_STOCK), "Return to stock" (IN_SERVICE), "Mark as sold"
//   (IN_STOCK only), "Record mileage" (any status but SOLD): opens a dialog "Record mileage" with the field
//   "Mileage reading" and the buttons "Close", "Cancel", "Save" (specs fleet-ui, ui-dialog; design D1-D9).
//   LEASED offers no status move, SOLD offers no button at all.
// - POST /api/fleet/vehicles/<id>/status {status, version}; POST .../mileage {mileageKm, version}.
// - "Mark as sold" opens a native <dialog> (role dialog) saying "cannot be undone" with buttons "Confirm"/"Cancel".
// - Field error via aria-describedby. Failure: role `alert` /nothing changed/i. 409: /changed meanwhile/i then
//   reload. 404: /not found/i and link "Back to list" to /fleet.
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  backdrop,
  deferred,
  dialogAlert,
  dialogEl,
  errorOf,
  escape,
  focusOnHeading,
  openMileage,
  pageAlertText,
  save,
  golf,
  json,
  mockApi,
  problem,
  renderApp,
  type Vehicle,
  type Call,
} from './helpers';

const url = `/fleet/${golf.id}`;
const api = `/api/fleet/vehicles/${golf.id}`;
const withStatus = (status: Vehicle['status'], more: Partial<Vehicle> = {}): Vehicle => ({
  ...golf,
  status,
  ...more,
});
const names = () => screen.getAllByRole('button').map((b) => b.textContent);
const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');

test('Allowed moves only (IN_STOCK)', async () => {
  mockApi(() => json(golf));
  await renderApp(url);
  await screen.findByText(golf.vin);
  expect(names().sort()).toEqual(['Mark as sold', 'Record mileage', 'Send to service']);
});

test('Allowed moves only (IN_SERVICE)', async () => {
  mockApi(() => json(withStatus('IN_SERVICE')));
  await renderApp(url);
  await screen.findByText(golf.vin);
  expect(names().sort()).toEqual(['Record mileage', 'Return to stock']);
});

test('Allowed moves only (LEASED has no status move; a legacy lease without start offers a return)', async () => {
  mockApi(() => json(withStatus('LEASED', { leaseStartDate: null } as Partial<Vehicle>)));
  await renderApp(url);
  await screen.findByText(golf.vin);
  expect(names().sort()).toEqual(['Record mileage', 'Record return']);
});

test('Allowed moves only (SOLD has no actions)', async () => {
  mockApi(() => json(withStatus('SOLD')));
  await renderApp(url);
  await screen.findByText(golf.vin);
  expect(screen.queryAllByRole('button')).toHaveLength(0);
  expect(screen.queryByRole('button', { name: 'Record mileage' })).toBeNull();
});

test('Status move sends the version it read and shows the returned vehicle', async () => {
  const calls = mockApi((c) =>
    c.method === 'POST'
      ? json(withStatus('IN_SERVICE', { version: 4 }))
      : json({ ...golf, version: 3 }),
  );
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Send to service' }));
  await screen.findByRole('button', { name: 'Return to stock' });
  expect(posts(calls)[0]!.path).toBe(`${api}/status`);
  expect(posts(calls)[0]!.body).toEqual({ status: 'IN_SERVICE', version: 3 });
});

test('Selling asks first', async () => {
  const calls = mockApi((c) =>
    c.method === 'POST' ? json(withStatus('SOLD', { version: 1 })) : json(golf),
  );
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Mark as sold' }));
  const dialog = await screen.findByRole('dialog');
  expect(within(dialog).getByText(/cannot be undone/i)).toBeTruthy();
  expect(posts(calls)).toHaveLength(0);
  fireEvent.click(within(dialog).getByRole('button', { name: 'Confirm' }));
  await waitFor(() => expect(screen.queryAllByRole('button')).toHaveLength(0));
  expect(posts(calls)).toHaveLength(1);
  expect(posts(calls)[0]!.body).toEqual({ status: 'SOLD', version: 0 });
});

test('Selling can be cancelled', async () => {
  const calls = mockApi(() => json(golf));
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Mark as sold' }));
  fireEvent.click(
    within(await screen.findByRole('dialog')).getByRole('button', { name: 'Cancel' }),
  );
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(posts(calls)).toHaveLength(0);
});

const mileageOnly = (km: number) => withStatus('IN_STOCK', { mileageKm: km });

test('Record mileage opens a dialog named by its title', async () => {
  mockApi(() => json(golf));
  await renderApp(url);
  const field = await openMileage();
  const dialog = dialogEl();
  expect(within(dialog).getByRole('heading', { level: 2, name: 'Record mileage' })).toBeTruthy();
  expect(within(dialog).getByRole('button', { name: 'Close' })).toBeTruthy();
  expect(within(dialog).getByRole('button', { name: 'Cancel' })).toBeTruthy();
  expect(within(dialog).getByRole('button', { name: 'Save' })).toBeTruthy();
  expect(document.activeElement).toBe(field);
});

test('Mark as sold opens a dialog with focus on Cancel', async () => {
  mockApi(() => json(golf));
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Mark as sold' }));
  await screen.findByRole('dialog');
  expect(document.activeElement).toBe(within(dialogEl()).getByRole('button', { name: 'Cancel' }));
});

test.each([
  ['empty', ''],
  ['not a whole number', '1500.5'],
  ['below the current mileage', '12499'],
  ['2,000,001', '2000001'],
])('Invalid mileage reading: %s', async (_name, value) => {
  const calls = mockApi(() => json(golf));
  await renderApp(url);
  const field = await openMileage();
  fireEvent.change(field, { target: { value } });
  save();
  expect(posts(calls)).toHaveLength(0);
  expect(screen.getByRole('dialog', { name: 'Record mileage' })).toBeTruthy();
  expect(field.getAttribute('aria-invalid')).toBe('true');
  expect(errorOf(field)).not.toBe('');
});

test.each([
  ['equal to the current mileage', '12000'],
  ['2,000,000', '2000000'],
])('Mileage at the limits: %s', async (_name, value) => {
  const calls = mockApi((c) =>
    c.method === 'POST'
      ? json({ ...mileageOnly(Number(value)), version: 1 })
      : json(mileageOnly(12000)),
  );
  await renderApp(url);
  fireEvent.change(await openMileage(), { target: { value } });
  save();
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  expect(posts(calls)[0]!.body).toEqual({ mileageKm: Number(value), version: 0 });
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
});

test('Mileage one km below the current one is rejected', async () => {
  const calls = mockApi(() => json(mileageOnly(12000)));
  await renderApp(url);
  const field = await openMileage();
  fireEvent.change(field, { target: { value: '11999' } });
  save();
  expect(field.getAttribute('aria-invalid')).toBe('true');
  expect(posts(calls)).toHaveLength(0);
});

test('Mileage recorded: dialog closes, heading has focus, status says it once', async () => {
  const calls = mockApi((c) =>
    c.method === 'POST' ? json({ ...golf, mileageKm: 13000, version: 1 }) : json(golf),
  );
  await renderApp(url);
  fireEvent.change(await openMileage(), { target: { value: '13000' } });
  save();
  await screen.findByText('13,000 km');
  expect(posts(calls)[0]!.path).toBe(`${api}/mileage`);
  expect(posts(calls)[0]!.body).toEqual({ mileageKm: 13000, version: 0 });
  expect(screen.queryByRole('dialog')).toBeNull();
  await focusOnHeading();
  const status = screen.getByRole('status').textContent ?? '';
  expect(status.split('Mileage recorded').length - 1).toBe(1);
});

test('Status action clicked twice, then 5xx', async () => {
  const pending = deferred<Response>();
  const calls = mockApi((c) => (c.method === 'POST' ? pending.promise : json(golf)));
  await renderApp(url);
  const button = await screen.findByRole('button', { name: 'Send to service' });
  fireEvent.click(button);
  fireEvent.click(button);
  expect(posts(calls)).toHaveLength(1);
  for (const b of screen.getAllByRole('button'))
    expect((b as HTMLButtonElement).disabled).toBe(true);
  pending.resolve(problem(500));
  expect((await screen.findByRole('alert')).textContent).toMatch(/nothing changed/i);
});

test('Mileage Save clicked twice, then 5xx shows the message in the dialog', async () => {
  const pending = deferred<Response>();
  const calls = mockApi((c) => (c.method === 'POST' ? pending.promise : json(golf)));
  await renderApp(url);
  fireEvent.change(await openMileage(), { target: { value: '13000' } });
  const button = within(dialogEl()).getByRole('button', { name: 'Save' }) as HTMLButtonElement;
  fireEvent.click(button);
  fireEvent.click(button);
  expect(posts(calls)).toHaveLength(1);
  expect(button.disabled).toBe(true);
  for (const name of ['Close', 'Cancel'])
    expect((within(dialogEl()).getByRole('button', { name }) as HTMLButtonElement).disabled).toBe(
      true,
    );
  pending.resolve(problem(500));
  await waitFor(() => expect(dialogAlert()).toMatch(/nothing changed/i));
  expect(pageAlertText()).toBe('');
  expect((screen.getByLabelText('Mileage reading') as HTMLInputElement).value).toBe('13000');
});

test('The same 5xx twice empties the dialog alert while the second request runs', async () => {
  const second = deferred<Response>();
  let n = 0;
  mockApi((c) => {
    if (c.method !== 'POST') return json(golf);
    return ++n === 1 ? problem(500) : second.promise;
  });
  await renderApp(url);
  fireEvent.change(await openMileage(), { target: { value: '13000' } });
  save();
  await waitFor(() => expect(dialogAlert()).toMatch(/nothing changed/i));
  save();
  await waitFor(() => expect(dialogAlert()).toBe(''));
  second.resolve(problem(500));
  await waitFor(() => expect(dialogAlert()).toMatch(/nothing changed/i));
});

test('Mileage 409: the dialog says so, keeps the value and the vehicle is reloaded', async () => {
  let reads = 0;
  mockApi((c) => {
    if (c.method === 'POST') return problem(409);
    return json({ ...golf, version: reads++ === 0 ? 0 : 1 });
  });
  await renderApp(url);
  fireEvent.change(await openMileage(), { target: { value: '13000' } });
  save();
  await waitFor(() => expect(dialogAlert()).toMatch(/changed meanwhile/i));
  expect(pageAlertText()).toBe('');
  await waitFor(() => expect(reads).toBe(2));
  expect(screen.getByRole('dialog', { name: 'Record mileage' })).toBeTruthy();
  expect((screen.getByLabelText('Mileage reading') as HTMLInputElement).value).toBe('13000');
});

test.each([
  ['Escape', () => escape()],
  ['Close', () => fireEvent.click(within(dialogEl()).getByRole('button', { name: 'Close' }))],
  ['Cancel', () => fireEvent.click(within(dialogEl()).getByRole('button', { name: 'Cancel' }))],
])('Dismissed with %s: focus returns to Record mileage', async (_name, dismiss) => {
  const calls = mockApi(() => json(golf));
  await renderApp(url);
  fireEvent.change(await openMileage(), { target: { value: '13000' } });
  dismiss();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(posts(calls)).toHaveLength(0);
  await waitFor(() =>
    expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Record mileage' })),
  );
});

test('A fresh dialog after Escape', async () => {
  const calls = mockApi(() => json(golf));
  await renderApp(url);
  fireEvent.change(await openMileage(), { target: { value: '13000' } });
  escape();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect((await openMileage()).value).toBe('');
  expect(posts(calls)).toHaveLength(0);
});

test('Backdrop closes an untouched dialog and focuses the opener', async () => {
  const calls = mockApi(() => json(golf));
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Mark as sold' }));
  await screen.findByRole('dialog');
  backdrop();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(posts(calls)).toHaveLength(0);
  await waitFor(() =>
    expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Mark as sold' })),
  );
});

test('Backdrop keeps a dialog with typed values', async () => {
  mockApi(() => json(golf));
  await renderApp(url);
  fireEvent.change(await openMileage(), { target: { value: '13000' } });
  backdrop();
  expect(screen.getByRole('dialog', { name: 'Record mileage' })).toBeTruthy();
  expect((screen.getByLabelText('Mileage reading') as HTMLInputElement).value).toBe('13000');
});

test('Nothing closes the mileage dialog while sending', async () => {
  const pending = deferred<Response>();
  const calls = mockApi((c) => (c.method === 'POST' ? pending.promise : json(golf)));
  await renderApp(url);
  fireEvent.change(await openMileage(), { target: { value: '13000' } });
  save();
  expect(escape().defaultPrevented).toBe(true);
  backdrop();
  expect(screen.getByRole('dialog', { name: 'Record mileage' })).toBeTruthy();
  for (const name of ['Close', 'Cancel'])
    expect((within(dialogEl()).getByRole('button', { name }) as HTMLButtonElement).disabled).toBe(
      true,
    );
  pending.resolve(json({ ...golf, mileageKm: 13000, version: 1 }));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(posts(calls)).toHaveLength(1);
});

test('Someone else changed it', async () => {
  let reads = 0;
  mockApi((c) => {
    if (c.method === 'POST') return problem(409);
    return json(reads++ === 0 ? golf : withStatus('IN_SERVICE', { version: 1 }));
  });
  await renderApp(url);
  fireEvent.click(await screen.findByRole('button', { name: 'Send to service' }));
  expect((await screen.findByRole('alert')).textContent).toMatch(/changed meanwhile/i);
  await screen.findByRole('button', { name: 'Return to stock' });
  expect(reads).toBe(2);
});

test('Unknown vehicle', async () => {
  mockApi(() => problem(404));
  await renderApp(url);
  expect(await screen.findByText(/not found/i)).toBeTruthy();
  expect(screen.getByRole('link', { name: /back to list/i }).getAttribute('href')).toBe('/fleet');
});
