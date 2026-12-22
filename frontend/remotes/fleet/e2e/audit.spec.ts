// Contract: the Fleet screens and states of the `accessibility` and `fleet-ui` specs (task 5.1), reached through
// the shell on 3000 with the real Fleet remote on 3001; /api/me, remotes.json and /api/fleet are stubbed.
// Tests are named after their scenario. Dialog states (specs accessibility, ui-dialog; design D10) are `full`, so
// each runs at 1280x800 and 320x800. Assumed texts beyond the specs: dialog buttons "Confirm"/"Cancel"/"Save"/
// "Continue"/"Close" and the
// existing labels from fleet.spec.ts; status messages "Mileage recorded", "Status changed to", "Vehicle sold",
// "{n} vehicles"; list loading status matches /loading/i; sell dialog's heading is inside the dialog.
import { pick } from '@erp/ui/e2e';
import { readFileSync } from 'node:fs';
import { type Page, type Request } from '@playwright/test';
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
  readFileSync(new URL('../../../screenshots/fixtures/fleet.json', import.meta.url), 'utf8'),
);
type Vehicle = {
  id: string;
  vin: string;
  make: string;
  model: string;
  status: string;
  version: number;
} & Record<string, unknown>;
const vehicles = fixture.vehicles as Vehicle[];
const returningFx = JSON.parse(
  readFileSync(new URL('../../../fixtures/vehicle-returning.json', import.meta.url), 'utf8'),
) as Vehicle;
const returnFx = JSON.parse(
  readFileSync(new URL('../../../fixtures/vehicle-return.json', import.meta.url), 'utf8'),
);
const stockFx = JSON.parse(
  readFileSync(new URL('../../../fixtures/vehicle-in-stock-list.json', import.meta.url), 'utf8'),
).items as Vehicle[];
const swapFx = JSON.parse(
  readFileSync(new URL('../../../fixtures/vehicle-swap.json', import.meta.url), 'utf8'),
);
const swapLeasedFx: Vehicle = {
  ...returningFx,
  listPrice: '24000.00',
  mileageKm: 12,
  version: 5,
  returnId: undefined,
};
const afterSwapFx: Vehicle = {
  ...swapLeasedFx,
  status: 'IN_SERVICE',
  mileageKm: 7512,
  version: 6,
  contractId: null,
  leaseStartDate: null,
};
const replacementFx = stockFx.find((v) => v.id === swapFx.newVehicleId)!;
const leasedFx: Vehicle = { ...returningFx, mileageKm: 12, version: 5, returnId: undefined };
const returnUrl = `/fleet/${returningFx.id}`;
const golf = vehicles[0]!; // Volkswagen Golf, IN_STOCK
const manifest = fixture.remote;
const sold: Vehicle = { ...golf, status: 'SOLD', version: 3 };
const soldFx = JSON.parse(
  readFileSync(new URL('../../../fixtures/vehicle-sold.json', import.meta.url), 'utf8'),
) as Vehicle;
const golfName = `${golf.make} ${golf.model}`;
const suffix = ' · Fleet · erp-lab';

const users = {
  manager: { username: 'fleet', name: 'Fleet Manager', roles: ['fleet-manager'] },
  sales: { username: 'sales', name: 'Sales Rep', roles: ['sales'] },
};
type Role = keyof typeof users;

type Opts = {
  list?: number | Vehicle[] | ((url: URL) => Vehicle[]); // number: error status
  total?: number;
  detail?: number | Vehicle;
  write?: number; // status of POST status/mileage (default: succeeds)
  ret?: 400 | 403 | 409 | 422; // POST /vehicles/{id}/return (default: 201)
  swap?: 400 | 409 | 422; // POST /vehicles/{id}/swap (default: 201; afterwards the detail is the old car IN_SERVICE)
  create?: number | 'bad'; // POST /vehicles
  conflictReload?: Vehicle; // GET detail after the first 409
};

const problem = (status: number, extra: object = {}) => ({
  status,
  contentType: 'application/problem+json',
  json: { title: 'Problem', status, ...extra },
});

const many = (n: number): Vehicle[] =>
  Array.from({ length: n }, (_, i) => ({
    ...vehicles[i % vehicles.length]!,
    id: `0195f2a0-7c11-7a3e-9b10-${String(i).padStart(12, '0')}`,
  }));

function returnReply(o: Opts) {
  if (o.ret === 422)
    return problem(422, { detail: 'Odometer 11262 is below the recorded mileage 20000' });
  if (o.ret === 400)
    return problem(400, {
      errors: [{ field: 'damages[0].amount', message: 'Amount must be at most 20000.00' }],
    });
  if (o.ret) return problem(o.ret);
  return { status: 201, json: returnFx };
}

function swapReply(o: Opts) {
  if (o.swap === 422)
    return problem(422, {
      errors: [{ field: 'replacementVehicleId', message: 'The replacement is outside the band' }],
    });
  if (o.swap === 400)
    return problem(400, {
      errors: [{ field: 'damages[0].amount', message: 'Amount must be at most 20000.00' }],
    });
  if (o.swap) return problem(o.swap);
  return { status: 201, json: swapFx };
}

