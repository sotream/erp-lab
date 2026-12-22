// Contract: the Billing screens and states of the `accessibility` delta of `add-billing`, reached through the shell
// on 3000 with the real Billing remote on 3004. Tests are named after their state. Assumed beyond the specs:
// - titles are `{heading} · Billing · erp-lab` with `Loading: ` / `Error: ` prefixes; the detail heading is "Invoice"
//   in every state but the 404 ("Invoice not found", plain title, link "Back to invoices").
// - the status message after a payment is "Payment recorded"; a 409 says "changed by someone else"; a 403 shows
//   exactly one alert (text not fixed); a 422 on the amount marks "Amount" invalid and focuses it (no alert).
// - dialog states (specs `accessibility`, `ui-dialog`; design D10) are `full`, so each runs at 1280x800 and 320x800.
//   Openers are "Record payment", "Waive late fees" and "Issue credit note" (no inline fields); inside the dialogs the
//   buttons are "Save" (payment) or "Continue" then "Waive fees" / "Issue", plus "Back", "Cancel" and "Close"; the
//   dialog has its own alert region, so a 403 or 409 leaves the page's alert region empty.
// - tables are named by a caption ("Invoices", "Payments", "Late fees") with scoped column headers.
import { pick } from '@erp/ui/e2e';
import { type Page } from '@playwright/test';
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
import {
  credited,
  creditReason,
  finalFree,
  fromBalance,
  paidCreditable,
  finalInvoice,
  finalLate,
  finalAfterSwap,
  finalSummary,
  buyoutFree,
  buyoutInvoice,
  buyoutLate,
  buyoutSummary,
  issued,
  swapInvoice,
  swapSummary,
  openFees,
  overdue,
  paid,
  stub,
  summaries,
  unknownId,
  waived,
  waiverReason,
  type Json,
  type Opts,
  type Role,
} from './support';

const LIST = /\/api\/billing\/invoices(\?.*)?$/;
const DETAIL = /\/api\/billing\/invoices\/[0-9a-f-]{36}$/;
const suffix = ' · Billing · erp-lab';
const h1 = (page: Page, name?: string) =>
  page.getByRole('heading', { level: 1, name, exact: true });
const live = (page: Page, role: 'alert' | 'status', text: string | RegExp) =>
  page.getByRole(role).filter({ hasText: text });
const issuedUrl = `/billing/invoices/${issued.id}`;
const finalUrl = `/billing/invoices/${finalInvoice.id}`;
const overdueUrl = `/billing/invoices/${overdue.id}`;

const btn = (page: Page, name: string) => page.getByRole('button', { name, exact: true });
const inDialog = (page: Page, name: string) =>
  page.getByRole('dialog').getByRole('button', { name, exact: true });
const dialogAlert = (page: Page, text: string | RegExp) =>
  page.getByRole('dialog').getByRole('alert').filter({ hasText: text });

async function payOnIssued(page: Page, o: Opts) {
  await stub(page, 'accountant', o);
  await page.goto(issuedUrl);
  await expect(h1(page, 'Invoice')).toBeVisible();
  await btn(page, 'Record payment').click();
  await expect(page.getByRole('dialog', { name: 'Record payment' })).toBeVisible();
  await page.getByRole('textbox', { name: 'Amount' }).fill('999.00');
  await inDialog(page, 'Save').click();
}

type State = {
  name: string;
  h1: string;
  title: string;
  roles?: Role[]; // default: accountant
  full?: boolean; // layout checks run on full states only
  live?: { role: 'alert' | 'status'; text: string | RegExp };
  open: (page: Page, role: Role) => Promise<() => void>; // returns release (a no-op unless a route is held)
};
const nothing = () => {};
const detailOf = (d: Json | number) => async (page: Page, role: Role) => {
  await stub(page, role, { detail: d });
  await page.goto(issuedUrl);
  return nothing;
};

const openUrl = `/billing/invoices/${openFees.id}`;
const finalLateUrl = `/billing/invoices/${finalLate.id}`;
// Opens the waiver dialog and types the reason (the form step).
async function waiveOpen(page: Page, o: Opts) {
  await stub(page, 'accountant', { detail: openFees, ...o });
  await page.goto(openUrl);
  await expect(h1(page, 'Invoice')).toBeVisible();
  await btn(page, 'Waive late fees').click();
  await expect(page.getByRole('dialog', { name: 'Waive late fees' })).toBeVisible();
  await page.getByRole('textbox', { name: 'Reason' }).fill(waiverReason);
}
const waiveContinue = (page: Page) => inDialog(page, 'Continue').click();
const confirmWaiver = (page: Page) => inDialog(page, 'Waive fees').click();

