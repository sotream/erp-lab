// Contract, specs `billing-ui` (adopt-form-dialogs): "Waive late fees from the detail", plus `ui-dialog` "Confirmation
// step", "Errors stay in the dialog" and the earlier "Waived fees on the detail", "Late-return rows on a final
// invoice". Stubs are built from the fixtures `invoice-overdue.json`, `invoice-waived.json`, `invoice-final.json` and
// `invoice-final-late.json`. Assumed beyond the specs (design D1, D3, D4, D5, D6, D9):
// - the opener is the button "Waive late fees" on the page (accountant and admin, OVERDUE, lateFees above 0.00, no
//   `waiver`). It opens a modal dialog named by its h2 "Waive late fees" with textbox "Reason" (visible label,
//   `<label>`), and the buttons "Close", "Cancel" and "Continue". "Reason" is not on the page while it is closed.
// - a valid "Continue" shows the confirmation step in the same dialog (same title): a text receiving focus, and the
//   buttons "Back" and "Waive fees" (no "Continue", no "Reason" field shown); only "Waive fees" sends POST
//   /api/billing/invoices/<id>/fee-waiver {reason, version} and answers 200 with the invoice.
// - the step stays while the request runs, "Back" and "Waive fees" disabled; a failure shows the fields again.
// - 200: dialog gone, role `status` holds "Late fees waived" once, focus goes to the h1, the opener is gone.
// - blank reason: no confirmation step, no request, "Reason" gets aria-invalid + aria-describedby "Enter a reason" and
//   focus, dialog stays open.
// - 422 on `reason`: form step, same marking with the server message, no alert anywhere. 409: the dialog's alert
//   "changed by someone else"; reload; still offered keeps the dialog on the form step with the typed reason and the
//   next POST sends the new version, otherwise the dialog closes and the page alert says so. 403: one message in the
//   dialog, reason stays, focus on "Continue".
// - the waived section is a heading "Late fees waived" (h2); its facts are plain text; the reason entry is labelled
//   "Reason" and rendered as text; the dates are yyyy-MM-dd in Europe/Berlin.
// - the Late fees fact reads "{lateFees}, waived {amount}"; the Return section adds "Contract end", "Days late",
//   "Monthly payment", "Late-return rent" when `final.lateReturn` is present.
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import finalFixture from '../../../fixtures/invoice-final.json' with { type: 'json' };
import lateFixture from '../../../fixtures/invoice-final-late.json' with { type: 'json' };
import waivedFixture from '../../../fixtures/invoice-waived.json' with { type: 'json' };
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
  json,
  messages,
  mockApi,
  onlyFees,
  open as openBy,
  overdue,
  pageAlertText,
  paid,
  press,
  problem,
  renderApp,
  sales,
  voided,
} from './helpers';
import type { Call } from './helpers';

const REASON = 'Bank transfer delayed by the bank';
const WAIVE = 'Waive late fees';
// Overdue installment 1, nothing paid: late fees 10.32, outstanding 326.99, version 3.
const open = {
  ...overdue,
  paid: '0.00',
  outstanding: '326.99',
  payments: [] as typeof overdue.payments,
};
const waiver = {
  amount: '10.32',
  reason: REASON,
  waivedBy: 'accountant',
  waivedAt: '2027-02-04T23:30:00Z', // 2027-02-05 in Berlin
};
const afterWaiver = { ...open, outstanding: '316.67', version: 4, waiver };
const url = `/billing/invoices/${open.id}`;

const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');
const reason = () => screen.getByRole('textbox', { name: 'Reason' }) as HTMLTextAreaElement;
const offer = () => screen.getByRole('button', { name: WAIVE });
const type = (v: string) => fireEvent.change(reason(), { target: { value: v } });
const statusText = () =>
  screen
    .getAllByRole('status')
    .map((s) => s.textContent)
    .join(' ');
