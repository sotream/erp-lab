// Contract, prepare page at `/contracts/new?applicationId=<id>` (sales only). UI assumptions:
// - Loads GET /api/applications/<id> (customerId, vehicle, termMonths, downPayment) and GET /api/customers/<customerId>.
//   Shows the customer name ("Olena Koval" for a person, companyName for a company), "<make> <model>", the VIN, the
//   term (48) and the down payment (4800.00) as text.
// - Fields by label: "Residual percent", "Km per year", "Start date" (optional, omitted from the body when empty).
//   Button "Prepare contract" submits. The page may prefill defaults; the tests always set the three values.
// - Live quote: POST /api/quotes {listPrice (vehicle list price), downPayment, termMonths, residualPercent,
//   kmPerYear[, startDate]}, debounced 300 ms after the last change, stale answers dropped. Result shown like the
//   calculator: element "Monthly payment" whose parent also holds the amount.
// - Submit: POST /api/contracts {applicationId, residualPercent, kmPerYear[, startDate]} (numbers compared with
//   Number()). On success the router goes to /contracts/<new id> and the detail shows the status "Draft".
// - 409: a role alert matching /not approved or already has a contract/i; form and values stay.
// - 422 {errors:[{field:'startDate', message}]}: message is the aria-describedby text of "Start date", which is
//   aria-invalid="true" and takes focus; other values stay.
// - Pending submit: a live region (role status or aria-live=polite, not the harness <output>) says "Preparing contract"; the button is disabled so a double click posts once.
// - credit-officer: text /not allowed to prepare contracts/i, no form fields, no button, nothing is posted.
import { fireEvent, screen, waitFor } from '@testing-library/react';
import { expect, test } from 'vitest';
import {
  credit,
  customerName,
  deferred,
  draft,
  errorOf,
  json,
  mockApi,
  problem,
  quote,
  renderApp,
  where,
  type Call,
} from './helpers';

const appId = draft.applicationId;
const customerId = draft.customerId;
const application = {
  id: appId,
  customerId,
  vehicle: draft.vehicle,
  status: 'APPROVED',
  termMonths: 48,
  downPayment: '4800.00',
  score: 94,
  version: 1,
};
const customer = {
  id: customerId,
  kind: 'PERSON',
  firstName: 'Olena',
  lastName: 'Koval',
  email: 'olena@example.com',
};

type Override = (c: Call) => Response | Promise<Response> | undefined;

function api(post?: Override) {
  return mockApi((c) => {
    const own = post?.(c);
    if (own) return own;
    if (c.path === `/api/applications/${appId}`) return json(application);
    if (c.path === `/api/customers/${customerId}`) return json(customer);
    if (c.path === '/api/quotes') return json(quote);
    if (c.path === '/api/contracts' && c.method === 'POST') return json(draft, 201);
    if (c.path === `/api/contracts/${draft.id}`) return json(draft);
    return problem(404);
  });
}

const entry = `/contracts/new?applicationId=${appId}`;
const submits = (calls: Call[]) =>
  calls.filter((c) => c.method === 'POST' && c.path === '/api/contracts');
const quotes = (calls: Call[]) => calls.filter((c) => c.path === '/api/quotes');

function fill(label: RegExp, value: string) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
}

async function open() {
  await screen.findByText(customerName);
  fill(/residual percent/i, '30');
  fill(/km per year/i, '15000');
  fill(/start date/i, '2027-01-01');
}

const submit = () => fireEvent.click(screen.getByRole('button', { name: /^prepare contract/i }));

test('Prepare page shows the application, customer, vehicle, term and down payment', async () => {
  api();
  await renderApp(entry);
  await screen.findByText(customerName);
  expect(screen.getByText(/Volkswagen Golf/)).toBeTruthy();
  expect(screen.getByText(draft.vehicle.vin)).toBeTruthy();
  expect(screen.getByText('48')).toBeTruthy();
  expect(screen.getByText(/4800\.00/)).toBeTruthy();
  for (const label of [/residual percent/i, /km per year/i, /start date/i])
    expect(screen.getByLabelText(label)).toBeTruthy();
});

