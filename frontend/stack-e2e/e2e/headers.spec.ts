// Contract: the full-stack scenarios of the `security-headers` spec (harden-platform task 2.2), against the running
// containers (scripts/infra.sh up --app). `test` is the CSP guard: any violation fails the run.
import { type Page } from '@playwright/test';
import { expect, test } from '@erp/a11y-testing';

const shell = `http://localhost:${process.env.SHELL_PORT ?? '3000'}`;
const password = process.env.ERP_DEV_PASSWORD ?? 'erp-dev-local';
const LOGIN = '/oauth2/authorization/keycloak';
const LOGIN_PAGE = `${shell}/auth/realms/erp-lab/protocol/openid-connect/auth`;
const KC_CSP =
  "default-src 'none'; script-src 'unsafe-inline'; style-src 'self'; font-src 'self'; img-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'";

type Headers = { name: string; value: string }[];
const all = (headers: Headers, name: string) =>
  headers.filter((h) => h.name.toLowerCase() === name).map((h) => h.value);

async function fill(page: Page, user: string, pass: string) {
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(pass);
  await page.locator('#kc-login').click();
}

test('Full stack in containers', async ({ browser }) => {
  const context = await browser.newContext();
  const page = await context.newPage();
  // wrong-password attempt, on the Keycloak page
  await page.goto(LOGIN);
  await fill(page, 'admin', 'definitely-wrong');
  await expect(page.getByText(/invalid username or password/i)).toBeVisible();
  // The signed-in shell document: read its headers while the page is still on it (the post-logout one redirects away).
  const shellDocument = page.waitForResponse(
    (r) =>
      r.request().isNavigationRequest() &&
      new URL(r.url()).origin === shell &&
      new URL(r.url()).pathname === '/',
  );
  await fill(page, 'admin', password);
  await expect(page.getByRole('button', { name: 'Sign out' })).toBeVisible();
  const shellCsp = all(await (await shellDocument).headersArray(), 'content-security-policy');
  for (const module of ['Fleet', 'Customers', 'Contracts', 'Billing']) {
    await page.getByRole('navigation').getByRole('link', { name: module }).click();
    await expect(page).toHaveURL(new RegExp(`/${module.toLowerCase()}`));
    await page.waitForLoadState('networkidle');
  }
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.locator('#username')).toBeVisible();
  // The guard alone is green with no policy at all: also require that the shell sent one.
  expect(shellCsp).toHaveLength(1);
  await context.close();
});

test('Login page headers in containers', async ({ browser }) => {
  const context = await browser.newContext();
  const page = await context.newPage();
  const login = page.waitForResponse((r) => r.url().startsWith(LOGIN_PAGE) && r.status() === 200);
  await page.goto(LOGIN);
  const res = await (await login).headersArray();
  expect(all(res, 'content-security-policy')).toEqual([KC_CSP]);
  expect(all(res, 'x-frame-options')).toEqual(['DENY']);
  expect(all(res, 'x-content-type-options')).toEqual(['nosniff']);
  expect(all(res, 'referrer-policy')).toEqual(['no-referrer']);
  expect(all(res, 'x-robots-tag')).toEqual(['none']);
  expect(all(res, 'strict-transport-security')).toEqual([]);
  expect(all(res, 'permissions-policy')).toEqual([
    'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
  ]);
  await context.close();
});