const count = (text: string, part: string) => text.split(part).length - 1;
const fact = (label: string) => within(screen.getByText(label).closest('div')!);
const text = () => dialogEl().textContent!.replace(/\s+/g, ' ');
const CONFIRM_TEXT =
  'Waive late fees of 10.32? No more late fees will be charged on this invoice. This cannot be undone.';

// Opens the dialog, types the reason and presses "Continue": the confirmation step.
async function toConfirmation(value = REASON) {
  await openBy(WAIVE);
  type(value);
  press('Continue');
  await waitFor(() => expect(text()).toContain('Waive late fees of'));
}

test('Fees waived', async () => {
  const calls = mockApi((c) => (c.method === 'POST' ? json(afterWaiver) : json(open)));
  await renderApp(url);
  await toConfirmation();
  press('Waive fees');
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  expect(posts(calls)[0]!.path).toBe(`/api/billing/invoices/${open.id}/fee-waiver`);
  expect(posts(calls)[0]!.body).toEqual({ reason: REASON, version: 3 });
  await waitFor(() => expect(count(statusText(), 'Late fees waived')).toBe(1));
  expect(screen.queryByRole('dialog')).toBeNull();
  await focusOnHeading();
  expect(screen.queryByRole('button', { name: WAIVE })).toBeNull();
  expect(fact('Outstanding').getByText('316.67')).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Late fees waived' })).toBeTruthy();
  for (const v of ['10.32', 'accountant', '2027-02-05', REASON])
    expect(screen.getAllByText(v).length).toBeGreaterThan(0);
  expect(messages()).toHaveLength(0);
  expect(screen.getAllByRole('status')).toHaveLength(1);
  // "Record payment" opens with "Amount" prefilled with the new outstanding amount.
  await openBy('Record payment');
  expect((screen.getByRole('textbox', { name: 'Amount' }) as HTMLInputElement).value).toBe(
    '316.67',
  );
});

test('Named by its title', async () => {
  mockApi(() => json(open));
  await renderApp(url);
  await screen.findByRole('button', { name: WAIVE });
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
  const d = await openBy(WAIVE);
  expect(within(d).getByRole('heading', { level: 2, name: WAIVE })).toBeTruthy();
  for (const name of ['Close', 'Cancel', 'Continue'])
    expect(within(d).getByRole('button', { name })).toBeTruthy();
});

test('Visible label', async () => {
  mockApi(() => json(open));
  await renderApp(url);
  await openBy(WAIVE);
  expect(screen.getByText('Reason').closest('label')).toBeTruthy();
  expect(reason().hasAttribute('aria-label')).toBe(false);
  expect(document.activeElement).toBe(reason()); // First field
});

test('Admin sees the form', async () => {
  mockApi(() => json(open), admin);
  await renderApp(url);
  await openBy(WAIVE);
  expect(reason()).toBeTruthy();
});

test('Confirmation text', async () => {
  const calls = mockApi(() => json(open));
  await renderApp(url);
  await toConfirmation();
  expect(text()).toContain(CONFIRM_TEXT);
  const d = dialogEl();
  expect(within(d).getByRole('heading', { level: 2, name: WAIVE })).toBeTruthy();
  expect(within(d).getByRole('button', { name: 'Waive fees' })).toBeTruthy();
  expect(within(d).getByRole('button', { name: 'Back' })).toBeTruthy();
  expect(within(d).queryByRole('button', { name: 'Continue' })).toBeNull();
  expect(d.contains(document.activeElement) && document.activeElement !== d).toBe(true);
  expect(document.activeElement!.textContent).toContain('Waive late fees of 10.32?');
  expect(posts(calls)).toHaveLength(0);
});

test('Confirmation names the smaller of late fees and outstanding', async () => {
  mockApi(() => json({ ...open, paid: '321.99', outstanding: '5.00' }));
  await renderApp(url);
  await toConfirmation();
  expect(text()).toContain('Waive late fees of 5.00?');
});

