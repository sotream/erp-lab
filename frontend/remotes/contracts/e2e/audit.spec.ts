// Contract: the Contracts screens and states of the `accessibility` and `contracts-ui` specs (task 7.1), reached
// through the shell on 3000 with the real Contracts remote on 3003; /api/me, remotes.json, /api/contracts,
// /api/quotes, /api/applications and /api/customers are stubbed. Tests are named after their scenario.
// Assumed beyond the specs:
// - titles are `{heading} · Contracts · erp-lab` with `Loading: ` / `Error: ` prefixes; the contract detail heading
//   is exactly "Contract" (also for draft and cancelled: the customer name and the status stay in the page as text,
//   not in the h1); Prepare's missing application keeps the heading "Prepare contract" and its plain title.
// - texts kept from the current screens: "Contract cancelled" (status after cancel), "Cancel draft", "Reason",
//   "Back to contracts", "Retry", "Loading…", "Quote ready, {monthly} a month, {n} payments", the 409 on cancel says
//   "changed by someone else", the Prepare 409 says "not approved or already has a contract".
// - a 403 on cancel shows exactly one alert (text not fixed); a 422 on cancel marks "Reason" invalid, described by
//   the server message, and focuses it (no alert).
// - signing (task 4.1): detail states for SIGNING ("Signing", offers "Cancel contract"), SIGNED with a future start
//   ("Signed", offers "Cancel contract") and the auto-cancelled contract (reason "The vehicle is no longer available",
//   "Cancelled by system") keep the heading "Contract" and the plain title; the status region announces
//   "Contract signed" / "The vehicle is no longer available" once and the alert region stays empty; focus
//   stays where it is while signing (the heading is focused only after a cancel).
// - cancel (adopt-form-dialogs, task 4.1; specs `accessibility`, `ui-dialog`, `contracts-ui`): the openers "Cancel
//   draft" / "Cancel contract" open a dialog of that name with "Reason", "Close", "Keep contract" and "Confirm"; its
//   states are `full`, so each runs at 1280x800 and 320x800. The dialog has its own alert region, so a 403 or 409
//   leaves the page's alert region empty; a blank reason says "Enter a reason" on "Reason".
// - the quote is announced once: exactly one live region (role status, aria-live or output) holds the monthly payment.
// - the schedule table and the list table are named by a caption ("Schedule", "Contracts"), columns scoped.
import { pick } from '@erp/ui/e2e';
import { readFileSync } from 'node:fs';
import { type Page, type Route } from '@playwright/test';
import {
  expect,
  test,
  expectFocusNotObscured,
  expectInteractiveRoles,
  expectNoA11yViolations,
  expectNoClippedText,
  expectNoPageScroll,
  expectNonTextContrast,
  expectTargetSize,
  expectTextContrast,
  holdRoute,
} from '@erp/a11y-testing';

type Json = Record<string, unknown>;
type Rec = {
  id: string;
  status: string;
  customerId: string;
  companyName: string;
  vehicle: Json;
  termMonths: number;
  downPayment: string;
};
const read = (path: string) =>
  JSON.parse(readFileSync(new URL(path, import.meta.url), 'utf8')) as Json;
const quote = read('../../../fixtures/quote-worked-example.json');
const sales = read('../../../screenshots/fixtures/sales.json');
const credit = read('../../../screenshots/fixtures/credit.json');
const customersFixture = read('../../../screenshots/fixtures/customers.json');
const remotes = JSON.parse(
  readFileSync(new URL('../../../shell/public/remotes.json', import.meta.url), 'utf8'),
) as { name: string }[];
const manifest = remotes.find((r) => r.name === 'contracts')!;

const approved = (customersFixture.applications as Rec[]).find((a) => a.status === 'APPROVED')!;
const customer = (customersFixture.customers as Rec[]).find((c) => c.id === approved.customerId)!;
const customerName = customer.companyName;
const vehicle = { ...approved.vehicle, listPrice: '24000.00' };

const draft = {
  id: '0195f2a0-7c11-7a3e-9b40-000000000001',
  applicationId: approved.id,
  customerId: customer.id,
  customerName,
  vehicle,
  termMonths: 48,
  downPayment: '4800.00',
  residualPercent: '30.00',
  residualValue: quote.residualValue,
  kmPerYear: 15000,
  annualRate: quote.annualRate,
  monthlyPayment: quote.monthlyPayment,
  totalPayments: quote.totalPayments,
  totalInterest: quote.totalInterest,
  startDate: '2027-01-01',
  status: 'DRAFT',
  cancellation: null,
  createdBy: 'sales',
  version: 0,
};
const cancelled = {
  ...draft,
  status: 'CANCELLED',
  version: 1,
  cancellation: {
    reason: 'Customer changed the car',
    cancelledBy: 'sales',
    cancelledAt: '2026-12-16T09:30:00Z',
  },
};
const signing = { ...draft, status: 'SIGNING', version: 1, signedBy: 'sales' };
const signedFuture = { ...signing, status: 'SIGNED', version: 2, startDate: '2999-01-01' };
const autoCancelled = {
  ...signing,
  status: 'CANCELLED',
  version: 2,
  cancellation: {
    reason: 'The vehicle is no longer available',
    cancelledBy: 'system',
    cancelledAt: '2026-12-16T09:30:00Z',
  },
};
const returning = {
  ...signing,
  status: 'RETURNING',
  version: 3,
  startDate: '2027-01-01',
  returnId: '9a4e7c25-1d6b-4f38-b0a9-5e2c8d7f3b14',
  returnedAt: '2027-08-14T22:30:00Z',
};
const closedContract = {
  ...returning,
  status: 'CLOSED',
  version: 4,
  closedAt: '2027-08-15T14:20:05Z',
  finalInvoiceId: '8e4d1a7b-2f36-4c09-b5a8-3d7c9e1f0a52',
};
const swappedFx = read('../../../fixtures/contract-swapped.json') as Json & {
  swaps: Json[];
  vehicle: Json;
};
const firstSwap = swappedFx.swaps[0]! as Json & { newVehicle: Json };
const swappedTwice = {
  ...swappedFx,
  swaps: [
    firstSwap,
    {
      ...firstSwap,
      swapId: 'b1111111-0b4d-4f26-8d7a-3e5b9c1f6d08',
      swapDate: '2027-09-01',
      oldVehicle: firstSwap.newVehicle,
      newVehicle: { id: 'd2222222-6e28-4b7a-9f10-84d2e6b0a5c7', vin: 'WVWZZZ1JZXW000777' },
      odometerKm: 12000,
      newStartKm: 50,
    },
  ],
};
const unknownId = '99999999-9999-4999-8999-999999999999';
const suffix = ' · Contracts · erp-lab';

