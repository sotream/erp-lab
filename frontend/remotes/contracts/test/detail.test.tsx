// Contract, detail at `/contracts/<id>` (GET /api/contracts/<id>):
// - Heading with the customer name; text for the vehicle "<make> <model>", the VIN, term (48), down payment,
//   residual percent and value, km per year, rate, start date, and the totals (monthly payment, total payments, total
//   interest; a thousands separator is tolerated). Status label "Draft" / "Cancelled".
// - Schedule: a `table` named "Schedule", headers Due date, Payment, Interest, Principal, Balance, a row per
//   instalment.
// - Cancel (sales, admin; DRAFT only), specs `contracts-ui`, `ui-dialog`, design D1-D6, D9: the opener "Cancel draft"
//   opens a modal dialog named "Cancel draft" with textbox "Reason", "Close", "Keep contract" and "Confirm"; "Reason"
//   is not on the page while it is closed. A blank reason sends nothing. "Confirm" sends
//   POST /api/contracts/<id>/cancel {reason, version}. After it: dialog gone, focus on the h1, role `status`
//   "Contract cancelled" once, status "Cancelled" (own element), the reason, and "Cancelled by <username>".
// - Credit and accountant see no opener.
// - 409 on cancel: reload the contract; still offered keeps the dialog with the reason and its own alert matching
//   /changed by someone else/i; no longer offered closes it and the page alert says so.
// - 403: one message, inside the dialog. 422 on `reason`: field error on "Reason", no alert.
// - 404: text /contract not found/i and link "Back to contracts" to /contracts.
import { screen, waitFor, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  button,
  cancelled,
  credit,
  dialogAlert,
  dialogEl,
  draft,
  enter,
  errorOf,
  escape,
  focusOnHeading,
  json,
  messages,
  mockApi,
  open,
  pageAlertText,
  press,
  problem,
  quote,
  reasonField,
  renderApp,
  sales,
  type,
} from './helpers';
import type { Call } from './helpers';

const url = `/contracts/${draft.id}`;
const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');

function detailApi(first: unknown, post?: (c: Call) => Response, user = sales) {
  return mockApi(
    (c) => (c.method === 'POST' ? (post ? post(c) : json(cancelled)) : json(first)),
    user,
  );
}

test('Schedule on the detail', async () => {
  detailApi(draft);
  await renderApp(url);
  expect(await screen.findByRole('heading', { level: 1, name: 'Contract' })).toBeTruthy();
  // the customer is page text below the heading, not part of it
  expect(screen.getAllByText(/Olena Koval/).length).toBeGreaterThan(0);
  const table = await screen.findByRole('table', { name: 'Schedule' });
  for (const h of ['Due date', 'Payment', 'Interest', 'Principal', 'Balance'])
    expect(within(table).getByRole('columnheader', { name: h })).toBeTruthy();
  const rows = within(table).getAllByRole('row').slice(1);
  expect(rows).toHaveLength(48);
  const first = quote.schedule[0]!;
  for (const v of [first.dueDate, first.payment, first.interest, first.principal, first.balance])
    expect(within(rows[0]!).getByText(v)).toBeTruthy();
  expect(within(rows[47]!).getByText(quote.schedule[47]!.dueDate)).toBeTruthy();
});

test('Terms, snapshot and totals', async () => {
  detailApi(draft, undefined, credit);
  await renderApp(url);
  await screen.findByRole('table', { name: 'Schedule' });
  expect(screen.getByText('Draft')).toBeTruthy();
  expect(screen.getByText(/Volkswagen Golf/)).toBeTruthy();
  expect(screen.getByText(/WVWZZZ1KZAW000001/)).toBeTruthy();
  expect(screen.getByText(/15,?200\.24/)).toBeTruthy();
  expect(screen.getByText(/3,?200\.24/)).toBeTruthy();
  expect(screen.getByText(/7,?200\.00/, { selector: ':not(td)' })).toBeTruthy();
  expect(screen.getByText(/4,?800\.00/)).toBeTruthy();
  expect(screen.getByText(/15,?000/)).toBeTruthy();
});

