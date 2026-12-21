// Contract, "Record a payment from the detail" on `/billing/invoices/<id>` (specs `billing-ui`, `ui-dialog`; design D1,
// D2, D4, D5, D6, D9). Assumed beyond the specs:
// - the opener is the button "Record payment" on the page (accountant and admin, ISSUED and OVERDUE only); it opens a
//   modal dialog named "Record payment" with textbox "Amount" (inputmode decimal), a date field labelled "Payment
//   date" (`<input type="date">`, `max` = today in Europe/Berlin) and the buttons "Close", "Cancel" and "Save".
//   Neither field is on the page while the dialog is closed.
// - Amount is prefilled with the outstanding amount, Payment date with today in Europe/Berlin.
// - POST /api/billing/invoices/<id>/payments with `{amount, paidOn, version}`, amount as the typed string.
// - 201: the dialog is gone, role `status` holds "Payment recorded" exactly once, focus is on the h1, the detail shows
//   the response; a PAID answer removes the opener. Reopening shows the new outstanding amount.
// - 422 on `amount` or `paidOn`: the dialog stays, that field gets aria-invalid + aria-describedby (the server
//   message) and focus; no alert region (dialog or page) holds a message.
// - 409: the dialog's own alert says /changed by someone else/i, the page's alert region is empty, the detail is
//   reloaded; while still offered the dialog stays with the edited values, an untouched Amount follows the reload, the
//   next POST sends the new version. When the reload is no longer offered the dialog is closed and the page alert
//   says so.
// - 403 and 5xx: one message in the dialog's alert region, values kept, focus on "Save".
// Only `Date` is faked (the Berlin day), timers stay real.
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import {
  accountant,
  admin,
  backdrop,
  button,
  credit,
  deferred,
  dialogAlert,
  dialogEl,
  errorOf,
  escape,
  focusOnHeading,
  issued,
  issuedAfterPayment,
  json,
  messages,
  mockApi,
  open,
  overdue,
  pageAlertText,
  paid,
  press,
  problem,
  renderApp,
  sales,
  scheduled,
  voided,
} from './helpers';
import type { Call } from './helpers';

const url = `/billing/invoices/${issued.id}`;
const today = '2027-01-18'; // 2027-01-17T23:30:00Z is already the 18th in Berlin
const RECORD = 'Record payment';

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date('2027-01-17T23:30:00Z') });
});
afterEach(() => vi.useRealTimers());

const amount = () => screen.getByRole('textbox', { name: 'Amount' }) as HTMLInputElement;
const paidOn = () => screen.getByLabelText('Payment date') as HTMLInputElement;
const opener = () => screen.getByRole('button', { name: RECORD });
const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');
const gets = (calls: Call[]) => calls.filter((c) => c.method === 'GET');
const count = (text: string, part: string) => text.split(part).length - 1;
const statusText = () =>
  screen
    .getAllByRole('status')
    .map((s) => s.textContent)
    .join(' ');
const type = (el: HTMLElement, value: string) => fireEvent.change(el, { target: { value } });

test('Payment recorded', async () => {
  const calls = mockApi((c) =>
    c.method === 'POST' ? json(issuedAfterPayment, 201) : json(issued),
  );
  await renderApp(url);
  await open(RECORD);
  expect(amount().value).toBe('316.67');
  type(amount(), '100.00');
  press('Save');
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  expect(posts(calls)[0]!.path).toBe(`/api/billing/invoices/${issued.id}/payments`);
  expect(posts(calls)[0]!.body).toEqual({ amount: '100.00', paidOn: today, version: 1 });
  await waitFor(() => expect(count(statusText(), 'Payment recorded')).toBe(1));
  expect(screen.queryByRole('dialog')).toBeNull();
  await focusOnHeading();
  expect(screen.getAllByText('100.00').length).toBeGreaterThan(0);
  expect(screen.getAllByText('216.67').length).toBeGreaterThan(0);
  const rows = within(screen.getByRole('table', { name: 'Payments' }))
    .getAllByRole('row')
    .slice(1);
  expect(rows).toHaveLength(1);
  expect(within(rows[0]!).getByText('100.00')).toBeTruthy();
  expect(messages()).toHaveLength(0);
  expect(screen.getAllByRole('status')).toHaveLength(1);
  // "Record payment" opens again with the new outstanding amount.
  await open(RECORD);
  expect(amount().value).toBe('216.67');
});

