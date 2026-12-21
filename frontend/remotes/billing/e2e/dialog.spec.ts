// Specs `ui-dialog` and `billing-ui` (adopt-form-dialogs), design D7 and D10, through the shell on 3000 with the real
// Billing remote on 3004; /api/me, remotes.json and /api/billing are stubbed (see `support.ts`). Tests are named after
// their scenario. Layout and scroll lock need a real browser, so they live here and not in jsdom. Class names used for
// geometry come from design D1/D7: `.ui-dialog-frame` (scroll container) and `.ui-dialog-actions` (action row).
// The browser clock is fixed at 2027-01-17T23:30:00Z (2027-01-18 in Berlin).
import type { Page } from '@playwright/test';
import { expect, holdRoute, test } from '@erp/a11y-testing';
import {
  issued,
  longInvoice,
  openFees,
  paid,
  stub,
  waiverReason,
  type Json,
  type Opts,
} from './support';

const h1 = (page: Page) => page.getByRole('heading', { level: 1, name: 'Invoice', exact: true });
const dialog = (page: Page, name?: string) => page.getByRole('dialog', { name });
const opener = (page: Page, name: string) => page.getByRole('button', { name, exact: true });
const inDialog = (page: Page, name: string) =>
  dialog(page).getByRole('button', { name, exact: true });
const messages = (page: Page) => page.getByRole('alert').filter({ hasText: /./ });

// Opens the detail of `invoice` as an accountant; waits for the remote's own heading, not the shell's fallback.
async function detail(page: Page, invoice: Json = issued, o: Opts = {}) {
  await stub(page, 'accountant', { detail: invoice, ...o });
  await page.goto(`/billing/invoices/${invoice.id}`);
  await expect(h1(page)).toBeVisible();
  await expect(page.getByText('Loading Billing…', { exact: true })).toHaveCount(0);
}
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
const posts = (page: Page) => {
  const seen: unknown[] = [];
  page.on('request', (r) => r.method() === 'POST' && seen.push(r.postDataJSON()));
  return seen;
};

async function openPayment(page: Page) {
  await opener(page, 'Record payment').click();
  await expect(dialog(page, 'Record payment')).toBeVisible();
}
// Waiver: opens the dialog and types the reason; `continueToo` also presses "Continue".
async function openWaiver(page: Page, continueToo = false) {
  await opener(page, 'Waive late fees').click();
  await expect(dialog(page, 'Waive late fees')).toBeVisible();
  await page.getByRole('textbox', { name: 'Reason' }).fill(waiverReason);
  if (continueToo) await inDialog(page, 'Continue').click();
}

test('First field', async ({ page }) => {
  await detail(page);
  await openPayment(page);
  await expect(page.getByRole('textbox', { name: 'Amount' })).toBeFocused();
});

test('Prefilled values count as untouched', async ({ page }) => {
  await detail(page);
  await openPayment(page);
  await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('316.67');
  await page.mouse.click(5, 5);
  await expect(dialog(page)).toHaveCount(0);
  await expect(opener(page, 'Record payment')).toBeFocused();
});

test('Backdrop keeps a dialog with typed values', async ({ page }) => {
  await detail(page);
  await openPayment(page);
  await page.getByRole('textbox', { name: 'Amount' }).fill('100.00');
  await page.mouse.click(5, 5);
  await expect(dialog(page, 'Record payment')).toBeVisible();
  await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('100.00');
});

for (const [width, height] of [
  [390, 844],
  [320, 800],
] as const) {
  test(`Phone at ${width}x${height}`, async ({ page }) => {
    await page.setViewportSize({ width, height });
    await detail(page);
    await openPayment(page);
    await settle(page, page.viewportSize()!.width);
    const box = (await dialog(page, 'Record payment').boundingBox())!;
    const view = await page.evaluate(() => ({
      client: document.documentElement.clientWidth,
      probe: (() => {
        // The width a fixed, inset-0 box gets (a reserved scrollbar gutter is not part of it).
        const p = document.createElement('div');
        p.style.cssText = 'position:fixed;inset:0;visibility:hidden';
        document.body.append(p);
        const r = p.getBoundingClientRect();
        p.remove();
        return { left: r.left, width: r.width };
      })(),
      scroll: document.documentElement.scrollWidth,
      inner: window.innerHeight,
    }));
    expect(Math.abs(box.x - view.probe.left)).toBeLessThanOrEqual(1);
    expect(Math.abs(box.width - view.probe.width)).toBeLessThanOrEqual(1);
    expect(Math.abs(box.y + box.height - view.inner)).toBeLessThanOrEqual(1); // rests on the bottom edge
    expect(view.scroll).toBeLessThanOrEqual(view.client); // the page does not scroll sideways
    await expect(inDialog(page, 'Save')).toBeInViewport({ ratio: 1 });
  });
}

