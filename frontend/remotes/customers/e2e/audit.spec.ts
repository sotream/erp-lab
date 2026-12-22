// Contract: the Customers screens and states of the `accessibility` and `customers-ui` specs (task 6.1), reached
// through the shell on 3000 with the real Customers remote on 3002; /api/me, remotes.json, /api/customers,
// /api/applications and /api/fleet/vehicles are stubbed. Tests are named after their scenario.
// Assumed beyond the specs: titles are `{heading} · Customers · erp-lab` with `Loading: ` / `Error: ` prefixes;
// headings "Customer" (customer detail loading or failed) and "New application" (Apply in every state); count text
// "{n} customers"; list loading status matches /loading/i; the apply 409 says "no longer in stock"; a decision
// 409 says "changed by someone else"; an empty submit of Register or Apply is rejected (client side or by a 422 per
// field) and marks fields invalid; a 403 on register shows exactly one alert (any text);
// the date of birth is typed in the en-US order mm/dd/yyyy; the customer's applications are read from
// /api/applications?customerId=...; back links "Back to customers" / "Back to applications".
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

const fixture = JSON.parse(
  readFileSync(new URL('../../../screenshots/fixtures/customers.json', import.meta.url), 'utf8'),
);
type Rec = { id: string } & Record<string, unknown>;
const customers = fixture.customers as Rec[];
const applications = fixture.applications as Rec[];
const manifest = fixture.remote;
const olena = customers[0]!;
const olenaName = 'Olena Koval';
const inReview = applications[0]!; // Olena's, IN_REVIEW
const approved = applications[1]!; // Nordlicht's, APPROVED
const rejected: Rec = {
  ...approved,
  id: '0195f2a0-7c11-7a3e-9b30-000000000003',
  status: 'REJECTED',
  score: 31,
  decision: { reason: 'Burden too high', decidedBy: 'credit', decidedAt: '2026-03-04T08:00:00Z' },
};
const car = {
  id: '0195f2a0-7c11-7a3e-9b10-000000000001',
  vin: 'WVWZZZ1KZBW123456',
  make: 'Volkswagen',
  model: 'Golf',
  listPrice: '24000.00',
  status: 'IN_STOCK',
};
const suffix = ' · Customers · erp-lab';

const users = {
  sales: { username: 'sales', name: 'Sales Rep', roles: ['sales'] },
  accountant: { username: 'accountant', name: 'Accountant', roles: ['accountant'] },
  'credit-officer': { username: 'credit', name: 'Credit Officer', roles: ['credit-officer'] },
};
type Role = keyof typeof users;

type Opts = {
  customers?: number | Rec[]; // list: number is an error status
  customer?: number | Rec; // detail
  applications?: number | Rec[]; // list
  application?: number | Rec; // detail
  vehicles?: number | Rec[];
  register?: 403 | 422; // POST /customers
  submit?: 409 | 422; // POST /applications
  decide?: 409; // POST /applications/{id}/decision
};

const problem = (status: number, extra: object = {}) => ({
  status,
  contentType: 'application/problem+json',
  json: { title: 'Problem', status, ...extra },
});
const paged = (items: unknown[], total = items.length) => ({
  json: { items, page: 0, size: 20, total },
});

type Reply = Parameters<Route['fulfill']>[0];
type Ctx = {
  o: Opts;
  url: URL;
  method: string;
  body: Record<string, unknown>;
  state: { current?: Rec };
};
const lastSegment = (url: URL) => url.pathname.split('/').pop();

// A fully empty submit is answered like a server-side validation would (422 per field), so the invalid states hold
// whether the form validates on the client or the service does. Any filled value makes the submit valid.
const blank = (v: unknown) => v === undefined || v === null || v === '' || v === 0;
function emptyFields(body: Ctx['body'], names: string[]) {
  const given = Object.keys(body).filter((k) => !['kind', 'customerId'].includes(k));
  const keys = given.length > 0 ? given : names;
  return keys.every((k) => blank(body[k]))
    ? keys.map((field) => ({ field, message: 'This field is required' }))
    : [];
}