test('Confirm sends', async () => {
  const calls = mockApi((c) => (c.method === 'POST' ? json(afterWaiver) : json(open)));
  await renderApp(url);
  await toConfirmation();
  expect(posts(calls)).toHaveLength(0);
  press('Waive fees');
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(posts(calls)).toHaveLength(1);
});

test('Back keeps the values', async () => {
  const calls = mockApi(() => json(open));
  await renderApp(url);
  await toConfirmation();
  press('Back');
  await waitFor(() => expect(reason().value).toBe(REASON));
  expect(dialogEl().open).toBe(true);
  expect(document.activeElement).toBe(button('Continue'));
  expect(posts(calls)).toHaveLength(0);
  // The same with Escape: one step back, the dialog stays.
  press('Continue');
  await waitFor(() => expect(text()).toContain('Waive late fees of'));
  const e = escape();
  expect(e.defaultPrevented).toBe(true);
  await waitFor(() => expect(reason().value).toBe(REASON));
  expect(dialogEl().open).toBe(true);
  expect(document.activeElement).toBe(button('Continue'));
  expect(posts(calls)).toHaveLength(0);
});

test('Confirmation stays while sending', async () => {
  const gate = deferred<Response>();
  const calls = mockApi((c) => (c.method === 'POST' ? gate.promise : json(open)));
  await renderApp(url);
  await toConfirmation();
  press('Waive fees');
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  expect(text()).toContain(CONFIRM_TEXT);
  expect((button('Back') as HTMLButtonElement).disabled).toBe(true);
  expect((button('Waive fees') as HTMLButtonElement).disabled).toBe(true);
  escape();
  backdrop();
  fireEvent.click(button('Waive fees'));
  expect(dialogEl().open).toBe(true);
  expect(text()).toContain(CONFIRM_TEXT);
  expect(posts(calls)).toHaveLength(1);
  gate.resolve(json(afterWaiver));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(posts(calls)).toHaveLength(1);
});

test.each([
  ['Escape', () => escape()],
  ['Close', () => press('Close')],
  ['Cancel', () => press('Cancel')],
] as const)('Dismissed with %s', async (_how, dismiss) => {
  const calls = mockApi(() => json(open));
  await renderApp(url);
  await openBy(WAIVE);
  type(REASON);
  dismiss();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(posts(calls)).toHaveLength(0);
  expect(document.activeElement).toBe(offer());
  await openBy(WAIVE);
  expect(reason().value).toBe(''); // discarded
});

test('Reason missing', async () => {
  for (const blank of ['', '   ']) {
    const calls = mockApi(() => json(open));
    const { unmount } = await renderApp(url);
    await openBy(WAIVE);
    expect(reason().hasAttribute('aria-invalid')).toBe(false);
    type(blank);
    press('Continue');
    await waitFor(() => expect(reason().getAttribute('aria-invalid')).toBe('true'));
    expect(text()).not.toContain('Waive late fees of');
    expect(screen.queryByRole('button', { name: 'Waive fees' })).toBeNull();
    expect(posts(calls)).toHaveLength(0);
    expect(errorOf(reason())).toBe('Enter a reason');
    expect(document.activeElement).toBe(reason());
    unmount();
  }
});

test('Invalid input never reaches the confirmation', async () => {
  const calls = mockApi(() => json(open));
  await renderApp(url);
  await openBy(WAIVE);
  press('Continue');
  expect(screen.queryByRole('button', { name: 'Back' })).toBeNull();
  expect(reason().getAttribute('aria-invalid')).toBe('true');
  expect(document.activeElement).toBe(reason());
  expect(posts(calls)).toHaveLength(0);
});

test('Only fees open', async () => {
  const done = {
    ...onlyFees,
    outstanding: '0.00',
    status: 'PAID',
    version: 4,
    waiver: { ...waiver, amount: '10.32' },
  };
  mockApi((c) => (c.method === 'POST' ? json(done) : json(onlyFees)));
  await renderApp(url);
  await toConfirmation();
  press('Waive fees');
  await screen.findByText('Paid');
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.queryByRole('button', { name: 'Record payment' })).toBeNull();
  expect(screen.queryByRole('button', { name: WAIVE })).toBeNull();
});

