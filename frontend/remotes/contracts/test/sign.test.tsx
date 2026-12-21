// Contract, signing and the new cancel states on the detail `/contracts/<id>` (specs `contracts-ui`: "Sign from the
// detail", "Contract list and detail"). Assumed beyond the specs (exact texts and wire shapes):
// - statuses DRAFT, SIGNING, SIGNED, CANCELLED shown as "Draft", "Signing", "Signed", "Cancelled" (own element).
// - button "Sign contract" (sales only, DRAFT only): POST /api/contracts/<id>/sign {version}, answered 202 with the
//   contract in SIGNING. While SIGNING the detail GETs the contract every second, for at most 30 s, then shows the
//   button "Refresh" (which GETs once more and goes away when the contract left SIGNING).
// - role `status` holds "Contract signed" or "The vehicle is no longer available" exactly once; the reason also shows
//   in the Cancellation facts ("Cancelled by system"). The role `alert` stays empty for these outcomes.
// - 409 on sign: role alert matching /changed/i, the contract is reloaded, "Sign contract" stays.
// - SIGNING and SIGNED (start date in the future) offer the opener "Cancel contract" (sales), which opens the dialog
//   "Cancel contract" with textbox "Reason", "Close", "Keep contract" and "Confirm"; a DRAFT keeps "Cancel draft"
//   and never shows "Cancel contract"; a SIGNED contract that already started offers neither (specs `contracts-ui`,
//   `ui-dialog` "A dialog follows its screen", design D6). "Confirm" sends POST /api/contracts/<id>/cancel
//   {reason, version}; afterwards "Cancelled" and no more polling. A poll that leaves the contract without the
//   action closes the dialog and the page alert says it was changed; a poll that keeps it leaves the dialog and
//   the typed reason alone.
// - the list filter options are All, Draft, Signing, Signed, Returning, Closed, Cancelled.
// Fake timers: the helper `open` renders under fake timers; findBy* is not used there, time moves with
// `vi.advanceTimersByTimeAsync`.
import { act, cleanup, fireEvent, screen, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import {
  button,
  cancelled,
  credit,
  dialogAlert,
  dialogEl,
  deferred,
  draft,
  json,
  messages,
  mockApi,
  newer,
  openDialog,
  page,
  pageAlertText,
  press,
  reasonField,
  renderApp,
  problem,
  sales,
  type,
} from './helpers';
import type { Call } from './helpers';

afterEach(() => vi.useRealTimers());

const url = `/contracts/${draft.id}`;
const signing = { ...draft, status: 'SIGNING', version: 1, signedBy: 'sales' };
const signed = { ...signing, status: 'SIGNED', version: 2 };
const rejected = {
  ...signing,
  status: 'CANCELLED',
  version: 2,
  cancellation: {
    reason: 'The vehicle is no longer available',
    cancelledBy: 'system',
    cancelledAt: '2026-12-16T09:30:00Z',
  },
};
const cancelled2 = { ...cancelled, version: 2, signedBy: 'sales' };
const gets = (calls: Call[]) =>
  calls.filter((c) => c.method === 'GET' && c.path.endsWith(draft.id));
const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');
const status = () => screen.getByRole('status').textContent ?? '';
const count = (text: string, part: string) => text.split(part).length - 1;
const tick = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

async function open(handler: (c: Call) => Response | Promise<Response>, user = sales) {
  vi.useFakeTimers();
  const calls = mockApi(handler, user);
  const p = renderApp(url);
  await vi.advanceTimersByTimeAsync(10);
  await p;
  return calls;
}

test('Sign a draft', async () => {
  let n = 0;
  const calls = await open((c) => {
    if (c.method === 'POST') return json(signing, 202);
    return json(n++ === 0 ? draft : n < 4 ? signing : signed);
  });
  fireEvent.click(screen.getByRole('button', { name: 'Sign contract' }));
  await tick(0);
  expect(posts(calls)).toHaveLength(1);
  expect(posts(calls)[0]!.path).toBe(`/api/contracts/${draft.id}/sign`);
  expect(posts(calls)[0]!.body).toEqual({ version: 0 });
  expect(screen.getAllByText('Signing').length).toBeGreaterThan(0);
  await tick(5000);
  expect(screen.getByText('Signed')).toBeTruthy();
  expect(count(status(), 'Contract signed')).toBe(1);
  await tick(5000);
  expect(count(status(), 'Contract signed')).toBe(1);
  expect(screen.queryByRole('alert')).toBeNull();
  expect(screen.queryByRole('button', { name: 'Sign contract' })).toBeNull();
});

test('Vehicle no longer available', async () => {
  let n = 0;
  await open((c) => {
    if (c.method === 'POST') return json(signing, 202);
    return json(n++ === 0 ? draft : n < 3 ? signing : rejected);
  });
  fireEvent.click(screen.getByRole('button', { name: 'Sign contract' }));
  await tick(5000);
  expect(screen.getByText('Cancelled')).toBeTruthy();
  expect(screen.getByText(/cancelled by system/i)).toBeTruthy();
  const reason = 'The vehicle is no longer available';
  expect(count(status(), reason)).toBe(1);
  const shown = screen.getAllByText(reason).filter((el) => !el.closest('[role="status"]'));
  expect(shown).toHaveLength(1);
  await tick(5000);
  expect(count(status(), reason)).toBe(1);
  expect(screen.queryByRole('alert')).toBeNull();
});

test('Still signing', async () => {
  let refreshed = false;
  let first = true;
  const calls = await open((c) => {
    if (c.method === 'POST') return json(signing, 202);
    if (first) {
      first = false;
      return json(draft);
    }
    return json(refreshed ? signed : signing);
  });
  fireEvent.click(screen.getByRole('button', { name: 'Sign contract' }));
  await tick(20_000);
  expect(screen.queryByRole('button', { name: 'Refresh' })).toBeNull();
  await tick(11_000);
  expect(screen.getByRole('button', { name: 'Refresh' })).toBeTruthy();
  const seen = gets(calls).length;
  expect(seen).toBeGreaterThan(25);
  expect(seen).toBeLessThanOrEqual(32);
  await tick(10_000);
  expect(gets(calls)).toHaveLength(seen);
  refreshed = true;
  fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));
  await tick(0);
  expect(gets(calls)).toHaveLength(seen + 1);
  expect(screen.getByText('Signed')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Refresh' })).toBeNull();
});