const creditUrl = `/billing/invoices/${paidCreditable.id}`;
async function creditOpen(page: Page, o: Opts) {
  await stub(page, 'accountant', { detail: paidCreditable, ...o });
  await page.goto(creditUrl);
  await expect(h1(page, 'Invoice')).toBeVisible();
  await btn(page, 'Issue credit note').click();
  await expect(page.getByRole('dialog', { name: 'Issue credit note' })).toBeVisible();
  await page.getByRole('textbox', { name: 'Amount' }).fill('10.32');
  await page.getByRole('textbox', { name: 'Reason' }).fill(creditReason);
}
const creditContinue = (page: Page) => inDialog(page, 'Continue').click();
const confirmCredit = (page: Page) => inDialog(page, 'Issue').click();

const states: State[] = [
  {
    name: 'list loading',
    h1: 'Invoices',
    title: `Loading: Invoices${suffix}`,
    roles: ['accountant', 'sales'],
    live: { role: 'status', text: /loading/i },
    open: async (page, role) => {
      await stub(page, role);
      const release = await holdRoute(page, LIST);
      await page.goto('/billing');
      return release;
    },
  },
  {
    name: 'list empty',
    h1: 'Invoices',
    title: `Invoices${suffix}`,
    roles: ['accountant', 'sales'],
    open: async (page, role) => {
      await stub(page, role, { list: [] });
      await page.goto('/billing');
      await expect(page.getByText('No invoices yet')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list failing with 500',
    h1: 'Invoices',
    title: `Error: Invoices${suffix}`,
    roles: ['accountant', 'sales'],
    live: { role: 'alert', text: /./ },
    open: async (page, role) => {
      await stub(page, role, { list: 500 });
      await page.goto('/billing');
      await expect(page.getByRole('button', { name: 'Retry' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list full with the pager',
    h1: 'Invoices',
    title: `Invoices${suffix}`,
    roles: ['accountant', 'sales'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { total: 45 });
      await page.goto('/billing');
      await expect(page.getByRole('link', { name: overdue.customerName })).toBeVisible();
      await expect(page.getByRole('navigation', { name: 'Pages' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list filtered with no match',
    h1: 'Invoices',
    title: `Invoices${suffix}`,
    roles: ['accountant', 'sales'],
    full: true,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto('/billing');
      await pick(page.getByRole('combobox', { name: 'Status' }), 'Void');
      await expect(page.getByText('No invoices match.')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail loading',
    h1: 'Invoice',
    title: `Loading: Invoice${suffix}`,
    live: { role: 'status', text: /loading/i },
    open: async (page, role) => {
      await stub(page, role);
      const release = await holdRoute(page, DETAIL);
      await page.goto(issuedUrl);
      return release;
    },
  },
  {
    name: 'detail 404',
    h1: 'Invoice not found',
    title: `Invoice not found${suffix}`,
    open: async (page, role) => {
      await stub(page, role);
      await page.goto(`/billing/invoices/${unknownId}`);
      await expect(page.getByRole('link', { name: 'Back to invoices' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail failing with 500',
    h1: 'Invoice',
    title: `Error: Invoice${suffix}`,
    live: { role: 'alert', text: /./ },
    open: async (page, role) => {
      await detailOf(500)(page, role);
      await expect(live(page, 'alert', /./)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail issued with Record payment',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    roles: ['accountant', 'sales'],
    full: true,
    open: async (page, role) => {
      await detailOf(issued)(page, role);
      await expect(page.getByText('No payments yet')).toBeVisible();
      if (role === 'accountant') await expect(btn(page, 'Record payment')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail overdue with payments and fees',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: overdue });
      await page.goto(overdueUrl);
      await expect(page.getByRole('table', { name: 'Late fees' })).toBeVisible();
      await expect(page.getByRole('table', { name: 'Payments' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail paid',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await detailOf(paid)(page, role);
      await expect(page.getByText('Paid', { exact: true })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with the Record payment dialog open',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page, 'accountant');
      await page.goto(issuedUrl);
      await btn(page, 'Record payment').click();
      await expect(page.getByRole('dialog', { name: 'Record payment' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail after 403 on a payment',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    live: { role: 'alert', text: /./ },
    open: async (page) => {
      await payOnIssued(page, { pay: 403 });
      await expect(dialogAlert(page, /./)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail after 409 on a payment',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    live: { role: 'alert', text: /changed by someone else/i },
    open: async (page) => {
      await payOnIssued(page, { pay: 409 });
      await expect(dialogAlert(page, /changed by someone else/i)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail after 422 on a payment',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page) => {
      await payOnIssued(page, { pay: 422 });
      await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      await expect(page.getByRole('dialog', { name: 'Record payment' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list with a final invoice',
    h1: 'Invoices',
    title: `Invoices${suffix}`,
    roles: ['accountant', 'sales'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { list: [...summaries, finalSummary] });
      await page.goto('/billing');
      await expect(page.getByRole('table', { name: 'Invoices' }).getByText('Final')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail final invoice with damages and Record payment',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: finalInvoice });
      await page.goto(finalUrl);
      await expect(page.getByRole('table', { name: 'Damages' })).toBeVisible();
      await expect(btn(page, 'Record payment')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail final invoice of 0.00 without damages',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: finalFree });
      await page.goto(finalUrl);
      await expect(page.getByText('No damages recorded')).toBeVisible();
      await expect(page.getByText('Nothing to pay')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail final invoice with a late return',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: finalLate });
      await page.goto(finalLateUrl);
      await expect(page.getByText('Late-return rent', { exact: true })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail final invoice with an early termination',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: finalInvoice });
      await page.goto(finalUrl);
      await expect(
        page.getByText('Early termination penalty (3 %)', { exact: true }),
      ).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list with a swap invoice',
    h1: 'Invoices',
    title: `Invoices${suffix}`,
    roles: ['accountant', 'sales'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { list: [...summaries, swapSummary] });
      await page.goto('/billing');
      await expect(page.getByRole('table', { name: 'Invoices' }).getByText('Swap')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail swap invoice with damages and the payment form',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: swapInvoice });
      await page.goto(`/billing/invoices/${swapInvoice.id}`);
      await expect(page.getByText('Swap invoice', { exact: true })).toBeVisible();
      await expect(page.getByRole('table', { name: 'Damages' })).toBeVisible();
      await btn(page, 'Record payment').click();
      await expect(page.getByRole('dialog', { name: 'Record payment' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail final invoice with excess km billed at swaps',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: finalAfterSwap });
      await page.goto(`/billing/invoices/${finalAfterSwap.id}`);
      await expect(page.getByText('Excess km billed at swaps', { exact: true })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'list with a buyout invoice',
    h1: 'Invoices',
    title: `Invoices${suffix}`,
    roles: ['accountant', 'sales'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { list: [...summaries, buyoutSummary()] });
      await page.goto('/billing');
      await expect(page.getByRole('table', { name: 'Invoices' }).getByText('Buyout')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail buyout invoice in the window',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      const invoice = buyoutInvoice();
      await stub(page, role, { detail: invoice });
      await page.goto(`/billing/invoices/${invoice.id}`);
      await expect(page.getByText('Buyout invoice', { exact: true })).toBeVisible();
      await expect(page.getByRole('heading', { name: 'Buyout', exact: true })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail buyout invoice after the contract end',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      const invoice = buyoutLate();
      await stub(page, role, { detail: invoice });
      await page.goto(`/billing/invoices/${invoice.id}`);
      await expect(page.getByText('Buyout invoice', { exact: true })).toBeVisible();
      await expect(page.getByText('105.56').first()).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail buyout invoice of 0.00',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      const invoice = buyoutFree();
      await stub(page, role, { detail: invoice });
      await page.goto(`/billing/invoices/${invoice.id}`);
      await expect(page.getByText('Nothing to pay', { exact: true })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail overdue with Waive late fees',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: openFees });
      await page.goto(openUrl);
      await expect(btn(page, 'Waive late fees')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with the Waive late fees dialog open',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page) => {
      await waiveOpen(page, {});
      return nothing;
    },
  },
  {
    name: 'detail after a blank reason',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page, 'accountant', { detail: openFees });
      await page.goto(openUrl);
      await btn(page, 'Waive late fees').click();
      await waiveContinue(page);
      await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      await expect(page.getByRole('dialog', { name: 'Waive late fees' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with the Waive late fees dialog on its confirmation step',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page) => {
      await waiveOpen(page, {});
      await waiveContinue(page);
      await expect(inDialog(page, 'Waive fees')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail after 403 on a waiver',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    live: { role: 'alert', text: /./ },
    open: async (page) => {
      await waiveOpen(page, { waive: 403 });
      await waiveContinue(page);
      await confirmWaiver(page);
      await expect(dialogAlert(page, /./)).toHaveCount(1);
      await expect(live(page, 'alert', /./)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail after 409 on a waiver',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    live: { role: 'alert', text: /changed by someone else/i },
    open: async (page) => {
      await waiveOpen(page, { waive: 409 });
      await waiveContinue(page);
      await confirmWaiver(page);
      await expect(dialogAlert(page, /changed by someone else/i)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail after 422 on a waiver',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page) => {
      await waiveOpen(page, { waive: 422 });
      await waiveContinue(page);
      await confirmWaiver(page);
      await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      await expect(page.getByRole('dialog', { name: 'Waive late fees' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail waived',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: waived });
      await page.goto(`/billing/invoices/${waived.id}`);
      await expect(page.getByRole('heading', { name: 'Late fees waived' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail paid with Issue credit note',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: paidCreditable });
      await page.goto(creditUrl);
      await expect(btn(page, 'Issue credit note')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with the Issue credit note dialog open',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page) => {
      await creditOpen(page, {});
      return nothing;
    },
  },
  {
    name: 'detail after empty credit-note fields',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page) => {
      await stub(page, 'accountant', { detail: paidCreditable });
      await page.goto(creditUrl);
      await btn(page, 'Issue credit note').click();
      await creditContinue(page);
      await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      await expect(page.getByRole('dialog', { name: 'Issue credit note' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail with the Issue credit note dialog on its confirmation step',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page) => {
      await creditOpen(page, {});
      await creditContinue(page);
      await expect(inDialog(page, 'Issue')).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail after 403 on a credit note',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    live: { role: 'alert', text: /./ },
    open: async (page) => {
      await creditOpen(page, { credit: 403 });
      await creditContinue(page);
      await confirmCredit(page);
      await expect(dialogAlert(page, /./)).toHaveCount(1);
      await expect(live(page, 'alert', /./)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail after 409 on a credit note',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    live: { role: 'alert', text: /changed by someone else/i },
    open: async (page) => {
      await creditOpen(page, { credit: 409 });
      await creditContinue(page);
      await confirmCredit(page);
      await expect(dialogAlert(page, /changed by someone else/i)).toHaveCount(1);
      return nothing;
    },
  },
  {
    name: 'detail after 422 on a credit note',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page) => {
      await creditOpen(page, { credit: 422 });
      await creditContinue(page);
      await confirmCredit(page);
      await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveAttribute(
        'aria-invalid',
        'true',
      );
      await expect(page.getByRole('dialog', { name: 'Issue credit note' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail credited with a balance',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    roles: ['accountant', 'sales'],
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: credited });
      await page.goto(`/billing/invoices/${credited.id}`);
      await expect(page.getByRole('table', { name: 'Credit notes' })).toBeVisible();
      return nothing;
    },
  },
  {
    name: 'detail paid from the balance',
    h1: 'Invoice',
    title: `Invoice${suffix}`,
    full: true,
    open: async (page, role) => {
      await stub(page, role, { detail: fromBalance });
      await page.goto(`/billing/invoices/${fromBalance.id}`);
      await expect(page.getByText('Credit balance', { exact: true })).toBeVisible();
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
  for (const role of s.roles ?? ['accountant']) {
    const label = `${s.name} as ${role}`;
    test.describe(label, () => {
      const run = async (page: Page, body: () => Promise<void>) => {
        const release = await s.open(page, role);
        try {
          await expect(h1(page, s.h1)).toBeVisible();
          // The shell's Suspense fallback must be gone, so the checks run against the remote.
          await expect(page.getByText('Loading Billing…', { exact: true })).toHaveCount(0);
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

test('Captions and headers on the invoice list @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/billing');
  const table = page.getByRole('table', { name: 'Invoices' });
  await expect(table).toBeVisible();
  await expect(table.locator('caption')).toHaveCount(1);
  expect(await table.locator('th').count()).toBeGreaterThan(0);
  for (const th of await table.locator('th').all())
    await expect(th).toHaveAttribute('scope', 'col');
  await expect(table.getByRole('row')).toHaveCount(summaries.length + 1);
});

test('Payments and late fees captions @audit', async ({ page }) => {
  await stub(page, 'accountant', { detail: overdue });
  await page.goto(overdueUrl);
  for (const name of ['Payments', 'Late fees']) {
    const table = page.getByRole('table', { name });
    await expect(table).toBeVisible();
    await expect(table.locator('caption')).toHaveText(name);
    expect(await table.locator('th').count()).toBeGreaterThan(0);
    for (const th of await table.locator('th').all())
      await expect(th).toHaveAttribute('scope', 'col');
  }
});

test('Status as text @audit', async ({ page }) => {
  await stub(page);
  await page.goto('/billing');
  const rows = page.getByRole('table', { name: 'Invoices' }).getByRole('row');
  await expect(rows.nth(1)).toContainText('Overdue');
  await expect(rows.nth(2)).toContainText('Issued');
});

// ---- Error identification ----

test('Every form: invalid amount on a payment @audit', async ({ page }) => {
  await payOnIssued(page, { pay: 422 });
  const amount = page.getByRole('textbox', { name: 'Amount' });
  await expect(amount).toHaveAttribute('aria-invalid', 'true');
  const described = await amount.getAttribute('aria-describedby');
  expect(described).toBeTruthy();
  await expect(page.locator(`#${described!.split(' ')[0]}`)).not.toHaveText('');
  await expect(amount).toHaveAccessibleDescription(/exceeds the outstanding/);
  await expect(amount).toBeFocused();
  await expect(page.getByLabel('Payment date')).not.toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByLabel('Payment date')).not.toHaveAttribute('aria-describedby', /.+/);
  await expect(amount).toHaveValue('999.00');
});

test('Error inside a dialog @audit', async ({ page }) => {
  await payOnIssued(page, { pay: 403 });
  await expect(dialogAlert(page, /./)).toHaveCount(1);
  // The page's own alert region stays empty: exactly one message in total.
  await expect(page.getByRole('alert').filter({ hasText: /./ })).toHaveCount(1);
  await expect(page.getByRole('status')).toHaveCount(1);
  await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('999.00');
});

test('Success after save closes the dialog @audit', async ({ page }) => {
  await stub(page);
  await page.goto(issuedUrl);
  await btn(page, 'Record payment').click();
  await page.getByRole('textbox', { name: 'Amount' }).fill('100.00');
  await inDialog(page, 'Save').click();
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(h1(page, 'Invoice')).toBeFocused();
  await expect(live(page, 'status', 'Payment recorded')).toHaveCount(1);
  await expect(page.getByRole('alert').filter({ hasText: /./ })).toHaveCount(0);
});

// ---- Waiver confirmation dialog ----

test('Waiver dialog is named by its heading @audit', async ({ page }) => {
  await waiveOpen(page, {});
  const dialog = page.getByRole('dialog');
  await expect(dialog).toBeVisible();
  await expect(dialog).toHaveAccessibleName('Waive late fees');
  await expect(dialog.getByRole('heading', { name: 'Waive late fees' })).toBeVisible();
});

test('Waiver dialog Escape returns focus to the opener @audit', async ({ page }) => {
  await waiveOpen(page, {});
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(btn(page, 'Waive late fees')).toBeFocused();
});

test('Waiver dialog after Waive fees moves focus to the heading @audit', async ({ page }) => {
  await waiveOpen(page, {});
  await waiveContinue(page);
  await confirmWaiver(page);
  await expect(h1(page, 'Invoice')).toBeFocused();
  await expect(live(page, 'status', 'Late fees waived')).toHaveCount(1);
});

// ---- Credit-note confirmation dialog ----

test('Credit note dialog is named by its heading @audit', async ({ page }) => {
  await creditOpen(page, {});
  const dialog = page.getByRole('dialog');
  await expect(dialog).toBeVisible();
  await expect(dialog).toHaveAccessibleName('Issue credit note');
  await expect(dialog.getByRole('heading', { name: 'Issue credit note' })).toBeVisible();
});

test('Credit note dialog Escape returns focus to the opener @audit', async ({ page }) => {
  await creditOpen(page, {});
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(btn(page, 'Issue credit note')).toBeFocused();
});

test('Credit note dialog after Issue moves focus to the heading @audit', async ({ page }) => {
  await creditOpen(page, {});
  await creditContinue(page);
  await confirmCredit(page);
  await expect(h1(page, 'Invoice')).toBeFocused();
  await expect(live(page, 'status', 'Credit note issued')).toHaveCount(1);
});