function writeReply(o: Opts, req: Request, state: { conflicts: number; swapped?: boolean }) {
  const detail = o.detail ?? golf;
  if (o.write) {
    if (o.write === 409) state.conflicts++;
    return problem(o.write);
  }
  const body = req.postDataJSON() as { status?: string; mileageKm?: number };
  const base = typeof detail === 'number' ? golf : detail;
  return { json: { ...base, ...body, version: base.version + 1 } };
}

function postReply(
  o: Opts,
  req: Request,
  pathname: string,
  state: { conflicts: number; swapped?: boolean },
) {
  if (/\/return$/.test(pathname)) return returnReply(o);
  if (/\/swap$/.test(pathname)) {
    const r = swapReply(o);
    if (r.status === 201) state.swapped = true;
    return r;
  }
  if (/\/(status|mileage)$/.test(pathname)) return writeReply(o, req, state);
  if (o.create === 'bad')
    return problem(400, { errors: [{ field: 'model', message: 'Model is not accepted' }] });
  if (o.create) return problem(o.create);
  return { status: 201, json: golf };
}

function detailReply(o: Opts, state: { conflicts: number; swapped?: boolean }) {
  const detail = o.detail ?? golf;
  if (typeof detail === 'number') return problem(detail);
  if (state.swapped) return { json: afterSwapFx };
  return { json: state.conflicts > 0 && o.conflictReload ? o.conflictReload : detail };
}

function getReply(o: Opts, url: URL, state: { conflicts: number; swapped?: boolean }) {
  if (/\/swaps\/[^/]+$/.test(url.pathname)) return { json: swapFx };
  if (/\/returns\/[^/]+$/.test(url.pathname)) return { json: returnFx };
  if (/\/vehicles\/[^/]+$/.test(url.pathname)) return detailReply(o, state);
  const l = o.list ?? many(6);
  if (typeof l === 'number') return problem(l);
  const items = typeof l === 'function' ? l(url) : l;
  return { json: { items, page: 0, size: 20, total: o.total ?? items.length } };
}

async function stub(page: Page, role: Role = 'manager', o: Opts = {}) {
  const state: { conflicts: number; swapped?: boolean } = { conflicts: 0 };
  await page.route('**/api/me', (r) => r.fulfill({ json: users[role] }));
  await page.route('**/remotes.json', (r) => r.fulfill({ json: [manifest] }));
  await page.route('**/api/fleet/**', (r) => {
    const req = r.request();
    const url = new URL(req.url());
    return r.fulfill(
      req.method() === 'POST' ? postReply(o, req, url.pathname, state) : getReply(o, url, state),
    );
  });
}

const LIST = /\/api\/fleet\/vehicles(\?.*)?$/;
const DETAIL = /\/api\/fleet\/vehicles\/[0-9a-f-]{36}$/;
const h1 = (page: Page, name?: string | RegExp) => page.getByRole('heading', { level: 1, name });
const live = (page: Page, role: 'alert' | 'status', text: string | RegExp) =>
  page.getByRole(role).filter({ hasText: text });
const detailUrl = `/fleet/${golf.id}`;

async function fillRegister(page: Page, model = 'Golf', vin = 'WVWZZZ1KZAW000001') {
  await page.getByLabel('VIN').fill(vin);
  await page.getByLabel('Make').fill('Volkswagen');
  await page.getByLabel('Model').fill(model);
  await page.getByLabel('Year').fill('2024');
  await page.getByLabel('List price').fill('28990.00');
  await page.getByLabel('Mileage').fill('12');
}
const submit = (page: Page) => page.getByRole('button', { name: /^register/i }).click();

type State = {
  name: string;
  h1: string;
  title: string;
  full?: boolean; // layout checks run on full states only (design D6)
  live?: { role: 'alert' | 'status'; text: string | RegExp };
  open: (page: Page) => Promise<() => void>; // returns release (a no-op unless a route is held)
};
const nothing = () => {};
const FIXED = new Date('2027-08-15T10:00:00Z');
async function openReturnForm(page: Page, damages: number, o: Opts = {}) {
  await page.clock.setFixedTime(FIXED);
  await stub(page, 'manager', { detail: leasedFx, ...o });
  await page.goto(returnUrl);
  await page.getByRole('button', { name: 'Record return', exact: true }).click();
  await expect(page.getByRole('dialog', { name: 'Record return' })).toBeVisible();
  await page.getByRole('textbox', { name: 'Odometer (km)' }).fill('11262');
  for (let n = 1; n <= damages; n++) {
    await page.getByRole('button', { name: 'Add damage' }).click();
    await page.getByRole('textbox', { name: `Damage ${n} description` }).fill(`Dent ${n}`);
    await page.getByRole('textbox', { name: `Damage ${n} amount (EUR)` }).fill('10.00');
  }
}
// The swap dialog (design D10) on a leased vehicle; `cars` are the in-stock vehicles the list stub answers.
async function openSwapForm(page: Page, o: Opts = {}, damages = 0, fillIn = true) {
  await page.clock.setFixedTime(new Date('2027-05-10T10:00:00Z'));
  await stub(page, 'manager', {
    detail: swapLeasedFx,
    list: () => stockFx.filter((v) => Number(v.listPrice) >= 21600 && Number(v.listPrice) <= 26400),
    ...o,
  });
  await page.goto(returnUrl);
  await expect(h1(page, golfName)).toBeVisible();
  await page.getByRole('button', { name: 'Swap vehicle', exact: true }).click();
  await expect(page.getByRole('dialog', { name: 'Swap vehicle' })).toBeVisible();
  if (!fillIn) return;
  await pick(
    page.getByRole('combobox', { name: 'Replacement vehicle' }),
    new RegExp(replacementFx.vin),
  );
  await page.getByRole('textbox', { name: 'Odometer (km)' }).fill('7512');
  for (let n = 1; n <= damages; n++) {
    await page.getByRole('button', { name: 'Add damage' }).click();
    await page.getByRole('textbox', { name: `Damage ${n} description` }).fill(`Dent ${n}`);
    await page.getByRole('textbox', { name: `Damage ${n} amount (EUR)` }).fill('10.00');
  }
}
const swapContinue = (page: Page) =>
  page.getByRole('dialog').getByRole('button', { name: 'Continue', exact: true }).click();