const users = {
  sales: sales as { username: string; name: string; roles: string[] },
  accountant: { username: 'accountant', name: 'Accountant', roles: ['accountant'] },
  credit: credit as { username: string; name: string; roles: string[] },
};
type Role = keyof typeof users;

type Opts = {
  list?: number | unknown[]; // number: error status
  detail?: number | object; // number: error status
  sign?: 'signed' | 'rejected'; // POST /contracts/{id}/sign answers 202 SIGNING; later GETs show the outcome
  cancel?: 403 | 409 | 422; // POST /contracts/{id}/cancel
  quote?: 500 | 'residual'; // POST /quotes: 500, or 422 on residual percent and start date when residual > 90
  application?: number; // GET /applications/{id}: error status
  prepare?: 409 | 'invalid'; // POST /contracts
};

const problem = (status: number, extra: object = {}) => ({
  status,
  contentType: 'application/problem+json',
  json: { title: 'Problem', status, ...extra },
});
const paged = (items: unknown[]) => ({ items, page: 0, size: 20, total: items.length });
const withSchedule = <T extends object>(c: T) => ({ ...c, schedule: quote.schedule });

function prepareReply(o: Opts) {
  if (o.prepare === 409) return problem(409);
  if (o.prepare === 'invalid')
    return problem(422, {
      errors: [
        { field: 'residualPercent', message: 'Must be at most 90' },
        { field: 'startDate', message: 'Must not be in the past' },
      ],
    });
  return { status: 201, json: withSchedule(draft) };
}

function cancelReply(o: Opts) {
  if (o.cancel === 422)
    return problem(422, { errors: [{ field: 'reason', message: 'Reason is too long' }] });
  if (o.cancel) return problem(o.cancel);
  return { json: withSchedule(cancelled) };
}

let signedYet = false;
function signReply(method: string, path: string, o: Opts) {
  if (method === 'POST' && path.endsWith('/sign')) {
    signedYet = true;
    return { status: 202, json: withSchedule(signing) };
  }
  if (signedYet && o.sign && method === 'GET' && DETAIL.test(path))
    return { json: withSchedule(o.sign === 'signed' ? signedFuture : autoCancelled) };
  return undefined;
}

function contracts(r: Route, o: Opts) {
  const req = r.request();
  const path = new URL(req.url()).pathname;
  const signed = signReply(req.method(), path, o);
  if (signed) return r.fulfill(signed);
  if (req.method() === 'POST')
    return r.fulfill(path.endsWith('/cancel') ? cancelReply(o) : prepareReply(o));
  if (path === `/api/contracts/${unknownId}`) return r.fulfill(problem(404));
  if (/\/api\/contracts\/[^/]+$/.test(path)) {
    const d = o.detail ?? draft;
    return typeof d === 'number' ? r.fulfill(problem(d)) : r.fulfill({ json: withSchedule(d) });
  }
  const l = o.list ?? [draft, cancelled, { ...draft, id: unknownId }];
  return typeof l === 'number' ? r.fulfill(problem(l)) : r.fulfill({ json: paged(l) });
}

async function stub(page: Page, role: Role = 'sales', o: Opts = {}) {
  signedYet = false;
  await page.route('**/api/me', (r) => r.fulfill({ json: users[role] }));
  await page.route('**/remotes.json', (r) => r.fulfill({ json: [manifest] }));
  await page.route('**/api/applications/**', (r) =>
    o.application ? r.fulfill(problem(o.application)) : r.fulfill({ json: approved }),
  );
  await page.route('**/api/customers/**', (r) => r.fulfill({ json: customer }));
  await page.route('**/api/quotes', (r) => {
    if (o.quote === 500) return r.fulfill(problem(500));
    const body = r.request().postDataJSON() as { residualPercent: unknown };
    if (o.quote === 'residual' && Number(body.residualPercent) > 90)
      return r.fulfill(
        problem(422, {
          errors: [
            { field: 'residualPercent', message: 'Must be at most 90' },
            { field: 'startDate', message: 'Must not be in the past' },
          ],
        }),
      );
    return r.fulfill({ json: quote });
  });
  await page.route('**/api/contracts**', (r) => contracts(r, o));
}

