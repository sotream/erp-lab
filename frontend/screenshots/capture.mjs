/* global window, document, requestAnimationFrame */
import { spawn } from 'node:child_process';
import { mkdirSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { createConnection } from 'node:net';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from '@playwright/test';

const root = join(dirname(fileURLToPath(import.meta.url)), '../..');
const outDir = process.env.SCREENSHOT_OUT
  ? resolve(process.env.SCREENSHOT_OUT)
  : join(root, 'docs/screenshots');
// SCREENSHOT_THEME=dark renders the dark theme; SCREENSHOT_ONLY=a,b limits the screens (for previews)
const theme = process.env.SCREENSHOT_THEME === 'dark' ? 'dark' : 'light';
const only = process.env.SCREENSHOT_ONLY?.split(',');

const fixtures = JSON.parse(
  readFileSync(join(root, 'frontend/screenshots/fixtures/fleet.json'), 'utf8'),
);
const user = JSON.parse(
  readFileSync(join(root, 'frontend/screenshots/fixtures/user.json'), 'utf8'),
);
const read = (f) =>
  JSON.parse(readFileSync(join(root, 'frontend/screenshots/fixtures', f), 'utf8'));
const cust = read('customers.json');
const users = {
  fleet: user,
  sales: read('sales.json'),
  credit: read('credit.json'),
  accountant: read('accountant.json'),
};
// SCREENSHOT_SHARED_FIXTURES points the shared fixtures at another folder (the tests use a broken copy)
const sharedDir =
  (process.env.SCREENSHOT_SHARED_FIXTURES && resolve(process.env.SCREENSHOT_SHARED_FIXTURES)) ||
  join(root, 'frontend/fixtures');
const readShared = (f) => JSON.parse(readFileSync(join(sharedDir, f), 'utf8'));
const invoiceOverdue = readShared('invoice-overdue.json');
const invoiceFinal = readShared('invoice-final-late.json');
const invoiceList = read('billing.json');
const remotes = JSON.parse(readFileSync(join(root, 'frontend/shell/public/remotes.json'), 'utf8'));
const quoteFixture = readShared('quote-worked-example.json');
const invoiceSwap = readShared('invoice-swap.json');
const contractSwapped = readShared('contract-swapped.json');
const swap = readShared('vehicle-swap.json');
const invoiceBuyout = readShared('invoice-buyout.json');
// the contract of the buyout story while it is still signed (the contracts e2e builds the same shape)
const contractSigned = { ...readShared('contract-bought-out.json'), status: 'SIGNED', version: 3 };
for (const k of ['buyout', 'closedAt', 'finalInvoiceId']) delete contractSigned[k];
const inStock = readShared('vehicle-in-stock-list.json').items;
// the leased car of the swap story: the Fleet e2e builds it the same way (band 21600.00 to 26400.00)
const leasedCar = {
  ...readShared('vehicle-returning.json'),
  listPrice: '24000.00',
  leaseListPrice: '24000.00',
  mileageKm: 12,
  returnId: null,
};
const cents = (v) => {
  if (!/^\d+(\.\d{1,2})?$/.test(v)) throw new Error(`unexpected money value: ${v}`);
  const [i, f = ''] = v.split('.');
  return Number(i) * 100 + Number(f.padEnd(2, '0'));
};
const contractsRemote = remotes.find((r) => r.name === 'contracts');
const billingRemote = remotes.find((r) => r.name === 'billing');
const { vehicles } = fixtures;
const { customers, applications } = cust;
const inReview = applications.find((a) => a.status === 'IN_REVIEW');
const approved = applications.find((a) => a.status === 'APPROVED');
const approvedCustomer = customers.find((c) => c.id === approved.customerId);
// a draft for an existing approved application; the terms are the worked example, the schedule is its fixture
const draft = {
  id: '0195f2a0-7c11-7a3e-9b40-000000000001',
  customerName: approvedCustomer.companyName,
  vehicle: { ...approved.vehicle, listPrice: '24000.00' },
  termMonths: 48,
  downPayment: '4800.00',
  residualPercent: '30',
  kmPerYear: 15000,
  startDate: '2027-01-01',
  ...Object.fromEntries(
    ['residualValue', 'annualRate', 'monthlyPayment', 'totalPayments', 'totalInterest'].map((k) => [
      k,
      quoteFixture[k],
    ]),
  ),
  status: 'DRAFT',
  cancellation: null,
  version: 0,
  schedule: quoteFixture.schedule,
};
const detailVehicle = vehicles.find((v) => v.status === 'IN_STOCK');

// waits until the page has stopped scrolling (scrollTop unchanged for 10 animation frames)
const settleScroll = (p) =>
  p.waitForFunction(
    () =>
      new Promise((done) => {
        let last = -1;
        let still = 0;
        const tick = () => {
          const y = document.scrollingElement.scrollTop;
          still = y === last ? still + 1 : 0;
          last = y;
          if (still >= 10) done(true);
          else requestAnimationFrame(tick);
        };
        tick();
      }),
  );
// scroll an element to the top of the viewport, leaving the header's height above it
const scrollUnderHeader = (loc) =>
  loc.evaluate((el) => {
    el.scrollIntoView({ block: 'start' });
    window.scrollBy(0, -90);
  });

// throws unless the whole dialog lies inside the viewport
async function insideViewport(p, dialog, name) {
  const box = await dialog.boundingBox();
  const vp = p.viewportSize();
  if (
    !box ||
    box.x < 0 ||
    box.y < 0 ||
    box.x + box.width > vp.width ||
    box.y + box.height > vp.height
  )
    throw new Error(`${name} is not inside the viewport: ${JSON.stringify(box)}`);
}

const phone = { width: 390, height: 844 };

// opens "Record payment" and checks the prefilled date; the fixed clock cannot be changed from outside
async function openPaymentDialog(p) {
  await p.getByRole('button', { name: 'Record payment' }).waitFor({ timeout: 30_000 });
  await p.getByRole('button', { name: 'Record payment' }).click();
  const value = await p.getByLabel('Payment date').inputValue();
  if (value !== '2031-01-12') throw new Error(`Payment date is ${value}, not 2031-01-12`);
}

const screens = [
  {
    name: 'shell-home',
    user: 'accountant',
    clock: true,
    path: '/',
    ready: (p) => p.getByText('Select a module'),
  },
  {
    name: 'shell-home-dark',
    user: 'accountant',
    clock: true,
    scheme: 'dark',
    path: '/',
    ready: (p) => p.getByText('Select a module'),
  },
  // the VIN is a table cell; the detail page may repeat it, so first() keeps it strict-mode safe
  {
    name: 'fleet-list',
    user: 'fleet',
    path: '/fleet',
    ready: (p) => p.getByText(vehicles[0].vin).first(),
  },
  {
    name: 'fleet-detail',
    user: 'fleet',
    path: `/fleet/${detailVehicle.id}`,
    ready: async (p) => {
      await p.getByText(detailVehicle.vin).first().waitFor({ timeout: 30_000 });
      return p.getByRole('button', { name: 'Send to service' });
    },
  },
  {
    name: 'customers-list',
    user: 'sales',
    path: '/customers',
    ready: (p) => p.getByRole('link', { name: 'Nordlicht Logistik GmbH' }),
  },
  {
    name: 'application-detail',
    user: 'credit',
    path: `/customers/applications/${inReview.id}`,
    ready: (p) => p.getByRole('link', { name: 'Olena Koval' }),
  },
  {
    name: 'contract-detail',
    user: 'sales',
    path: `/contracts/${draft.id}`,
    ready: (p) => p.getByRole('heading', { name: 'Contract', exact: true }),
  },
  {
    name: 'calculator',
    user: 'sales',
    path: '/contracts/calculator',
    ready: async (p) => {
      const values = {
        listPrice: '24000',
        downPayment: '4800',
        termMonths: '48',
        residualPercent: '30',
        kmPerYear: '15000',
      };
      for (const [name, value] of Object.entries(values))
        await p.locator(`[name="${name}"]`).fill(value);
      await p.getByRole('button', { name: 'Calculate' }).click();
      const result = p.getByRole('heading', { name: 'Result' });
      await result.waitFor({ timeout: 30_000 });
      // the form fills the first screen: bring the result up so the numbers are in the shot
      await result.evaluate((el) => {
        el.scrollIntoView({ block: 'start' });
        window.scrollBy(0, -90); // leave the header's height above the heading
      });
      await settleScroll(p);
      return result;
    },
  },
  {
    name: 'billing-list',
    user: 'accountant',
    clock: true,
    path: '/billing',
    // customer names repeat, so wait for the link to the overdue invoice
    ready: (p) => p.locator(`a[href="/billing/invoices/${invoiceOverdue.id}"]`),
  },
  {
    name: 'invoice-overdue',
    user: 'accountant',
    clock: true,
    path: `/billing/invoices/${invoiceOverdue.id}`,
    ready: async (p) => {
      const waive = p.getByRole('button', { name: 'Waive late fees' });
      await waive.waitFor({ timeout: 30_000 });
      // the payment form lives in a dialog: open it, check the prefilled date, close it before the shot
      await openPaymentDialog(p);
      await p.keyboard.press('Escape');
      await p.getByRole('dialog').waitFor({ state: 'detached' });
      await scrollUnderHeader(waive);
      await settleScroll(p);
      return waive;
    },
  },
  {
    name: 'invoice-final',
    user: 'accountant',
    clock: true,
    path: `/billing/invoices/${invoiceFinal.id}`,
    ready: async (p) => {
      await p.getByText('Late-return rent', { exact: true }).waitFor({ timeout: 30_000 });
      const heading = p.getByRole('heading', { name: 'Return' });
      await scrollUnderHeader(heading);
      await settleScroll(p);
      return heading;
    },
  },
  {
    name: 'swap-dialog',
    user: 'fleet',
    clock: true,
    path: `/fleet/${leasedCar.id}`,
    ready: async (p) => {
      await p.getByText(leasedCar.vin).first().waitFor({ timeout: 30_000 });
      await p.getByRole('button', { name: 'Swap vehicle', exact: true }).click({ timeout: 30_000 });
      const dialog = p.getByRole('dialog', { name: 'Swap vehicle' });
      await dialog.waitFor({ timeout: 30_000 });
      const picker = p.getByRole('combobox', { name: 'Replacement vehicle' });
      await picker.click({ timeout: 15_000 });
      // the options load after the dialog opens
      const car = p.getByRole('option', {
        name: new RegExp(inStock.find((v) => v.id === swap.newVehicleId).vin),
      });
      await car.waitFor({ timeout: 15_000 }).catch(() => {
        throw new Error(`replacement ${swap.newVehicleId} is not offered in the swap dialog`);
      });
      await car.click();
      await p.getByLabel('Odometer (km)').fill(String(swap.odometerKm));
      await p.getByRole('button', { name: 'Add damage' }).click();
      await p.getByLabel('Damage 1 description').fill(swap.damages[0].description);
      await p.getByLabel('Damage 1 amount (EUR)').fill(swap.damages[0].amount);
      await insideViewport(p, dialog, 'swap dialog');
      return dialog;
    },
  },
  {
    name: 'contract-swaps',
    user: 'sales',
    clock: true,
    path: `/contracts/${contractSwapped.id}`,
    ready: async (p) => {
      const heading = p.getByRole('heading', { name: 'Vehicle swaps' });
      await heading.waitFor({ timeout: 30_000 });
      await scrollUnderHeader(heading);
      await settleScroll(p);
      return heading;
    },
  },
  {
    name: 'invoice-swap',
    user: 'accountant',
    clock: true,
    path: `/billing/invoices/${invoiceSwap.id}`,
    ready: async (p) => {
      const heading = p.getByRole('heading', { name: 'Swap', exact: true });
      await heading.waitFor({ timeout: 30_000 });
      await scrollUnderHeader(heading);
      await settleScroll(p);
      return heading;
    },
  },
  {
    name: 'contract-buyout-dialog',
    user: 'sales',
    clock: true,
    // the context route answers this id with the swapped contract: this page gets the signed one
    stub: (p) =>
      p.route(`**/api/contracts/${contractSigned.id}`, (route) =>
        route.fulfill({ json: contractSigned }),
      ),
    path: `/contracts/${contractSigned.id}`,
    ready: async (p) => {
      await p.getByRole('button', { name: 'Buy out vehicle' }).click({ timeout: 30_000 });
      const dialog = p.getByRole('dialog', { name: 'Buy out vehicle' });
      await dialog.waitFor({ timeout: 30_000 });
      await insideViewport(p, dialog, 'buyout dialog');
      return dialog;
    },
  },
  {
    name: 'invoice-buyout',
    user: 'accountant',
    clock: true,
    path: `/billing/invoices/${invoiceBuyout.id}`,
    ready: async (p) => {
      const heading = p.getByRole('heading', { name: 'Buyout', exact: true });
      await heading.waitFor({ timeout: 30_000 });
      await scrollUnderHeader(heading);
      await settleScroll(p);
      return heading;
    },
  },
  {
    name: 'payment-sheet-phone',
    user: 'accountant',
    clock: true,
    viewport: phone,
    path: `/billing/invoices/${invoiceOverdue.id}`,
    ready: async (p) => {
      await openPaymentDialog(p);
      // the opener click scrolled the page: put the page behind the sheet back at the top
      await p.evaluate(() => window.scrollTo(0, 0));
      await settleScroll(p);
      return p.getByRole('dialog');
    },
  },
];

const manifest = [fixtures.remote, cust.remote, contractsRemote, billingRemote];

const servers = [];
const stopServers = () => {
  for (const s of servers) {
    try {
      process.kill(-s.pid, 'SIGTERM');
    } catch {
      /* already gone */
    }
  }
};
for (const sig of ['SIGINT', 'SIGTERM']) {
  process.on(sig, () => {
    stopServers();
    process.exit(1);
  });
}

const listening = (port) =>
  new Promise((resolve) => {
    const s = createConnection({ port, host: '127.0.0.1' });
    s.once('connect', () => (s.destroy(), resolve(true)));
    s.once('error', () => resolve(false));
  });

async function waitUp(url) {
  for (let i = 0; i < 240; i++) {
    try {
      if ((await fetch(url)).status === 200) return;
    } catch {
      /* not up yet */
    }
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error(`${url} did not become ready`);
}

async function startServers() {
  for (const port of [3000, 3001, 3002, 3003, 3004]) {
    if (await listening(port)) {
      throw new Error(
        `port ${port} is already in use: stop that server or set SCREENSHOT_BASE_URL to use it`,
      );
    }
  }
  for (const name of ['shell', 'fleet', 'customers', 'contracts', 'billing']) {
    servers.push(
      spawn('pnpm', ['--filter', name, 'dev'], {
        cwd: join(root, 'frontend'),
        stdio: 'ignore',
        detached: true,
      }),
    );
  }
  await Promise.all([3000, 3001, 3002, 3003, 3004].map((p) => waitUp(`http://127.0.0.1:${p}`)));
  return 'http://localhost:3000'; // the remote's dev server only accepts the localhost origin
}

function fleetApi(route) {
  const url = new URL(route.request().url());
  const rest = url.pathname.replace(/^.*\/api\/fleet/, '');
  const one = rest.match(/^\/vehicles\/([^/]+)$/);
  if (one) {
    const id = decodeURIComponent(one[1]);
    const v = id === leasedCar.id ? leasedCar : vehicles.find((x) => x.id === id);
    return v
      ? route.fulfill({ json: v })
      : route.fulfill({ status: 404, json: { title: 'Not found' } });
  }
  const status = url.searchParams.get('status');
  const page = Number(url.searchParams.get('page') ?? 0);
  const size = Number(url.searchParams.get('size') ?? 20);
  const min = url.searchParams.get('minListPrice');
  const max = url.searchParams.get('maxListPrice');
  if (min && max) {
    const band = inStock.filter(
      (v) => cents(v.listPrice) >= cents(min) && cents(v.listPrice) <= cents(max),
    );
    return route.fulfill({
      json: { items: band.slice(page * size, (page + 1) * size), page, size, total: band.length },
    });
  }
  const all = vehicles.filter((v) => !status || v.status === status);
  return route.fulfill({
    json: { items: all.slice(page * size, (page + 1) * size), page, size, total: all.length },
  });
}

function customersApi(route) {
  const url = new URL(route.request().url());
  const one = url.pathname.match(/\/api\/customers\/([^/]+)$/);
  if (one) {
    const c = customers.find((x) => x.id === decodeURIComponent(one[1]));
    return c
      ? route.fulfill({ json: c })
      : route.fulfill({ status: 404, json: { title: 'Not found' } });
  }
  const q = (url.searchParams.get('q') ?? '').toLowerCase();
  const all = customers.filter((c) =>
    [c.firstName, c.lastName, c.companyName, c.email].join(' ').toLowerCase().includes(q),
  );
  return route.fulfill({ json: { items: all, page: 0, size: 20, total: all.length } });
}

function applicationsApi(route) {
  const url = new URL(route.request().url());
  const one = url.pathname.match(/\/api\/applications\/([^/]+)$/);
  if (one) {
    const a = applications.find((x) => x.id === decodeURIComponent(one[1]));
    return a
      ? route.fulfill({ json: a })
      : route.fulfill({ status: 404, json: { title: 'Not found' } });
  }
  const status = url.searchParams.get('status');
  const all = applications.filter((a) => !status || a.status === status);
  return route.fulfill({ json: { items: all, page: 0, size: 20, total: all.length } });
}

function contractsApi(route) {
  const url = new URL(route.request().url());
  if (url.pathname.endsWith('/api/quotes')) return route.fulfill({ json: quoteFixture });
  const one = url.pathname.match(/\/api\/contracts\/([^/]+)$/);
  if (one && decodeURIComponent(one[1]) === draft.id) return route.fulfill({ json: draft });
  if (one && decodeURIComponent(one[1]) === contractSwapped.id)
    return route.fulfill({ json: contractSwapped });
  if (one) return route.fulfill({ status: 404, json: { title: 'Not found' } });
  const row = { ...draft, schedule: undefined };
  const rows = [row].filter(
    (r) => !url.searchParams.get('status') || r.status === url.searchParams.get('status'),
  );
  return route.fulfill({ json: { items: rows, page: 0, size: 20, total: rows.length } });
}

function billingApi(route) {
  const url = new URL(route.request().url());
  const one = url.pathname.match(/\/api\/billing\/invoices\/([^/]+)$/);
  if (one) {
    const id = decodeURIComponent(one[1]);
    const found = [invoiceOverdue, invoiceFinal, invoiceSwap, invoiceBuyout].find(
      (x) => x.id === id,
    );
    return found
      ? route.fulfill({ json: found })
      : route.fulfill({ status: 404, json: { title: 'Not found' } });
  }
  if (!url.pathname.endsWith('/api/billing/invoices'))
    return route.fulfill({ status: 404, json: { title: 'Not found' } });
  const status = url.searchParams.get('status');
  const all = invoiceList
    .filter((i) => !status || i.status === status)
    .sort((a, b) => a.dueDate.localeCompare(b.dueDate));
  return route.fulfill({ json: { items: all, page: 0, size: 20, total: all.length } });
}

// two consecutive shots must be byte-equal, else the page was still settling
async function stableShot(page, name) {
  let shot = await page.screenshot({ animations: 'disabled' });
  for (let tries = 0; tries < 5; tries++) {
    await page.waitForTimeout(100);
    const next = await page.screenshot({ animations: 'disabled' });
    if (next.equals(shot)) return next;
    shot = next;
  }
  throw new Error(`${name}: screenshot never became stable`);
}

async function main() {
  const baseURL = process.env.SCREENSHOT_BASE_URL || (await startServers());
  mkdirSync(outDir, { recursive: true });
  const browser = await chromium.launch();
  try {
    const context = await browser.newContext({
      baseURL,
      viewport: { width: 1440, height: 900 },
      colorScheme: theme,
      reducedMotion: 'reduce',
    });
    await context.route('**/remotes.json', (route) => route.fulfill({ json: manifest }));
    await context.route('**/api/fleet/**', fleetApi);
    await context.route('**/api/customers**', customersApi);
    await context.route('**/api/applications**', applicationsApi);
    await context.route('**/api/quotes', contractsApi);
    await context.route('**/api/contracts**', contractsApi);
    await context.route('**/api/billing/**', billingApi);
    for (const { name, user: who, clock, scheme, viewport, path, ready, stub } of screens) {
      if (only && !only.includes(name)) continue;
      const page = await context.newPage();
      await page.setViewportSize(viewport ?? { width: 1440, height: 900 });
      if (clock) await page.clock.setFixedTime(new Date('2031-01-12T09:00:00Z'));
      await page.route('**/api/me', (route) => route.fulfill({ json: users[who] }));
      await page.emulateMedia({ colorScheme: scheme ?? theme });
      await stub?.(page);
      await page.goto(path);
      await (await ready(page)).waitFor({ timeout: 30_000 });
      await page.evaluate(() => document.fonts.ready);
      await page.waitForLoadState('networkidle');
      await page.evaluate(async () => {
        await Promise.all(document.getAnimations().map((a) => a.finished.catch(() => {})));
        await new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r)));
      });
      const shot = await stableShot(page, name);
      const tmp = join(outDir, `.${name}.tmp.png`);
      try {
        writeFileSync(tmp, shot);
        renameSync(tmp, join(outDir, `${name}.png`));
      } finally {
        rmSync(tmp, { force: true });
      }
      await page.close();
    }
  } finally {
    await browser.close();
  }
}

try {
  await main();
} catch (err) {
  console.error(err);
  process.exitCode = 1;
} finally {
  stopServers();
}