test('Changed meanwhile', async () => {
  const changed = { ...open, version: 5 };
  let reloaded = false;
  const calls = mockApi((c) => {
    if (c.method === 'POST') {
      if (!reloaded) {
        reloaded = true;
        return problem(409);
      }
      return json({ ...afterWaiver, version: 6 });
    }
    return json(reloaded ? changed : open);
  });
  await renderApp(url);
  await toConfirmation();
  press('Waive fees');
  await waitFor(() => expect(dialogAlert()).toMatch(/changed by someone else/i));
  await waitFor(() =>
    expect(calls.filter((c) => c.method === 'GET').length).toBeGreaterThanOrEqual(2),
  );
  expect(messages()).toHaveLength(1);
  expect(pageAlertText()).toBe('');
  expect(dialogEl().open).toBe(true);
  expect(reason().value).toBe(REASON); // the form step, not the confirmation
  press('Continue');
  await waitFor(() => expect(text()).toContain('Waive late fees of'));
  press('Waive fees');
  await waitFor(() => expect(posts(calls)).toHaveLength(2));
  expect(posts(calls)[1]!.body).toEqual({ reason: REASON, version: 5 });
});

test('Changed meanwhile, no longer offered', async () => {
  let reloaded = false;
  mockApi((c) => {
    if (c.method === 'POST') {
      reloaded = true;
      return problem(409);
    }
    return json(reloaded ? { ...afterWaiver, version: 5 } : open);
  });
  await renderApp(url);
  await toConfirmation();
  press('Waive fees');
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(screen.queryByRole('button', { name: WAIVE })).toBeNull();
  await waitFor(() => expect(pageAlertText()).toMatch(/changed by someone else/i));
  await focusOnHeading();
});

test('Server rejects the reason', async () => {
  mockApi((c) =>
    c.method === 'POST'
      ? problem(422, {
          errors: [{ field: 'reason', message: 'Reason must not contain control characters' }],
        })
      : json(open),
  );
  await renderApp(url);
  await toConfirmation();
  press('Waive fees');
  await waitFor(() => expect(reason().getAttribute('aria-invalid')).toBe('true'));
  expect(errorOf(reason())).toBe('Reason must not contain control characters');
  expect(document.activeElement).toBe(reason());
  expect(reason().value).toBe(REASON);
  expect(dialogEl().open).toBe(true);
  expect(screen.queryByRole('button', { name: 'Waive fees' })).toBeNull();
  expect(messages()).toHaveLength(0);
});

test('Not allowed after all', async () => {
  const calls = mockApi((c) => (c.method === 'POST' ? problem(403) : json(open)));
  await renderApp(url);
  await toConfirmation();
  press('Waive fees');
  await waitFor(() => expect(dialogAlert()).not.toBe(''));
  expect(messages()).toHaveLength(1);
  expect(pageAlertText()).toBe('');
  expect(dialogEl().open).toBe(true);
  expect(reason().value).toBe(REASON);
  expect(posts(calls)).toHaveLength(1);
});

test('Focus after a failure', async () => {
  const answers = [
    problem(403),
    problem(422, { errors: [{ field: 'reason', message: 'Reason is not acceptable' }] }),
  ];
  let n = 0;
  mockApi((c) => (c.method === 'POST' ? answers[n++]! : json(open)));
  await renderApp(url);
  await toConfirmation();
  press('Waive fees');
  await waitFor(() => expect(dialogAlert()).not.toBe(''));
  await waitFor(() => expect(document.activeElement).toBe(button('Continue'))); // 403
  press('Continue');
  await waitFor(() => expect(text()).toContain('Waive late fees of'));
  press('Waive fees');
  await waitFor(() => expect(reason().getAttribute('aria-invalid')).toBe('true'));
  expect(document.activeElement).toBe(reason()); // 422
});