test('Named by its title', async () => {
  mockApi(() => json(issued));
  await renderApp(url);
  await screen.findByRole('button', { name: RECORD });
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Amount' })).toBeNull();
  const d = await open(RECORD);
  expect(within(d).getByRole('heading', { level: 2, name: RECORD })).toBeTruthy();
  for (const name of ['Close', 'Cancel', 'Save'])
    expect(within(d).getByRole('button', { name })).toBeTruthy();
});

test('Visible labels', async () => {
  mockApi(() => json(issued));
  await renderApp(url);
  await open(RECORD);
  expect(screen.getByText('Amount').closest('label')).toBeTruthy();
  expect(screen.getByText('Payment date').closest('label')).toBeTruthy();
  expect(amount().getAttribute('inputmode')).toBe('decimal');
  expect(paidOn().type).toBe('date');
  expect(amount().hasAttribute('aria-label')).toBe(false);
});

test('First field', async () => {
  mockApi(() => json(issued));
  await renderApp(url);
  await open(RECORD);
  expect(document.activeElement).toBe(amount());
});

test('Admin sees the form', async () => {
  mockApi(() => json(overdue), admin);
  await renderApp(`/billing/invoices/${overdue.id}`);
  await open(RECORD);
  expect(amount().value).toBe('126.99');
});

test('Payment date limited to today', async () => {
  mockApi(() => json(issued));
  await renderApp(url);
  await open(RECORD);
  expect(paidOn().value).toBe(today);
  expect(paidOn().getAttribute('max')).toBe(today);
});

test('Invoice settled', async () => {
  mockApi((c) => (c.method === 'POST' ? json(paid, 201) : json(issued)));
  await renderApp(url);
  await open(RECORD);
  press('Save');
  await waitFor(() => expect(screen.queryByRole('button', { name: RECORD })).toBeNull());
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.getByText('Paid')).toBeTruthy();
  expect(count(statusText(), 'Payment recorded')).toBe(1);
  await focusOnHeading(); // the opener is gone, focus is on the heading
});

test('Overpayment or bad date: amount', async () => {
  mockApi((c) =>
    c.method === 'POST'
      ? problem(422, {
          errors: [{ field: 'amount', message: 'Amount exceeds the outstanding amount' }],
        })
      : json(issued),
  );
  await renderApp(url);
  await open(RECORD);
  expect(amount().hasAttribute('aria-invalid')).toBe(false);
  expect(amount().hasAttribute('aria-describedby')).toBe(false);
  type(amount(), '999.00');
  press('Save');
  await waitFor(() => expect(amount().getAttribute('aria-invalid')).toBe('true'));
  expect(errorOf(amount())).toBe('Amount exceeds the outstanding amount');
  expect(document.activeElement).toBe(amount());
  expect(amount().value).toBe('999.00');
  expect(dialogEl().open).toBe(true);
  expect(paidOn().hasAttribute('aria-invalid')).toBe(false);
  expect(paidOn().hasAttribute('aria-describedby')).toBe(false);
  expect(messages()).toHaveLength(0);
});

test('Overpayment or bad date: payment date', async () => {
  mockApi((c) =>
    c.method === 'POST'
      ? problem(422, {
          errors: [{ field: 'paidOn', message: 'Must not be before the issue date' }],
        })
      : json(issued),
  );
  await renderApp(url);
  await open(RECORD);
  type(paidOn(), '2020-01-01');
  press('Save');
  await waitFor(() => expect(paidOn().getAttribute('aria-invalid')).toBe('true'));
  expect(errorOf(paidOn())).toBe('Must not be before the issue date');
  expect(document.activeElement).toBe(paidOn());
  expect(amount().hasAttribute('aria-invalid')).toBe(false);
  expect(dialogEl().open).toBe(true);
  expect(messages()).toHaveLength(0);
});

test('The field error goes away with the next success', async () => {
  let n = 0;
  mockApi((c) => {
    if (c.method !== 'POST') return json(issued);
    return n++ === 0
      ? problem(422, {
          errors: [{ field: 'amount', message: 'Amount exceeds the outstanding amount' }],
        })
      : json(issuedAfterPayment, 201);
  });
  await renderApp(url);
  await open(RECORD);
  type(amount(), '999.00');
  press('Save');
  await waitFor(() => expect(amount().getAttribute('aria-invalid')).toBe('true'));
  type(amount(), '100.00');
  press('Save');
  await waitFor(() => expect(count(statusText(), 'Payment recorded')).toBe(1));
  expect(screen.queryByRole('dialog')).toBeNull();
  await open(RECORD);
  expect(amount().hasAttribute('aria-invalid')).toBe(false);
  expect(amount().hasAttribute('aria-describedby')).toBe(false);
});