const swapConfirm = (page: Page) =>
  page.getByRole('dialog').getByRole('button', { name: 'Confirm', exact: true }).click();
const submitReturn = (page: Page) =>
  page.getByRole('dialog').getByRole('button', { name: 'Continue', exact: true }).click();
async function openMileageDialog(page: Page, o: Opts = {}) {
  await stub(page, 'manager', o);
  await page.goto(detailUrl);
  await page.getByRole('button', { name: 'Record mileage', exact: true }).click();
  await expect(page.getByRole('dialog', { name: 'Record mileage' })).toBeVisible();
  return page.getByRole('dialog', { name: 'Record mileage' });
}
const wrote = async (
  page: Page,
  write: number,
  role: 'alert',
  text: RegExp,
): Promise<State['live']> => {
  await stub(page, 'manager', { write });
  await page.goto(detailUrl);
  await page.getByRole('button', { name: 'Send to service' }).click();
  await expect(live(page, role, text)).toHaveCount(1);
  return { role, text };
};

const states: State[] = [
  {
    name: 'list loading',
    h1: 'Vehicles',
    title: `Loading: Vehicles${suffix}`,
    live: { role: 'status', text: /loading/i },
    open: async (page) => {
      await stub(page);
      const release = await holdRoute(page, LIST);
      await page.goto('/fleet');
      return release;
    },
  },
  {
    name: 'list empty',
    h1: 'Vehicles',
    title: `Vehicles${suffix}`,
    open: async (page) => {
      await stub(page, 'manager', { list: [] });
      await page.goto('/fleet');
      await expect(page.getByText('No vehicles yet')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list filter matches nothing',
    h1: 'Vehicles',
    title: `Vehicles${suffix}`,
    open: async (page) => {
      await stub(page, 'manager', { list: [] });
      await page.goto('/fleet?status=SOLD');
      await expect(page.getByText(/no vehicles match/i)).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list failing with 500',
    h1: 'Vehicles',
    title: `Error: Vehicles${suffix}`,
    live: { role: 'alert', text: /./ },
    open: async (page) => {
      await stub(page, 'manager', { list: 500 });
      await page.goto('/fleet');
      await expect(page.getByRole('button', { name: 'Retry' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list full with pager',
    h1: 'Vehicles',
    title: `Vehicles${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page, 'manager', { list: many(20), total: 45 });
      await page.goto('/fleet');
      await expect(page.getByRole('navigation', { name: 'Pages' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list full, read-only for sales',
    h1: 'Vehicles',
    title: `Vehicles${suffix}`,
    open: async (page) => {
      await stub(page, 'sales');
      await page.goto('/fleet');
      await expect(page.getByRole('link', { name: golf.vin })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'register form',
    h1: 'Register a vehicle',
    title: `Register a vehicle${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page);
      await page.goto('/fleet/new');
      await expect(page.getByLabel('VIN')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'register invalid',
    h1: 'Register a vehicle',
    title: `Register a vehicle${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page);
      await page.goto('/fleet/new');
      await fillRegister(page, '', 'SHORTVIN10');
      await submit(page);
      await expect(page.getByLabel('Model')).toHaveAttribute('aria-invalid', 'true');
      return nothing;
    },
  },
  {
    name: 'register after 400',
    h1: 'Register a vehicle',
    title: `Register a vehicle${suffix}`,
    open: async (page) => {
      await stub(page, 'manager', { create: 'bad' });
      await page.goto('/fleet/new');
      await fillRegister(page, 'Rejected');
      await submit(page);
      await expect(page.getByLabel('Model')).toHaveAccessibleDescription(/not accepted/);
      return nothing;
    },
  },
  {
    name: 'register after 409',
    h1: 'Register a vehicle',
    title: `Register a vehicle${suffix}`,
    open: async (page) => {
      await stub(page, 'manager', { create: 409 });
      await page.goto('/fleet/new');
      await fillRegister(page);
      await submit(page);
      await expect(page.getByText(/already registered/i)).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'register after 403',
    h1: 'Register a vehicle',
    title: `Register a vehicle${suffix}`,
    live: { role: 'alert', text: /not allowed/i },
    open: async (page) => {
      await stub(page, 'manager', { create: 403 });
      await page.goto('/fleet/new');
      await fillRegister(page);
      await submit(page);
      await expect(live(page, 'alert', /not allowed/i)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'register for sales',
    h1: 'Register a vehicle',
    title: `Register a vehicle${suffix}`,
    open: async (page) => {
      await stub(page, 'sales');
      await page.goto('/fleet/new');
      await expect(page.getByText(/only fleet managers can register vehicles/i)).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail loading',
    h1: 'Vehicle',
    title: `Loading: Vehicle${suffix}`,
    live: { role: 'status', text: /loading/i },
    open: async (page) => {
      await stub(page);
      const release = await holdRoute(page, DETAIL);
      await page.goto(detailUrl);
      return release;
    },
  },
  {
    name: 'detail 404',
    h1: 'Vehicle not found',
    title: `Vehicle not found${suffix}`,
    open: async (page) => {
      await stub(page, 'manager', { detail: 404 });
      await page.goto(detailUrl);
      await expect(page.getByRole('link', { name: /back to list/i })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail failing with 500',
    h1: 'Vehicle',
    title: `Error: Vehicle${suffix}`,
    live: { role: 'alert', text: /./ },
    open: async (page) => {
      await stub(page, 'manager', { detail: 500 });
      await page.goto(detailUrl);
      await expect(live(page, 'alert', /./)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail in stock',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page);
      await page.goto(detailUrl);
      await expect(page.getByRole('button', { name: 'Send to service' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail in stock, read-only for sales',
    h1: golfName,
    title: `${golfName}${suffix}`,
    open: async (page) => {
      await stub(page, 'sales');
      await page.goto(detailUrl);
      await expect(page.getByText(golf.vin)).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail sold',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page, 'manager', { detail: sold });
      await page.goto(detailUrl);
      await expect(page.getByText(sold.vin)).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail sold through a buyout',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page, 'manager', {
        detail: { ...soldFx, id: golf.id, make: golf.make, model: golf.model },
      });
      await page.goto(detailUrl);
      await expect(page.getByText('Sold on 2030-12-10 (buyout)')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with the sell dialog open',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page);
      await page.goto(detailUrl);
      await page.getByRole('button', { name: 'Mark as sold' }).click();
      await expect(page.getByRole('dialog')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail after 403 on a write',
    h1: golfName,
    title: `${golfName}${suffix}`,
    live: { role: 'alert', text: /not allowed/i },
    open: async (page) => {
      await wrote(page, 403, 'alert', /not allowed/i);
      return nothing;
    },
  },
  {
    name: 'detail after 409 on a write',
    h1: golfName,
    title: `${golfName}${suffix}`,
    live: { role: 'alert', text: /changed meanwhile/i },
    open: async (page) => {
      await wrote(page, 409, 'alert', /changed meanwhile/i);
      return nothing;
    },
  },
  {
    name: 'detail after 422 on a write',
    h1: golfName,
    title: `${golfName}${suffix}`,
    live: { role: 'alert', text: /./ },
    open: async (page) => {
      await wrote(page, 422, 'alert', /./);
      return nothing;
    },
  },
  {
    name: 'detail leased before the lease start',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await page.clock.setFixedTime(new Date('2026-12-31T22:30:00Z'));
      await stub(page, 'manager', { detail: leasedFx });
      await page.goto(returnUrl);
      await expect(page.getByText('A return is possible from 2027-01-01')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with the return form and two damage lines',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openReturnForm(page, 2);
      await expect(page.getByRole('textbox', { name: 'Damage 2 amount (EUR)' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with 10 damage lines',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openReturnForm(page, 10);
      await expect(page.getByText('Up to 10 damages')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with the Record mileage dialog open',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openMileageDialog(page);
      return nothing;
    },
  },
  {
    name: 'detail with the Record mileage dialog after an invalid reading',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      const dialog = await openMileageDialog(page);
      await dialog.getByLabel('Mileage reading').fill('1');
      await dialog.getByRole('button', { name: 'Save', exact: true }).click();
      await expect(dialog.getByLabel('Mileage reading')).toHaveAttribute('aria-invalid', 'true');
      return nothing;
    },
  },
  {
    name: 'detail with the Record mileage dialog after 409',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    live: { role: 'alert', text: /changed meanwhile/i },
    open: async (page) => {
      const dialog = await openMileageDialog(page, {
        write: 409,
        conflictReload: { ...golf, version: 1 },
      });
      await dialog.getByLabel('Mileage reading').fill(String(Number(golf.mileageKm) + 500));
      await dialog.getByRole('button', { name: 'Save', exact: true }).click();
      await expect(dialog.getByRole('alert')).toContainText(/changed meanwhile/i);
      return nothing;
    },
  },
  {
    name: 'detail with the Record return dialog open with two damage lines',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openReturnForm(page, 2);
      return nothing;
    },
  },
  {
    name: 'detail with the Record return dialog open with 10 damage lines',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openReturnForm(page, 10);
      return nothing;
    },
  },
  {
    name: 'detail with the Record return dialog after an invalid Continue',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openReturnForm(page, 1);
      await page.getByRole('textbox', { name: 'Odometer (km)' }).fill('');
      await submitReturn(page);
      await expect(page.getByRole('textbox', { name: 'Odometer (km)' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      return nothing;
    },
  },
  {
    name: 'detail with the Record return dialog on the confirmation step',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openReturnForm(page, 2);
      await submitReturn(page);
      await expect(page.getByRole('dialog')).toContainText('this cannot be undone');
      return nothing;
    },
  },
  {
    name: 'detail with the Record return dialog after 422',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openReturnForm(page, 1, { ret: 422 });
      await submitReturn(page);
      await page.getByRole('dialog').getByRole('button', { name: 'Confirm', exact: true }).click();
      await expect(page.getByRole('textbox', { name: 'Odometer (km)' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      return nothing;
    },
  },
  {
    name: 'detail with the Swap vehicle dialog open with replacements',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openSwapForm(page, {}, 0, false);
      await page.getByRole('combobox', { name: 'Replacement vehicle' }).click();
      await expect(page.getByRole('option', { name: / · / })).not.toHaveCount(0);
      await page.keyboard.press('Escape');
      await expect(page.getByRole('option')).toHaveCount(0); // the list has left the page
      return nothing;
    },
  },
  {
    name: 'detail with the Swap vehicle dialog open with none in the band',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openSwapForm(page, { list: [] }, 0, false);
      await expect(page.getByRole('dialog')).toContainText('No vehicle in stock between');
      return nothing;
    },
  },
  {
    name: 'detail with the Swap vehicle dialog and one damage line',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openSwapForm(page, {}, 1);
      await expect(page.getByRole('textbox', { name: 'Damage 1 amount (EUR)' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with the Swap vehicle dialog after an invalid submit',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openSwapForm(page, {}, 1);
      await page.getByRole('textbox', { name: 'Odometer (km)' }).fill('');
      await swapContinue(page);
      await expect(page.getByRole('textbox', { name: 'Odometer (km)' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      return nothing;
    },
  },
  {
    name: 'detail with the Swap vehicle dialog on the confirmation step',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openSwapForm(page, {}, 1);
      await swapContinue(page);
      await expect(page.getByRole('dialog')).toContainText('This cannot be undone');
      await expect(
        page.getByRole('dialog').getByRole('button', { name: 'Swap vehicle' }),
      ).toHaveCount(0);
      return nothing;
    },
  },
  {
    name: 'detail with the Swap vehicle dialog after 409',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    live: { role: 'alert', text: /changed meanwhile/i },
    open: async (page) => {
      await openSwapForm(page, { swap: 409 }, 1);
      await swapContinue(page);
      await swapConfirm(page);
      await expect(page.getByRole('dialog').getByRole('alert')).toContainText(/changed meanwhile/i);
      return nothing;
    },
  },
  {
    name: 'detail with the Swap vehicle dialog after 422',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openSwapForm(page, { swap: 422 }, 1);
      await swapContinue(page);
      await swapConfirm(page);
      await expect(page.getByRole('combobox', { name: 'Replacement vehicle' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      return nothing;
    },
  },
  {
    name: 'detail after a successful swap',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await openSwapForm(page, {}, 1);
      await swapContinue(page);
      await swapConfirm(page);
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(page.getByText(/Vehicle swapped\. The contract now uses/)).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail leased for a sales user',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await page.clock.setFixedTime(new Date('2027-05-10T10:00:00Z'));
      await stub(page, 'sales', { detail: swapLeasedFx });
      await page.goto(returnUrl);
      await expect(page.getByText(swapLeasedFx.vin as string)).toBeVisible();
      await expect(page.getByRole('button', { name: 'Swap vehicle' })).toHaveCount(0);
      return nothing;
    },
  },
  {
    name: 'detail after a damaged return announced Vehicle sent to service',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    live: { role: 'status', text: 'Vehicle sent to service' },
    open: async (page) => {
      await page.clock.install({ time: FIXED });
      let n = 0;
      await stub(page, 'manager', { detail: returningFx });
      await page.route(DETAIL, (r) =>
        r.fulfill({
          json:
            n++ < 3
              ? returningFx
              : { ...returningFx, status: 'IN_SERVICE', returnId: undefined, version: 7 },
        }),
      );
      await page.goto(returnUrl);
      await expect(page.getByText(/Return recorded\. Waiting/)).toBeVisible();
      await page.clock.runFor(6000);
      await expect(live(page, 'status', 'Vehicle sent to service')).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail with a recorded return while waiting',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await page.clock.setFixedTime(FIXED);
      await stub(page, 'manager', { detail: returningFx });
      await page.goto(returnUrl);
      await expect(page.getByText(/Return recorded\. Waiting for the final invoice/)).toBeVisible();
      await expect(page.getByRole('table', { name: 'Damages' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with a recorded return after the wait ran out',
    h1: golfName,
    title: `${golfName}${suffix}`,
    full: true,
    open: async (page) => {
      await page.clock.install({ time: FIXED });
      await stub(page, 'manager', { detail: returningFx });
      await page.goto(returnUrl);
      await expect(page.getByText(/Return recorded\. Waiting for the final invoice/)).toBeVisible();
      await page.clock.runFor(31_000);
      await expect(page.getByRole('button', { name: 'Refresh' })).toBeVisible();
      return nothing;
    },
  },
];

const levels = (page: Page) =>
  page.evaluate(() =>
    [...document.querySelectorAll('h1,h2,h3,h4,h5,h6')].map((h) => Number(h.localName[1])),
  );

for (const s of states) {
  test.describe(s.name, () => {
    const run = async (page: Page, body: () => Promise<void>) => {
      const release = await s.open(page);
      try {
        await expect(h1(page, s.h1)).toBeVisible();
        await body();
      } finally {
        release();
      }
    };

    test(`Heading in every state: ${s.name} @audit`, async ({ page }) =>
      run(page, async () => {
        await expect(h1(page)).toHaveCount(1);
        const ls = await levels(page);
        expect(ls[0]).toBe(1);
        ls.forEach((l, i) => expect(l).toBeLessThanOrEqual((ls[i - 1] ?? 0) + 1));
        await expect(page).toHaveTitle(s.title);
        if (s.live) await expect(live(page, s.live.role, s.live.text)).toHaveCount(1);
      }));

    test(`One main on every screen: ${s.name} @audit`, async ({ page }) =>
      run(page, async () => {
        await expect(page.getByRole('main')).toHaveCount(1);
        await expect(page.getByRole('banner')).toHaveAccessibleName('erp-lab');
        await expect(page.getByRole('navigation', { name: 'Modules' })).toHaveCount(1);
        await expect(page.getByRole('banner')).toHaveCount(1);
      }));

    test(`No violations: ${s.name} @audit`, async ({ page }) =>
      run(page, async () => {
        await page.setViewportSize({ width: 1280, height: 800 });
        const measured = await expectTextContrast(page, 5);
        await expectNonTextContrast(page, 3);
        await expectNoA11yViolations(page, measured);
        await expectInteractiveRoles(page);
        await expectTargetSize(page, 24);
      }));

    if (s.full) {
      test(`320 px wide: ${s.name} @audit`, async ({ page }) =>
        run(page, async () => {
          await page.setViewportSize({ width: 320, height: 800 });
          await expectNoPageScroll(page);
          await expectTargetSize(page, 24);
        }));

      test(`Spacing override: ${s.name} @audit`, async ({ page }) =>
        run(page, async () => {
          await page.setViewportSize({ width: 1280, height: 800 });
          await expectNoClippedText(page);
        }));

      for (const size of [
        { width: 1280, height: 800 },
        { width: 640, height: 800 },
      ]) {
        test(`Focus not obscured at ${size.width}x${size.height}: ${s.name} @audit`, async ({
          page,
        }) =>
          run(page, async () => {
            await page.setViewportSize(size);
            // A resize can restart the sheet animation; focus is checked once it is at rest.
            await page.waitForFunction(() =>
              [...document.querySelectorAll('dialog[open]')].every((d) =>
                d.getAnimations({ subtree: true }).every((a) => a.playState !== 'running'),
              ),
            );
            await expectFocusNotObscured(page);
          }));
      }
    }
  });
}

// ---- Tables ----

test('Captions and headers @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/fleet');
  const table = page.getByRole('table', { name: 'Vehicles' });
  await expect(table).toBeVisible();
  await expect(table.locator('caption')).toHaveCount(1);
  const heads = table.locator('th');
  expect(await heads.count()).toBeGreaterThan(0);
  for (const th of await heads.all()) await expect(th).toHaveAttribute('scope', 'col');
});

test('Overflowing table @audit', async ({ page }) => {
  await stub(page);
  await page.setViewportSize({ width: 320, height: 800 });
  await page.goto('/fleet');
  const region = page.getByRole('region', { name: 'Vehicles' });
  await expect(region).toBeVisible();
  await expect(region).toHaveAttribute('tabindex', '0');
  await page.setViewportSize({ width: 1280, height: 800 });
  await expect(page.getByRole('region', { name: 'Vehicles' })).toHaveCount(0);
  await expect(page.locator('main [tabindex="0"]:not(button)')).toHaveCount(0);
});

test('Table row links @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/fleet');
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
  await page.goto('/fleet');
  for (const [status, text] of [
    ['IN_STOCK', /in stock/i],
    ['LEASED', /leased/i],
  ] as const) {
    const v = vehicles.find((x) => x.status === status)!;
    await expect(page.getByRole('row').filter({ hasText: v.vin })).toContainText(text);
  }
});

// ---- Error identification ----

test('Every form: invalid submit on the vehicle form @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/fleet/new');
  await fillRegister(page, '', 'SHORTVIN10');
  await submit(page);
  for (const name of ['VIN', 'Model']) {
    const field = page.getByLabel(name, { exact: true });
    await expect(field).toHaveAttribute('aria-invalid', 'true');
    const described = await field.getAttribute('aria-describedby');
    expect(described).toBeTruthy();
    await expect(page.locator(`#${described!.split(' ')[0]}`)).not.toHaveText('');
    await expect(field).not.toHaveAccessibleDescription('');
  }
  await expect(page.getByLabel('Make')).not.toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByLabel('Make')).not.toHaveAttribute('aria-describedby', /.+/);
  await expect(page.getByLabel('VIN')).toBeFocused();
});

test('Every form: invalid mileage reading on the detail @audit', async ({ page }) => {
  await stub(page);
  await page.goto(detailUrl);
  await page.getByRole('button', { name: 'Record mileage', exact: true }).click();
  const dialog = page.getByRole('dialog', { name: 'Record mileage' });
  const field = dialog.getByLabel('Mileage reading');
  await field.fill('1');
  await dialog.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(dialog).toBeVisible();
  await expect(field).toHaveAttribute('aria-invalid', 'true');
  await expect(field).not.toHaveAccessibleDescription('');
});

test('Write rejected @audit', async ({ page }) => {
  await stub(page, 'manager', {
    write: 409,
    conflictReload: { ...golf, status: 'IN_SERVICE', version: 1 },
  });
  await page.goto(detailUrl);
  await page.getByRole('button', { name: 'Send to service' }).click();
  await expect(live(page, 'alert', /changed meanwhile/i)).toHaveCount(1);
  await expect(page.getByText('In service').first()).toBeVisible();
});

// ---- Document title ----

test('Title follows the screen @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/fleet');
  await expect(page).toHaveTitle(`Vehicles${suffix}`);
  await page.getByRole('link', { name: golf.vin }).click();
  await expect(page).toHaveTitle(`${golfName}${suffix}`);
  await page.getByRole('link', { name: /back to list/i }).click();
  await expect(page).toHaveTitle(`Vehicles${suffix}`);
  await page.unroute('**/api/fleet/**');
  await stub(page, 'manager', { detail: 404 });
  await page.goto(`/fleet/${'0'.repeat(8)}-0000-4000-8000-000000000000`);
  await expect(page).toHaveTitle(`Vehicle not found${suffix}`);
});

// ---- Focus after navigation ----

test('From the shell into a module @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/');
  await expect(h1(page, /^Good (morning|afternoon|evening), /)).toBeVisible();
  await page
    .getByRole('navigation', { name: 'Modules' })
    .getByRole('link', { name: 'Fleet' })
    .click();
  await expect(h1(page, 'Vehicles')).toBeFocused();
});

test('Link to a detail @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/fleet');
  await page.getByRole('link', { name: golf.vin }).click();
  await expect(h1(page, golfName)).toBeFocused();
});

