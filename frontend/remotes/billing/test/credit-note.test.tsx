// Contract, specs `billing-ui` (adopt-form-dialogs): "Issue a credit note from the detail", "Credit notes and the
// balance on the detail"; `ui-dialog` "Confirmation step" and "Errors stay in the dialog"; design D1, D3, D4, D5, D6,
// D9, D10. Stubs are built from `invoice-credited.json` (and the shared helpers, which come from
// `invoice-overdue.json`). Assumed beyond the specs:
// - the opener is the button "Issue credit note" on the page (only when the server's `creditable` is above 0.00, role
//   accountant or admin). It opens a modal dialog named by its h2 "Issue credit note" with textbox "Amount" (visible
//   `<label>`, empty, `aria-describedby` includes an element reading "Up to {creditable}"), textbox "Reason"
//   (visible `<label>`) and the buttons "Close", "Cancel" and "Continue". Neither field is on the page while it is
//   closed.
// - a valid "Continue" shows the confirmation step in the same dialog with "Back" and "Issue"; only "Issue" sends POST
//   /api/billing/invoices/<id>/credit-notes {amount, reason (trimmed), version} answered 201 with the invoice. The step
//   stays, buttons disabled, while the request runs; a failure shows the fields again.
// - 201: dialog gone, role `status` holds "Credit note issued" once, focus on the h1; reopening shows empty fields and
//   the new hint.
// - invalid fields: no confirmation step, no request, aria-invalid="true" + aria-describedby text "Enter an amount up
//   to {creditable}" / "Enter a reason", first invalid field (Amount, then Reason) focused, dialog stays open.
// - 422 on `amount` or `reason`: form step, that field invalid + described by the server message + focused, no alert
//   anywhere. 409: the dialog's alert "changed by someone else", reload, typed values stay on the form step, next POST
//   sends the new version. 403: one message in the dialog, values stay, focus on "Continue".
// - table captioned "Credit notes" with column headers "Date", "Issued by", "Amount" (last) and "Reason" only when a
//   note has `reason`; dates yyyy-MM-dd in Europe/Berlin; facts "Credited" and "Contract credit balance" (the latter
//   only when creditBalance > 0.00). Absent or "0.00"/empty `creditNotes` means no table and no "Credited" fact.
// - payments with `source: 'CREDIT'` read "Credit balance" in the "Recorded by" column.
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import credited from '../../../fixtures/invoice-credited.json' with { type: 'json' };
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
  open,
  overdue,
  pageAlertText,
  press,
  problem,
  renderApp,
  sales,
  scheduled,
  voided,
} from './helpers';
import type { Call } from './helpers';

const REASON = 'Bank transfer delayed by the bank';
const ISSUE = 'Issue credit note';
// Paid installment 1 with no credit note yet: creditable 326.99, version 3.
const fresh = {
  ...credited,
  credited: '0.00',
  creditable: '326.99',
  creditNotes: [] as typeof credited.creditNotes,
  creditBalance: '0.00',
};
const done = { ...credited, version: 4 }; // creditable 316.67, credited 10.32, balance 10.32
const url = `/billing/invoices/${fresh.id}`;

const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');
const amount = () => screen.getByRole('textbox', { name: 'Amount' }) as HTMLInputElement;
const reason = () => screen.getByRole('textbox', { name: 'Reason' }) as HTMLTextAreaElement;
const offer = () => screen.getByRole('button', { name: ISSUE });
const typeAmount = (v: string) => fireEvent.change(amount(), { target: { value: v } });
const typeReason = (v: string) => fireEvent.change(reason(), { target: { value: v } });
const statusText = () =>
  screen
    .getAllByRole('status')
    .map((s) => s.textContent)
    .join(' ');
const count = (text: string, part: string) => text.split(part).length - 1;
const fact = (label: string) => within(screen.getByText(label).closest('div')!);
const text = () => dialogEl().textContent!.replace(/\s+/g, ' ');
const CONFIRM_TEXT =
  "Issue a credit note of 10.32? The amount goes to the contract's credit balance and pays its open invoices, oldest first. This cannot be undone.";

// Opens the dialog and fills both fields (still the form step).
async function fill(a = '10.32', r = REASON) {
  await open(ISSUE);
  typeAmount(a);
  typeReason(r);
}
// ... and presses "Continue": the confirmation step.
async function toConfirmation(a = '10.32', r = REASON) {
  await fill(a, r);
  press('Continue');
  await waitFor(() => expect(text()).toContain('Issue a credit note of'));
}