// An invoice that stays payable after a fee of 5.00 was charged meanwhile: outstanding 326.99 becomes 331.99.
const open326 = {
  ...overdue,
  paid: '0.00',
  outstanding: '326.99',
  payments: [] as typeof overdue.payments,
};
const feeCharged = {
  ...open326,
  lateFees: '15.32',
  outstanding: '331.99',
  version: 4,
  fees: [...open326.fees, { feeDate: '2027-02-04', kind: 'ONE_OFF', amount: '5.00' }],
};
const url326 = `/billing/invoices/${open326.id}`;
function conflict() {
  let reloaded = false;
  return mockApi((c) => {
    if (c.method === 'POST') {
      if (!reloaded) {
        reloaded = true;
        return problem(409);
      }
      return json(issuedAfterPayment, 201);
    }
    return json(reloaded ? feeCharged : open326);
  });
}

test('Changed meanwhile', async () => {
  const calls = conflict();
  await renderApp(url326);
  await open(RECORD);
  type(amount(), '50.00');
  type(paidOn(), '2027-01-10');
  press('Save');
  await waitFor(() => expect(dialogAlert()).toMatch(/changed by someone else/i));
  expect(pageAlertText()).toBe('');
  expect(messages()).toHaveLength(1);
  await waitFor(() => expect(gets(calls).length).toBeGreaterThanOrEqual(2));
  expect(dialogEl().open).toBe(true);
  expect(amount().value).toBe('50.00');
  expect(paidOn().value).toBe('2027-01-10');
  press('Save');
  await waitFor(() => expect(posts(calls)).toHaveLength(2));
  expect(posts(calls)[1]!.body).toEqual({ amount: '50.00', paidOn: '2027-01-10', version: 4 });
});

test('Untouched amount follows the reload', async () => {
  const calls = conflict();
  await renderApp(url326);
  await open(RECORD);
  expect(amount().value).toBe('326.99');
  type(paidOn(), '2027-01-10');
  press('Save');
  await waitFor(() => expect(gets(calls).length).toBeGreaterThanOrEqual(2));
  await waitFor(() => expect(amount().value).toBe('331.99'));
  expect(paidOn().value).toBe('2027-01-10');
  expect(dialogEl().open).toBe(true);
});

test('A retyped original amount follows the reload too', async () => {
  const calls = conflict();
  await renderApp(url326);
  await open(RECORD);
  type(amount(), '100.00');
  type(amount(), '326.99');
  press('Save');
  await waitFor(() => expect(gets(calls).length).toBeGreaterThanOrEqual(2));
  await waitFor(() => expect(amount().value).toBe('331.99'));
});

test('An edited amount stays after the reload', async () => {
  const calls = conflict();
  await renderApp(url326);
  await open(RECORD);
  type(amount(), '100.00');
  press('Save');
  await waitFor(() => expect(gets(calls).length).toBeGreaterThanOrEqual(2));
  await waitFor(() => expect(dialogAlert()).toMatch(/changed by someone else/i));
  expect(amount().value).toBe('100.00');
});

test('Changed meanwhile, no longer offered', async () => {
  let reloaded = false;
  mockApi((c) => {
    if (c.method === 'POST') {
      reloaded = true;
      return problem(409);
    }
    return json(reloaded ? { ...paid, version: 5 } : issued);
  });
  await renderApp(url);
  await open(RECORD);
  press('Save');
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(screen.queryByRole('button', { name: RECORD })).toBeNull();
  await waitFor(() => expect(pageAlertText()).toMatch(/changed by someone else/i));
  await focusOnHeading();
});

test('Not allowed after all', async () => {
  const calls = mockApi((c) => (c.method === 'POST' ? problem(403) : json(issued)));
  await renderApp(url);
  await open(RECORD);
  type(amount(), '75.00');
  type(paidOn(), '2027-01-10');
  press('Save');
  await waitFor(() => expect(dialogAlert()).not.toBe(''));
  expect(messages()).toHaveLength(1);
  expect(pageAlertText()).toBe('');
  expect(dialogEl().open).toBe(true);
  expect(amount().value).toBe('75.00');
  expect(paidOn().value).toBe('2027-01-10');
  expect(posts(calls)).toHaveLength(1);
});