test('First load @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/fleet');
  await expect(h1(page, 'Vehicles')).toBeVisible();
  await expect(page.getByRole('link', { name: golf.vin })).toBeVisible();
  await expect(h1(page)).not.toBeFocused();
});

test('Filter keeps focus @audit', async ({ page }) => {
  await stub(page, 'manager', {
    list: (u) => (u.searchParams.get('status') === 'LEASED' ? many(2) : many(6)),
  });
  await page.goto('/fleet');
  const filter = page.getByRole('combobox', { name: 'Status' });
  await expect(page.getByRole('link', { name: golf.vin })).toBeVisible();
  await pick(filter, 'Leased');
  await expect(page).toHaveURL(/status=/);
  await expect(page.getByRole('table').getByRole('row')).toHaveCount(3); // header + 2
  await expect(filter).toBeFocused();
});

// ---- Confirmation dialog ----

async function openSellDialog(page: Page, o: Opts = {}) {
  await stub(page, 'manager', o);
  await page.goto(detailUrl);
  const opener = page.getByRole('button', { name: 'Mark as sold' });
  await opener.focus();
  await page.keyboard.press('Enter');
  const dialog = page.getByRole('dialog');
  await expect(dialog).toBeVisible();
  return { opener, dialog };
}

test('Dialog is named by its heading @audit', async ({ page }) => {
  const { dialog } = await openSellDialog(page);
  const name = (await dialog.getByRole('heading').first().innerText()).trim();
  expect(name).not.toBe('');
  await expect(dialog).toHaveAccessibleName(name);
});