test('Scrolling over the backdrop', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 800 });
  await detail(page, longInvoice);
  const scrolls = await page.evaluate(
    () => document.documentElement.scrollHeight > document.documentElement.clientHeight,
  );
  expect(scrolls).toBe(true);
  await page.evaluate(() => window.scrollTo(0, 120));
  await openPayment(page);
  await settle(page, page.viewportSize()!.width);
  const y = await page.evaluate(() => window.scrollY);
  await page.mouse.move(5, 400);
  await page.mouse.wheel(0, 600);
  await page.waitForTimeout(200);
  expect(await page.evaluate(() => window.scrollY)).toBe(y);
});

test('Not allowed', async ({ page }) => {
  await detail(page, issued, { pay: 403 });
  await openPayment(page);
  await page.getByRole('textbox', { name: 'Amount' }).fill('75.00');
  await inDialog(page, 'Save').click();
  await expect(dialog(page).getByRole('alert')).not.toBeEmpty();
  await expect(messages(page)).toHaveCount(1); // the dialog's, none on the page
  await expect(dialog(page, 'Record payment')).toBeVisible();
  await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('75.00');
  await expect(page.getByLabel('Payment date')).toHaveValue('2027-01-18');
  await expect(inDialog(page, 'Save')).toBeFocused();
});

test('Changed meanwhile, still offered', async ({ page }) => {
  const seen = posts(page);
  await detail(page, openFees, { waive: 409 });
  await openWaiver(page, true);
  await inDialog(page, 'Waive fees').click();
  await expect(dialog(page).getByRole('alert')).toContainText(/changed by someone else/i);
  await expect(messages(page)).toHaveCount(1);
  await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveValue(waiverReason);
  await inDialog(page, 'Continue').click();
  await inDialog(page, 'Waive fees').click();
  await expect.poll(() => seen.length).toBe(2);
  expect(seen[1]).toEqual({ reason: waiverReason, version: 5 });
});

test('Changed meanwhile, no longer offered', async ({ page }) => {
  await detail(page, issued, { pay: 409, after: { ...paid, version: 5 } });
  await openPayment(page);
  await inDialog(page, 'Save').click();
  await expect(dialog(page)).toHaveCount(0);
  await expect(opener(page, 'Record payment')).toHaveCount(0);
  const alert = page.getByRole('alert').filter({ hasText: /changed by someone else/i });
  await expect(alert).toHaveCount(1);
  expect(await alert.evaluate((el) => !!el.closest('dialog'))).toBe(false);
  await expect(h1(page)).toBeFocused();
});

test('Confirm sends', async ({ page }) => {
  const seen = posts(page);
  await detail(page, openFees);
  await openWaiver(page, true);
  await expect(dialog(page)).toContainText('Waive late fees of 10.32?');
  expect(seen).toHaveLength(0);
  await inDialog(page, 'Waive fees').click();
  await expect(dialog(page)).toHaveCount(0);
  expect(seen).toEqual([{ reason: waiverReason, version: 3 }]);
});

test('Back keeps the values', async ({ page }) => {
  const seen = posts(page);
  await detail(page, openFees);
  await openWaiver(page, true);
  await inDialog(page, 'Back').click();
  await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveValue(waiverReason);
  await expect(inDialog(page, 'Continue')).toBeFocused();
  await inDialog(page, 'Continue').click();
  await expect(inDialog(page, 'Waive fees')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(dialog(page, 'Waive late fees')).toBeVisible();
  await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveValue(waiverReason);
  await expect(inDialog(page, 'Continue')).toBeFocused();
  expect(seen).toHaveLength(0);
});

test('Confirmation stays while sending', async ({ page }) => {
  const seen = posts(page);
  await detail(page, openFees);
  await openWaiver(page, true);
  const release = await holdRoute(page, /\/api\/billing\/invoices\/[^/]+\/fee-waiver$/);
  await inDialog(page, 'Waive fees').click();
  await expect(dialog(page)).toContainText('Waive late fees of 10.32?');
  await expect(inDialog(page, 'Back')).toBeDisabled();
  await expect(inDialog(page, 'Waive fees')).toBeDisabled();
  await page.keyboard.press('Escape'); // once: a second press may pass through in Chromium (design Risks)
  await page.mouse.click(5, 5);
  await expect(dialog(page, 'Waive late fees')).toBeVisible();
  await expect(dialog(page)).toContainText('Waive late fees of 10.32?');
  release();
  await expect(dialog(page)).toHaveCount(0);
  expect(seen).toHaveLength(1);
});

test('Invalid input never reaches the confirmation', async ({ page }) => {
  const seen = posts(page);
  await detail(page, openFees);
  await opener(page, 'Waive late fees').click();
  await inDialog(page, 'Continue').click();
  const field = page.getByRole('textbox', { name: 'Reason' });
  await expect(field).toHaveAttribute('aria-invalid', 'true');
  await expect(field).toBeFocused();
  await expect(inDialog(page, 'Waive fees')).toHaveCount(0);
  await expect(dialog(page, 'Waive late fees')).toBeVisible();
  expect(seen).toHaveLength(0);
});