test('Focus after a failure', async () => {
  const answers = [
    problem(403),
    problem(500),
    problem(422, {
      errors: [{ field: 'amount', message: 'Amount exceeds the outstanding amount' }],
    }),
  ];
  let n = 0;
  mockApi((c) => (c.method === 'POST' ? answers[n++]! : json(issued)));
  await renderApp(url);
  await open(RECORD);
  press('Save');
  await waitFor(() => expect(dialogAlert()).not.toBe(''));
  await waitFor(() => expect(document.activeElement).toBe(button('Save'))); // 403
  press('Save');
  await waitFor(() => expect(n).toBe(2));
  await waitFor(() => expect(document.activeElement).toBe(button('Save'))); // 5xx
  expect(messages()).toHaveLength(1);
  press('Save');
  await waitFor(() => expect(amount().getAttribute('aria-invalid')).toBe('true'));
  expect(document.activeElement).toBe(amount()); // 422
});

test('A second identical error empties and refills the alert', async () => {
  mockApi((c) => (c.method === 'POST' ? problem(403) : json(issued)));
  await renderApp(url);
  await open(RECORD);
  press('Save');
  await waitFor(() => expect(dialogAlert()).not.toBe(''));
  const seen: string[] = [];
  const watch = new MutationObserver(() => seen.push(dialogAlert()));
  watch.observe(dialogEl().querySelector('[role="alert"]')!, {
    childList: true,
    characterData: true,
    subtree: true,
  });
  press('Save');
  await waitFor(() => expect(seen).toContain(''));
  await waitFor(() => expect(dialogAlert()).not.toBe(''));
  watch.disconnect();
});

test.each([
  ['Escape', () => escape()],
  ['Close', () => press('Close')],
  ['Cancel', () => press('Cancel')],
] as const)('Dismissed with %s', async (_how, dismiss) => {
  const calls = mockApi(() => json(issued));
  await renderApp(url);
  await open(RECORD);
  dismiss();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(posts(calls)).toHaveLength(0);
  expect(document.activeElement).toBe(opener());
});

test('Escape discards', async () => {
  const calls = mockApi(() => json(issued));
  await renderApp(url);
  await open(RECORD);
  type(amount(), '50.00');
  escape();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  await open(RECORD);
  expect(amount().value).toBe('316.67');
  expect(posts(calls)).toHaveLength(0);
});

test('Prefilled values count as untouched', async () => {
  mockApi(() => json(issued));
  await renderApp(url);
  await open(RECORD);
  backdrop();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(document.activeElement).toBe(opener());
});

test('Backdrop keeps a dialog with typed values', async () => {
  mockApi(() => json(issued));
  await renderApp(url);
  await open(RECORD);
  type(amount(), '50.00');
  backdrop();
  expect(dialogEl().open).toBe(true);
  expect(amount().value).toBe('50.00');
  // Retyping the original makes it untouched again.
  type(amount(), '316.67');
  backdrop();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
});

test('Nothing closes it while sending', async () => {
  const gate = deferred<Response>();
  const calls = mockApi((c) => (c.method === 'POST' ? gate.promise : json(issued)));
  await renderApp(url);
  await open(RECORD);
  type(amount(), '100.00');
  press('Save');
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  expect((button('Close') as HTMLButtonElement).disabled).toBe(true);
  expect((button('Cancel') as HTMLButtonElement).disabled).toBe(true);
  escape();
  backdrop();
  fireEvent.click(button('Close'));
  fireEvent.click(button('Cancel'));
  fireEvent.submit(dialogEl().querySelector('form')!);
  expect(dialogEl().open).toBe(true);
  gate.resolve(json(issuedAfterPayment, 201));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(posts(calls)).toHaveLength(1);
});

test('Not offered to sales and credit officers', async () => {
  for (const user of [sales, credit]) {
    mockApi(() => json(issued), user);
    const { unmount } = await renderApp(url);
    await screen.findByText('No payments yet');
    expect(screen.queryByRole('button', { name: RECORD })).toBeNull();
    expect(screen.queryByRole('textbox', { name: 'Amount' })).toBeNull();
    unmount();
  }
});

test('Not offered on scheduled, paid and void invoices', async () => {
  for (const inv of [scheduled, paid, voided]) {
    mockApi(() => json(inv), accountant);
    const { unmount } = await renderApp(url);
    await screen.findByRole('heading', { level: 1, name: 'Invoice' });
    await screen.findAllByText(/^(Scheduled|Paid|Void)$/);
    expect(screen.queryByRole('button', { name: RECORD })).toBeNull();
    unmount();
  }
});