test('Escape @audit', async ({ page }) => {
  let posts = 0;
  page.on('request', (r) => r.method() === 'POST' && posts++);
  const { opener, dialog } = await openSellDialog(page);
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(opener).toBeFocused();
  expect(posts).toBe(0);
  await expect(page.getByText('In stock').first()).toBeVisible();
});

test('Cancel returns focus to Mark as sold @audit', async ({ page }) => {
  const { opener, dialog } = await openSellDialog(page);
  await dialog.getByRole('button', { name: 'Cancel' }).click();
  await expect(dialog).toBeHidden();
  await expect(opener).toBeFocused();
});

test('Focus stays inside @audit', async ({ page }) => {
  const { dialog } = await openSellDialog(page);
  // A native modal dialog hands focus to the browser UI (activeElement is the body) at its ends; that is not an escape.
  const inside = () =>
    dialog.evaluate(
      (d) =>
        d.contains(document.activeElement) ||
        document.activeElement === document.body ||
        document.activeElement === document.documentElement,
    );
  expect(await inside()).toBe(true);
  for (let i = 0; i < 6; i++) {
    await page.keyboard.press('Tab');
    expect(await inside()).toBe(true);
  }
  for (let i = 0; i < 6; i++) {
    await page.keyboard.press('Shift+Tab');
    expect(await inside()).toBe(true);
  }
});