const REASON = 'Customer changed the car';
const CANCEL = 'Cancel draft';
const statusText = () =>
  screen
    .getAllByRole('status')
    .map((s) => s.textContent)
    .join(' ');
const count = (text: string, part: string) => text.split(part).length - 1;

test('Named by its title', async () => {
  detailApi(draft);
  await renderApp(url);
  await screen.findByRole('button', { name: CANCEL });
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
  const d = await open(CANCEL);
  expect(within(d).getByRole('heading', { level: 2, name: CANCEL })).toBeTruthy();
  for (const name of ['Close', 'Keep contract', 'Confirm'])
    expect(within(d).getByRole('button', { name })).toBeTruthy();
  expect(screen.getByText('Reason').closest('label')).toBeTruthy();
  expect(document.activeElement).toBe(reasonField()); // first field
});

test('Cancel a draft', async () => {
  const calls = detailApi(draft);
  await renderApp(url);
  await open(CANCEL);
  type(REASON);
  press('Confirm');
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
  expect(posts(calls)[0]!.path).toBe(`/api/contracts/${draft.id}/cancel`);
  expect(posts(calls)[0]!.body).toEqual({ reason: REASON, version: 0 });
  await waitFor(() => expect(count(statusText(), 'Contract cancelled')).toBe(1));
  expect(screen.queryByRole('dialog')).toBeNull();
  await focusOnHeading();
  expect(screen.getByText('Cancelled')).toBeTruthy();
  expect(screen.getByText(/Customer changed the car/)).toBeTruthy();
  expect(screen.getByText(/cancelled by sales/i)).toBeTruthy();
  expect(screen.queryByRole('button', { name: CANCEL })).toBeNull();
  expect(messages()).toHaveLength(0);
});

test('Reason missing', async () => {
  const calls = detailApi(draft);
  await renderApp(url);
  await open(CANCEL);
  for (const blank of ['', '   ']) {
    type(blank);
    press('Confirm');
    await waitFor(() => expect(reasonField().getAttribute('aria-invalid')).toBe('true'));
    expect(errorOf(reasonField())).toBe('Enter a reason');
    expect(document.activeElement).toBe(reasonField());
    expect(posts(calls)).toHaveLength(0);
    expect(dialogEl().hasAttribute('open')).toBe(true);
    expect(messages()).toHaveLength(0);
  }
});

test('Enter does not cancel', async () => {
  const calls = detailApi(draft);
  await renderApp(url);
  await open(CANCEL);
  type(REASON);
  enter(reasonField());
  await new Promise((r) => setTimeout(r, 20));
  expect(posts(calls)).toHaveLength(0);
  expect(screen.getByRole('dialog', { name: CANCEL })).toBeTruthy();
  expect(reasonField().value).toBe(REASON);
  press('Confirm'); // only "Confirm" cancels
  await waitFor(() => expect(posts(calls)).toHaveLength(1));
});

test('Keep the contract', async () => {
  const calls = detailApi(draft);
  await renderApp(url);
  await open(CANCEL);
  type(REASON);
  press('Keep contract');
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(posts(calls)).toHaveLength(0);
  expect(screen.getByText('Draft')).toBeTruthy();
  expect(document.activeElement).toBe(screen.getByRole('button', { name: CANCEL }));
});

test('Keep the contract with Escape', async () => {
  const calls = detailApi(draft);
  await renderApp(url);
  await open(CANCEL);
  type(REASON);
  expect(escape().defaultPrevented).toBe(true);
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(posts(calls)).toHaveLength(0);
  expect(screen.getByText('Draft')).toBeTruthy();
  expect(document.activeElement).toBe(screen.getByRole('button', { name: CANCEL }));
});

test('Close closes it', async () => {
  const calls = detailApi(draft);
  await renderApp(url);
  await open(CANCEL);
  press('Close');
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(posts(calls)).toHaveLength(0);
  expect(document.activeElement).toBe(screen.getByRole('button', { name: CANCEL }));
});

test('Others cannot cancel', async () => {
  detailApi(draft, undefined, credit);
  await renderApp(url);
  await screen.findByRole('table', { name: 'Schedule' });
  expect(screen.queryByRole('button', { name: CANCEL })).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
});