test('Credit note issued', async () => {
  const calls = mockApi((c) => (c.method === 'POST' ? json(done) : json(fresh)));
  await renderApp(url);
  await fill('10.32', `  ${REASON}  `);
  expect(screen.getByText('Up to 326.99')).toBeTruthy();
  press('Continue');
  await waitFor(() => expect(text()).toContain('Issue a credit note of'));
  press('Issue');
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  expect(posts(calls)[0]!.path).toBe(`/api/billing/invoices/${fresh.id}/credit-notes`);
  expect(posts(calls)[0]!.body).toEqual({ amount: '10.32', reason: REASON, version: 3 });
  await waitFor(() => expect(count(statusText(), 'Credit note issued')).toBe(1));
  expect(screen.queryByRole('dialog')).toBeNull();
  await focusOnHeading();
  const notes = screen.getByRole('table', { name: 'Credit notes' });
  expect(within(notes).getByText('10.32')).toBeTruthy();
  expect(within(notes).getByText(REASON)).toBeTruthy();
  expect(fact('Credited').getByText('10.32')).toBeTruthy();
  expect(fact('Contract credit balance').getByText('10.32')).toBeTruthy();
  expect(messages()).toHaveLength(0);
  expect(screen.getAllByRole('status')).toHaveLength(1);
  // "Issue credit note" opens again with empty fields and the new hint.
  await open(ISSUE);
  expect(amount().value).toBe('');
  expect(reason().value).toBe('');
  expect(screen.getByText('Up to 316.67')).toBeTruthy();
});

test('Named by its title', async () => {
  mockApi(() => json(fresh));
  await renderApp(url);
  await screen.findByRole('button', { name: ISSUE });
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
  const d = await open(ISSUE);
  expect(within(d).getByRole('heading', { level: 2, name: ISSUE })).toBeTruthy();
  for (const name of ['Close', 'Cancel', 'Continue'])
    expect(within(d).getByRole('button', { name })).toBeTruthy();
});

test('Visible labels and the hint tied to the amount', async () => {
  mockApi(() => json(fresh));
  await renderApp(url);
  await open(ISSUE);
  expect(screen.getByLabelText('Amount')).toBe(amount());
  expect(screen.getByLabelText('Reason')).toBe(reason());
  expect(amount().value).toBe('');
  expect(document.activeElement).toBe(amount()); // First field
  const ids = (amount().getAttribute('aria-describedby') ?? '').split(' ');
  expect(ids.map((i) => document.getElementById(i)?.textContent).join(' ')).toContain(
    'Up to 326.99',
  );
});

test('Hint follows the server creditable only', async () => {
  mockApi(() => json({ ...fresh, creditable: '12.50' }));
  await renderApp(url);
  await fill('12.51');
  expect(screen.getByText('Up to 12.50')).toBeTruthy();
  press('Continue');
  await waitFor(() => expect(amount().getAttribute('aria-invalid')).toBe('true'));
  expect(text()).not.toContain('Issue a credit note of');
  expect(errorOf(amount())).toBe('Enter an amount up to 12.50');
});

test('Admin sees the form', async () => {
  mockApi(() => json(fresh), admin);
  await renderApp(url);
  await open(ISSUE);
  expect(amount()).toBeTruthy();
});

test('Confirmation text', async () => {
  const calls = mockApi(() => json(fresh));
  await renderApp(url);
  await toConfirmation();
  expect(text()).toContain(CONFIRM_TEXT);
  const d = dialogEl();
  expect(within(d).getByRole('heading', { level: 2, name: ISSUE })).toBeTruthy();
  expect(within(d).getByRole('button', { name: 'Issue' })).toBeTruthy();
  expect(within(d).getByRole('button', { name: 'Back' })).toBeTruthy();
  expect(within(d).queryByRole('button', { name: 'Continue' })).toBeNull();
  expect(document.activeElement!.textContent).toContain('Issue a credit note of 10.32?');
  expect(posts(calls)).toHaveLength(0);
});

test('Cancel the confirmation', async () => {
  const calls = mockApi(() => json(fresh));
  await renderApp(url);
  await toConfirmation();
  press('Back');
  await waitFor(() => expect(amount().value).toBe('10.32'));
  expect(reason().value).toBe(REASON);
  expect(dialogEl().open).toBe(true);
  expect(document.activeElement).toBe(button('Continue'));
  expect(posts(calls)).toHaveLength(0);
});

