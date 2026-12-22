// Applications list `/customers/applications` and detail `/customers/applications/<id>`. UI assumptions:
// - List: heading "Applications"; a select labelled "Status" with options "All", "In review", "Approved", "Rejected"
//   (values "", IN_REVIEW, APPROVED, REJECTED); GET /api/applications?status=<value> (no `status` param for All).
//   Opens on "In review" for credit-officer, on "All" for others. Table "Applications": a row per application with
//   status text, "<make> <model>", score, and a link to /customers/applications/<id> in the row.
// - Detail: GET /api/applications/<id> and GET /api/customers/<customerId>. Shows a link with the customer name to
//   /customers/<customerId>, VIN, "<make> <model>", list price, term, down payment, income, obligations, estimate
//   (response fields termMonths, downPayment, monthlyIncome, monthlyObligations, paymentEstimate), the score, the
//   status label, each reason as a list item, and the decision: reason, decidedBy, and a <time dateTime=decidedAt>.
// - Decision (adopt-form-dialogs, task 5.1; credit-officer, admin; status IN_REVIEW only): the opener "Decide" opens a
//   modal dialog "Decide application" (h2) with textbox "Reason", "Close", "Cancel", "Reject" and "Approve" (both
//   type=button); none of them is on the page while it is closed. A blank reason sends nothing, marks "Reason"
//   invalid ("Enter a reason") and focuses it. After success the dialog is gone and the h1 has focus. POST /api/applications/<id>/decision {decision:'APPROVED'|'REJECTED', reason, version}.
// - 409 on the decision: reload the application and show role alert matching /changed by someone else/i.
// - 404: text /application not found/i and link "Back to applications" to /customers/applications.
import { choose } from '@erp/ui/testing';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  admin,
  button,
  credit,
  decidedApp,
  dialogAlert,
  dialogEl,
  errorOf,
  escape,
  focusOnHeading,
  messages,
  open,
  pageAlertText,
  press,
  reasonField,
  type,
  fullApp,
  json,
  mockApi,
  newer,
  older,
  olena,
  page,
  problem,
  renderApp,
  sales,
  type Call,
} from './helpers';

const posts = (calls: Call[]) => calls.filter((c) => c.method === 'POST');
const listCalls = (calls: Call[]) => calls.filter((c) => c.path === '/api/applications');

test('Applications list with status filter', async () => {
  const calls = mockApi((c) => {
    const s = c.search.get('status');
    return json(page(s === 'APPROVED' ? [older] : [newer, older]));
  }, sales);
  await renderApp('/customers/applications');
  const table = await screen.findByRole('table', { name: 'Applications' });
  expect(within(table).getAllByRole('row')).toHaveLength(3);
  expect(
    listCalls(calls)[0]!.search.has('status') && listCalls(calls)[0]!.search.get('status'),
  ).toBeFalsy();
  const rows = within(table).getAllByRole('row').slice(1);
  expect(within(rows[0]!).getByText('In review')).toBeTruthy();
  expect(within(rows[0]!).getByText(/Volkswagen Golf/)).toBeTruthy();
  expect(within(rows[0]!).getByRole('link').getAttribute('href')).toBe(
    `/customers/applications/${newer.id}`,
  );
  await choose(screen.getByRole('combobox', { name: 'Status' }), 'Approved');
  await screen.findByText(/BMW i4/);
  expect(screen.queryByText(/Volkswagen Golf/)).toBeNull();
  expect(listCalls(calls).at(-1)!.search.get('status')).toBe('APPROVED');
});

test('Credit officer opens the queue filtered to In review', async () => {
  const calls = mockApi(() => json(page([newer])), credit);
  await renderApp('/customers/applications');
  await screen.findByRole('table', { name: 'Applications' });
  expect(screen.getByRole('combobox', { name: 'Status' }).textContent).toBe('In review');
  expect(listCalls(calls)[0]!.search.get('status')).toBe('IN_REVIEW');
});

const detailApi = (app: unknown = fullApp, post?: (c: Call) => Response) =>
  mockApi((c) => {
    if (c.method === 'POST') return post ? post(c) : json(decidedApp);
    if (c.path === `/api/applications/${fullApp.id}`) return json(app);
    if (c.path === `/api/customers/${olena.id}`) return json(olena);
    return problem(404);
  }, credit);