test('Sign on a stale contract', async () => {
  const changed = { ...draft, version: 1 };
  let reloaded = false;
  const calls = await open((c) => {
    if (c.method === 'POST') {
      reloaded = true;
      return problem(409);
    }
    return json(reloaded ? changed : draft);
  });
  fireEvent.click(screen.getByRole('button', { name: 'Sign contract' }));
  await tick(0);
  expect(screen.getByRole('alert').textContent).toMatch(/changed/i);
  expect(gets(calls).length).toBeGreaterThanOrEqual(2);
  expect(screen.getByText('Draft')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Sign contract' }));
  await tick(0);
  expect(posts(calls).at(-1)!.body).toEqual({ version: 1 });
});

test('Others cannot sign', async () => {
  await open(() => json(draft), credit);
  expect(screen.getByText('Draft')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Sign contract' })).toBeNull();
});

test('Cancel while signing', async () => {
  const calls = await open((c) => (c.method === 'POST' ? json(cancelled2) : json(signing)));
  expect(screen.getAllByText('Signing').length).toBeGreaterThan(0);
  expect(screen.queryByRole('button', { name: 'Cancel draft' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'Sign contract' })).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
  await tick(3000);
  const d = openDialog('Cancel contract');
  expect(within(d).getByRole('heading', { level: 2, name: 'Cancel contract' })).toBeTruthy();
  type('Customer changed the car');
  await tick(3000); // polls while it is open keep it, and the typed reason
  expect(dialogEl().hasAttribute('open')).toBe(true);
  expect(reasonField().value).toBe('Customer changed the car');
  press('Confirm');
  await tick(0);
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(posts(calls)[0]!.path).toBe(`/api/contracts/${draft.id}/cancel`);
  expect(posts(calls)[0]!.body).toEqual({ reason: 'Customer changed the car', version: 1 });
  expect(screen.getByText('Cancelled')).toBeTruthy();
  const seen = gets(calls).length;
  await tick(10_000);
  expect(gets(calls)).toHaveLength(seen);
  expect(screen.queryByRole('button', { name: 'Cancel contract' })).toBeNull();
});

test('Cancel a signed contract', async () => {
  const calls = await open((c) =>
    c.method === 'POST' ? json(cancelled2) : json({ ...signed, startDate: '2999-01-01' }),
  );
  expect(screen.getByText('Signed')).toBeTruthy();
  openDialog('Cancel contract');
  press('Confirm');
  await tick(0);
  expect(posts(calls)).toHaveLength(0); // a reason is required
  expect(reasonField().getAttribute('aria-invalid')).toBe('true');
  type('Customer changed the car');
  press('Confirm');
  await tick(0);
  expect(posts(calls)[0]!.body).toEqual({ reason: 'Customer changed the car', version: 2 });
  expect(screen.getByText('Cancelled')).toBeTruthy();
  expect(screen.getByText(/Customer changed the car/)).toBeTruthy();
});

test('A signed contract that started cannot be cancelled', async () => {
  await open(() => json({ ...signed, startDate: '2000-01-01' }));
  expect(screen.getByText('Signed')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Cancel contract' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'Cancel draft' })).toBeNull();
});

test('A draft keeps Cancel draft', async () => {
  await open(() => json(draft));
  expect(screen.getByRole('button', { name: 'Cancel draft' })).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Cancel contract' })).toBeNull();
});

test('Others cannot cancel a signing or signed contract', async () => {
  await open(() => json(signing), credit);
  expect(screen.getAllByText('Signing').length).toBeGreaterThan(0);
  expect(screen.queryByRole('button', { name: 'Cancel contract' })).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
  expect(screen.queryByRole('dialog')).toBeNull();
});

test('Cancel conflict on a signing contract reloads it', async () => {
  let reloaded = false;
  await open((c) => {
    if (c.method === 'POST') {
      reloaded = true;
      return problem(409);
    }
    return json(reloaded ? signed : signing);
  });
  openDialog('Cancel contract');
  type('Too late');
  press('Confirm');
  await tick(0);
  // The reload shows a signed contract that can still be cancelled: the dialog stays with its alert and the reason.
  expect(dialogAlert()).toMatch(/changed by someone else/i);
  expect(messages()).toHaveLength(1);
  expect(reasonField().value).toBe('Too late');
  expect(screen.getByRole('dialog', { name: 'Cancel contract' })).toBeTruthy();
  expect(screen.getAllByText('Signed').length).toBeGreaterThan(0);
});

test('List shows and filters the new statuses', async () => {
  vi.useRealTimers();
  mockApi(() =>
    json(
      page([
        { ...newer, status: 'SIGNING' },
        { ...newer, id: 'x', status: 'SIGNED' },
      ]),
    ),
  );
  await renderApp('/contracts');
  const table = await screen.findByRole('table', { name: 'Contracts' });
  expect(within(table).getByText('Signing')).toBeTruthy();
  expect(within(table).getByText('Signed')).toBeTruthy();
  const names = within(screen.getByRole('combobox', { name: 'Status' }))
    .getAllByRole('option')
    .map((o) => o.textContent);
  expect(names).toEqual([
    'All',
    'Draft',
    'Signing',
    'Signed',
    'Buying out',
    'Returning',
    'Closed',
    'Cancelled',
  ]);
});

const reasonText = 'Customer changed the car';
async function cancelWith(reason = reasonText) {
  openDialog('Cancel contract');
  type(reason);
  press('Confirm');
  await tick(0);
}

test('A poll answered after the cancel does not bring back Signing', async () => {
  const late = deferred<Response>();
  let n = 0;
  const calls = await open((c) => {
    if (c.method === 'POST') return json(cancelled2);
    return ++n === 2 ? late.promise : json(signing);
  });
  await tick(1000); // the second GET is in flight
  await cancelWith();
  expect(screen.getByText('Cancelled')).toBeTruthy();
  late.resolve(json(signing));
  await tick(0);
  expect(screen.getByText('Cancelled')).toBeTruthy();
  expect(screen.queryByText('Signing')).toBeNull();
  const seen = gets(calls).length;
  await tick(10_000);
  expect(gets(calls)).toHaveLength(seen);
});

test('No request after leaving the detail', async () => {
  const calls = await open(() => json(signing));
  await tick(3000);
  expect(gets(calls).length).toBeGreaterThan(1);
  cleanup();
  const seen = gets(calls).length;
  await tick(10_000);
  expect(gets(calls)).toHaveLength(seen);
});

test('Double click on Sign contract sends one POST', async () => {
  const calls = await open((c) => (c.method === 'POST' ? json(signing, 202) : json(draft)));
  const button = screen.getByRole('button', { name: 'Sign contract' });
  fireEvent.click(button);
  fireEvent.click(button);
  await tick(0);
  expect(posts(calls)).toHaveLength(1);
});

test('Cancelling a signing contract announces Contract cancelled', async () => {
  await open((c) => (c.method === 'POST' ? json(cancelled2) : json(signing)));
  await cancelWith();
  expect(status()).toContain('Contract cancelled');
  expect(status()).not.toContain(reasonText);
  expect(count(status(), 'Contract cancelled')).toBe(1);
});

test('Cancelling after a signed outcome announces Contract cancelled', async () => {
  const future = { ...signed, startDate: '2999-01-01' };
  let n = 0;
  await open((c) => {
    if (c.method === 'POST')
      return c.path.endsWith('/sign') ? json(signing, 202) : json(cancelled2);
    return json(n++ === 0 ? draft : future);
  });
  fireEvent.click(screen.getByRole('button', { name: 'Sign contract' }));
  await tick(3000);
  expect(status()).toContain('Contract signed');
  await cancelWith();
  expect(status()).toContain('Contract cancelled');
  expect(status()).not.toContain('Contract signed');
});

test('Action gone after a poll', async () => {
  let n = 0;
  const calls = await open((c) =>
    c.method === 'POST' ? json(cancelled2) : json(++n < 3 ? signing : rejected),
  );
  const d = openDialog('Cancel contract');
  type(reasonText);
  expect(d.hasAttribute('open')).toBe(true);
  await tick(5000); // the next check shows the contract cancelled by the system
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(pageAlertText()).toMatch(/changed/i);
  expect(messages().every((m) => !m.closest('dialog'))).toBe(true);
  expect(screen.getByText('Cancelled')).toBeTruthy();
  expect(screen.getByText(/cancelled by system/i)).toBeTruthy();
  expect(posts(calls)).toHaveLength(0);
  expect(document.activeElement).toBe(screen.getByRole('heading', { level: 1 }));
  const seen = gets(calls).length;
  await tick(10_000);
  expect(gets(calls)).toHaveLength(seen);
});

test('Title does not change when a poll moves signing to signed', async () => {
  const future = { ...signed, startDate: '2999-01-01' };
  let n = 0;
  await open((c) => (c.method === 'POST' ? json(cancelled2) : json(++n < 3 ? signing : future)));
  openDialog('Cancel contract');
  type(reasonText);
  await tick(5000); // still cancellable: the dialog stays, titled as it opened
  expect(screen.getAllByText('Signed').length).toBeGreaterThan(0);
  expect(
    within(dialogEl()).getByRole('heading', { level: 2, name: 'Cancel contract' }),
  ).toBeTruthy();
  expect(reasonField().value).toBe(reasonText);
  expect(button('Confirm')).toBeTruthy();
  expect(pageAlertText()).toBe('');
});

// A poll closes the dialog while the cancel is still in flight; the late answer must still reach the user.
for (const [label, answer] of [
  ['403', () => problem(403)],
  ['500', () => problem(500)],
] as const) {
  test(`Late ${label} after a poll closed the dialog reaches the page alert`, async () => {
    const late = deferred<Response>();
    let n = 0;
    const calls = await open((c) => {
      if (c.method === 'POST') return late.promise;
      return json(++n < 3 ? signing : rejected);
    });
    openDialog('Cancel contract');
    type(reasonText);
    press('Confirm');
    await tick(0);
    expect(posts(calls)).toHaveLength(1);
    await tick(5000); // the poll shows the contract cancelled by the system
    expect(screen.queryByRole('dialog')).toBeNull();
    late.resolve(answer());
    await tick(0);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(pageAlertText()).not.toBe('');
    expect(messages().every((m) => !m.closest('dialog'))).toBe(true);
    expect(screen.getByText('Cancelled')).toBeTruthy();
  });
}

test('A successful cancel does not raise the changed alert', async () => {
  await open((c) => (c.method === 'POST' ? json(cancelled2) : json(signing)));
  await cancelWith();
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.getByText('Cancelled')).toBeTruthy();
  expect(pageAlertText()).toBe('');
  expect(messages()).toHaveLength(0);
  expect(status()).toContain('Contract cancelled');
});