test('Cancel the confirmation with Escape', async () => {
  const calls = mockApi(() => json(fresh));
  await renderApp(url);
  await toConfirmation();
  const e = escape();
  expect(e.defaultPrevented).toBe(true);
  await waitFor(() => expect(amount().value).toBe('10.32'));
  expect(reason().value).toBe(REASON);
  expect(dialogEl().open).toBe(true);
  expect(document.activeElement).toBe(button('Continue'));
  expect(posts(calls)).toHaveLength(0);
});

test.each([
  ['Escape', () => escape()],
  ['Close', () => press('Close')],
  ['Cancel', () => press('Cancel')],
] as const)('Dismissed with %s', async (_how, dismiss) => {
  const calls = mockApi(() => json(fresh));
  await renderApp(url);
  await fill();
  dismiss();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(posts(calls)).toHaveLength(0);
  expect(document.activeElement).toBe(offer());
  await open(ISSUE);
  expect(amount().value).toBe('');
  expect(reason().value).toBe('');
});

test('Backdrop closes an untouched dialog and keeps a typed one', async () => {
  mockApi(() => json(fresh));
  await renderApp(url);
  await open(ISSUE);
  backdrop();
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  await open(ISSUE);
  typeReason('x');
  backdrop();
  expect(dialogEl().open).toBe(true);
  expect(reason().value).toBe('x');
});

test('Fields missing or wrong', async () => {
  const cases: [string, string, 'amount' | 'reason', string][] = [
    ['', REASON, 'amount', 'Enter an amount up to 326.99'],
    ['0', REASON, 'amount', 'Enter an amount up to 326.99'],
    ['1.234', REASON, 'amount', 'Enter an amount up to 326.99'],
    ['327.00', REASON, 'amount', 'Enter an amount up to 326.99'],
    ['10.32', '', 'reason', 'Enter a reason'],
    ['10.32', '   ', 'reason', 'Enter a reason'],
  ];
  for (const [a, r, bad, message] of cases) {
    const calls = mockApi(() => json(fresh));
    const { unmount } = await renderApp(url);
    await open(ISSUE);
    expect(amount().hasAttribute('aria-invalid')).toBe(false);
    typeAmount(a);
    typeReason(r);
    press('Continue');
    const field = bad === 'amount' ? amount() : reason();
    await waitFor(() => expect(field.getAttribute('aria-invalid')).toBe('true'));
    expect(text()).not.toContain('Issue a credit note of');
    expect(screen.queryByRole('button', { name: 'Issue' })).toBeNull();
    expect(posts(calls)).toHaveLength(0);
    expect(errorOf(field)).toContain(message);
    expect(document.activeElement).toBe(field);
    expect(dialogEl().open).toBe(true);
    unmount();
  }
});

test('Both fields wrong focuses the first', async () => {
  mockApi(() => json(fresh));
  await renderApp(url);
  await open(ISSUE);
  press('Continue');
  expect(amount().getAttribute('aria-invalid')).toBe('true');
  expect(reason().getAttribute('aria-invalid')).toBe('true');
  expect(document.activeElement).toBe(amount());
});

test('The full creditable amount is accepted', async () => {
  mockApi(() => json(fresh));
  await renderApp(url);
  await toConfirmation('326.99');
  expect(text()).toContain('Issue a credit note of 326.99?');
});

test('Changed meanwhile', async () => {
  const changed = { ...fresh, version: 5 };
  let reloaded = false;
  const calls = mockApi((c) => {
    if (c.method === 'POST') {
      if (!reloaded) {
        reloaded = true;
        return problem(409);
      }
      return json({ ...done, version: 6 });
    }
    return json(reloaded ? changed : fresh);
  });
  await renderApp(url);
  await toConfirmation();
  press('Issue');
  await waitFor(() => expect(dialogAlert()).toMatch(/changed by someone else/i));
  await waitFor(() =>
    expect(calls.filter((c) => c.method === 'GET').length).toBeGreaterThanOrEqual(2),
  );
  expect(messages()).toHaveLength(1);
  expect(pageAlertText()).toBe('');
  expect(dialogEl().open).toBe(true);
  expect(amount().value).toBe('10.32'); // the form step with the typed values
  expect(reason().value).toBe(REASON);
  press('Continue');
  await waitFor(() => expect(text()).toContain('Issue a credit note of'));
  press('Issue');
  await waitFor(() => expect(posts(calls)).toHaveLength(2));
  expect(posts(calls)[1]!.body).toEqual({ amount: '10.32', reason: REASON, version: 5 });
});