test('Live quote follows the chosen values, debounced', async () => {
  const calls = api();
  await renderApp(entry);
  await open();
  const label = await screen.findByText('Monthly payment', {}, { timeout: 3000 });
  expect(label.parentElement!.textContent).toContain('316.67');
  fill(/residual percent/i, '35');
  fill(/residual percent/i, '40');
  await waitFor(() => expect(Number(quotes(calls).at(-1)!.body!.residualPercent)).toBe(40), {
    timeout: 3000,
  });
  await new Promise((r) => setTimeout(r, 600));
  const sent = quotes(calls).map((c) => Number(c.body!.residualPercent));
  expect(sent).not.toContain(35);
  const last = quotes(calls).at(-1)!;
  expect(last.method).toBe('POST');
  expect(Number(last.body!.listPrice)).toBe(24000);
  expect(Number(last.body!.downPayment)).toBe(4800);
  expect(Number(last.body!.termMonths)).toBe(48);
  expect(Number(last.body!.kmPerYear)).toBe(15000);
});

test('Prepare and open the draft', async () => {
  const calls = api();
  await renderApp(entry);
  await open();
  submit();
  await waitFor(() => expect(where()).toBe(`/contracts/${draft.id}`));
  expect(await screen.findByText('Draft')).toBeTruthy();
  const [post] = submits(calls);
  expect(submits(calls)).toHaveLength(1);
  expect(post!.body!.applicationId).toBe(appId);
  expect(Number(post!.body!.residualPercent)).toBe(30);
  expect(Number(post!.body!.kmPerYear)).toBe(15000);
  expect(post!.body!.startDate).toBe('2027-01-01');
});

test('Start date is optional and omitted when empty', async () => {
  const calls = api();
  await renderApp(entry);
  await open();
  fill(/start date/i, '');
  submit();
  await waitFor(() => expect(submits(calls)).toHaveLength(1));
  expect('startDate' in submits(calls)[0]!.body!).toBe(false);
});

test('A pending submit announces itself and posts once', async () => {
  const gate = deferred<Response>();
  const calls = api((c) =>
    c.method === 'POST' && c.path === '/api/contracts' ? gate.promise : undefined,
  );
  await renderApp(entry);
  await open();
  submit();
  const live = await waitFor(() => {
    const el = [...document.querySelectorAll('[role="status"], [aria-live="polite"]')].find(
      (e) =>
        e.getAttribute('data-testid') !== 'where' && /preparing contract/i.test(e.textContent!),
    );
    expect(el).toBeTruthy();
    return el!;
  });
  expect(live.tagName).not.toBe('OUTPUT');
  submit();
  expect(submits(calls)).toHaveLength(1);
  gate.resolve(json(draft, 201));
  await waitFor(() => expect(where()).toBe(`/contracts/${draft.id}`));
});

test('Already has a contract', async () => {
  api((c) => (c.method === 'POST' && c.path === '/api/contracts' ? problem(409) : undefined));
  await renderApp(entry);
  await open();
  submit();
  const alert = await screen.findByRole('alert');
  expect(alert.textContent).toMatch(/not approved or already has a contract/i);
  expect(where()).toBe(entry);
  expect((screen.getByLabelText(/residual percent/i) as HTMLInputElement).value).toBe('30');
  expect((screen.getByLabelText(/km per year/i) as HTMLInputElement).value).toBe('15000');
  expect((screen.getByLabelText(/start date/i) as HTMLInputElement).value).toBe('2027-01-01');
});

test('Start date in the past', async () => {
  api((c) =>
    c.method === 'POST' && c.path === '/api/contracts'
      ? problem(422, { errors: [{ field: 'startDate', message: 'Must not be in the past' }] })
      : undefined,
  );
  await renderApp(entry);
  await open();
  fill(/start date/i, '2020-01-01');
  submit();
  await screen.findByText(/must not be in the past/i);
  const start = screen.getByLabelText(/start date/i) as HTMLInputElement;
  expect(start.getAttribute('aria-invalid')).toBe('true');
  expect(errorOf(start)).toMatch(/must not be in the past/i);
  await waitFor(() => expect(document.activeElement).toBe(start));
  expect(start.value).toBe('2020-01-01');
  expect((screen.getByLabelText(/residual percent/i) as HTMLInputElement).value).toBe('30');
  expect((screen.getByLabelText(/km per year/i) as HTMLInputElement).value).toBe('15000');
  expect(errorOf(screen.getByLabelText(/km per year/i))).toBe('');
  expect(where()).toBe(entry);
});

test('Not allowed', async () => {
  const calls = mockApi(() => json(application), credit);
  await renderApp(entry);
  expect(await screen.findByText(/not allowed to prepare contracts/i)).toBeTruthy();
  expect(screen.queryByLabelText(/residual percent/i)).toBeNull();
  expect(screen.queryByLabelText(/km per year/i)).toBeNull();
  expect(screen.queryByRole('button', { name: /prepare contract/i })).toBeNull();
  expect(submits(calls)).toHaveLength(0);
});