function registerReply(o: Opts, body: Ctx['body']): Reply {
  const errors = ['firstName', 'lastName', 'dateOfBirth', 'email']
    .filter((field) => blank(body[field]))
    .map((field) => ({ field, message: 'This field is required' }));
  if (errors.length > 0) return problem(422, { errors });
  if (o.register === 403) return problem(403);
  if (o.register === 422)
    return problem(422, {
      errors: [{ field: 'dateOfBirth', message: 'Must be at least 18 years old' }],
    });
  return { status: 201, json: olena };
}

function customerReply({ o, url, method, body }: Ctx): Reply {
  if (method === 'POST') return registerReply(o, body);
  if (/\/customers\/[^/]+$/.test(url.pathname)) {
    const c = o.customer ?? customers.find((x) => x.id === lastSegment(url));
    if (typeof c === 'number') return problem(c);
    return c ? { json: c } : problem(404);
  }
  if (typeof o.customers === 'number') return problem(o.customers);
  const q = url.searchParams.get('q');
  return paged(
    o.customers ?? (q ? customers.filter((c) => JSON.stringify(c).includes(q)) : customers),
  );
}

function submitReply(o: Opts, body: Ctx['body']): Reply {
  const errors = emptyFields(body, ['vehicleId', 'termMonths', 'downPayment', 'monthlyIncome']);
  if (errors.length > 0) return problem(422, { errors });
  if (o.submit === 409) return problem(409);
  if (o.submit === 422)
    return problem(422, {
      errors: [{ field: 'downPayment', message: 'Down payment must be below the list price' }],
    });
  return { status: 201, json: inReview };
}

function decisionReply(o: Opts, state: Ctx['state']): Reply {
  state.current = approved;
  return o.decide === 409 ? problem(409) : { json: approved };
}

function applicationReply({ o, url, method, state, body }: Ctx): Reply {
  if (method === 'POST')
    return url.pathname.endsWith('/decision') ? decisionReply(o, state) : submitReply(o, body);
  if (/\/applications\/[^/]+$/.test(url.pathname)) {
    const a =
      state.current ??
      o.application ??
      [...applications, rejected].find((x) => x.id === lastSegment(url));
    if (typeof a === 'number') return problem(a);
    return a ? { json: a } : problem(404);
  }
  if (typeof o.applications === 'number') return problem(o.applications);
  if (o.applications) return paged(o.applications);
  const status = url.searchParams.get('status');
  const owner = url.searchParams.get('customerId');
  return paged(
    applications.filter(
      (a) => (!status || a.status === status) && (!owner || a.customerId === owner),
    ),
  );
}

async function stub(page: Page, role: Role = 'sales', o: Opts = {}) {
  const state: Ctx['state'] = {};
  const ctx = (r: Route): Ctx => ({
    o,
    state,
    url: new URL(r.request().url()),
    method: r.request().method(),
    body: (r.request().method() === 'POST' ? r.request().postDataJSON() : null) ?? {},
  });
  await page.route('**/api/me', (r) => r.fulfill({ json: users[role] }));
  await page.route('**/remotes.json', (r) => r.fulfill({ json: [manifest] }));
  await page.route('**/api/fleet/vehicles**', (r) =>
    r.fulfill(typeof o.vehicles === 'number' ? problem(o.vehicles) : paged(o.vehicles ?? [car])),
  );
  await page.route('**/api/customers**', (r) => r.fulfill(customerReply(ctx(r))));
  await page.route('**/api/applications**', (r) => r.fulfill(applicationReply(ctx(r))));
}

const CUSTOMERS = /\/api\/customers(\?.*)?$/;
const CUSTOMER = /\/api\/customers\/[0-9a-f-]{36}$/;
const APPLICATIONS = /\/api\/applications(\?.*)?$/;
const APPLICATION = /\/api\/applications\/[0-9a-f-]{36}$/;
const VEHICLES = /\/api\/fleet\/vehicles/;
const h1 = (page: Page, name?: string | RegExp) =>
  page.getByRole('heading', { level: 1, name, exact: true });
const inDialog = (page: Page, name: string) =>
  page.getByRole('dialog').getByRole('button', { name, exact: true });