test('Changed meanwhile, no longer offered', async () => {
  let reloaded = false;
  mockApi((c) => {
    if (c.method === 'POST') {
      reloaded = true;
      return problem(409);
    }
    return json(reloaded ? { ...fresh, creditable: '0.00', version: 5 } : fresh);
  });
  await renderApp(url);
  await toConfirmation();
  press('Issue');
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(screen.queryByRole('button', { name: ISSUE })).toBeNull();
  await waitFor(() => expect(pageAlertText()).toMatch(/changed by someone else/i));
  await focusOnHeading();
});

test('Server rejects a field', async () => {
  for (const field of ['amount', 'reason'] as const) {
    mockApi((c) =>
      c.method === 'POST'
        ? problem(422, { errors: [{ field, message: `Server says no to ${field}` }] })
        : json(fresh),
    );
    const { unmount } = await renderApp(url);
    await toConfirmation();
    press('Issue');
    const el = () => (field === 'amount' ? amount() : reason());
    await waitFor(() => expect(el().getAttribute('aria-invalid')).toBe('true'));
    expect(errorOf(el())).toBe(`Server says no to ${field}`);
    expect(document.activeElement).toBe(el());
    expect(messages()).toHaveLength(0);
    expect(dialogEl().open).toBe(true);
    expect(screen.queryByRole('button', { name: 'Issue' })).toBeNull();
    expect(amount().value).toBe('10.32');
    expect(reason().value).toBe(REASON);
    unmount();
  }
});

test('Not allowed after all', async () => {
  const calls = mockApi((c) => (c.method === 'POST' ? problem(403) : json(fresh)));
  await renderApp(url);
  await toConfirmation();
  press('Issue');
  await waitFor(() => expect(dialogAlert()).not.toBe(''));
  expect(messages()).toHaveLength(1);
  expect(pageAlertText()).toBe('');
  expect(dialogEl().open).toBe(true);
  expect(amount().value).toBe('10.32');
  expect(reason().value).toBe(REASON);
  expect(document.activeElement).toBe(button('Continue'));
  expect(posts(calls)).toHaveLength(1);
});

test('Confirmation stays while sending', async () => {
  const gate = deferred<Response>();
  const calls = mockApi((c) => (c.method === 'POST' ? gate.promise : json(fresh)));
  await renderApp(url);
  await toConfirmation();
  press('Issue');
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  expect(text()).toContain(CONFIRM_TEXT);
  expect((button('Back') as HTMLButtonElement).disabled).toBe(true);
  expect((button('Issue') as HTMLButtonElement).disabled).toBe(true);
  gate.resolve(json(done));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
});

test('Submitted again while sending', async () => {
  const gate = deferred<Response>();
  const calls = mockApi((c) => (c.method === 'POST' ? gate.promise : json(fresh)));
  await renderApp(url);
  await toConfirmation();
  press('Issue');
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  // Issue again and Enter again (a submit of any form still in the dialog), while the request is pending.
  fireEvent.click(button('Issue'));
  for (const f of dialogEl().querySelectorAll('form')) fireEvent.submit(f);
  // The dialog cannot be closed until the answer.
  escape();
  backdrop();
  fireEvent.click(button('Close'));
  await new Promise((r) => setTimeout(r, 20));
  expect(dialogEl().open).toBe(true);
  expect(posts(calls)).toHaveLength(1);
  gate.resolve(json(done));
  await waitFor(() => expect(count(statusText(), 'Credit note issued')).toBe(1));
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(posts(calls)).toHaveLength(1);
});

test('Not offered to sales and credit officers', async () => {
  for (const user of [sales, credit]) {
    mockApi(() => json(fresh), user);
    const { unmount } = await renderApp(url);
    await screen.findByRole('heading', { level: 1, name: 'Invoice' });
    await screen.findByText('Details');
    expect(screen.queryByRole('button', { name: 'Issue credit note' })).toBeNull();
    expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
    unmount();
  }
});