test('Confirm @audit', async ({ page }) => {
  const { dialog } = await openSellDialog(page);
  await dialog.getByRole('button', { name: 'Confirm' }).click();
  await expect(dialog).toBeHidden();
  await expect(h1(page, golfName)).toBeFocused();
  await expect(live(page, 'status', /vehicle sold/i)).toHaveCount(1);
});

// ---- Status messages ----

test('Loading then failure @audit', async ({ page }) => {
  await stub(page, 'manager', { list: 500 });
  const release = await holdRoute(page, LIST);
  await page.goto('/fleet');
  await expect(live(page, 'status', /loading/i)).toHaveCount(1);
  release();
  await expect(live(page, 'alert', /./)).toHaveCount(1);
  await expect(live(page, 'status', /loading/i)).toHaveCount(0);
});

test('Success after save @audit', async ({ page }) => {
  await stub(page);
  await page.goto(detailUrl);
  await page.getByRole('button', { name: 'Record mileage', exact: true }).click();
  const dialog = page.getByRole('dialog', { name: 'Record mileage' });
  await dialog.getByLabel('Mileage reading').fill(String(Number(golf.mileageKm) + 500));
  await dialog.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(h1(page, golfName)).toBeFocused();
  await expect(live(page, 'status', /mileage recorded/i)).toHaveCount(1);
  await expect(page.getByRole('alert')).toHaveCount(0);
});