const LIST = /\/api\/contracts(\?.*)?$/;
const DETAIL = /\/api\/contracts\/[0-9a-f-]{36}$/;
const APPLICATION = /\/api\/applications\/[0-9a-f-]{36}$/;
const h1 = (page: Page, name?: string | RegExp) =>
  page.getByRole('heading', { level: 1, name, exact: true });
const live = (page: Page, role: 'alert' | 'status', text: string | RegExp) =>
  page.getByRole(role).filter({ hasText: text });
const detailUrl = `/contracts/${draft.id}`;
const prepareUrl = `/contracts/new?applicationId=${approved.id}`;

async function fillCalculator(page: Page, residual = '30') {
  await page.getByLabel(/list price/i).fill('24000.00');
  await page.getByLabel(/down payment/i).fill('4800.00');
  await page.getByLabel(/term/i).fill('48');
  await page.getByLabel(/residual percent/i).fill(residual);
  await page.getByLabel(/km per year/i).fill('15000');
}
const calculate = (page: Page) => page.getByRole('button', { name: /^calculate/i }).click();

async function fillPrepare(page: Page, startDate = '2027-01-01') {
  await expect(page.getByText(customerName, { exact: true })).toBeVisible();
  await page.getByLabel(/residual percent/i).fill('30');
  await page.getByLabel(/km per year/i).fill('15000');
  await page.getByLabel(/start date/i).fill(startDate);
}
const prepare = (page: Page) => page.getByRole('button', { name: /^prepare contract/i }).click();

const opener = (page: Page, name: string) => page.getByRole('button', { name, exact: true });
const inDialog = (page: Page, name: string) =>
  page.getByRole('dialog').getByRole('button', { name, exact: true });
const dialogAlert = (page: Page, text: string | RegExp) =>
  page.getByRole('dialog').getByRole('alert').filter({ hasText: text });

// Opens the "Cancel draft" dialog on a draft (the remote's own heading is awaited, not the shell fallback).
async function openCancel(page: Page, o: Opts = {}) {
  await stub(page, 'sales', o);
  await page.goto(detailUrl);
  await expect(h1(page, 'Contract')).toBeVisible();
  await expect(page.getByText('Loading Contracts…', { exact: true })).toHaveCount(0);
  await opener(page, 'Cancel draft').click();
  await expect(page.getByRole('dialog', { name: 'Cancel draft' })).toBeVisible();
}
// ...and presses "Confirm" with `reason` ('' leaves "Reason" empty, which is blank).
async function cancelDraft(page: Page, o: Opts, reason = 'Customer changed the car') {
  await openCancel(page, o);
  await page.getByRole('textbox', { name: 'Reason' }).fill(reason);
  await inDialog(page, 'Confirm').click();
}

// ---- Vehicle buyout (add-vehicle-buyout task 5.1; specs `accessibility`, `contracts-ui`) ----
// Detail states on the fixtures `contract-buying-out.json` / `contract-bought-out.json`, with the browser date fixed
// (real timers, so the one-second poll runs by itself). Assumed: heading "Contract" and the plain title in every
// state; the dialog "Buy out vehicle" is `full` (1280x800 and 320x800); its 409 alert says /changed/i inside the
// dialog and leaves the page's alert region empty; a rejected buyout puts "The buyout did not go through. Check the
// vehicle and try again." into the page alert region exactly once; "Contract bought out" is announced once.
const buyingFx = read('../../../fixtures/contract-buying-out.json');
const boughtFx = read('../../../fixtures/contract-bought-out.json');
const boughtRest = {
  ...boughtFx,
  buyout: undefined,
  closedAt: undefined,
  finalInvoiceId: undefined,
};
const signedInWindow = { ...boughtRest, status: 'SIGNED', version: 3 };
const BUYOUT_DAY = new Date('2030-12-10T10:00:00Z');
const rejectedText = 'The buyout did not go through. Check the vehicle and try again.';

async function buyoutStub(
  page: Page,
  role: Role,
  o: { now?: Date; reads: Json[]; post?: number; list?: Json[] },
) {
  await stub(page, role); // /api/me and remotes.json; the contracts route below wins (registered later)
  await page.clock.setFixedTime(o.now ?? BUYOUT_DAY);
  let reads = 0;
  await page.route('**/api/contracts**', (r) => {
    const req = r.request();
    const path = new URL(req.url()).pathname;
    if (req.method() === 'POST') {
      return o.post
        ? r.fulfill(problem(o.post))
        : r.fulfill({ status: 202, json: withSchedule(buyingFx) });
    }
    if (DETAIL.test(path)) {
      return r.fulfill({ json: withSchedule(o.reads[Math.min(reads++, o.reads.length - 1)]!) });
    }
    const l = o.list ?? [];
    return r.fulfill({ json: paged(l) });
  });
}
const buyoutUrl = `/contracts/${buyingFx.id}`;
async function openBuyout(page: Page, post?: number, reads: Json[] = [signedInWindow]) {
  await buyoutStub(page, 'sales', { reads, post });
  await page.goto(buyoutUrl);
  await expect(h1(page, 'Contract')).toBeVisible();
  await expect(page.getByText('Loading Contracts…', { exact: true })).toHaveCount(0);
  await opener(page, 'Buy out vehicle').click();
  await expect(page.getByRole('dialog', { name: 'Buy out vehicle' })).toBeVisible();
}

type State = {
  name: string;
  h1: string;
  title: string;
  roles?: Role[]; // default: sales
  full?: boolean; // layout checks run on full states only (design D6)
  live?: { role: 'alert' | 'status'; text: string | RegExp };
  open: (page: Page, role: Role) => Promise<() => void>; // returns release (a no-op unless a route is held)
};
const nothing = () => {};