test('Not offered on other invoices', async () => {
  const zero = { ...fresh, creditable: '0.00' };
  const others = [
    { ...zero, status: 'SCHEDULED', issuedOn: null, version: 0, payments: [] },
    { ...zero, status: 'VOID', version: 2, payments: [] },
    { ...zero, status: 'ISSUED', paid: '0.00', outstanding: '326.99', payments: [] },
    scheduled,
    voided,
    issued,
    overdue, // overdue with payments, no `creditable` sent
    { ...overdue, creditable: '0.00' },
    { ...zero, amount: '0.00', paid: '0.00', payments: [] }, // final invoice of 0.00
    { ...zero, payments: [{ ...fresh.payments[0]!, source: 'CREDIT' }] }, // paid only by the balance
    { ...credited, creditable: '0.00', credited: '326.99' }, // cash fully credited
  ];
  for (const inv of others) {
    mockApi(() => json(inv), accountant);
    const { unmount } = await renderApp(`/billing/invoices/${inv.id}`);
    await screen.findByRole('heading', { level: 1, name: 'Invoice' });
    await screen.findByText('Details');
    expect(screen.queryByRole('button', { name: 'Issue credit note' })).toBeNull();
    unmount();
  }
});

test('Seen by an accountant', async () => {
  const markup = '<b>Goodwill</b>';
  mockApi(() =>
    json({ ...credited, creditNotes: [{ ...credited.creditNotes[0]!, reason: markup }] }),
  );
  const { container } = await renderApp(`/billing/invoices/${credited.id}`);
  const notes = await screen.findByRole('table', { name: 'Credit notes' });
  expect(within(notes).getByText(markup)).toBeTruthy();
  expect(container.querySelector('b')).toBeNull();
  expect(within(notes).getByRole('columnheader', { name: 'Reason' })).toBeTruthy();
  expect(within(notes).getByText('accountant')).toBeTruthy();
  expect(within(notes).getByText('2027-02-05')).toBeTruthy();
});

test('Seen by a reader', async () => {
  const note = { amount: '10.32', issuedBy: 'accountant', issuedAt: '2027-02-05T10:30:00Z' };
  mockApi(() => json({ ...credited, creditNotes: [note] }), sales);
  await renderApp(`/billing/invoices/${credited.id}`);
  const notes = await screen.findByRole('table', { name: 'Credit notes' });
  expect(within(notes).queryByRole('columnheader', { name: 'Reason' })).toBeNull();
  const heads = within(notes).getAllByRole('columnheader');
  expect(heads).toHaveLength(3);
  expect(heads[2]!.textContent).toBe('Amount');
  expect(within(notes).getByText('10.32')).toBeTruthy();
  expect(within(notes).getByText('accountant')).toBeTruthy();
  expect(within(notes).getByText('2027-02-05')).toBeTruthy();
  expect(screen.queryByText(REASON)).toBeNull();
});

test('Paid from the balance', async () => {
  const fromBalance = {
    ...issued,
    contractId: credited.contractId,
    paid: '10.32',
    outstanding: '306.35',
    version: 2,
    payments: [
      {
        amount: '10.32',
        paidOn: '2027-02-15',
        recordedBy: 'billing-service',
        recordedAt: '2027-02-15T02:00:00Z',
        source: 'CREDIT',
      },
    ],
  };
  mockApi(() => json(fromBalance));
  await renderApp(`/billing/invoices/${fromBalance.id}`);
  const table = await screen.findByRole('table', { name: 'Payments' });
  const row = within(table).getAllByRole('row')[1]!;
  for (const v of ['2027-02-15', '10.32', 'Credit balance'])
    expect(within(row).getByText(v)).toBeTruthy();
  expect(fact('Outstanding').getByText('306.35')).toBeTruthy();
});

test('No credit notes and no balance', async () => {
  for (const inv of [
    fresh,
    (({ credited: _c, creditNotes: _n, creditBalance: _b, ...rest }) => rest)(fresh),
  ]) {
    mockApi(() => json(inv));
    const { unmount } = await renderApp(url);
    await screen.findByText('Details');
    expect(screen.queryByRole('table', { name: 'Credit notes' })).toBeNull();
    expect(screen.queryByText('Credited')).toBeNull();
    expect(screen.queryByText('Contract credit balance')).toBeNull();
    unmount();
  }
});

test('Credited invoice shows its facts', async () => {
  mockApi(() => json(credited), sales);
  await renderApp(`/billing/invoices/${credited.id}`);
  expect(await screen.findByRole('table', { name: 'Credit notes' })).toBeTruthy();
  expect(fact('Credited').getByText('10.32')).toBeTruthy();
  expect(fact('Contract credit balance').getByText('10.32')).toBeTruthy();
});