test('Not allowed', async () => {
  detailApi(draft, () => problem(403));
  await renderApp(url);
  await open(CANCEL);
  type(REASON);
  press('Confirm');
  await waitFor(() => expect(dialogAlert()).not.toBe(''));
  expect(messages()).toHaveLength(1); // the dialog's, none on the page
  expect(pageAlertText()).toBe('');
  expect(screen.getByRole('dialog', { name: CANCEL })).toBeTruthy();
  expect(reasonField().value).toBe(REASON);
  await waitFor(() => expect(document.activeElement).toBe(button('Confirm')));
});

test('Invalid reason from the service', async () => {
  detailApi(draft, () =>
    problem(422, { errors: [{ field: 'reason', message: 'Reason is too long' }] }),
  );
  await renderApp(url);
  await open(CANCEL);
  type(REASON);
  press('Confirm');
  await waitFor(() => expect(reasonField().getAttribute('aria-invalid')).toBe('true'));
  expect(errorOf(reasonField())).toBe('Reason is too long');
  expect(document.activeElement).toBe(reasonField());
  expect(reasonField().value).toBe(REASON);
  expect(messages()).toHaveLength(0);
  expect(screen.getByRole('dialog', { name: CANCEL })).toBeTruthy();
});

test('Changed meanwhile, still offered', async () => {
  const again = { ...draft, version: 1 };
  let reloaded = false;
  const calls = mockApi((c) => {
    if (c.method === 'POST') {
      if (!reloaded) {
        reloaded = true;
        return problem(409);
      }
      return json(cancelled);
    }
    return json(reloaded ? again : draft);
  });
  await renderApp(url);
  await open(CANCEL);
  type(REASON);
  press('Confirm');
  await waitFor(() => expect(dialogAlert()).toMatch(/changed by someone else/i));
  expect(messages()).toHaveLength(1);
  expect(reasonField().value).toBe(REASON);
  expect(screen.getByRole('dialog', { name: CANCEL })).toBeTruthy();
  press('Confirm');
  await waitFor(() => expect(posts(calls)).toHaveLength(2));
  expect(posts(calls)[1]!.body).toEqual({ reason: REASON, version: 1 });
});

test('Changed meanwhile, no longer offered', async () => {
  let reloaded = false;
  mockApi((c) => {
    if (c.method === 'POST') {
      reloaded = true;
      return problem(409);
    }
    return json(reloaded ? cancelled : draft);
  });
  await renderApp(url);
  await open(CANCEL);
  type('Too late');
  press('Confirm');
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(pageAlertText()).toMatch(/changed by someone else/i);
  expect(await screen.findByText('Cancelled')).toBeTruthy();
  expect(screen.queryByRole('button', { name: CANCEL })).toBeNull();
  expect(messages()).toHaveLength(1);
  await focusOnHeading();
});

test('Title does not change', async () => {
  const signing = { ...draft, status: 'SIGNING', version: 1, signedBy: 'sales' };
  let reloaded = false;
  mockApi((c) => {
    if (c.method === 'POST') {
      reloaded = true;
      return problem(409);
    }
    return json(reloaded ? signing : draft);
  });
  await renderApp(url);
  await open(CANCEL);
  type(REASON);
  press('Confirm');
  await waitFor(() => expect(dialogAlert()).toMatch(/changed by someone else/i));
  // The reload turned the draft into a signing contract, whose action reads "Cancel contract" and is still offered.
  expect(screen.getAllByText('Signing').length).toBeGreaterThan(0);
  expect(screen.getByRole('dialog', { name: CANCEL })).toBeTruthy();
  expect(within(dialogEl()).getByRole('heading', { level: 2, name: CANCEL })).toBeTruthy();
  expect(screen.queryByRole('dialog', { name: 'Cancel contract' })).toBeNull();
});

test('Unknown contract', async () => {
  mockApi(() => problem(404));
  await renderApp('/contracts/99999999-9999-4999-8999-999999999999');
  expect(await screen.findByText(/contract not found/i)).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Back to contracts' }).getAttribute('href')).toBe(
    '/contracts',
  );
});