test('Application detail shows everything', async () => {
  detailApi(decidedApp);
  await renderApp(`/customers/applications/${fullApp.id}`);
  const customer = await screen.findByRole('link', { name: 'Olena Koval' });
  expect(customer.getAttribute('href')).toBe(`/customers/${olena.id}`);
  const text = document.body.textContent!;
  for (const re of [
    /WVWZZZ1KZAW000001/,
    /Volkswagen Golf/,
    /24,?000\.00/,
    /48/,
    /4,?800\.00/,
    /5,?200\.00/,
    /310\.00/,
    /400\.00/,
    /55/,
    /Stable employment/,
    /credit/,
  ])
    expect(text).toMatch(re);
  expect(screen.getAllByText('Approved').length).toBeGreaterThan(0);
  const items = screen.getAllByRole('listitem').map((l) => l.textContent);
  expect(items.some((t) => /burden/.test(t!))).toBe(true);
  expect(items.some((t) => /down payment/i.test(t!))).toBe(true);
  expect(
    document.querySelector(`time[datetime="${decidedApp.decision.decidedAt}"]`),
  ).not.toBeNull();
});

const REASON = 'Stable employment';
const DECIDE = 'Decide';
const appUrl = `/customers/applications/${fullApp.id}`;

test('Named by its title', async () => {
  detailApi();
  await renderApp(appUrl);
  await screen.findByRole('button', { name: DECIDE });
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'Approve' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'Reject' })).toBeNull();
  const d = await open(DECIDE);
  expect(within(d).getByRole('heading', { level: 2, name: 'Decide application' })).toBeTruthy();
  for (const name of ['Close', 'Cancel', 'Reject', 'Approve'])
    expect(within(d).getByRole('button', { name })).toBeTruthy();
  expect(screen.getByText('Reason').closest('label')).toBeTruthy();
  expect(document.activeElement).toBe(reasonField()); // first field
});

test('Both decisions are plain buttons', async () => {
  detailApi();
  await renderApp(appUrl);
  await open(DECIDE);
  expect(button('Approve').getAttribute('type')).toBe('button');
  expect(button('Reject').getAttribute('type')).toBe('button');
});

test('Credit officer approves', async () => {
  const calls = detailApi();
  await renderApp(appUrl);
  await open(DECIDE);
  type(REASON);
  press('Approve');
  expect((await screen.findAllByText('Approved')).length).toBeGreaterThan(0);
  expect(posts(calls)).toHaveLength(1);
  expect(posts(calls)[0]!.path).toBe(`/api/applications/${fullApp.id}/decision`);
  expect(posts(calls)[0]!.body).toEqual({ decision: 'APPROVED', reason: REASON, version: 0 });
  expect(screen.queryByRole('dialog')).toBeNull();
  await focusOnHeading();
  expect(document.body.textContent).toContain(REASON);
  expect(document.body.textContent).toContain('credit');
  expect(document.querySelector('time[datetime="2026-03-03T11:30:00Z"]')).not.toBeNull();
  expect(screen.queryByRole('button', { name: DECIDE })).toBeNull();
  expect(messages()).toHaveLength(0);
});

test('Credit officer rejects', async () => {
  const calls = detailApi(fullApp, () => json({ ...decidedApp, status: 'REJECTED' }));
  await renderApp(appUrl);
  await open(DECIDE);
  type('Too risky');
  press('Reject');
  expect((await screen.findAllByText('Rejected')).length).toBeGreaterThan(0);
  expect(posts(calls)).toHaveLength(1);
  expect(posts(calls)[0]!.body).toEqual({ decision: 'REJECTED', reason: 'Too risky', version: 0 });
  expect(screen.queryByRole('dialog')).toBeNull();
  await focusOnHeading();
});

test('Reason missing', async () => {
  const calls = detailApi();
  await renderApp(appUrl);
  await open(DECIDE);
  for (const decision of ['Approve', 'Reject'])
    for (const blank of ['', '   ']) {
      type(blank);
      press(decision);
      await waitFor(() => expect(reasonField().getAttribute('aria-invalid')).toBe('true'));
      expect(errorOf(reasonField())).toBe('Enter a reason');
      expect(document.activeElement).toBe(reasonField());
      expect(posts(calls)).toHaveLength(0);
      expect(dialogEl().hasAttribute('open')).toBe(true);
      expect(messages()).toHaveLength(0);
    }
});

test('Enter does not decide', async () => {
  const calls = detailApi();
  await renderApp(appUrl);
  await open(DECIDE);
  type(REASON);
  const field = reasonField();
  fireEvent.keyDown(field, { key: 'Enter', code: 'Enter' });
  const form = field.closest('form');
  if (form && field.localName === 'input') form.requestSubmit();
  await new Promise((r) => setTimeout(r, 20));
  expect(posts(calls)).toHaveLength(0);
  expect(screen.getByRole('dialog', { name: 'Decide application' })).toBeTruthy();
});