test('Not offered to sales and credit officers', async () => {
  for (const user of [sales, credit]) {
    mockApi(() => json(open), user);
    const { unmount } = await renderApp(url);
    await screen.findByRole('table', { name: 'Late fees' });
    expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Waive late fees' })).toBeNull();
    unmount();
  }
});

test('Not offered on other invoices', async () => {
  const noFees = { ...open, lateFees: '0.00', outstanding: '316.67', fees: [] as typeof open.fees };
  for (const inv of [issued, paid, voided, noFees, waivedFixture]) {
    mockApi(() => json(inv), accountant);
    const { unmount } = await renderApp(`/billing/invoices/${inv.id}`);
    await screen.findByRole('heading', { level: 1, name: 'Invoice' });
    await screen.findByText('Details');
    expect(screen.queryByRole('button', { name: 'Waive late fees' })).toBeNull();
    unmount();
  }
});

test('Waiver seen by an accountant', async () => {
  const markup = '<b>Goodwill</b>';
  mockApi(() => json({ ...waivedFixture, waiver: { ...waivedFixture.waiver, reason: markup } }));
  const { container } = await renderApp(`/billing/invoices/${waivedFixture.id}`);
  expect(await screen.findByRole('heading', { name: 'Late fees waived' })).toBeTruthy();
  expect(screen.getByText(markup)).toBeTruthy();
  expect(container.querySelector('b')).toBeNull();
  const fees = screen.getByRole('table', { name: 'Late fees' });
  expect(within(fees).getAllByRole('row').slice(1)).toHaveLength(waivedFixture.fees.length);
});

test('Waiver seen by a reader', async () => {
  const noReason = { ...waivedFixture.waiver, reason: undefined }; // JSON drops it
  mockApi(() => json({ ...waivedFixture, waiver: noReason }), sales);
  await renderApp(`/billing/invoices/${waivedFixture.id}`);
  expect(await screen.findByRole('heading', { name: 'Late fees waived' })).toBeTruthy();
  for (const v of ['6.99', 'accountant', '2027-02-04'])
    expect(screen.getAllByText(v).length).toBeGreaterThan(0);
  expect(screen.queryByText('Reason')).toBeNull();
  expect(screen.queryByText(waivedFixture.waiver.reason)).toBeNull();
});

test('Partial waiver reads clearly', async () => {
  mockApi(() => json(waivedFixture));
  await renderApp(`/billing/invoices/${waivedFixture.id}`);
  expect(await screen.findByText('10.32, waived 6.99')).toBeTruthy();
  expect(fact('Amount paid').getByText('320.00')).toBeTruthy();
  expect(fact('Outstanding').getByText('0.00')).toBeTruthy();
  expect(fact('Invoice amount').getByText('316.67')).toBeTruthy();
  expect(screen.getByText('Paid')).toBeTruthy();
});

test('Late return in the detail', async () => {
  mockApi(() => json(lateFixture));
  await renderApp(`/billing/invoices/${lateFixture.id}`);
  expect(await screen.findByRole('heading', { name: 'Return' })).toBeTruthy();
  expect(fact('Contract end').getByText('2031-01-01')).toBeTruthy();
  expect(fact('Days late').getByText('10')).toBeTruthy();
  expect(fact('Monthly payment').getByText('316.67')).toBeTruthy();
  expect(fact('Late-return rent').getByText('105.56')).toBeTruthy();
});

test('On-time final invoice', async () => {
  mockApi(() => json(finalFixture));
  await renderApp(`/billing/invoices/${finalFixture.id}`);
  expect(await screen.findByRole('heading', { name: 'Return' })).toBeTruthy();
  for (const label of ['Contract end', 'Days late', 'Monthly payment', 'Late-return rent'])
    expect(screen.queryByText(label)).toBeNull();
});
