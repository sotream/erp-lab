// Full-stack scenarios: real Keycloak login page, shell origin, gateway, fleet-service.
// Env (loaded from .env by scripts/infra.test.sh): SHELL_PORT, KEYCLOAK_PORT, ERP_DEV_PASSWORD,
// KEYCLOAK_ADMIN, KEYCLOAK_ADMIN_PASSWORD.
// Keycloak lives under /auth on the shell origin (browser flows) and on the loopback-only Keycloak port (admin API
// and admin console only). `kc` is the Keycloak port origin: nothing a browser does for a user may touch it.
import { readFileSync } from 'node:fs';
import http from 'node:http';
import { type Browser, type Page } from '@playwright/test';
import {
  expect,
  test,
  expectFocusNotObscured,
  expectNoA11yViolations,
  expectNoClippedText,
  expectNoPageScroll,
  expectNonTextContrast,
  expectTargetSize,
  expectTextContrast,
} from '@erp/a11y-testing';

const shellPort = process.env.SHELL_PORT ?? '3000';
const kcPort = process.env.KEYCLOAK_PORT ?? '8180';
const shell = `http://localhost:${shellPort}`;
const kc = `http://localhost:${kcPort}`;
const kcAuth = `${kc}/auth`;
const SHELL_LOGOUT = `${shell}/auth/realms/erp-lab/protocol/openid-connect/logout`;
const password = process.env.ERP_DEV_PASSWORD ?? 'erp-dev-local';
const LOGIN = '/oauth2/authorization/keycloak';
const ALLOWLIST = JSON.parse(
  readFileSync(new URL('../../../infra/auth-allowlist.json', import.meta.url), 'utf8'),
) as {
  rows: { path: string; expect: 'proxied' | '404' | 'shell'; accept?: string; status?: number }[];
};
const TRICK = /;|\.\.|\/\/|%2[eEfF]|%5[cC]/;
const JWT = /eyJ[\w-]{10,}\.[\w-]{10,}\.[\w-]*/;

const roleOf = {
  sales: 'sales',
  credit: 'credit-officer',
  fleet: 'fleet-manager',
  accountant: 'accountant',
  admin: 'admin',
} as const;

async function fillKeycloak(page: Page, user: string, pass: string) {
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(pass);
  await page.locator('#kc-login').click();
}

async function signIn(page: Page, user: string) {
  await page.goto(LOGIN);
  // [4.1 sign-in failure] the gateway ends the round trip at /?login=ok; the shell then removes the marker.
  const callback = page.waitForResponse((r) =>
    r.url().startsWith(`${shell}/login/oauth2/code/keycloak`),
  );
  await fillKeycloak(page, user, password);
  expect((await callback).headers()['location']).toBe('/?login=ok');
  await expect(page).toHaveURL(`${shell}/`);
  await expect(page.getByRole('button', { name: 'Sign out' })).toBeVisible();
}

// Real end of logout: the POST /logout redirect reaches Keycloak's logout endpoint, the browser comes back to
// the shell signed out and the shell sends it to the login form again.
async function signOut(page: Page) {
  await Promise.all([
    page.waitForRequest((r) => r.url().startsWith(SHELL_LOGOUT)),
    page.getByRole('button', { name: 'Sign out' }).click(),
  ]);
  await expect(page.locator('#username')).toBeVisible();
}

// Request target sent as is: fetch and Playwright's request would normalise dot-segments and %2e away.
function raw(path: string, accept = '*/*') {
  return new Promise<{ status: number; headers: http.IncomingHttpHeaders; body: string }>(
    (resolve, reject) => {
      const req = http.request(
        {
          host: '127.0.0.1',
          port: Number(shellPort),
          path,
          headers: { host: `localhost:${shellPort}`, accept },
        },
        (res) => {
          let body = '';
          res.on('data', (c) => (body += c));
          res.on('end', () => resolve({ status: res.statusCode ?? 0, headers: res.headers, body }));
        },
      );
      req.on('error', reject);
      req.end();
    },
  );
}
// Keycloak serves static files only under its real resource version token: read it off the login page.
async function resolveRows(request: Page['request']) {
  const html = await (await request.get(`${shell}${LOGIN}`)).text();
  const version = /\/auth\/resources\/([^/"']+)\//.exec(html)?.[1];
  expect(version, 'the login page names the Keycloak resource version').toBeTruthy();
  return ALLOWLIST.rows.map((r) => ({
    ...r,
    path: r.path.replace('/auth/resources/x/', `/auth/resources/${version}/`),
  }));
}

// A wrong password counts towards the brute-force lockout (5 failures): clear it so shared users stay usable.
async function clearBruteForce(request: Page['request'], username: string) {
  const auth = { Authorization: `Bearer ${await adminToken(request)}` };
  const users = await request.get(
    `${kcAuth}/admin/realms/erp-lab/users?username=${username}&exact=true`,
    { headers: auth },
  );
  const id = ((await users.json()) as { id: string }[])[0]?.id;
  await request.delete(`${kcAuth}/admin/realms/erp-lab/attack-detection/brute-force/users/${id}`, {
    headers: auth,
  });
}
test.afterEach(async ({ request }, info) => {
  if (/wrong password|Login actions/i.test(info.title)) await clearBruteForce(request, 'fleet');
});

const isShellPage = (body: string) => body.includes('<div id="root"');

async function adminToken(request: Page['request']) {
  const admin = process.env.KEYCLOAK_ADMIN ?? 'admin';
  const adminPass = process.env.KEYCLOAK_ADMIN_PASSWORD ?? 'admin-local';
  const res = await request.post(`${kcAuth}/realms/master/protocol/openid-connect/token`, {
    form: { client_id: 'admin-cli', grant_type: 'password', username: admin, password: adminPass },
  });
  expect(res.ok()).toBe(true);
  return ((await res.json()) as { access_token: string }).access_token;
}

async function me(page: Page) {
  return page.request.get('/api/me', { maxRedirects: 0 });
}

async function freshPage(browser: Browser) {
  const context = await browser.newContext();
  return { context, page: await context.newPage() };
}

test('Successful login', async ({ browser }) => {
  const { context, page } = await freshPage(browser);
  const bodies: string[] = [];
  const requested: string[] = [];
  page.on('request', (r) => requested.push(r.url()));
  page.on('response', async (r) => {
    if (!r.url().startsWith(shell)) return;
    const headers = await r.allHeaders();
    delete headers['set-cookie']; // session cookies legitimately hold tokens
    bodies.push(JSON.stringify(headers));
    try {
      bodies.push(await r.text());
    } catch {
      /* redirects have no body */
    }
  });
  await signIn(page, 'fleet');
  await page.waitForLoadState('networkidle');
  const session = (await context.cookies(shell)).find((c) => c.name === 'ERP_SESSION');
  expect(session?.httpOnly).toBe(true);
  expect(session?.sameSite).toBe('Lax');
  for (const b of bodies) expect(b).not.toMatch(JWT);
  expect(requested.filter((u) => u.startsWith(kc))).toEqual([]); // nothing went to the Keycloak port
  expect(requested.some((u) => u.startsWith(`${shell}/auth/realms/erp-lab/`))).toBe(true);
  expect(await page.evaluate(() => document.cookie)).not.toContain('ERP_SESSION');
  await context.close();
});

// openspec tenant-identity: the tenant comes from the realm's tenant_id user attribute.
for (const [user, tenant, name] of [
  ['fleet', 'acme', 'Acme Leasing'],
  ['beta-fleet', 'beta', 'Beta Fleet'],
] as const) {
  test(`Tenant of ${user}`, async ({ browser }) => {
    const { context, page } = await freshPage(browser);
    await signIn(page, user);
    await expect(page.getByTestId('tenant-name')).toHaveText(name);
    expect((await (await me(page)).json()).tenant).toMatchObject({ id: tenant, name });
    await context.close();
  });
}

// openspec tenant-settings: an admin edits their own tenant in the shell; another tenant stays out of reach.
test('Tenant settings: own tenant only', async ({ browser }) => {
  const { context, page } = await freshPage(browser);
  await signIn(page, 'admin');
  await page.getByRole('link', { name: 'Settings' }).click();
  await page.getByRole('textbox', { name: 'Logo initials' }).fill('zz');
  await page.getByRole('combobox', { name: 'Accent' }).click();
  await page.getByRole('option', { name: 'Forest' }).click();
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('status')).toHaveText('Settings saved');
  await expect(page.locator('html')).toHaveAttribute('data-accent', 'forest');
  await expect(page.locator('.brand-mark')).toHaveText('ZZ');
  await page.reload();
  await expect(page.locator('html')).toHaveAttribute('data-accent', 'forest');
  expect((await page.request.get(`${shell}/api/tenants/beta`)).status()).toBe(403);
  expect(await (await page.request.get(`${shell}/api/tenants`)).json()).toHaveLength(1);
  // put the demo look back
  await page.getByRole('link', { name: 'Settings' }).click();
  await page.getByRole('textbox', { name: 'Logo initials' }).fill('AL');
  await page.getByRole('combobox', { name: 'Accent' }).click();
  await page.getByRole('option', { name: 'Terracotta' }).click();
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByRole('status')).toHaveText('Settings saved');
  await context.close();
  const other = await freshPage(browser);
  await signIn(other.page, 'beta-sales');
  expect((await other.page.request.get(`${shell}/api/tenants/beta`)).status()).toBe(403); // not an admin
  await expect(other.page.getByRole('link', { name: 'Settings' })).toHaveCount(0);
  await other.context.close();
});