test('Cancel, Close and Escape discard and return focus to Decide', async () => {
  const calls = detailApi();
  await renderApp(appUrl);
  for (const how of ['Cancel', 'Close', 'Escape']) {
    await open(DECIDE);
    type(REASON);
    if (how === 'Escape') expect(escape().defaultPrevented).toBe(true);
    else press(how);
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(document.activeElement).toBe(screen.getByRole('button', { name: DECIDE }));
    await open(DECIDE);
    expect(reasonField().value).toBe('');
    press('Cancel');
  }
  expect(posts(calls)).toHaveLength(0);
});

test('Others cannot decide', async () => {
  mockApi((c) => (c.path.startsWith('/api/customers') ? json(olena) : json(fullApp)), sales);
  await renderApp(appUrl);
  await screen.findByRole('link', { name: 'Olena Koval' });
  expect(screen.queryByRole('button', { name: DECIDE })).toBeNull();
  expect(screen.queryByRole('button', { name: /approve|reject/i })).toBeNull();
  expect(screen.queryByRole('textbox', { name: 'Reason' })).toBeNull();
});

test('Admin can decide', async () => {
  mockApi((c) => (c.path.startsWith('/api/customers') ? json(olena) : json(fullApp)), admin);
  await renderApp(appUrl);
  const d = await open(DECIDE);
  expect(within(d).getByRole('button', { name: 'Approve' })).toBeTruthy();
});

test('Not allowed', async () => {
  detailApi(fullApp, () => problem(403));
  await renderApp(appUrl);
  await open(DECIDE);
  type(REASON);
  press('Approve');
  await waitFor(() => expect(dialogAlert()).not.toBe(''));
  expect(messages()).toHaveLength(1); // the dialog's, none on the page
  expect(pageAlertText()).toBe('');
  expect(reasonField().value).toBe(REASON);
  expect(screen.getByRole('dialog', { name: 'Decide application' })).toBeTruthy();
});

test('Decided meanwhile, still in review', async () => {
  const again = { ...fullApp, version: 1 };
  let reloaded = false;
  const calls = mockApi((c) => {
    if (c.method === 'POST') {
      if (!reloaded) {
        reloaded = true;
        return problem(409);
      }
      return json(decidedApp);
    }
    if (c.path === `/api/applications/${fullApp.id}`) return json(reloaded ? again : fullApp);
    return json(olena);
  }, credit);
  await renderApp(appUrl);
  await open(DECIDE);
  type('Fine');
  press('Approve');
  await waitFor(() => expect(dialogAlert()).toMatch(/changed by someone else/i));
  expect(messages()).toHaveLength(1);
  expect(pageAlertText()).toBe('');
  expect(reasonField().value).toBe('Fine');
  expect(screen.getByRole('dialog', { name: 'Decide application' })).toBeTruthy();
  press('Approve');
  await waitFor(() => expect(posts(calls)).toHaveLength(2));
  expect(posts(calls)[1]!.body).toEqual({ decision: 'APPROVED', reason: 'Fine', version: 1 });
});

test('Decided meanwhile, no longer in review', async () => {
  let reloaded = false;
  const calls = mockApi((c) => {
    if (c.method === 'POST') {
      reloaded = true;
      return problem(409);
    }
    if (c.path === `/api/applications/${fullApp.id}`)
      return json(reloaded ? { ...decidedApp, version: 1 } : fullApp);
    return json(olena);
  }, credit);
  await renderApp(appUrl);
  await open(DECIDE);
  type('Fine');
  press('Approve');
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(pageAlertText()).toMatch(/changed by someone else/i);
  expect((await screen.findAllByText('Approved')).length).toBeGreaterThan(0);
  expect(screen.queryByRole('button', { name: DECIDE })).toBeNull();
  expect(messages()).toHaveLength(1);
  await focusOnHeading();
  expect(calls.filter((c) => c.path === `/api/applications/${fullApp.id}`).length).toBeGreaterThan(
    1,
  );
});

test('Unknown application', async () => {
  mockApi(() => problem(404));
  await renderApp('/customers/applications/99999999-9999-4999-8999-999999999999');
  expect(await screen.findByText(/application not found/i)).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Back to applications' }).getAttribute('href')).toBe(
    '/customers/applications',
  );
});
