// Contract, `contracts-ui` "Buy out from the detail", "Follow a buyout on the detail" and the changed "Contract list
// and detail" / "Returning and closed contracts" (design D10), detail at `/contracts/<id>` built from
// `frontend/fixtures/contract-buying-out.json` and `contract-bought-out.json` (SIGNED stubs are the BUYING_OUT
// fixture with the status changed and `buyout` removed). Assumed beyond the specs:
// - the browser date is faked with `vi.useFakeTimers({ now })`; the window opens on `buyoutFrom` in Berlin, so
//   2030-11-30T23:30:00Z (= 2030-12-01 00:30 Berlin) is inside, 2030-11-30T22:30:00Z (= 23:30 Berlin) is not.
// - opener "Buy out vehicle" (sales and admin, SIGNED, in the window); before it the text
//   "A buyout is possible from {buyoutFrom}." and no opener.
// - the dialog is named "Buy out vehicle" (h2), has no textbox, buttons "Close", "Keep lease", "Confirm" and its own
//   `role="alert"`; it shows the make, model and VIN of `vehicle`, the text "Residual value 7200.00" (label and
//   value may be separate elements, whitespace is ignored) and the sentence of the spec.
// - "Confirm" sends POST /api/contracts/<id>/buyout `{version}` and the answer is 202 with the BUYING_OUT contract.
//   The status region (`role="status"`) says "Contract bought out" exactly once after the poll sees CLOSED; the
//   `alert` region stays empty then.
// - 409: the dialog alert matches /changed/i while the reloaded contract is still SIGNED in its window, else the
//   dialog closes and the page alert matches /changed/i (ADR 0019).
// - status label "Buying out" (own element) on detail and list; the list filter has the option "Buying out" that
//   sends status=BUYING_OUT, between "Signed" and "Returning".
// - Closed by a buyout: "Closed", the text "Bought out on 2030-12-10" and a link "Buyout invoice" to
//   `/billing/invoices/<finalInvoiceId>`; no "Final invoice" link, no "Closed on ..." sentence needed.
import { act, cleanup, fireEvent, screen, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import bought from '../../../fixtures/contract-bought-out.json' with { type: 'json' };
import buying from '../../../fixtures/contract-buying-out.json' with { type: 'json' };
import {
  credit,
  dialogAlert,
  dialogEl,
  json,
  messages,
  mockApi,
  newer,
  openDialog,
  page,
  pageAlertText,
  press,
  problem,
  renderApp,
  sales,
  escape,
} from './helpers';
import type { Call } from './helpers';
import type { User } from '@erp/auth';

const accountantUser: User = { username: 'accountant', name: 'Accountant', roles: ['accountant'] };

afterEach(() => vi.useRealTimers());

const rest = { ...bought, buyout: undefined, closedAt: undefined, finalInvoiceId: undefined };
const signed = { ...rest, status: 'SIGNED', version: 3 };
const returning = {
  ...rest,
  status: 'RETURNING',
  version: 5,
  returnId: '9a4e7c25-1d6b-4f38-b0a9-5e2c8d7f3b14',
  returnedAt: '2030-12-10T23:30:00Z',
};
const url = `/contracts/${buying.id}`;
const IN_WINDOW = new Date('2030-12-10T10:00:00Z');
const gets = (calls: Call[]) =>
  calls.filter((c) => c.method === 'GET' && c.path.endsWith(buying.id));
const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');
const status = () => screen.getByRole('status').textContent ?? '';
const flat = (el: HTMLElement) => (el.textContent ?? '').replace(/\s+/g, ' ');
const tick = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

async function open(
  handler: (c: Call) => Response | Promise<Response>,
  user = sales,
  now = IN_WINDOW,
) {
  vi.useFakeTimers({ now });
  const calls = mockApi(handler, user);
  const p = renderApp(url);
  await vi.advanceTimersByTimeAsync(10);
  await p;
  return calls;
}

const sentence =
  'Billing adds the principal of installments not yet issued and, after the contract end, rent per day. Unpaid invoices stay payable. The vehicle is sold and the contract closes. This cannot be undone.';

test('Window not open yet', async () => {
  await open(() => json(signed), sales, new Date('2030-11-30T12:00:00Z'));
  expect(screen.getByText('A buyout is possible from 2030-12-01.')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Buy out vehicle' })).toBeNull();
});

test('The window is counted in Berlin time', async () => {
  await open(() => json(signed), sales, new Date('2030-11-30T22:30:00Z')); // 23:30 in Berlin
  expect(screen.getByText('A buyout is possible from 2030-12-01.')).toBeTruthy();
  cleanup();
  await open(() => json(signed), sales, new Date('2030-11-30T23:30:00Z')); // 00:30 on 12-01 in Berlin
  expect(screen.getByRole('button', { name: 'Buy out vehicle' })).toBeTruthy();
  expect(screen.queryByText(/A buyout is possible from/)).toBeNull();
});

test('Buy out', async () => {
  await open(() => json(signed));
  const d = openDialog('Buy out vehicle');
  expect(within(d).getByRole('heading', { level: 2, name: 'Buy out vehicle' })).toBeTruthy();
  const text = flat(d);
  expect(text).toContain('Volkswagen');
  expect(text).toContain('Golf');
  expect(text).toContain(buying.vehicle.vin);
  expect(text).toMatch(/Residual value\s*7200\.00/);
  expect(text).toContain(sentence);
  expect(within(d).queryByRole('textbox')).toBeNull();
  for (const name of ['Close', 'Keep lease', 'Confirm'])
    expect(within(d).getByRole('button', { name })).toBeTruthy();
});

test('Confirm the buyout', async () => {
  let n = 0;
  const calls = await open((c) => {
    if (c.method === 'POST') return json(buying, 202);
    return json(n++ === 0 ? signed : n < 4 ? buying : bought);
  });
  openDialog('Buy out vehicle');
  press('Confirm');
  await tick(0);
  expect(posts(calls)).toHaveLength(1);
  expect(posts(calls)[0]!.path).toBe(`/api/contracts/${buying.id}/buyout`);
  expect(posts(calls)[0]!.body).toEqual({ version: signed.version });
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(document.activeElement).toBe(screen.getByRole('heading', { level: 1 }));
  expect(screen.getAllByText('Buying out').length).toBeGreaterThan(0);
  expect(
    screen.getByText('Buyout requested on 2030-12-10. Waiting for Fleet and Billing.'),
  ).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Buy out vehicle' })).toBeNull();
  await tick(5000);
  expect(status().split('Contract bought out')).toHaveLength(2);
  expect(screen.getByText('Closed')).toBeTruthy();
  expect(messages()).toHaveLength(0);
});

test.each([
  ['Keep lease', () => press('Keep lease')],
  ['Escape', () => escape()],
])('Keep the lease with %s', async (_name, close) => {
  const calls = await open(() => json(signed));
  openDialog('Buy out vehicle');
  close();
  await tick(0);
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(posts(calls)).toHaveLength(0);
  expect(screen.getByRole('button', { name: 'Buy out vehicle' })).toBeTruthy();
});

test('Conflict while still offered', async () => {
  let reloaded = false;
  await open((c) => {
    if (c.method === 'POST') {
      reloaded = true;
      return problem(409);
    }
    return json(reloaded ? { ...signed, version: 4 } : signed);
  });
  openDialog('Buy out vehicle');
  press('Confirm');
  await tick(0);
  expect(dialogAlert()).toMatch(/changed/i);
  expect(dialogEl().hasAttribute('open')).toBe(true);
  expect(pageAlertText()).toBe('');
});

test('Conflict after the action is gone', async () => {
  let reloaded = false;
  await open((c) => {
    if (c.method === 'POST') {
      reloaded = true;
      return problem(409);
    }
    return json(reloaded ? buying : signed);
  });
  openDialog('Buy out vehicle');
  press('Confirm');
  await tick(0);
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(pageAlertText()).toMatch(/changed/i);
  expect(messages().every((m) => !m.closest('dialog'))).toBe(true);
});

test.each([
  ['accountant', accountantUser],
  ['credit', credit],
])('Readers do not buy out: %s', async (_n, user) => {
  await open(() => json(signed)); // the same contract offers it to sales
  expect(screen.getByRole('button', { name: 'Buy out vehicle' })).toBeTruthy();
  cleanup();
  await open(() => json(signed), user);
  expect(screen.getByText('Signed')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Buy out vehicle' })).toBeNull();
});

test('Rejected buyout', async () => {
  let n = 0;
  const calls = await open(() => json(++n < 3 ? buying : signed));
  expect(screen.getAllByText('Buying out').length).toBeGreaterThan(0);
  expect(screen.queryByRole('button', { name: 'Buy out vehicle' })).toBeNull();
  await tick(5000);
  expect(pageAlertText()).toBe('The buyout did not go through. Check the vehicle and try again.');
  expect(screen.getByRole('button', { name: 'Buy out vehicle' })).toBeTruthy();
  const seen = gets(calls).length;
  await tick(10_000);
  expect(gets(calls)).toHaveLength(seen);
});

test('Returned during the buyout', async () => {
  let n = 0;
  const calls = await open(() => json(++n < 3 ? buying : returning));
  await tick(5000);
  expect(pageAlertText()).toBe('The buyout did not go through: the vehicle was returned.');
  expect(
    screen.getByText('Return registered on 2030-12-11. Waiting for the final invoice.'),
  ).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Buy out vehicle' })).toBeNull();
  const seen = gets(calls).length;
  await tick(10_000);
  expect(gets(calls)).toHaveLength(seen);
});

test('Poll runs out', async () => {
  let done = false;
  const calls = await open(() => json(done ? bought : buying));
  await tick(20_000);
  expect(screen.queryByRole('button', { name: 'Refresh' })).toBeNull();
  await tick(11_000);
  expect(screen.getByRole('button', { name: 'Refresh' })).toBeTruthy();
  const seen = gets(calls).length;
  expect(seen).toBeGreaterThan(25);
  expect(seen).toBeLessThanOrEqual(32);
  await tick(10_000);
  expect(gets(calls)).toHaveLength(seen);
  done = true;
  fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));
  await tick(0);
  expect(gets(calls)).toHaveLength(seen + 1);
  expect(screen.getByText('Closed')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Refresh' })).toBeNull();
});

test('No request after leaving the detail while buying out', async () => {
  const calls = await open(() => json(buying));
  await tick(3000);
  expect(gets(calls).length).toBeGreaterThan(1);
  cleanup();
  const seen = gets(calls).length;
  await tick(10_000);
  expect(gets(calls)).toHaveLength(seen);
});

test('Bought-out contract', async () => {
  mockApi(() => json(bought));
  await renderApp(url);
  expect(await screen.findByText('Closed')).toBeTruthy();
  expect(screen.getByText(/Bought out on 2030-12-10/)).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Buyout invoice' }).getAttribute('href')).toBe(
    `/billing/invoices/${bought.finalInvoiceId}`,
  );
  expect(screen.queryByRole('link', { name: 'Final invoice' })).toBeNull();
  for (const name of ['Cancel contract', 'Cancel draft', 'Buy out vehicle'])
    expect(screen.queryByRole('button', { name })).toBeNull();
  const table = await screen.findByRole('table', { name: 'Schedule' });
  expect(within(table).getAllByRole('row').slice(1)).toHaveLength(48);
});

test('Buying out and bought out in the list and filter', async () => {
  const calls = mockApi((c) =>
    json(
      page(
        c.search.get('status') === 'BUYING_OUT'
          ? [{ ...newer, status: 'BUYING_OUT' }]
          : [newer, { ...newer, id: 'x', status: 'CLOSED' }],
      ),
    ),
  );
  await renderApp('/contracts');
  await screen.findAllByRole('link', { name: 'Nordlicht Logistik GmbH' });
  const filter = screen.getByRole('combobox', { name: 'Status' });
  expect(
    within(filter)
      .getAllByRole('option')
      .map((o) => o.textContent),
  ).toContain('Buying out');
  fireEvent.change(filter, { target: { value: 'BUYING_OUT' } });
  await act(async () => {
    await new Promise((r) => setTimeout(r, 0));
  });
  expect(calls.at(-1)!.search.get('status')).toBe('BUYING_OUT');
  const rows = within(screen.getByRole('table', { name: 'Contracts' }))
    .getAllByRole('row')
    .slice(1);
  expect(rows).toHaveLength(1);
  expect(within(rows[0]!).getByText('Buying out')).toBeTruthy();
});