test('Error inside a dialog @audit', async ({ page }) => {
  const dialog = await openMileageDialog(page, { write: 403 });
  await dialog.getByLabel('Mileage reading').fill(String(Number(golf.mileageKm) + 500));
  await dialog.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(dialog.getByRole('alert')).toContainText(/not allowed/i);
  await expect(page.getByRole('alert').filter({ hasText: /./ })).toHaveCount(1);
  await expect(dialog.getByLabel('Mileage reading')).toHaveValue(
    String(Number(golf.mileageKm) + 500),
  );
});

test('Status moved is announced once @audit', async ({ page }) => {
  await stub(page);
  await page.goto(detailUrl);
  await page.getByRole('button', { name: 'Send to service' }).click();
  await expect(live(page, 'status', /status changed to/i)).toHaveCount(1);
});

test('Result count after it settles @audit', async ({ page }) => {
  await stub(page, 'manager', {
    list: (u) => (u.searchParams.get('status') === 'IN_STOCK' ? many(3) : many(2)),
  });
  await page.goto('/fleet');
  await expect(page.getByRole('link', { name: golf.vin }).first()).toBeVisible();
  const release = await holdRoute(page, /status=IN_STOCK/);
  await pick(page.getByRole('combobox', { name: 'Status' }), 'In stock');
  await expect(live(page, 'status', '3 vehicles')).toHaveCount(0);
  const arrived = page.waitForResponse((r) => r.url().includes('status=IN_STOCK'));
  release();
  await arrived;
  await expect(live(page, 'status', '3 vehicles')).toHaveCount(0); // not before 500 ms of quiet
  await expect(live(page, 'status', '3 vehicles')).toHaveCount(1, { timeout: 3000 });
  await expect(page.getByText('3 vehicles')).toHaveCount(1); // in no second region
});