// Opens "Decide application" (the remote's own heading is awaited, not the shell fallback) and, when asked,
// presses a decision with the given reason.
async function decide(
  page: Page,
  role: Role,
  o: Opts = {},
  press?: 'Approve' | 'Reject',
  reason = 'Fine',
) {
  await stub(page, role, o);
  await page.goto(appUrl(inReview));
  await expect(h1(page, 'Application')).toBeVisible();
  await expect(page.getByText('Loading Customers…', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Decide', exact: true }).click();
  await expect(page.getByRole('dialog', { name: 'Decide application' })).toBeVisible();
  if (!press) return;
  await page.getByRole('dialog').getByRole('textbox', { name: 'Reason' }).fill(reason);
  await inDialog(page, press).click();
}
const live = (page: Page, role: 'alert' | 'status', text: string | RegExp) =>
  page.getByRole(role).filter({ hasText: text });
const listUrl = '/customers';
const newUrl = '/customers/new';
const detailUrl = `/customers/${olena.id}`;
const applyUrl = `/customers/${olena.id}/apply`;
const queueUrl = '/customers/applications';
const appUrl = (a: Rec) => `/customers/applications/${a.id}`;
const missing = '/customers/99999999-9999-4999-8999-999999999999';

async function fillPerson(page: Page, lastName = 'Koval') {
  await page.getByLabel('First name').fill('Olena');
  await page.getByLabel('Last name').fill(lastName);
  await page.getByLabel('Date of birth').fill('1990-04-12');
  await page.getByLabel('Email').fill('olena@example.com');
}
const register = (page: Page) => page.getByRole('button', { name: /^register/i }).click();
const submitApplication = (page: Page) =>
  page.getByRole('button', { name: 'Submit application' }).click();
async function fillApply(page: Page) {
  await pick(page.getByRole('combobox', { name: 'Vehicle' }), new RegExp(car.vin));
  await page.getByLabel('Term (months)').fill('48');
  await page.getByLabel('Down payment').fill('4800.00');
  await page.getByLabel('Monthly income').fill('5200.00');
  await page.getByLabel('Monthly obligations').fill('310.00');
}

// Every field marked invalid is described by its error text, and the first of them has focus.
async function expectErrorsIdentified(page: Page) {
  const invalid = page.locator('main [aria-invalid="true"]');
  await expect(invalid.first()).toBeVisible(); // the service may answer after the click
  expect(await invalid.count()).toBeGreaterThan(0);
  for (const field of await invalid.all()) {
    const ids = ((await field.getAttribute('aria-describedby')) ?? '').split(' ').filter(Boolean);
    expect(ids.length).toBeGreaterThan(0);
    for (const id of ids) await expect(page.locator(`#${id}`)).not.toHaveText('');
    await expect(field).not.toHaveAccessibleDescription('');
  }
  await expect(invalid.first()).toBeFocused();
}

type State = {
  name: string;
  roles?: Role[]; // default: sales
  h1: string;
  title: string;
  full?: boolean; // layout checks run on full states only (design D6)
  live?: { role: 'alert' | 'status'; text: string | RegExp };
  open: (page: Page, role: Role) => Promise<() => void>; // returns release (a no-op unless a route is held)
};
const nothing = () => {};
const readers: Role[] = ['sales', 'accountant'];
const queue: Role[] = ['sales', 'credit-officer'];

const states: State[] = [
  {
    name: 'customer list loading',
    roles: readers,
    h1: 'Customers',
    title: `Loading: Customers${suffix}`,
    live: { role: 'status', text: /loading/i },
    open: async (page, role) => {
      await stub(page, role);
      const release = await holdRoute(page, CUSTOMERS);
      await page.goto(listUrl);
      return release;
    },
  },
  {
    name: 'customer list empty',
    roles: readers,
    h1: 'Customers',
    title: `Customers${suffix}`,
    open: async (page, role) => {
      await stub(page, role, { customers: [] });
      await page.goto(listUrl);
      await expect(page.getByText('No customers yet')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'customer list with no match',
    roles: readers,
    h1: 'Customers',
    title: `Customers${suffix}`,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(listUrl);
      await expect(page.getByRole('link', { name: olenaName })).toBeVisible();
      await page.getByRole('searchbox', { name: 'Search customers' }).fill('zzz');
      await expect(page.getByText(/no customers match/i)).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'customer list failing with 500',
    roles: readers,
    h1: 'Customers',
    title: `Error: Customers${suffix}`,
    live: { role: 'alert', text: /./ },
    open: async (page, role) => {
      await stub(page, role, { customers: 500 });
      await page.goto(listUrl);
      await expect(page.getByRole('button', { name: 'Retry' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'customer list full',
    roles: readers,
    h1: 'Customers',
    title: `Customers${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(listUrl);
      await expect(page.getByRole('link', { name: olenaName })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'register form',
    h1: 'Register customer',
    title: `Register customer${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(newUrl);
      await expect(page.getByLabel('First name')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'register invalid',
    h1: 'Register customer',
    title: `Register customer${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(newUrl);
      await register(page);
      await expect(page.locator('main [aria-invalid="true"]').first()).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'register after 403',
    h1: 'Register customer',
    title: `Register customer${suffix}`,
    live: { role: 'alert', text: /./ },
    open: async (page, role) => {
      await stub(page, role, { register: 403 });
      await page.goto(newUrl);
      await fillPerson(page);
      await register(page);
      await expect(live(page, 'alert', /./)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'register after 422',
    h1: 'Register customer',
    title: `Register customer${suffix}`,
    open: async (page, role) => {
      await stub(page, role, { register: 422 });
      await page.goto(newUrl);
      await fillPerson(page);
      await register(page);
      await expect(page.getByLabel('Date of birth')).toHaveAccessibleDescription(/at least 18/);
      return nothing;
    },
  },
  {
    name: 'customer detail loading',
    roles: readers,
    h1: 'Customer',
    title: `Loading: Customer${suffix}`,
    live: { role: 'status', text: /loading/i },
    open: async (page, role) => {
      await stub(page, role);
      const release = await holdRoute(page, CUSTOMER);
      await page.goto(detailUrl);
      return release;
    },
  },
  {
    name: 'customer detail 404',
    roles: readers,
    h1: 'Customer not found',
    title: `Customer not found${suffix}`,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(missing);
      await expect(page.getByRole('link', { name: 'Back to customers' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'customer detail failing with 500',
    roles: readers,
    h1: 'Customer',
    title: `Error: Customer${suffix}`,
    live: { role: 'alert', text: /./ },
    open: async (page, role) => {
      await stub(page, role, { customer: 500 });
      await page.goto(detailUrl);
      await expect(live(page, 'alert', /./)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'customer detail full',
    roles: readers,
    h1: olenaName,
    title: `${olenaName}${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(detailUrl);
      await expect(page.getByRole('table', { name: 'Applications' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'applications loading',
    roles: queue,
    h1: 'Applications',
    title: `Loading: Applications${suffix}`,
    live: { role: 'status', text: /loading/i },
    open: async (page, role) => {
      await stub(page, role);
      const release = await holdRoute(page, APPLICATIONS);
      await page.goto(queueUrl);
      return release;
    },
  },
  {
    name: 'applications empty',
    roles: queue,
    h1: 'Applications',
    title: `Applications${suffix}`,
    open: async (page, role) => {
      await stub(page, role, { applications: [] });
      await page.goto(queueUrl);
      await expect(page.getByText(/no applications/i)).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'applications failing with 500',
    roles: queue,
    h1: 'Applications',
    title: `Error: Applications${suffix}`,
    live: { role: 'alert', text: /./ },
    open: async (page, role) => {
      await stub(page, role, { applications: 500 });
      await page.goto(queueUrl);
      await expect(page.getByRole('button', { name: 'Retry' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'applications full',
    roles: queue,
    h1: 'Applications',
    title: `Applications${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(queueUrl);
      await expect(page.getByRole('table', { name: 'Applications' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'apply loading',
    h1: 'New application',
    title: `Loading: New application${suffix}`,
    live: { role: 'status', text: /loading/i },
    open: async (page, role) => {
      await stub(page, role);
      const release = await holdRoute(page, VEHICLES);
      await page.goto(applyUrl);
      return release;
    },
  },
  {
    name: 'apply failing with 500',
    h1: 'New application',
    title: `Error: New application${suffix}`,
    live: { role: 'alert', text: /./ },
    open: async (page, role) => {
      await stub(page, role, { vehicles: 500 });
      await page.goto(applyUrl);
      await expect(live(page, 'alert', /./)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'apply form',
    h1: 'New application',
    title: `New application${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(applyUrl);
      await expect(page.getByLabel('Vehicle')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'apply invalid',
    h1: 'New application',
    title: `New application${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(applyUrl);
      await expect(page.getByLabel('Vehicle')).toBeVisible();
      await submitApplication(page);
      await expect(page.locator('main [aria-invalid="true"]').first()).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'apply after 409',
    h1: 'New application',
    title: `New application${suffix}`,
    live: { role: 'alert', text: /no longer in stock/i },
    open: async (page, role) => {
      await stub(page, role, { submit: 409 });
      await page.goto(applyUrl);
      await fillApply(page);
      await submitApplication(page);
      await expect(live(page, 'alert', /no longer in stock/i)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'apply after 422',
    h1: 'New application',
    title: `New application${suffix}`,
    open: async (page, role) => {
      await stub(page, role, { submit: 422 });
      await page.goto(applyUrl);
      await fillApply(page);
      await submitApplication(page);
      await expect(page.getByLabel('Down payment')).toHaveAccessibleDescription(
        /below the list price/,
      );
      return nothing;
    },
  },
  {
    name: 'application loading',
    roles: queue,
    h1: 'Application',
    title: `Loading: Application${suffix}`,
    live: { role: 'status', text: /loading/i },
    open: async (page, role) => {
      await stub(page, role);
      const release = await holdRoute(page, APPLICATION);
      await page.goto(appUrl(inReview));
      return release;
    },
  },
  {
    name: 'application 404',
    roles: queue,
    h1: 'Application not found',
    title: `Application not found${suffix}`,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(`${queueUrl}/99999999-9999-4999-8999-999999999999`);
      await expect(page.getByRole('link', { name: 'Back to applications' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'application failing with 500',
    roles: queue,
    h1: 'Application',
    title: `Error: Application${suffix}`,
    live: { role: 'alert', text: /./ },
    open: async (page, role) => {
      await stub(page, role, { application: 500 });
      await page.goto(appUrl(inReview));
      await expect(live(page, 'alert', /./)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'application in review',
    roles: queue,
    h1: 'Application',
    title: `Application${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(appUrl(inReview));
      await expect(page.getByText('In review').first()).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'application approved',
    roles: queue,
    h1: 'Application',
    title: `Application${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(appUrl(approved));
      await expect(page.getByText('Approved').first()).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'application rejected',
    roles: queue,
    h1: 'Application',
    title: `Application${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(appUrl(rejected));
      await expect(page.getByText('Rejected').first()).toBeVisible();
      await expect(page.getByText('Burden too high')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'application with the Decide application dialog open',
    roles: ['credit-officer'],
    h1: 'Application',
    title: `Application${suffix}`,
    full: true,
    open: async (page, role) => {
      await decide(page, role);
      return nothing;
    },
  },
  {
    name: 'application after a blank reason in the Decide application dialog',
    roles: ['credit-officer'],
    h1: 'Application',
    title: `Application${suffix}`,
    full: true,
    open: async (page, role) => {
      await decide(page, role, {}, 'Approve', '   ');
      await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      await expect(page.getByRole('dialog', { name: 'Decide application' })).toBeVisible();
      return nothing;
    },
  },
  {
    // The stub answers 409 and then serves the application decided, so the dialog is gone and the page says so.
    name: 'application after 409 on a decision',
    roles: ['credit-officer'],
    h1: 'Application',
    title: `Application${suffix}`,
    full: true,
    live: { role: 'alert', text: /changed by someone else/i },
    open: async (page, role) => {
      await decide(page, role, { decide: 409 }, 'Approve');
      await expect(page.getByRole('dialog')).toBeHidden();
      await expect(live(page, 'alert', /changed by someone else/i)).toHaveCount(1);
      return nothing;
    },
  },
];

// A resize can restart the open animation of a sheet; measure only once no animation of an open dialog runs. The
// predicate must be synchronous (`waitForFunction` treats a returned Promise as truthy), polled every frame; two calm
// frames in a row at the new width mean a restarted animation would already have been created.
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
          // The shell's Suspense fallback (h1 "Customers", status "Loading Customers…") must be gone, so the checks
          // run against the remote and not against the swap.
          await expect(page.getByText('Loading Customers…', { exact: true })).toHaveCount(0);
          await body();
        } finally {
          release();
        }
      };

      test(`Heading in every state: ${label} @audit`, async ({ page }) =>
        run(page, async () => {
          await expect(h1(page)).toHaveCount(1);
          const ls = await levels(page);
          expect(ls[0]).toBe(1);
          ls.forEach((l, i) => expect(l).toBeLessThanOrEqual((ls[i - 1] ?? 0) + 1));
          await expect(page).toHaveTitle(s.title);
          if (s.live) await expect(live(page, s.live.role, s.live.text)).toHaveCount(1);
        }));

      test(`One main on every screen: ${label} @audit`, async ({ page }) =>
        run(page, async () => {
          await expect(page.getByRole('main')).toHaveCount(1);
          await expect(page.getByRole('banner')).toHaveAccessibleName('erp-lab');
          await expect(page.getByRole('navigation', { name: 'Modules' })).toHaveCount(1);
          await expect(page.getByRole('banner')).toHaveCount(1);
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

test('Captions and headers: customer list @audit', async ({ page }) => {
  await stub(page);
  await page.goto(listUrl);
  const table = page.getByRole('table', { name: 'Customers' });
  await expect(table).toBeVisible();
  await expect(table.locator('caption')).toHaveCount(1);
  const heads = table.locator('th');
  expect(await heads.count()).toBeGreaterThan(0);
  for (const th of await heads.all()) await expect(th).toHaveAttribute('scope', 'col');
});

test('Captions and headers: applications list @audit', async ({ page }) => {
  await stub(page, 'credit-officer');
  await page.goto(queueUrl);
  const table = page.getByRole('table', { name: 'Applications' });
  await expect(table).toBeVisible();
  await expect(table.locator('caption')).toHaveCount(1);
  for (const th of await table.locator('th').all())
    await expect(th).toHaveAttribute('scope', 'col');
});

test("Captions and headers: a customer's applications @audit", async ({ page }) => {
  await stub(page);
  await page.goto(detailUrl);
  const table = page.getByRole('table', { name: 'Applications' });
  await expect(table).toBeVisible();
  await expect(table.locator('caption')).toHaveCount(1);
  for (const th of await table.locator('th').all())
    await expect(th).toHaveAttribute('scope', 'col');
});

test('Table row links @audit', async ({ page }) => {
  await stub(page);
  await page.goto(listUrl);
  const links = page.getByRole('table').getByRole('link');
  await expect(links.first()).toBeVisible();
  for (const l of await links.all()) {
    const box = (await l.boundingBox())!;
    expect(box.width).toBeGreaterThanOrEqual(24);
    expect(box.height).toBeGreaterThanOrEqual(24);
  }
});

test('Status as text @audit', async ({ page }) => {
  await stub(page, 'credit-officer', { applications: [inReview, approved, rejected] });
  await page.goto(queueUrl);
  await expect(page.getByRole('table', { name: 'Applications' })).toBeVisible();
  for (const [a, text] of [
    [inReview, /in review/i],
    [approved, /approved/i],
    [rejected, /rejected/i],
  ] as const) {
    await expect(
      page
        .getByRole('row')
        .filter({ hasText: (a.vehicle as { model: string }).model, has: page.getByText(text) }),
    ).not.toHaveCount(0);
  }
});

// ---- Labels and groups ----

test('Search field @audit', async ({ page }) => {
  await stub(page);
  await page.goto(listUrl);
  const search = page.getByRole('searchbox', { name: 'Search customers', exact: true });
  await expect(search).toBeVisible();
  await expect(page.getByLabel('Search customers', { exact: true })).toHaveCount(1);
  await expect(search).not.toHaveAttribute('placeholder', /./);
  await expect(search).not.toHaveAttribute('aria-label', /./);
  const id = await search.getAttribute('id');
  expect(id).toBeTruthy();
  await expect(page.locator(`label[for="${id}"]`)).toHaveText('Search customers');
});

test('Radio group @audit', async ({ page }) => {
  await stub(page);
  await page.goto(newUrl);
  const group = page.getByRole('group', { name: 'Kind' });
  await expect(group).toBeVisible();
  expect(await group.getByRole('radio').count()).toBe(2);
});

// ---- Error identification ----

test('Every form: invalid submit on the customer form @audit', async ({ page }) => {
  await stub(page);
  await page.goto(newUrl);
  await register(page);
  await expectErrorsIdentified(page);
  await expect(page.getByLabel('First name')).toBeFocused();
});

test('Every form: invalid submit on the application form @audit', async ({ page }) => {
  await stub(page);
  await page.goto(applyUrl);
  await expect(page.getByLabel('Vehicle')).toBeVisible();
  await submitApplication(page);
  await expectErrorsIdentified(page);
  await expect(page.getByLabel('Vehicle')).toBeFocused();
});

test('Every form: only the invalid fields are marked @audit', async ({ page }) => {
  await stub(page);
  await page.goto(newUrl);
  await fillPerson(page);
  await page.getByLabel('Email').fill('');
  await register(page);
  await expect(page.getByLabel('Email')).toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByLabel('Email')).toBeFocused();
  await expect(page.getByLabel('Last name')).not.toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByLabel('Last name')).not.toHaveAttribute('aria-describedby', /.+/);
});

// ---- Document title ----

test('Title follows the screen @audit', async ({ page }) => {
  await stub(page);
  await page.goto(listUrl);
  await expect(page).toHaveTitle(`Customers${suffix}`);
  await page.getByRole('link', { name: olenaName }).click();
  await expect(page).toHaveTitle(`${olenaName}${suffix}`);
  await page.getByRole('link', { name: /back to customers/i }).click();
  await expect(page).toHaveTitle(`Customers${suffix}`);
  await page.goto(missing);
  await expect(page).toHaveTitle(`Customer not found${suffix}`);
});

test('Current page in the navigation @audit', async ({ page }) => {
  await stub(page);
  await page.goto(detailUrl);
  await expect(h1(page, olenaName)).toBeVisible();
  const current = page
    .getByRole('navigation', { name: 'Modules' })
    .locator('a[aria-current="page"]');
  await expect(current).toHaveCount(1);
  await expect(current).toHaveText('Customers');
});

// ---- Focus after navigation ----

test('From the shell into a module @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/');
  await expect(h1(page, /^Good (morning|afternoon|evening), /)).toBeVisible();
  await page
    .getByRole('navigation', { name: 'Modules' })
    .getByRole('link', { name: 'Customers' })
    .click();
  await expect(h1(page, 'Customers')).toBeFocused();
});

test('Link to a detail @audit', async ({ page }) => {
  await stub(page);
  await page.goto(listUrl);
  await page.getByRole('link', { name: olenaName }).click();
  await expect(h1(page, olenaName)).toBeFocused();
});

test('First load @audit', async ({ page }) => {
  await stub(page);
  await page.goto(listUrl);
  await expect(page.getByRole('link', { name: olenaName })).toBeVisible();
  await expect(h1(page, 'Customers')).not.toBeFocused();
});

test('Search keeps focus @audit', async ({ page }) => {
  await stub(page);
  await page.goto(listUrl);
  await expect(page.getByRole('link', { name: olenaName })).toBeVisible();
  const search = page.getByRole('searchbox', { name: 'Search customers' });
  await search.focus();
  const searched = page.waitForRequest(
    (r) =>
      new URL(r.url()).pathname === '/api/customers' &&
      new URL(r.url()).searchParams.get('q') === 'kov',
  );
  await page.keyboard.type('kov');
  await searched;
  await expect(page.getByRole('link', { name: 'Nordlicht Logistik GmbH' })).toHaveCount(0);
  await expect(search).toBeFocused();
});

// ---- Status messages ----

test('Loading then failure @audit', async ({ page }) => {
  await stub(page, 'sales', { customers: 500 });
  const release = await holdRoute(page, CUSTOMERS);
  await page.goto(listUrl);
  await expect(live(page, 'status', /loading/i)).toHaveCount(1);
  release();
  await expect(live(page, 'alert', /./)).toHaveCount(1);
  await expect(live(page, 'status', /loading/i)).toHaveCount(0);
});

test('Result count after it settles @audit', async ({ page }) => {
  await stub(page, 'sales', {});
  await page.route(
    (u) => u.pathname === '/api/customers' && u.searchParams.get('q') === 'o',
    (r) => r.fulfill({ json: { items: customers.slice(0, 3), page: 0, size: 20, total: 3 } }),
  );
  await page.goto(listUrl);
  await expect(page.getByRole('link', { name: olenaName })).toBeVisible();
  const release = await holdRoute(page, /q=o(&|$)/);
  await page.getByRole('searchbox', { name: 'Search customers' }).pressSequentially('o');
  await expect(live(page, 'status', '3 customers')).toHaveCount(0); // not while typing
  const arrived = page.waitForResponse((r) => r.url().includes('q=o'));
  release();
  await arrived;
  await expect(live(page, 'status', '3 customers')).toHaveCount(0); // not before 500 ms of quiet
  await expect(live(page, 'status', '3 customers')).toHaveCount(1, { timeout: 3000 });
  await expect(page.getByText('3 customers')).toHaveCount(1); // in no second region
});

test('Heading changes after loading @audit', async ({ page }) => {
  await stub(page);
  await page.goto(detailUrl);
  await expect(h1(page, olenaName)).toBeVisible();
  await expect(live(page, 'status', olenaName)).toHaveCount(1);
});

// ---- Keyboard use ----

test('Register a customer with the keyboard @audit', async ({ page }) => {
  await stub(page);
  await page.goto(newUrl);
  await expect(h1(page, 'Register customer')).toBeVisible();

  // Every element that takes focus shows an indicator (outline or ring shadow).
  const indicator = () =>
    page.evaluate(() => {
      const e = document.activeElement as HTMLElement;
      const s = getComputedStyle(e);
      return (
        (s.outlineStyle !== 'none' && parseFloat(s.outlineWidth) > 0) || s.boxShadow !== 'none'
      );
    });
  const tabTo = async (target: ReturnType<Page['getByLabel']>, key = 'Tab') => {
    for (let i = 0; i < 40; i++) {
      await page.keyboard.press(key);
      expect(await indicator()).toBe(true);
      if (await target.evaluate((e) => e === document.activeElement)) return;
    }
    throw new Error('target never took focus');
  };

  const kind = page.getByRole('group', { name: 'Kind' });
  await tabTo(kind.getByRole('radio').first());
  await page.keyboard.press('ArrowRight'); // company
  await expect(kind.getByRole('radio').nth(1)).toBeChecked();
  expect(await indicator()).toBe(true);
  await page.keyboard.press('ArrowLeft'); // person again
  await expect(kind.getByRole('radio').first()).toBeChecked();

  await tabTo(page.getByLabel('First name'));
  await page.keyboard.type('Olena');
  await tabTo(page.getByLabel('Last name'));
  await page.keyboard.type('Koval');
  await tabTo(page.getByLabel('Date of birth'));
  await page.keyboard.type('04121990');
  await tabTo(page.getByLabel('Email'));
  await page.keyboard.type('olena@example.com');
  await tabTo(page.getByRole('button', { name: /^register/i }));
  await page.keyboard.press('Space');

  await expect(page).toHaveURL(`/customers/${olena.id}`);
  await expect(h1(page, olenaName)).toBeVisible();
});

// ---- Forced colours ----

test('Forced colours @forced', async ({ page }) => {
  await stub(page);
  await page.goto(newUrl);
  await expect(h1(page, 'Register customer')).toBeVisible();
  const controls = page.getByRole('main').locator('button, input, select');
  expect(await controls.count()).toBeGreaterThan(0);
  for (const c of await controls.all()) {
    const b = await c.evaluate((e) => {
      const s = getComputedStyle(e);
      return { w: parseFloat(s.borderTopWidth), style: s.borderTopStyle };
    });
    expect(b.w).toBeGreaterThanOrEqual(1);
    expect(b.style).not.toBe('none');
  }
  for (const c of await controls.all()) {
    await c.focus();
    const o = await c.evaluate((e) => {
      const s = getComputedStyle(e);
      return { w: parseFloat(s.outlineWidth), style: s.outlineStyle };
    });
    expect(o.w).toBeGreaterThan(0);
    expect(o.style).not.toBe('none');
  }
});

// ---- Decide application dialog ----

test('Every form: blank reason on a decision @audit', async ({ page }) => {
  await decide(page, 'credit-officer', {}, 'Reject', '   ');
  const reason = page.getByRole('textbox', { name: 'Reason' });
  await expect(reason).toHaveAttribute('aria-invalid', 'true');
  await expect(reason).toHaveAccessibleDescription('Enter a reason');
  await expect(reason).toBeFocused();
  await expect(page.getByRole('dialog', { name: 'Decide application' })).toBeVisible();
});

test('Escape returns focus to Decide @audit', async ({ page }) => {
  await decide(page, 'credit-officer');
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(page.getByRole('button', { name: 'Decide', exact: true })).toBeFocused();
});