test('Account without a tenant', async ({ browser }) => {
  const { context, page } = await freshPage(browser);
  await signIn(page, 'no-tenant');
  await expect(page.getByRole('heading', { name: 'No access' })).toBeVisible();
  expect((await me(page)).status()).toBe(403);
  await context.close();
});

test('Wrong password', async ({ browser }) => {
  const { context, page } = await freshPage(browser);
  await page.goto(LOGIN);
  await fillKeycloak(page, 'fleet', 'definitely-wrong');
  await expect(page.getByText(/invalid username or password/i)).toBeVisible();
  expect(page.url().startsWith(`${shell}/auth/`)).toBe(true);
  // The gateway may hold a pre-login session for the OAuth state; what matters is nobody is signed in.
  expect((await me(page)).status()).toBe(401);
  await context.close();
});

// [4.1 sign-in failure] Spec "Abandoned login": Back from the login page never ends in "Sign-in failed".
test('Abandoned login', async ({ browser }) => {
  const { context, page } = await freshPage(browser);
  await page.goto(`${shell}/`);
  await expect(page.locator('#username')).toBeVisible();
  for (let i = 0; i < 2; i++) {
    await page.goBack();
    await expect(page.locator('#username')).toBeVisible();
    expect(page.url().startsWith(`${shell}/auth/realms/erp-lab/`)).toBe(true);
    await expect(page.getByRole('heading', { name: 'Sign-in failed' })).toHaveCount(0);
  }
  await context.close();
});

// [2.1 brute force] Spec "Lockout": serial, and the user is unlocked in finally so no other test is affected.
test.describe('Lockout', () => {
  test.describe.configure({ mode: 'serial' });

  test('Lockout', async ({ browser, request }) => {
    const token = await adminToken(request);
    const auth = { Authorization: `Bearer ${token}` };
    const users = await request.get(
      `${kcAuth}/admin/realms/erp-lab/users?username=lockout&exact=true`,
      {
        headers: auth,
      },
    );
    expect(users.ok()).toBe(true);
    const id = ((await users.json()) as { id: string }[])[0]?.id;
    expect(id, 'user lockout exists').toBeTruthy();
    const { context, page } = await freshPage(browser);
    const generic = page.getByText(/invalid username or password/i);
    try {
      await page.goto(LOGIN);
      for (let i = 0; i < 5; i++) {
        await fillKeycloak(page, 'lockout', 'definitely-wrong');
        await expect(generic).toBeVisible();
      }
      await fillKeycloak(page, 'lockout', password); // the right password, but the account is locked
      await expect(generic).toBeVisible(); // same message: the lockout is not revealed
      expect(page.url().startsWith(`${shell}/auth/`)).toBe(true);
      expect((await me(page)).status()).toBe(401);
    } finally {
      const del = await request.delete(
        `${kcAuth}/admin/realms/erp-lab/attack-detection/brute-force/users/${id}`,
        { headers: auth },
      );
      expect(del.status()).toBe(204);
    }
    await page.goto(LOGIN);
    await fillKeycloak(page, 'lockout', password);
    await expect(page).toHaveURL(`${shell}/`); // unlocked: the right password signs in
    await context.close();
  });
});