const states: State[] = [
  {
    name: 'list loading',
    h1: 'Contracts',
    title: `Loading: Contracts${suffix}`,
    roles: ['sales', 'accountant'],
    live: { role: 'status', text: /loading/i },
    open: async (page, role) => {
      await stub(page, role);
      const release = await holdRoute(page, LIST);
      await page.goto('/contracts');
      return release;
    },
  },
  {
    name: 'list empty',
    h1: 'Contracts',
    title: `Contracts${suffix}`,
    roles: ['sales', 'accountant'],
    open: async (page, role) => {
      await stub(page, role, { list: [] });
      await page.goto('/contracts');
      await expect(page.getByText('No contracts yet')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list failing with 500',
    h1: 'Contracts',
    title: `Error: Contracts${suffix}`,
    roles: ['sales', 'accountant'],
    live: { role: 'alert', text: /./ },
    open: async (page, role) => {
      await stub(page, role, { list: 500 });
      await page.goto('/contracts');
      await expect(page.getByRole('button', { name: 'Retry' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list full',
    h1: 'Contracts',
    title: `Contracts${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto('/contracts');
      await expect(page.getByRole('link', { name: customerName }).first()).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'calculator form',
    h1: 'Calculator',
    title: `Calculator${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page);
      await page.goto('/contracts/calculator');
      await expect(page.getByLabel(/list price/i)).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'calculator invalid',
    h1: 'Calculator',
    title: `Calculator${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page, 'sales', { quote: 'residual' });
      await page.goto('/contracts/calculator');
      await fillCalculator(page, '95');
      await page.getByLabel(/start date/i).fill('2020-01-01');
      await calculate(page);
      await expect(page.getByLabel(/residual percent/i)).toHaveAttribute('aria-invalid', 'true');
      return nothing;
    },
  },
  {
    name: 'calculator with a quote',
    h1: 'Calculator',
    title: `Calculator${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page);
      await page.goto('/contracts/calculator');
      await fillCalculator(page);
      await calculate(page);
      await expect(page.getByRole('heading', { name: 'Result' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'calculator after 500 on the quote',
    h1: 'Calculator',
    title: `Calculator${suffix}`,
    live: { role: 'alert', text: /./ },
    open: async (page) => {
      await stub(page, 'sales', { quote: 500 });
      await page.goto('/contracts/calculator');
      await fillCalculator(page);
      await calculate(page);
      await expect(live(page, 'alert', /./)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'prepare loading',
    h1: 'Prepare contract',
    title: `Loading: Prepare contract${suffix}`,
    live: { role: 'status', text: /loading/i },
    open: async (page) => {
      await stub(page);
      const release = await holdRoute(page, APPLICATION);
      await page.goto(prepareUrl);
      return release;
    },
  },
  {
    name: 'prepare with the application missing',
    h1: 'Prepare contract',
    title: `Prepare contract${suffix}`,
    open: async (page) => {
      await stub(page, 'sales', { application: 404 });
      await page.goto(prepareUrl);
      await expect(page.getByText(/application not found/i)).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'prepare form',
    h1: 'Prepare contract',
    title: `Prepare contract${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page);
      await page.goto(prepareUrl);
      await fillPrepare(page);
      await expect(page.getByRole('heading', { name: 'Quote' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'prepare invalid',
    h1: 'Prepare contract',
    title: `Prepare contract${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page, 'sales', { prepare: 'invalid' });
      await page.goto(prepareUrl);
      await fillPrepare(page, '2020-01-01');
      await prepare(page);
      await expect(page.getByLabel(/start date/i)).toHaveAttribute('aria-invalid', 'true');
      await expect(page.getByRole('heading', { name: 'Quote', level: 2 })).toBeVisible(); // the debounced quote has settled
      return nothing;
    },
  },
  {
    name: 'prepare after 409',
    h1: 'Prepare contract',
    title: `Prepare contract${suffix}`,
    live: { role: 'alert', text: /not approved or already has a contract/i },
    open: async (page) => {
      await stub(page, 'sales', { prepare: 409 });
      await page.goto(prepareUrl);
      await fillPrepare(page);
      await prepare(page);
      await expect(live(page, 'alert', /not approved or already has a contract/i)).toHaveCount(1);
      await expect(page.getByRole('heading', { name: 'Quote', level: 2 })).toBeVisible(); // the debounced quote has settled
      return nothing;
    },
  },
  {
    name: 'detail loading',
    h1: 'Contract',
    title: `Loading: Contract${suffix}`,
    roles: ['sales', 'accountant'],
    live: { role: 'status', text: /loading/i },
    open: async (page, role) => {
      await stub(page, role);
      const release = await holdRoute(page, DETAIL);
      await page.goto(detailUrl);
      return release;
    },
  },
  {
    name: 'detail 404',
    h1: 'Contract not found',
    title: `Contract not found${suffix}`,
    roles: ['sales', 'accountant'],
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(`/contracts/${unknownId}`);
      await expect(page.getByRole('link', { name: 'Back to contracts' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail failing with 500',
    h1: 'Contract',
    title: `Error: Contract${suffix}`,
    roles: ['sales', 'accountant'],
    live: { role: 'alert', text: /./ },
    open: async (page, role) => {
      await stub(page, role, { detail: 500 });
      await page.goto(detailUrl);
      await expect(live(page, 'alert', /./)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail draft',
    h1: 'Contract',
    title: `Contract${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(detailUrl);
      await expect(page.getByRole('table', { name: 'Schedule' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail cancelled',
    h1: 'Contract',
    title: `Contract${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: cancelled });
      await page.goto(detailUrl);
      await expect(page.getByText('Customer changed the car')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail signing',
    h1: 'Contract',
    title: `Contract${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: signing });
      await page.goto(detailUrl);
      await expect(page.getByText('Signing', { exact: true })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail signed',
    h1: 'Contract',
    title: `Contract${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: signedFuture });
      await page.goto(detailUrl);
      await expect(page.getByText('Signed', { exact: true })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail cancelled by the system',
    h1: 'Contract',
    title: `Contract${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: autoCancelled });
      await page.goto(detailUrl);
      await expect(page.getByText(/cancelled by system/i)).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail after signing',
    h1: 'Contract',
    title: `Contract${suffix}`,
    live: { role: 'status', text: /contract signed/i },
    open: async (page) => {
      await stub(page, 'sales', { sign: 'signed' });
      await page.goto(detailUrl);
      await page.getByRole('button', { name: 'Sign contract' }).click();
      await expect(live(page, 'status', /contract signed/i)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail after the vehicle was taken',
    h1: 'Contract',
    title: `Contract${suffix}`,
    live: { role: 'status', text: /vehicle is no longer available/i },
    open: async (page) => {
      await stub(page, 'sales', { sign: 'rejected' });
      await page.goto(detailUrl);
      await page.getByRole('button', { name: 'Sign contract' }).click();
      await expect(live(page, 'status', /vehicle is no longer available/i)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail with the Cancel draft dialog open',
    h1: 'Contract',
    title: `Contract${suffix}`,
    full: true,
    open: async (page) => {
      await openCancel(page);
      return nothing;
    },
  },
  {
    name: 'detail after a blank reason in the Cancel draft dialog',
    h1: 'Contract',
    title: `Contract${suffix}`,
    full: true,
    open: async (page) => {
      await cancelDraft(page, {}, '');
      await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      await expect(page.getByRole('dialog', { name: 'Cancel draft' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail after 403 on cancel',
    h1: 'Contract',
    title: `Contract${suffix}`,
    full: true,
    live: { role: 'alert', text: /./ },
    open: async (page) => {
      await cancelDraft(page, { cancel: 403 });
      await expect(dialogAlert(page, /./)).toHaveCount(1);
      await expect(live(page, 'alert', /./)).toHaveCount(1); // the dialog's, none on the page
      return nothing;
    },
  },
  {
    name: 'detail after 409 on cancel',
    h1: 'Contract',
    title: `Contract${suffix}`,
    full: true,
    live: { role: 'alert', text: /changed by someone else/i },
    open: async (page) => {
      await cancelDraft(page, { cancel: 409 });
      await expect(dialogAlert(page, /changed by someone else/i)).toHaveCount(1);
      await expect(live(page, 'alert', /changed by someone else/i)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail after 422 on cancel',
    h1: 'Contract',
    title: `Contract${suffix}`,
    full: true,
    open: async (page) => {
      await cancelDraft(page, { cancel: 422 });
      await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      await expect(page.getByRole('dialog', { name: 'Cancel draft' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail returning',
    h1: 'Contract',
    title: `Contract${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: returning });
      await page.goto(detailUrl);
      await expect(
        page.getByText('Return registered on 2027-08-15. Waiting for the final invoice.'),
      ).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with two swaps',
    h1: 'Contract',
    title: `Contract${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: swappedTwice });
      await page.goto(detailUrl);
      const table = page.getByRole('table', { name: 'Vehicle swaps' });
      await expect(table).toBeVisible();
      await expect(table.locator('caption')).toHaveCount(1);
      await expect(table.getByRole('row')).toHaveCount(3);
      for (const th of await table.locator('th').all())
        await expect(th).toHaveAttribute('scope', 'col');
      return nothing;
    },
  },
  {
    name: 'detail closed',
    h1: 'Contract',
    title: `Contract${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: closedContract });
      await page.goto(detailUrl);
      await expect(page.getByRole('link', { name: 'Final invoice' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list filtered by Closed',
    h1: 'Contracts',
    title: `Contracts${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { list: [closedContract] });
      await page.goto('/contracts');
      await pick(page.getByRole('combobox', { name: 'Status' }), 'Closed');
      await expect(
        page.getByRole('table', { name: 'Contracts' }).getByText('Closed'),
      ).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail signed before the buyout window',
    h1: 'Contract',
    title: `Contract${suffix}`,
    full: true,
    open: async (page) => {
      await buyoutStub(page, 'sales', {
        reads: [signedInWindow],
        now: new Date('2030-11-30T12:00:00Z'),
      });
      await page.goto(buyoutUrl);
      await expect(page.getByText('A buyout is possible from 2030-12-01.')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with the Buy out vehicle dialog open',
    h1: 'Contract',
    title: `Contract${suffix}`,
    full: true,
    open: async (page) => {
      await openBuyout(page);
      return nothing;
    },
  },
  {
    name: 'detail after 409 in the Buy out vehicle dialog',
    h1: 'Contract',
    title: `Contract${suffix}`,
    full: true,
    live: { role: 'alert', text: /changed/i },
    open: async (page) => {
      await openBuyout(page, 409);
      await inDialog(page, 'Confirm').click();
      await expect(dialogAlert(page, /changed/i)).toHaveCount(1);
      await expect(live(page, 'alert', /changed/i)).toHaveCount(1); // the dialog's, none on the page
      return nothing;
    },
  },
  {
    name: 'detail buying out',
    h1: 'Contract',
    title: `Contract${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await buyoutStub(page, role, { reads: [buyingFx] });
      await page.goto(buyoutUrl);
      await expect(
        page.getByText('Buyout requested on 2030-12-10. Waiting for Fleet and Billing.'),
      ).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail after a rejected buyout',
    h1: 'Contract',
    title: `Contract${suffix}`,
    full: true,
    live: { role: 'alert', text: rejectedText },
    open: async (page) => {
      await buyoutStub(page, 'sales', { reads: [buyingFx, signedInWindow] });
      await page.goto(buyoutUrl);
      await expect(live(page, 'alert', rejectedText)).toHaveCount(1);
      await expect(opener(page, 'Buy out vehicle')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail closed by a buyout',
    h1: 'Contract',
    title: `Contract${suffix}`,
    roles: ['sales', 'accountant'],
    full: true,
    open: async (page, role) => {
      await buyoutStub(page, role, { reads: [boughtFx] });
      await page.goto(buyoutUrl);
      await expect(page.getByRole('link', { name: 'Buyout invoice' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list filtered by Buying out',
    h1: 'Contracts',
    title: `Contracts${suffix}`,
    full: true,
    open: async (page) => {
      await buyoutStub(page, 'sales', { reads: [buyingFx], list: [buyingFx] });
      await page.goto('/contracts');
      await pick(page.getByRole('combobox', { name: 'Status' }), 'Buying out');
      await expect(
        page.getByRole('table', { name: 'Contracts' }).getByText('Buying out'),
      ).toBeVisible();
      return nothing;
    },
  },
];

// A resize can restart the open animation of a sheet; measure only once no animation of an open dialog runs
// (not `finished`: a restarted animation rejects it). The predicate must be synchronous: `waitForFunction` treats
// a returned Promise as truthy. It is polled every frame; two calm frames in a row (and the new width applied)
// mean the restarted animation would already have been created.
const settle = (page: Page, width: number) =>
  page.waitForFunction(
    (w) => {
      const win = window as unknown as { __calm?: number };
      const calm =
        window.innerWidth === w &&
        [...document.querySelectorAll('dialog[open]')].every((d) =>
          d.getAnimations({ subtree: true }).every((a) => !a.pending && a.playState !== 'running'),
        );
      win.__calm = calm ? (win.__calm ?? 0) + 1 : 0;
      return win.__calm >= 2;
    },
    width,
    { polling: 'raf' },
  );

const levels = (page: Page) =>
  page.evaluate(() =>
    [...document.querySelectorAll('h1,h2,h3,h4,h5,h6')].map((h) => Number(h.localName[1])),
  );

for (const s of states) {
  for (const role of s.roles ?? ['sales']) {
    const label = `${s.name} as ${role}`;
    test.describe(label, () => {
      const run = async (page: Page, body: () => Promise<void>) => {
        const release = await s.open(page, role);
        try {
          await expect(h1(page, s.h1)).toBeVisible();
          // The shell's Suspense fallback (h1 "Contracts", status "Loading Contracts…") must be gone, so the checks
          // run against the remote and not against the swap.
          await expect(page.getByText('Loading Contracts…', { exact: true })).toHaveCount(0);
          await body();
        } finally {
          release();
        }
      };

      test(`Heading in every state: ${label} @audit`, async ({ page }) =>
        run(page, async () => {
          await expect(h1(page)).toHaveCount(1);
          await expect(h1(page)).toHaveText(s.h1);
          const ls = await levels(page);
          expect(ls[0]).toBe(1);
          ls.forEach((l, i) => expect(l).toBeLessThanOrEqual((ls[i - 1] ?? 0) + 1));
          await expect(page).toHaveTitle(s.title);
          if (s.live) await expect(live(page, s.live.role, s.live.text)).toHaveCount(1);
        }));

      test(`One main on every screen: ${label} @audit`, async ({ page }) =>
        run(page, async () => {
          await expect(page.getByRole('main')).toHaveCount(1);
          await expect(page.getByRole('banner')).toHaveCount(1);
          await expect(page.getByRole('banner')).toHaveAccessibleName('erp-lab');
          await expect(page.getByRole('navigation', { name: 'Modules' })).toHaveCount(1);
        }));

      test(`No violations: ${label} @audit`, async ({ page }) =>
        run(page, async () => {
          await page.setViewportSize({ width: 1280, height: 800 });
          await settle(page, 1280);
          const measured = await expectTextContrast(page, 5);
          await expectNonTextContrast(page, 3);
          // The contrast scans freeze animations with a temporary stylesheet; lifting it restarts the dialog's
          // open animation, so wait for that to finish before axe reads the colours.
          await settle(page, 1280);
          await expectNoA11yViolations(page, measured);
          await expectInteractiveRoles(page);
          await expectTargetSize(page, 24);
        }));

      if (s.full) {
        test(`320 px wide: ${label} @audit`, async ({ page }) =>
          run(page, async () => {
            await page.setViewportSize({ width: 320, height: 800 });
            await settle(page, 320);
            await expectNoPageScroll(page);
            await expectTargetSize(page, 24);
          }));

        test(`Spacing override: ${label} @audit`, async ({ page }) =>
          run(page, async () => {
            await page.setViewportSize({ width: 1280, height: 800 });
            await settle(page, 1280);
            await expectNoClippedText(page);
          }));

        for (const size of [
          { width: 1280, height: 800 },
          { width: 640, height: 800 },
        ]) {
          test(`Focus not obscured at ${size.width}x${size.height}: ${label} @audit`, async ({
            page,
          }) =>
            run(page, async () => {
              await page.setViewportSize(size);
              await settle(page, size.width);
              await expectFocusNotObscured(page);
            }));
        }
      }
    });
  }
}

// ---- Tables ----

test('Captions and headers on the contract list @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/contracts');
  const table = page.getByRole('table', { name: 'Contracts' });
  await expect(table).toBeVisible();
  await expect(table.locator('caption')).toHaveCount(1);
  const heads = table.locator('th');
  expect(await heads.count()).toBeGreaterThan(0);
  for (const th of await heads.all()) await expect(th).toHaveAttribute('scope', 'col');
});

test('Schedule caption @audit', async ({ page }) => {
  await stub(page);
  await page.goto(detailUrl);
  const table = page.getByRole('table', { name: 'Schedule' });
  await expect(table).toBeVisible();
  await expect(table.locator('caption')).toHaveCount(1);
  await expect(table.locator('caption')).toHaveText('Schedule');
  await expect(table.getByRole('row')).toHaveCount(49);
  const heads = table.locator('th');
  expect(await heads.count()).toBeGreaterThan(0);
  for (const th of await heads.all()) await expect(th).toHaveAttribute('scope', 'col');
});

test('Table row links @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/contracts');
  const links = page.getByRole('table').getByRole('link');
  await expect(links.first()).toBeVisible();
  for (const l of await links.all()) {
    const box = (await l.boundingBox())!;
    expect(box.width).toBeGreaterThanOrEqual(24);
    expect(box.height).toBeGreaterThanOrEqual(24);
  }
});

test('Status as text @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/contracts');
  const rows = page.getByRole('table', { name: 'Contracts' }).getByRole('row');
  await expect(rows.nth(1)).toContainText('Draft');
  await expect(rows.nth(2)).toContainText('Cancelled');
});

// ---- Error identification ----

test('Every form: invalid submit on the calculator @audit', async ({ page }) => {
  await stub(page, 'sales', { quote: 'residual' });
  await page.goto('/contracts/calculator');
  await fillCalculator(page, '95');
  await page.getByLabel(/start date/i).fill('2020-01-01');
  await calculate(page);
  for (const name of [/residual percent/i, /start date/i]) {
    const field = page.getByLabel(name);
    await expect(field).toHaveAttribute('aria-invalid', 'true');
    const described = await field.getAttribute('aria-describedby');
    expect(described).toBeTruthy();
    await expect(page.locator(`#${described!.split(' ')[0]}`)).not.toHaveText('');
    await expect(field).not.toHaveAccessibleDescription('');
  }
  await expect(page.getByLabel(/residual percent/i)).toHaveAccessibleDescription(/at most 90/);
  await expect(page.getByLabel(/list price/i)).not.toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByLabel(/list price/i)).not.toHaveAttribute('aria-describedby', /.+/);
  await expect(page.getByLabel(/residual percent/i)).toBeFocused();
  await expect(page.getByLabel(/list price/i)).toHaveValue('24000.00');
});

test('Every form: invalid submit on prepare contract @audit', async ({ page }) => {
  await stub(page, 'sales', { prepare: 'invalid' });
  await page.goto(prepareUrl);
  await fillPrepare(page, '2020-01-01');
  await prepare(page);
  for (const name of [/residual percent/i, /start date/i]) {
    const field = page.getByLabel(name);
    await expect(field).toHaveAttribute('aria-invalid', 'true');
    const described = await field.getAttribute('aria-describedby');
    expect(described).toBeTruthy();
    await expect(page.locator(`#${described!.split(' ')[0]}`)).not.toHaveText('');
    await expect(field).not.toHaveAccessibleDescription('');
  }
  await expect(page.getByLabel(/km per year/i)).not.toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByLabel(/km per year/i)).not.toHaveAttribute('aria-describedby', /.+/);
  await expect(page.getByLabel(/residual percent/i)).toBeFocused();
});

test('Every form: invalid reason on cancel @audit', async ({ page }) => {
  await cancelDraft(page, { cancel: 422 });
  const reason = page.getByRole('textbox', { name: 'Reason' });
  await expect(reason).toHaveAttribute('aria-invalid', 'true');
  await expect(reason).toHaveAccessibleDescription(/too long/i);
  await expect(reason).toBeFocused();
  await expect(page.getByRole('dialog', { name: 'Cancel draft' })).toBeVisible();
  await expect(page.getByRole('alert').filter({ hasText: /./ })).toHaveCount(0);
});

test('Every form: blank reason on cancel @audit', async ({ page }) => {
  await cancelDraft(page, {}, '   ');
  const reason = page.getByRole('textbox', { name: 'Reason' });
  await expect(reason).toHaveAttribute('aria-invalid', 'true');
  await expect(reason).toHaveAccessibleDescription('Enter a reason');
  await expect(reason).toBeFocused();
  await expect(page.getByRole('dialog', { name: 'Cancel draft' })).toBeVisible();
});

test('Error inside the cancel dialog @audit', async ({ page }) => {
  await cancelDraft(page, { cancel: 403 });
  await expect(dialogAlert(page, /./)).toHaveCount(1);
  // The page's own alert region stays empty: exactly one message in total.
  await expect(page.getByRole('alert').filter({ hasText: /./ })).toHaveCount(1);
  await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveValue(
    'Customer changed the car',
  );
  await expect(inDialog(page, 'Confirm')).toBeFocused();
});

test('Escape returns focus to the opener @audit', async ({ page }) => {
  await openCancel(page);
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(opener(page, 'Cancel draft')).toBeFocused();
});

// ---- No redundant entry ----

test('Prepare from an application @audit', async ({ page }) => {
  await stub(page);
  await page.goto(prepareUrl);
  await expect(page.getByText(customerName, { exact: true })).toBeVisible();
  const term = page.locator('dt', { hasText: /^Term/ }).locator('..');
  await expect(term).toContainText(String(approved.termMonths));
  const down = page.locator('dt', { hasText: /^Down payment$/ }).locator('..');
  await expect(down).toContainText(String(approved.downPayment));
  await expect(page.getByLabel(/term/i)).toHaveCount(0);
  await expect(page.getByLabel(/down payment/i)).toHaveCount(0);
  await expect(page.getByRole('main').getByRole('spinbutton')).toHaveCount(2); // residual percent, km per year
});

// ---- Status messages ----

test('The quote is announced once @audit', async ({ page }) => {
  await stub(page);
  await page.goto(prepareUrl);
  await fillPrepare(page);
  await expect(page.getByRole('heading', { name: 'Quote' })).toBeVisible();
  const regions = page
    .locator('[role="status"], [role="alert"], [aria-live], output')
    .filter({ hasText: String(quote.monthlyPayment) });
  await expect(regions).toHaveCount(1);
});

// ---- Document title ----

test('Title follows the screen @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/contracts');
  await expect(page).toHaveTitle(`Contracts${suffix}`);
  await page.getByRole('link', { name: customerName }).first().click();
  await expect(page).toHaveTitle(`Contract${suffix}`);
  await page.getByRole('link', { name: 'Back to contracts' }).click();
  await expect(page).toHaveTitle(`Contracts${suffix}`);
  await page.goto(`/contracts/${unknownId}`);
  await expect(page).toHaveTitle(`Contract not found${suffix}`);
});

test('Unknown contract @audit', async ({ page }) => {
  await stub(page);
  await page.goto(`/contracts/${unknownId}`);
  await expect(h1(page, 'Contract not found')).toBeVisible();
  await expect(page).toHaveTitle('Contract not found · Contracts · erp-lab');
  await page.getByRole('link', { name: 'Back to contracts' }).click();
  await expect(page).toHaveURL('http://localhost:3000/contracts');
});

// ---- Focus after navigation ----

test('From the shell into a module @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/');
  await expect(h1(page, /^Good (morning|afternoon|evening), /)).toBeVisible();
  await page
    .getByRole('navigation', { name: 'Modules' })
    .getByRole('link', { name: 'Contracts' })
    .click();
  await expect(h1(page, 'Contracts')).toBeFocused();
});

test('Link to a detail @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/contracts');
  await page.getByRole('link', { name: customerName }).first().click();
  await expect(h1(page, 'Contract')).toBeFocused();
});

test('First load @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/contracts');
  await expect(h1(page, 'Contracts')).toBeVisible();
  await expect(page.getByRole('link', { name: customerName }).first()).toBeVisible();
  await expect(h1(page)).not.toBeFocused();
});

test('Focus to the heading after cancel @audit', async ({ page }) => {
  await cancelDraft(page, {});
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(page.getByText('Cancelled', { exact: true }).first()).toBeVisible();
  await expect(h1(page, 'Contract')).toBeFocused();
  await expect(live(page, 'status', /contract cancelled/i)).toHaveCount(1);
  await expect(page.getByRole('alert')).toHaveCount(0);
});

test('Status as text for signing and signed @audit', async ({ page }) => {
  await stub(page, 'sales', {
    list: [signing, signedFuture, { ...signing, id: unknownId }],
  });
  await page.goto('/contracts');
  const rows = page.getByRole('table', { name: 'Contracts' }).getByRole('row');
  await expect(rows.nth(1)).toContainText('Signing');
  await expect(rows.nth(2)).toContainText('Signed');
});

test('Cancel contract of a signing contract @audit', async ({ page }) => {
  await stub(page, 'sales', { detail: signing });
  await page.goto(detailUrl);
  await expect(page.getByRole('button', { name: 'Cancel draft' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Sign contract' })).toHaveCount(0);
  await opener(page, 'Cancel contract').click();
  await expect(page.getByRole('dialog', { name: 'Cancel contract' })).toBeVisible();
  await page.getByRole('textbox', { name: 'Reason' }).fill('Customer changed the car');
  await inDialog(page, 'Confirm').click();
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(page.getByText('Cancelled', { exact: true }).first()).toBeVisible();
  await expect(h1(page, 'Contract')).toBeFocused();
  await expect(live(page, 'status', /contract cancelled/i)).toHaveCount(1);
  await expect(page.getByRole('alert')).toHaveCount(0);
});

test('Sign contract is for sales only @audit', async ({ page }) => {
  await stub(page, 'credit');
  await page.goto(detailUrl);
  await expect(h1(page, 'Contract')).toBeVisible();
  await expect(page.getByRole('table', { name: 'Schedule' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Sign contract' })).toHaveCount(0);
});

test('Status as text for returning and closed @audit', async ({ page }) => {
  await stub(page, 'sales', { detail: closedContract });
  await page.goto(detailUrl);
  await expect(page.getByText('Closed', { exact: true })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Final invoice' })).toHaveAttribute(
    'href',
    `/billing/invoices/${closedContract.finalInvoiceId}`,
  );
  await expect(page.getByRole('button', { name: 'Cancel contract' })).toHaveCount(0);
});