test('Heading changes after loading @audit', async ({ page }) => {
  await stub(page);
  await page.goto(detailUrl);
  await expect(h1(page, golfName)).toBeVisible();
  await expect(live(page, 'status', golfName)).toHaveCount(1);
});

// ---- Forced colours ----

test('Forced colours @forced', async ({ page }) => {
  await stub(page);
  await page.goto(detailUrl);
  await expect(h1(page, golfName)).toBeVisible();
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

test('Return form fields are named and the total is not announced @audit', async ({ page }) => {
  await openReturnForm(page, 3);
  for (const n of [1, 2, 3]) {
    await expect(page.getByRole('textbox', { name: `Damage ${n} description` })).toBeVisible();
    await expect(page.getByRole('textbox', { name: `Damage ${n} amount (EUR)` })).toBeVisible();
    await expect(page.getByRole('button', { name: `Remove damage ${n}` })).toBeVisible();
  }
  const total = page.getByText('30.00').first();
  await expect(total).toBeVisible();
  await expect(
    total.locator(
      'xpath=ancestor-or-self::*[@role="status" or @role="alert" or @aria-live or self::output]',
    ),
  ).toHaveCount(0);
});

test('Back in stock is announced once @audit', async ({ page }) => {
  await page.clock.install({ time: FIXED });
  let n = 0;
  await stub(page, 'manager', { detail: returningFx });
  await page.route(DETAIL, (r) =>
    r.fulfill({
      json:
        n++ < 3
          ? returningFx
          : { ...returningFx, status: 'IN_STOCK', returnId: undefined, version: 7 },
    }),
  );
  await page.goto(returnUrl);
  await expect(page.getByText(/Return recorded\. Waiting/)).toBeVisible();
  await page.clock.runFor(6000);
  await expect(live(page, 'status', 'Vehicle back in stock')).toHaveCount(1);
  await page.clock.runFor(6000);
  await expect(live(page, 'status', 'Vehicle back in stock')).toHaveCount(1);
});

test('Sent to service is announced once @audit', async ({ page }) => {
  await page.clock.install({ time: FIXED });
  let n = 0;
  await stub(page, 'manager', { detail: returningFx });
  await page.route(DETAIL, (r) =>
    r.fulfill({
      json:
        n++ < 3
          ? returningFx
          : { ...returningFx, status: 'IN_SERVICE', returnId: undefined, version: 7 },
    }),
  );
  await page.goto(returnUrl);
  await expect(page.getByText(/Return recorded\. Waiting/)).toBeVisible();
  await page.clock.runFor(6000);
  await expect(live(page, 'status', 'Vehicle sent to service')).toHaveCount(1);
  await page.clock.runFor(6000);
  await expect(live(page, 'status', 'Vehicle sent to service')).toHaveCount(1);
  await expect(live(page, 'status', 'Vehicle back in stock')).toHaveCount(0);
});