// [3.1 login theme] Spec frontend-shell "Branded login".
test('Branded login', async ({ browser }) => {
  const { context, page } = await freshPage(browser);
  const notFound: string[] = [];
  page.on('response', (r) => {
    if (r.status() === 404) notFound.push(r.url());
  });
  await page.goto(LOGIN);
  await expect(page.locator('#username')).toBeVisible();
  await page.waitForLoadState('networkidle');
  await page.evaluate(() => document.fonts.ready);
  await expect(page).toHaveTitle('Sign in · erp-lab');
  await expect(page.getByRole('heading', { level: 1, name: 'Sign in' })).toBeVisible();
  await expect(page.getByText('erp-lab', { exact: true }).first()).toBeVisible();
  expect(await page.locator('svg path').count(), 'the erp-lab mark is inline').toBeGreaterThan(0);
  const look = await page.evaluate(() => {
    const probe = document.createElement('div');
    probe.style.background = 'var(--color-paper)';
    document.body.append(probe);
    const paper = getComputedStyle(probe).backgroundColor;
    probe.remove();
    return {
      paper,
      body: getComputedStyle(document.body).backgroundColor,
      family: getComputedStyle(document.body).fontFamily,
      inter: document.fonts.check('16px Inter'),
      loaded: [...document.fonts].some((f) => f.family.includes('Inter') && f.status === 'loaded'),
    };
  });
  expect(look.paper, 'tokens.css is loaded (--color-paper resolves)').not.toBe('rgba(0, 0, 0, 0)');
  expect(look.body, 'page background is the paper colour').toBe(look.paper);
  expect(look.family).toMatch(/^"?Inter/);
  expect(look.inter && look.loaded, 'Inter is loaded').toBe(true);
  expect(notFound, 'no request of the login page answers 404').toEqual([]);
  await context.close();
});

// [3.1 login theme] Spec accessibility "Login and wrong password": 1280 and 320 px, before and after the error.
for (const width of [1280, 320]) {
  test(`Login and wrong password at ${width}px`, async ({ browser }) => {
    const context = await browser.newContext({ viewport: { width, height: 800 } });
    const page = await context.newPage();
    const audit = async () => {
      const measured = await expectTextContrast(page, 5);
      await expectNonTextContrast(page, 3);
      await expectNoA11yViolations(page, measured);
      await expectTargetSize(page, 24);
      await expectNoClippedText(page);
      await expectFocusNotObscured(page);
      if (width === 320) await expectNoPageScroll(page);
    };
    await page.goto(LOGIN);
    await expect(page.locator('#username')).toBeVisible();
    await expect(page.getByLabel('Username or email')).toBeVisible();
    await expect(page.getByLabel('Password', { exact: true })).toBeVisible();
    await audit();
    await fillKeycloak(page, 'fleet', 'definitely-wrong');
    const alert = page.getByRole('alert').filter({ hasText: /invalid username or password/i });
    await expect(alert).toBeVisible();
    const id = await alert.getAttribute('id');
    expect(id, 'the alert has an id to describe the fields').toBeTruthy();
    for (const field of ['#username', '#password']) {
      await expect(page.locator(field)).toHaveAttribute('aria-invalid', 'true');
      await expect(page.locator(field)).toHaveAttribute(
        'aria-describedby',
        new RegExp(`(^|\\s)${id}(\\s|$)`),
      );
    }
    await expect(page.locator('#username')).toBeFocused();
    await audit();
    await context.close();
  });
}

test('Logout through the shell origin', async ({ browser }) => {
  const { context, page } = await freshPage(browser);
  const logoutUrls: string[] = [];
  const toKeycloakPort: string[] = [];
  page.on('request', (r) => {
    if (r.url().startsWith(SHELL_LOGOUT)) logoutUrls.push(r.url());
    if (r.url().startsWith(kc)) toKeycloakPort.push(r.url());
  });
  await signIn(page, 'fleet');
  await signOut(page);
  expect(logoutUrls).toHaveLength(1);
  expect(toKeycloakPort).toEqual([]);
  const q = new URL(logoutUrls[0] ?? '').searchParams;
  expect(q.get('id_token_hint')).toMatch(JWT);
  expect(q.get('post_logout_redirect_uri')?.startsWith(shell)).toBe(true);
  expect((await me(page)).status()).toBe(401);
  await page.goto(LOGIN);
  await expect(page.locator('#password')).toBeVisible(); // Keycloak session ended: asks for the password
  await context.close();
});

// Spec "Logout" with an ID token older than its lifetime. The ID token lives as long as the access token
// (5 minutes). Instead of waiting 5 minutes, this test shortens the realm's access token lifespan to 10 s
// through the admin API (test stack only, restored in finally), signs in, waits it out, then signs out.
test('Logout with an expired ID token', async ({ browser, request }) => {
  test.setTimeout(120_000);
  const auth = { Authorization: `Bearer ${await adminToken(request)}` };
  const realmUrl = `${kcAuth}/admin/realms/erp-lab`;
  const original = (
    (await (await request.get(realmUrl, { headers: auth })).json()) as {
      accessTokenLifespan: number;
    }
  ).accessTokenLifespan;
  const setLifespan = (s: number) =>
    request.put(realmUrl, { headers: auth, data: { accessTokenLifespan: s } });
  expect((await setLifespan(10)).ok()).toBe(true);
  const { context, page } = await freshPage(browser);
  try {
    const logoutUrls: string[] = [];
    page.on('request', (r) => {
      if (r.url().includes('/protocol/openid-connect/logout')) logoutUrls.push(r.url());
    });
    await signIn(page, 'fleet');
    await page.waitForTimeout(12_000); // ID token is now past its exp
    await signOut(page);
    expect(logoutUrls).toHaveLength(1);
    expect(new URL(logoutUrls[0] ?? '').searchParams.get('id_token_hint')).toMatch(JWT);
    expect((await me(page)).status()).toBe(401);
    await page.goto(LOGIN);
    await expect(page.locator('#password')).toBeVisible();
  } finally {
    await setLifespan(original);
    await context.close();
  }
});

for (const [user, role] of Object.entries(roleOf)) {
  test(`Each dev user can sign in: ${user}`, async ({ browser }) => {
    const { context, page } = await freshPage(browser);
    await signIn(page, user);
    const res = await me(page);
    expect(res.status()).toBe(200);
    const body = (await res.json()) as { username: string; roles: string[] };
    expect(body.username).toBe(user);
    expect(body.roles).toEqual([role]);
    await context.close();
  });
}

test('Login starts on the shell origin', async ({ request }) => {
  const res = await request.get(LOGIN, { maxRedirects: 0 });
  expect(res.status()).toBe(302);
  const location = new URL(res.headers()['location'] ?? '');
  expect(location.origin).toBe(shell);
  expect(location.pathname).toBe('/auth/realms/erp-lab/protocol/openid-connect/auth');
  expect(location.searchParams.get('redirect_uri')).toBe(`${shell}/login/oauth2/code/keycloak`);
});

test('Fleet manager round trip', async ({ browser }) => {
  const vin = `TST${String(Date.now() * 10000 + Math.floor(Math.random() * 10000)).slice(-14)}`;
  const a = await freshPage(browser);
  await signIn(a.page, 'fleet');
  await a.page.goto('/fleet');
  await a.page
    .getByRole('main')
    .getByRole('link', { name: /Add vehicle|Register a vehicle/ })
    .click();
  await a.page.getByLabel('VIN').fill(vin);
  await a.page.getByLabel('Make').fill('Volkswagen');
  await a.page.getByLabel('Model').fill('Golf');
  await a.page.getByLabel('Year').fill('2024');
  await a.page.getByLabel('List price').fill('28990.00');
  await a.page.getByLabel('Mileage').fill('12');
  await a.page.getByRole('button', { name: 'Register vehicle' }).click();
  await expect(a.page.getByText(vin).first()).toBeVisible();
  await signOut(a.page);
  expect((await me(a.page)).status()).toBe(401);
  await a.context.close();

  const b = await freshPage(browser);
  await signIn(b.page, 'sales');
  const list = await b.page.request.get('/api/fleet/vehicles?size=100');
  expect(await list.text()).toContain(vin);
  await b.context.close();
});

test('Sales is read-only end to end', async ({ browser }) => {
  const { context, page } = await freshPage(browser);
  await signIn(page, 'sales');
  await page.goto('/fleet');
  const main = page.getByRole('main');
  await expect(main.getByRole('table')).toBeVisible();
  await expect(main.getByRole('link').first()).toBeVisible(); // at least one vehicle row
  await expect(main.getByRole('link', { name: /Add vehicle|Register a vehicle/ })).toHaveCount(0);
  await context.close();
});

async function registerVehicle(page: Page, vin: string) {
  await page.goto('/fleet');
  await page
    .getByRole('main')
    .getByRole('link', { name: /Add vehicle|Register a vehicle/ })
    .click();
  await page.getByLabel('VIN').fill(vin);
  await page.getByLabel('Make').fill('Volkswagen');
  await page.getByLabel('Model').fill('Golf');
  await page.getByLabel('Year').fill('2024');
  await page.getByLabel('List price').fill('28990.00');
  await page.getByLabel('Mileage').fill('12');
  await page.getByRole('button', { name: 'Register vehicle' }).click();
  await expect(page.getByText(vin).first()).toBeVisible();
}

test('Customer flow end to end', async ({ browser }) => {
  const stamp = String(Date.now());
  const vin = `TST${(stamp + String(Math.floor(Math.random() * 10000))).slice(-14)}`;
  const lastName = `E2E${stamp}`;

  const f = await freshPage(browser);
  await signIn(f.page, 'fleet');
  await registerVehicle(f.page, vin);
  await f.context.close();

  const s = await freshPage(browser);
  await signIn(s.page, 'sales');
  await s.page.goto('/customers');
  await s.page
    .getByRole('main')
    .getByRole('link', { name: /Register customer/ })
    .click();
  await s.page.getByLabel('First name').fill('Erin');
  await s.page.getByLabel('Last name').fill(lastName);
  await s.page.getByLabel('Date of birth').fill('1990-05-17');
  await s.page.getByLabel('Email').fill(`erin.${stamp}@example.com`);
  await s.page.getByRole('button', { name: /^register/i }).click();
  await expect(s.page.getByRole('heading', { name: new RegExp(lastName) })).toBeVisible();
  await s.page.getByRole('link', { name: 'New application' }).click();
  await expect(s.page.getByRole('heading', { name: 'New application' })).toBeVisible();
  await s.page.getByRole('combobox', { name: 'Vehicle' }).click();
  await s.page.getByRole('option', { name: new RegExp(vin) }).click();
  await s.page.getByLabel('Term (months)').fill('36');
  await s.page.getByLabel('Down payment').fill('1000.00'); // below 10 % of the list price: IN_REVIEW
  await s.page.getByLabel('Monthly income').fill('10000.00');
  await s.page.getByLabel('Monthly obligations').fill('0.00');
  await s.page.getByRole('button', { name: 'Submit application' }).click();
  await expect(s.page).toHaveURL(/\/customers\/applications\/[\w-]+$/);
  const appPath = new URL(s.page.url()).pathname;
  await expect(s.page.getByText('In review').first()).toBeVisible();
  await signOut(s.page);
  await s.context.close();

  const c = await freshPage(browser);
  await signIn(c.page, 'credit');
  await c.page.goto('/customers/applications');
  await c.page.locator(`a[href="${appPath}"]`).click();
  await c.page.getByRole('button', { name: 'Decide', exact: true }).click();
  const decide = c.page.getByRole('dialog', { name: 'Decide application' });
  await decide.getByRole('textbox', { name: 'Reason' }).fill('Verified income manually');
  await decide.getByRole('button', { name: 'Approve', exact: true }).click();
  const main = c.page.getByRole('main');
  await expect(main.getByText('Approved').first()).toBeVisible();
  await expect(main.getByText('credit', { exact: true })).toBeVisible();

  // Approval alone does not reserve the vehicle: that belongs to the contract saga.
  const list = await c.page.request.get(`/api/fleet/vehicles?size=100&status=IN_STOCK`);
  const vehicle = ((await list.json()) as { items: { id: string; vin: string }[] }).items.find(
    (v) => v.vin === vin,
  );
  expect(vehicle).toBeDefined();
  const one = await c.page.request.get(`/api/fleet/vehicles/${vehicle?.id}`);
  expect(((await one.json()) as { status: string }).status).toBe('IN_STOCK');
  await c.context.close();
});

for (const [user, visible] of [
  ['sales', true],
  ['credit', true],
  ['accountant', true],
  ['admin', true],
  ['fleet', false],
] as const) {
  test(`Customers visible by role: ${user}`, async ({ browser }) => {
    const { context, page } = await freshPage(browser);
    await signIn(page, user);
    await expect(page.getByRole('navigation').getByRole('link', { name: 'Customers' })).toHaveCount(
      visible ? 1 : 0,
    );
    await context.close();
  });
}

// Registers a vehicle (fleet), a customer and a 36-month application below 10 % down (sales, IN_REVIEW), then
// approves it as credit. Returns the application path `/customers/applications/<id>`.
async function approvedApplication(browser: Browser): Promise<{ appPath: string; vin: string }> {
  const stamp = String(Date.now());
  const vin = `TST${(stamp + String(Math.floor(Math.random() * 10000))).slice(-14)}`;
  const f = await freshPage(browser);
  await signIn(f.page, 'fleet');
  await registerVehicle(f.page, vin);
  await f.context.close();

  const s = await freshPage(browser);
  await signIn(s.page, 'sales');
  await s.page.goto('/customers');
  await s.page
    .getByRole('main')
    .getByRole('link', { name: /Register customer/ })
    .click();
  await s.page.getByLabel('First name').fill('Erin');
  await s.page.getByLabel('Last name').fill(`Lease${stamp}`);
  await s.page.getByLabel('Date of birth').fill('1990-05-17');
  await s.page.getByLabel('Email').fill(`erin.${stamp}@example.com`);
  await s.page.getByRole('button', { name: /^register/i }).click();
  await s.page.getByRole('link', { name: 'New application' }).click();
  await s.page.getByRole('combobox', { name: 'Vehicle' }).click();
  await s.page.getByRole('option', { name: new RegExp(vin) }).click();
  await s.page.getByLabel('Term (months)').fill('36');
  await s.page.getByLabel('Down payment').fill('1000.00');
  await s.page.getByLabel('Monthly income').fill('10000.00');
  await s.page.getByLabel('Monthly obligations').fill('0.00');
  await s.page.getByRole('button', { name: 'Submit application' }).click();
  await expect(s.page).toHaveURL(/\/customers\/applications\/[\w-]+$/);
  const appPath = new URL(s.page.url()).pathname;
  await s.context.close();

  const c = await freshPage(browser);
  await signIn(c.page, 'credit');
  await c.page.goto(appPath);
  await c.page.getByRole('button', { name: 'Decide', exact: true }).click();
  const decide = c.page.getByRole('dialog', { name: 'Decide application' });
  await decide.getByRole('textbox', { name: 'Reason' }).fill('Verified income manually');
  await decide.getByRole('button', { name: 'Approve', exact: true }).click();
  await expect(c.page.getByRole('main').getByText('Approved').first()).toBeVisible();
  await c.context.close();
  return { appPath, vin };
}

test('Contract flow end to end', async ({ browser }) => {
  const { appPath } = await approvedApplication(browser);

  const s = await freshPage(browser);
  await signIn(s.page, 'sales');
  await s.page.goto(appPath);
  await s.page.getByRole('link', { name: 'Prepare contract' }).click();
  await expect(s.page).toHaveURL(/\/contracts\/new\?applicationId=/);
  await s.page.getByLabel(/residual percent/i).fill('30');
  await s.page.getByLabel(/km per year/i).fill('15000');
  await s.page.getByRole('button', { name: /^prepare contract/i }).click();
  await expect(s.page).toHaveURL(/\/contracts\/[\w-]+$/);
  await expect(s.page.getByText('Draft', { exact: true })).toBeVisible();
  const rows = s.page.getByRole('table', { name: 'Schedule' }).getByRole('row');
  await expect(rows).toHaveCount(37); // header + one row per month of the 36-month term

  await s.page.getByRole('button', { name: 'Cancel draft', exact: true }).click();
  await s.page.getByRole('textbox', { name: 'Reason' }).fill('Customer changed the car');
  await s.page
    .getByRole('dialog', { name: 'Cancel draft' })
    .getByRole('button', { name: 'Confirm', exact: true })
    .click();
  await expect(s.page.getByText('Cancelled', { exact: true })).toBeVisible();
  await s.context.close();
});

test('Sign and cancel a contract end to end', async ({ browser }) => {
  const { appPath, vin } = await approvedApplication(browser);
  const startDate = new Date(Date.now() + 30 * 86_400_000).toISOString().slice(0, 10);

  const s = await freshPage(browser);
  await signIn(s.page, 'sales');
  const vehicle = async () => {
    const list = await s.page.request.get('/api/fleet/vehicles?size=100');
    const found = ((await list.json()) as { items: { vin: string; id: string }[] }).items.find(
      (v) => v.vin === vin,
    );
    expect(found).toBeDefined();
    const one = await s.page.request.get(`/api/fleet/vehicles/${found?.id}`);
    return (await one.json()) as { status: string; contractId: string | null };
  };

  await s.page.goto(appPath);
  await s.page.getByRole('link', { name: 'Prepare contract' }).click();
  await s.page.getByLabel(/residual percent/i).fill('30');
  await s.page.getByLabel(/km per year/i).fill('15000');
  await s.page.getByLabel(/start date/i).fill(startDate);
  await s.page.getByRole('button', { name: /^prepare contract/i }).click();
  await expect(s.page).toHaveURL(/\/contracts\/[\w-]+$/);
  const contractId = new URL(s.page.url()).pathname.split('/').pop();
  await expect(s.page.getByText('Draft', { exact: true })).toBeVisible();

  // Sign: contract-service -> Kafka -> fleet-service reserves -> reply -> contract-service.
  await s.page.getByRole('button', { name: 'Sign contract' }).click();
  await expect(s.page.getByText('Signed', { exact: true })).toBeVisible({ timeout: 40_000 });
  await expect.poll(async () => (await vehicle()).status, { timeout: 15_000 }).toBe('LEASED');
  expect((await vehicle()).contractId).toBe(contractId);

  // Cancel before start: release goes back over Kafka.
  await s.page.getByRole('button', { name: 'Cancel contract', exact: true }).click();
  await s.page.getByRole('textbox', { name: 'Reason' }).fill('Customer changed the car');
  await s.page
    .getByRole('dialog', { name: 'Cancel contract' })
    .getByRole('button', { name: 'Confirm', exact: true })
    .click();
  await expect(s.page.getByText('Cancelled', { exact: true })).toBeVisible();
  await expect.poll(async () => (await vehicle()).status, { timeout: 30_000 }).toBe('IN_STOCK');
  expect((await vehicle()).contractId).toBeNull();
  await s.context.close();
});

for (const [user, visible] of [
  ['sales', true],
  ['credit', true],
  ['accountant', true],
  ['admin', true],
  ['fleet', false],
] as const) {
  test(`Contracts visible by role: ${user}`, async ({ browser }) => {
    const { context, page } = await freshPage(browser);
    await signIn(page, user);
    await expect(page.getByRole('navigation').getByRole('link', { name: 'Contracts' })).toHaveCount(
      visible ? 1 : 0,
    );
    await context.close();
  });
}

for (const [user, visible] of [
  ['sales', true],
  ['credit', true],
  ['accountant', true],
  ['admin', true],
  ['fleet', false],
] as const) {
  test(`Billing visible by role: ${user}`, async ({ browser }) => {
    const { context, page } = await freshPage(browser);
    await signIn(page, user);
    await expect(page.getByRole('navigation').getByRole('link', { name: 'Billing' })).toHaveCount(
      visible ? 1 : 0,
    );
    await context.close();
  });
}

test('Fleet manager gets 403 from billing through the shell', async ({ browser }) => {
  const { context, page } = await freshPage(browser);
  await signIn(page, 'fleet');
  expect((await page.request.get('/api/billing/invoices')).status()).toBe(403);
  await context.close();
});

test('Accountant opens the invoices of a signed contract', async ({ browser }) => {
  const { appPath } = await approvedApplication(browser);
  const startDate = new Date(Date.now() + 30 * 86_400_000).toISOString().slice(0, 10);

  const s = await freshPage(browser);
  await signIn(s.page, 'sales');
  await s.page.goto(appPath);
  await s.page.getByRole('link', { name: 'Prepare contract' }).click();
  await s.page.getByLabel(/residual percent/i).fill('30');
  await s.page.getByLabel(/km per year/i).fill('15000');
  await s.page.getByLabel(/start date/i).fill(startDate);
  await s.page.getByRole('button', { name: /^prepare contract/i }).click();
  await expect(s.page).toHaveURL(/\/contracts\/[\w-]+$/);
  const contractId = new URL(s.page.url()).pathname.split('/').pop();
  await s.page.getByRole('button', { name: 'Sign contract' }).click();
  await expect(s.page.getByText('Signed', { exact: true })).toBeVisible({ timeout: 40_000 });
  await s.context.close();

  const a = await freshPage(browser);
  await signIn(a.page, 'accountant');
  // contract.contract-events -> billing-service -> service-token read of the contract -> invoices.
  type Invoice = { id: string; status: string };
  let invoices: Invoice[] = [];
  await expect
    .poll(
      async () => {
        const res = await a.page.request.get(
          `/api/billing/invoices?contractId=${contractId}&size=100`,
        );
        invoices = res.ok() ? ((await res.json()) as { items: Invoice[] }).items : [];
        return invoices.length;
      },
      { timeout: 40_000 },
    )
    .toBe(36);
  expect(invoices.every((i) => i.status === 'SCHEDULED')).toBe(true);

  await a.page.goto('/');
  await a.page.getByRole('navigation').getByRole('link', { name: 'Billing' }).click();
  await expect(a.page).toHaveURL(/\/billing$/);
  await expect(a.page.getByRole('heading', { name: 'Invoices', level: 1 })).toBeVisible();

  await a.page.goto(`/billing/invoices/${invoices[0]?.id}`);
  await expect(a.page.getByRole('heading', { name: 'Invoice', level: 1 })).toBeVisible();
  await expect(
    a.page.getByRole('main').getByText('Scheduled', { exact: true }).first(),
  ).toBeVisible();
  await expect(a.page.getByRole('link', { name: 'Contract', exact: true })).toHaveAttribute(
    'href',
    `/contracts/${contractId}`,
  );
  await a.context.close();
});

// Berlin date of the lease start and of the return: the contract starts today, so the return is allowed at once.
// Reading 1362 km on a vehicle registered at 12 km: 1 month of use, allowance 1250 km, 100 km over = 15.00, plus
// the 350.00 damage = 365.00; the same-day return is an early termination, so the invoice total is 20236.79
// (365.00 + 19293.00 remaining principal + 578.79 penalty). The sales user fills only residual 30 %, km 15000 and
// the start date; the down payment (1000.00) and the 36-month term come from the application.
test('Fleet records a return and the contract closes end to end', async ({ browser }) => {
  test.setTimeout(180_000);
  const { appPath, vin } = await approvedApplication(browser);
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin' }).format(new Date());

  const s = await freshPage(browser);
  await signIn(s.page, 'sales');
  await s.page.goto(appPath);
  await s.page.getByRole('link', { name: 'Prepare contract' }).click();
  await s.page.getByLabel(/residual percent/i).fill('30');
  await s.page.getByLabel(/km per year/i).fill('15000');
  await s.page.getByLabel(/start date/i).fill(today);
  await s.page.getByRole('button', { name: /^prepare contract/i }).click();
  await expect(s.page).toHaveURL(/\/contracts\/[\w-]+$/);
  const contractId = new URL(s.page.url()).pathname.split('/').pop();
  expect(contractId).toBeTruthy();
  await s.page.getByRole('button', { name: 'Sign contract' }).click();
  await expect(s.page.getByText('Signed', { exact: true })).toBeVisible({ timeout: 40_000 });
  await s.context.close();

  const f = await freshPage(browser);
  await signIn(f.page, 'fleet');
  const list = await f.page.request.get('/api/fleet/vehicles?size=100');
  const vehicleId = ((await list.json()) as { items: { vin: string; id: string }[] }).items.find(
    (v) => v.vin === vin,
  )?.id;
  expect(vehicleId, 'the vehicle of the contract is listed').toBeTruthy();
  await f.page.goto(`/fleet/${vehicleId}`);
  await f.page.getByRole('button', { name: 'Record return', exact: true }).click();
  const dialog = f.page.getByRole('dialog', { name: 'Record return' });
  await expect(dialog).toBeVisible();
  await f.page.getByRole('textbox', { name: 'Odometer (km)' }).fill('1362');
  await f.page.getByRole('button', { name: 'Add damage' }).click();
  await f.page
    .getByRole('textbox', { name: 'Damage 1 description' })
    .fill('Scratch on the rear bumper');
  await f.page.getByRole('textbox', { name: 'Damage 1 amount (EUR)' }).fill('350.00');
  await dialog.getByRole('button', { name: 'Continue', exact: true }).click();
  await expect(dialog).toContainText(
    'Record the return? The contract will be closed and this cannot be undone.',
  );
  await dialog.getByRole('button', { name: 'Confirm', exact: true }).click();
  // The return recorded a damage: the vehicle goes to service, not back to stock.
  await expect(
    f.page.getByRole('status').filter({ hasText: 'Vehicle sent to service' }),
  ).toBeVisible({ timeout: 40_000 });
  await expect(
    f.page.getByRole('main').getByText('In service', { exact: true }).first(),
  ).toBeVisible();
  await f.context.close();

  // From the closed contract to its final invoice.
  const a = await freshPage(browser);
  await signIn(a.page, 'accountant');
  await a.page.goto(`/contracts/${contractId}`);
  await expect(a.page.getByText('Closed', { exact: true })).toBeVisible({ timeout: 40_000 });
  await a.page.getByRole('link', { name: 'Final invoice' }).click();
  await expect(a.page).toHaveURL(/\/billing\/invoices\/[\w-]+$/);
  await expect(a.page.getByRole('heading', { name: 'Invoice', level: 1 })).toBeVisible();
  await expect(a.page.getByRole('main').getByText('Final invoice').first()).toBeVisible();
  const main = a.page.getByRole('main');
  await expect(main.getByText('20236.79').first()).toBeVisible();
  await expect(main.getByText('Remaining principal', { exact: true }).locator('..')).toContainText(
    '19293.00',
  );
  await expect(
    main.getByText('Early termination penalty (3 %)', { exact: true }).locator('..'),
  ).toContainText('578.79');
  await a.context.close();
});

// Spec "Browser flow" of the swap: the contract starts today, `fleet` swaps the vehicle from its detail for a second
// in-stock vehicle of the same price (within the band) with one damage, then `accountant` finds the "Swap" invoice.
test('Fleet swaps the vehicle and the accountant sees a swap invoice end to end', async ({
  browser,
}) => {
  test.setTimeout(180_000);
  const { appPath, vin } = await approvedApplication(browser);
  const newVin = `TST${(String(Date.now()) + String(Math.floor(Math.random() * 10000))).slice(-14)}`;
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin' }).format(new Date());

  const s = await freshPage(browser);
  await signIn(s.page, 'sales');
  await s.page.goto(appPath);
  await s.page.getByRole('link', { name: 'Prepare contract' }).click();
  await s.page.getByLabel(/residual percent/i).fill('30');
  await s.page.getByLabel(/km per year/i).fill('15000');
  await s.page.getByLabel(/start date/i).fill(today);
  await s.page.getByRole('button', { name: /^prepare contract/i }).click();
  await expect(s.page).toHaveURL(/\/contracts\/[\w-]+$/);
  const contractId = new URL(s.page.url()).pathname.split('/').pop();
  expect(contractId).toBeTruthy();
  await s.page.getByRole('button', { name: 'Sign contract' }).click();
  await expect(s.page.getByText('Signed', { exact: true })).toBeVisible({ timeout: 40_000 });
  await s.context.close();

  const f = await freshPage(browser);
  await signIn(f.page, 'fleet');
  await registerVehicle(f.page, newVin);
  const list = await f.page.request.get('/api/fleet/vehicles?size=100');
  const items = ((await list.json()) as { items: { vin: string; id: string }[] }).items;
  const vehicleId = items.find((v) => v.vin === vin)?.id;
  const newId = items.find((v) => v.vin === newVin)?.id;
  expect(vehicleId, 'the vehicle of the contract is listed').toBeTruthy();
  expect(newId, 'the replacement is listed').toBeTruthy();
  await f.page.goto(`/fleet/${vehicleId}`);
  await f.page.getByRole('button', { name: 'Swap vehicle', exact: true }).click();
  const dialog = f.page.getByRole('dialog', { name: 'Swap vehicle' });
  await expect(dialog).toBeVisible();
  await dialog.getByRole('combobox', { name: 'Replacement vehicle' }).click();
  await f.page.getByRole('option', { name: new RegExp(newVin) }).click();
  await dialog.getByRole('textbox', { name: 'Odometer (km)' }).fill('512');
  await dialog.getByRole('button', { name: 'Add damage' }).click();
  await dialog.getByRole('textbox', { name: 'Damage 1 description' }).fill('Dented door');
  await dialog.getByRole('textbox', { name: 'Damage 1 amount (EUR)' }).fill('420.00');
  await dialog.getByRole('button', { name: 'Continue', exact: true }).click();
  await dialog.getByRole('button', { name: 'Confirm', exact: true }).click();
  await expect(f.page.getByRole('status').filter({ hasText: 'Vehicle swapped' })).toBeVisible({
    timeout: 40_000,
  });
  await f.context.close();

  // contract.contract-events -> billing-service -> service-token reads -> the swap invoice.
  const a = await freshPage(browser);
  await signIn(a.page, 'accountant');
  type Invoice = { id: string; kind: string };
  let swapInvoice: Invoice | undefined;
  await expect
    .poll(
      async () => {
        const res = await a.page.request.get(
          `/api/billing/invoices?contractId=${contractId}&size=100`,
        );
        const items = res.ok() ? ((await res.json()) as { items: Invoice[] }).items : [];
        swapInvoice = items.find((i) => i.kind === 'SWAP');
        return swapInvoice?.id ?? null;
      },
      { timeout: 60_000 },
    )
    .not.toBeNull();
  await a.page.goto(`/billing/invoices/${swapInvoice?.id}`);
  await expect(a.page.getByRole('heading', { name: 'Invoice', level: 1 })).toBeVisible();
  await expect(a.page.getByRole('main').getByText('Swap invoice').first()).toBeVisible();
  await expect(a.page.getByRole('main').getByText('420.00').first()).toBeVisible();
  await a.context.close();
});

// Spec "Browser flow" of the buyout: the browser test has no database access, so it checks only the pre-window
// sentence of a contract that starts today (the window opens start + termMonths - 1 = 35 months later).
test('Buyout is not offered before its window opens end to end', async ({ browser }) => {
  test.setTimeout(120_000);
  const { appPath } = await approvedApplication(browser);
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Berlin' }).format(new Date());
  const [y, m, d] = today.split('-').map(Number) as [number, number, number];
  const total = y * 12 + (m - 1) + 35;
  const wy = Math.floor(total / 12);
  const wm = (total % 12) + 1;
  const wd = Math.min(d, new Date(Date.UTC(wy, wm, 0)).getUTCDate());
  const from = `${wy}-${String(wm).padStart(2, '0')}-${String(wd).padStart(2, '0')}`;

  const s = await freshPage(browser);
  await signIn(s.page, 'sales');
  await s.page.goto(appPath);
  await s.page.getByRole('link', { name: 'Prepare contract' }).click();
  await s.page.getByLabel(/residual percent/i).fill('30');
  await s.page.getByLabel(/km per year/i).fill('15000');
  await s.page.getByLabel(/start date/i).fill(today);
  await s.page.getByRole('button', { name: /^prepare contract/i }).click();
  await expect(s.page).toHaveURL(/\/contracts\/[\w-]+$/);
  await s.page.getByRole('button', { name: 'Sign contract' }).click();
  await expect(s.page.getByText('Signed', { exact: true })).toBeVisible({ timeout: 40_000 });
  await expect(s.page.getByText(`A buyout is possible from ${from}.`)).toBeVisible();
  await expect(s.page.getByRole('button', { name: 'Buy out vehicle' })).toHaveCount(0);
  await s.context.close();
});

// ---- Keycloak on the app origin (harden-sign-in) ----

test('Issuer on the app origin', async ({ browser, request }) => {
  // Discovery on the Keycloak port is the closest the browser-free test gets to the backchannel: the issuer a
  // token carries is the shell origin whichever URL asked for it (design D2).
  const disc = await request.get(`${kcAuth}/realms/erp-lab/.well-known/openid-configuration`);
  expect(disc.ok()).toBe(true);
  expect(((await disc.json()) as { issuer: string }).issuer).toBe(`${shell}/auth/realms/erp-lab`);
  // The gateway only accepts an ID token with that issuer, the service only a JWT with it.
  const { context, page } = await freshPage(browser);
  await signIn(page, 'fleet');
  expect((await page.request.get('/api/fleet/vehicles')).status()).toBe(200);
  await context.close();
});

test('Admin console not on the app origin', async () => {
  for (const path of ['/auth/admin/', '/auth/admin/master/console/']) {
    expect((await raw(path, 'text/html')).status, path).toBe(404);
  }
});

test('Other realms and endpoints', async () => {
  const rows = ALLOWLIST.rows.filter((r) => r.expect !== 'proxied' && !TRICK.test(r.path));
  expect(rows.length).toBeGreaterThan(10);
  for (const r of rows) {
    const res = await raw(r.path, r.accept);
    if (r.expect === '404') expect(res.status, r.path).toBe(404);
    else {
      expect(res.status, r.path).toBe(200);
      expect(isShellPage(res.body), `${r.path} answers the shell page`).toBe(true);
    }
  }
});

test('Path tricks', async () => {
  const rows = ALLOWLIST.rows.filter((r) => TRICK.test(r.path));
  expect(rows.length).toBeGreaterThanOrEqual(5);
  for (const r of rows) expect((await raw(r.path)).status, r.path).toBe(404);
});

test('Login actions are reachable', async ({ browser }) => {
  const rows = ALLOWLIST.rows.filter(
    (x) => x.expect === 'proxied' && x.path.includes('/login-actions/'),
  );
  expect(rows.length).toBeGreaterThan(0);
  for (const r of rows) {
    const res = await raw(r.path);
    expect(res.status, r.path).not.toBe(404);
    expect(isShellPage(res.body), `${r.path} answers the shell page, not Keycloak`).toBe(false);
  }
  // The real form posts to login-actions/authenticate on the shell origin and gets Keycloak's answer.
  const { context, page } = await freshPage(browser);
  await page.goto(LOGIN);
  const action = await page.locator('form').first().getAttribute('action');
  expect(new URL(action ?? '', page.url()).origin).toBe(shell);
  expect(action).toContain('/auth/realms/erp-lab/login-actions/authenticate');
  const post = page.waitForResponse((r) => r.url().includes('/login-actions/authenticate'));
  await fillKeycloak(page, 'fleet', 'definitely-wrong');
  const res = await post;
  expect(res.url().startsWith(`${shell}/auth/`)).toBe(true);
  expect(res.status()).toBeLessThan(400);
  await context.close();
});

// The nginx side of "App cookies stay in the app" (echo stub) is checked in scripts/infra.test.sh and the dev
// proxy side in frontend/shell/test/auth-allowlist.test.ts. Here: with a session, /auth still works as signed out.
test('App cookies stay in the app', async ({ browser }) => {
  const { context, page } = await freshPage(browser);
  await signIn(page, 'fleet');
  const cookies = await context.cookies(shell);
  expect(cookies.some((c) => c.name === 'ERP_SESSION')).toBe(true);
  const res = await page.request.get(
    '/auth/realms/erp-lab/protocol/openid-connect/auth?client_id=erp-gateway&response_type=code&scope=openid&redirect_uri=' +
      encodeURIComponent(`${shell}/login/oauth2/code/keycloak`),
    { maxRedirects: 0 },
  );
  expect(res.status()).not.toBe(404);
  expect(res.headers()['set-cookie'] ?? '').not.toContain('ERP_SESSION');
  await context.close();
});

test('No server version', async ({ request }) => {
  for (const path of [
    '/',
    '/fleet',
    '/auth/',
    '/auth/admin/',
    '/auth/realms/erp-lab/protocol/openid-connect/auth',
    '/api/me',
  ]) {
    const res = await request.get(path, { maxRedirects: 0 });
    expect(res.headers()['server'] ?? '', path).not.toMatch(/\d/);
  }
});

test('Admin console on the Keycloak port', async ({ browser, request }) => {
  const token = await adminToken(request);
  const realm = await request.get(`${kcAuth}/admin/realms/erp-lab`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  expect(realm.status()).toBe(200);
  const { context, page } = await freshPage(browser);
  const urls: string[] = [];
  page.on('request', (r) => urls.push(r.url()));
  await page.goto(`${kcAuth}/admin/master/console/`);
  await expect(page.locator('#username')).toBeVisible();
  expect(page.url().startsWith(`${kcAuth}/realms/master/protocol/openid-connect/auth`)).toBe(true);
  expect(urls.filter((u) => u.startsWith(`${shell}/auth`))).toEqual([]);
  await context.close();
});

test('Shared allowlist', async ({ request }) => {
  for (const r of await resolveRows(request)) {
    const res = await raw(r.path, r.accept);
    if (r.expect === '404') expect(res.status, r.path).toBe(404);
    else if (r.expect === 'shell') {
      expect(res.status, r.path).toBe(200);
      expect(isShellPage(res.body), r.path).toBe(true);
    } else {
      expect(res.status, r.path).not.toBe(404);
      expect(isShellPage(res.body), r.path).toBe(false);
      if (r.status) expect(res.status, r.path).toBe(r.status);
    }
  }
});
