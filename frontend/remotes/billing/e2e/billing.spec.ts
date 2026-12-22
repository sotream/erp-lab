// Contract: the shell serves the Billing remote at /billing/* (remotes.json stubbed to the dev remote on 3004).
// Tests are named after the scenarios of `billing-ui`. The browser clock is fixed at 2027-01-17T23:30:00Z, which is
// already 2027-01-18 in Berlin.
import { pick } from '@erp/ui/e2e';
import { expect, test, type Page } from '@playwright/test';
import {
  afterPayment,
  credited,
  creditReason,
  fromBalance,
  paidCreditable,
  afterWaiver,
  finalLate,
  finalFree,
  finalInvoice,
  finalAfterSwap,
  finalSummary,
  issued,
  swapInvoice,
  swapSummary,
  openFees,
  overdue,
  stub,
  summaries,
  today,
  unknownId,
  waived,
  waiverReason,
} from './support';

const detail = `/billing/invoices/${issued.id}`;
// Overdue, nothing paid: outstanding 326.99; the 409 reload answers 331.99 (a fee was charged meanwhile).
const longFees = { ...openFees };

test('Full list', async ({ page }) => {
  await stub(page);
  await page.goto('/billing');
  await expect(page.getByRole('heading', { level: 1, name: 'Invoices' })).toBeVisible();
  await expect(page).toHaveTitle('Invoices · Billing · erp-lab');
  await expect(page.getByRole('table', { name: 'Invoices' }).getByRole('row')).toHaveCount(3);
  await page.getByRole('link', { name: overdue.customerName }).click();
  await expect(page).toHaveURL(`/billing/invoices/${overdue.id}`);
  await expect(page.getByRole('heading', { level: 1, name: 'Invoice' })).toBeVisible();
});

test('Pager', async ({ page }) => {
  await stub(page, 'accountant', { list: summaries, total: 45 });
  await page.goto('/billing');
  const nav = page.getByRole('navigation', { name: 'Pages' });
  await expect(nav).toContainText('Page 1 of 3');
  await nav.getByRole('button', { name: 'Next' }).click();
  await nav.getByRole('button', { name: 'Next' }).click();
  await expect(nav).toContainText('Page 3 of 3');
  await expect(nav.getByRole('button', { name: 'Next' })).toBeDisabled();
});

test('Filter by status', async ({ page }) => {
  await stub(page, 'accountant', { total: 45 });
  await page.goto('/billing');
  await page
    .getByRole('navigation', { name: 'Pages' })
    .getByRole('button', { name: 'Next' })
    .click();
  await expect(page.getByRole('navigation', { name: 'Pages' })).toContainText('Page 2 of 3');
  const asked = page.waitForRequest(
    (r) => /status=OVERDUE/.test(r.url()) && /page=0/.test(r.url()),
  );
  await pick(page.getByRole('combobox', { name: 'Status' }), 'Overdue');
  await asked;
  await expect(page.getByText('No invoices match.')).toBeVisible();
});

test('Overdue invoice', async ({ page }) => {
  await stub(page, 'accountant', { detail: overdue });
  await page.goto(`/billing/invoices/${overdue.id}`);
  await expect(page.getByRole('table', { name: 'Payments' }).getByRole('row')).toHaveCount(2);
  await expect(page.getByRole('table', { name: 'Late fees' }).getByRole('row')).toHaveCount(4);
  await expect(page.getByRole('link', { name: 'Contract' })).toHaveAttribute(
    'href',
    `/contracts/${overdue.contractId}`,
  );
});

test('Unknown invoice', async ({ page }) => {
  await stub(page);
  await page.goto(`/billing/invoices/${unknownId}`);
  await expect(page.getByRole('heading', { level: 1, name: 'Invoice not found' })).toBeVisible();
  await expect(page).toHaveTitle('Invoice not found · Billing · erp-lab');
  await page.getByRole('link', { name: 'Back to invoices' }).click();
  await expect(page).toHaveURL('/billing');
});

const opener = (page: Page, name: string) => page.getByRole('button', { name, exact: true });
const dialogOf = (page: Page, name: string) => page.getByRole('dialog', { name });
const inDialog = (page: Page, name: string) =>
  page.getByRole('dialog').getByRole('button', { name, exact: true });

async function openPayment(page: Page) {
  await opener(page, 'Record payment').click();
  await expect(dialogOf(page, 'Record payment')).toBeVisible();
}

test('Payment recorded', async ({ page }) => {
  await stub(page);
  await page.goto(detail);
  await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveCount(0);
  await openPayment(page);
  await expect(page.getByLabel('Payment date')).toHaveValue(today);
  await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('316.67');
  await page.getByRole('textbox', { name: 'Amount' }).fill('100.00');
  const sent = page.waitForRequest((r) => r.method() === 'POST');
  await inDialog(page, 'Save').click();
  expect((await sent).postDataJSON()).toEqual({ amount: '100.00', paidOn: today, version: 1 });
  await expect(dialogOf(page, 'Record payment')).toHaveCount(0);
  await expect(page.getByRole('status').filter({ hasText: 'Payment recorded' })).toHaveCount(1);
  await expect(page.getByRole('heading', { level: 1, name: 'Invoice' })).toBeFocused();
  await expect(page.getByRole('table', { name: 'Payments' }).getByRole('row')).toHaveCount(2);
  await openPayment(page);
  await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue(afterPayment.outstanding);
});

test('Payment date limited to today', async ({ page }) => {
  await stub(page);
  await page.goto(detail);
  await openPayment(page);
  await expect(page.getByLabel('Payment date')).toHaveValue('2027-01-18');
  await expect(page.getByLabel('Payment date')).toHaveAttribute('max', '2027-01-18');
});

test('Changed meanwhile', async ({ page }) => {
  await stub(page, 'accountant', { pay: 409 });
  await page.goto(detail);
  await openPayment(page);
  await page.getByRole('textbox', { name: 'Amount' }).fill('50.00');
  await inDialog(page, 'Save').click();
  const alert = dialogOf(page, 'Record payment').getByRole('alert');
  await expect(alert).toContainText(/changed by someone else/i);
  await expect(page.getByRole('alert').filter({ hasText: /./ })).toHaveCount(1);
  await expect(page.getByRole('table', { name: 'Late fees' })).toBeVisible();
  await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('50.00');
});

test('Untouched amount follows the reload', async ({ page }) => {
  await stub(page, 'accountant', {
    pay: 409,
    detail: longFees,
    after: { ...longFees, outstanding: '331.99', version: 4 },
  });
  await page.goto(`/billing/invoices/${longFees.id}`);
  await openPayment(page);
  await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('326.99');
  await page.getByLabel('Payment date').fill('2027-01-10');
  await inDialog(page, 'Save').click();
  await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('331.99');
  await expect(page.getByLabel('Payment date')).toHaveValue('2027-01-10');
  await expect(dialogOf(page, 'Record payment')).toBeVisible();
});

test('Overpayment', async ({ page }) => {
  await stub(page, 'accountant', { pay: 422 });
  await page.goto(detail);
  await openPayment(page);
  await page.getByRole('textbox', { name: 'Amount' }).fill('999.00');
  await inDialog(page, 'Save').click();
  const amount = page.getByRole('textbox', { name: 'Amount' });
  await expect(amount).toHaveAttribute('aria-invalid', 'true');
  await expect(amount).toHaveAccessibleDescription(/exceeds the outstanding/);
  await expect(amount).toBeFocused();
  await expect(page.getByRole('alert').filter({ hasText: /./ })).toHaveCount(0);
  await expect(dialogOf(page, 'Record payment')).toBeVisible();
});

test('Admin sees the form', async ({ page }) => {
  await stub(page, 'admin', { detail: overdue });
  await page.goto(`/billing/invoices/${overdue.id}`);
  await expect(opener(page, 'Record payment')).toBeVisible();
});

test('Not offered', async ({ page }) => {
  await stub(page, 'sales');
  await page.goto(detail);
  await expect(page.getByRole('heading', { level: 1, name: 'Invoice' })).toBeVisible();
  await expect(page.getByText('No payments yet')).toBeVisible();
  await expect(opener(page, 'Record payment')).toHaveCount(0);
});

test.describe('Final invoices in the list and detail', () => {
  const finalUrl = `/billing/invoices/${finalInvoice.id}`;

  test('Final invoice in the list', async ({ page }) => {
    await stub(page, 'accountant', { list: [finalSummary] });
    await page.goto('/billing');
    const row = page.getByRole('table', { name: 'Invoices' }).getByRole('row').nth(1);
    await expect(row).toContainText('Final');
    await expect(row).toContainText('2027-08-29');
    await expect(row).toContainText('11691.66');
    await expect(row).toContainText('Issued');
  });

  test('Final invoice detail', async ({ page }) => {
    await stub(page, 'accountant', { detail: finalInvoice });
    await page.goto(finalUrl);
    await expect(page.getByText('Final invoice')).toBeVisible();
    for (const v of ['2027-08-15', '15,000', '10,000', '11,250', '1,250', '0.15', '187.50'])
      await expect(page.getByText(v, { exact: true }).first()).toBeVisible();
    const rows = page.getByRole('table', { name: 'Damages' }).getByRole('row');
    await expect(rows).toHaveCount(3);
    await expect(rows.nth(1)).toContainText(finalInvoice.final.damages[0].description);
    await expect(rows.nth(2)).toContainText('420.55');
    await openPayment(page);
    await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('11691.66');
  });

  test('Early termination in the detail', async ({ page }) => {
    await stub(page, 'accountant', { detail: finalInvoice });
    await page.goto(finalUrl);
    for (const [label, value] of [
      ['Installments voided', '41'],
      ['Remaining principal', '10420.98'],
      ['Early termination penalty (3 %)', '312.63'],
    ] as const)
      await expect(page.getByText(label, { exact: true }).locator('..')).toContainText(value);
    await openPayment(page);
    await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('11691.66');
  });

  test('Final invoice without early termination', async ({ page }) => {
    await stub(page, 'accountant', { detail: finalFree });
    await page.goto(finalUrl);
    await expect(page.getByRole('heading', { name: 'Return' })).toBeVisible();
    await expect(page.getByText('Installments voided')).toHaveCount(0);
    await expect(page.getByText('Remaining principal')).toHaveCount(0);
    await expect(page.getByText(/Early termination penalty/)).toHaveCount(0);
  });

  test('Nothing to pay', async ({ page }) => {
    await stub(page, 'accountant', { detail: finalFree });
    await page.goto(finalUrl);
    await expect(page.getByText('No damages recorded')).toBeVisible();
    await expect(page.getByText('Nothing to pay')).toBeVisible();
    await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveCount(0);
  });

  test('Final invoice opened by its address', async ({ page }) => {
    await stub(page, 'accountant', { detail: finalInvoice });
    await page.goto(finalUrl);
    await expect(page.getByRole('heading', { level: 1, name: 'Invoice' })).toBeVisible();
    await expect(page.getByText('Final invoice')).toBeVisible();
  });
});

test.describe('Waive late fees from the detail', () => {
  const url = `/billing/invoices/${openFees.id}`;
  const toConfirmation = async (page: Page, value = waiverReason) => {
    await opener(page, 'Waive late fees').click();
    await expect(dialogOf(page, 'Waive late fees')).toBeVisible();
    await page.getByRole('textbox', { name: 'Reason' }).fill(value);
    await inDialog(page, 'Continue').click();
  };

  test('Fees waived', async ({ page }) => {
    await stub(page, 'accountant', { detail: openFees });
    await page.goto(url);
    await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveCount(0);
    await toConfirmation(page);
    const dialog = dialogOf(page, 'Waive late fees');
    await expect(dialog).toContainText('Waive late fees of 10.32?');
    const sent = page.waitForRequest((r) => r.method() === 'POST');
    await inDialog(page, 'Waive fees').click();
    const req = await sent;
    expect(req.url()).toMatch(/\/fee-waiver$/);
    expect(req.postDataJSON()).toEqual({ reason: waiverReason, version: 3 });
    await expect(dialog).toHaveCount(0);
    await expect(page.getByRole('status').filter({ hasText: 'Late fees waived' })).toHaveCount(1);
    await expect(page.getByRole('heading', { level: 1, name: 'Invoice' })).toBeFocused();
    await expect(opener(page, 'Waive late fees')).toHaveCount(0);
    await expect(page.getByRole('heading', { name: 'Late fees waived' })).toBeVisible();
    await expect(page.getByText(waiverReason)).toBeVisible();
    await expect(page.getByText('2027-02-05')).toBeVisible();
    await openPayment(page);
    await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue(
      afterWaiver.outstanding,
    );
  });

  test('Back keeps the values', async ({ page }) => {
    await stub(page, 'accountant', { detail: openFees });
    await page.goto(url);
    await toConfirmation(page);
    await inDialog(page, 'Back').click();
    await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveValue(waiverReason);
    await expect(inDialog(page, 'Continue')).toBeFocused();
    await inDialog(page, 'Continue').click();
    await expect(inDialog(page, 'Waive fees')).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveValue(waiverReason);
    await expect(inDialog(page, 'Continue')).toBeFocused();
  });

  test('Dismissed', async ({ page }) => {
    await stub(page, 'accountant', { detail: openFees });
    await page.goto(url);
    const o = opener(page, 'Waive late fees');
    for (const dismiss of [
      () => page.keyboard.press('Escape'),
      () => inDialog(page, 'Close').click(),
      () => inDialog(page, 'Cancel').click(),
    ]) {
      await o.click();
      await expect(dialogOf(page, 'Waive late fees')).toBeVisible();
      await dismiss();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(o).toBeFocused();
    }
  });

  test('Reason missing', async ({ page }) => {
    await stub(page, 'accountant', { detail: openFees });
    await page.goto(url);
    await toConfirmation(page, '   ');
    const field = page.getByRole('textbox', { name: 'Reason' });
    await expect(inDialog(page, 'Waive fees')).toHaveCount(0);
    await expect(field).toHaveAttribute('aria-invalid', 'true');
    await expect(field).toHaveAccessibleDescription('Enter a reason');
    await expect(field).toBeFocused();
  });

  test('Server rejects the reason', async ({ page }) => {
    await stub(page, 'accountant', { detail: openFees, waive: 422 });
    await page.goto(url);
    await toConfirmation(page);
    await inDialog(page, 'Waive fees').click();
    const field = page.getByRole('textbox', { name: 'Reason' });
    await expect(field).toHaveAttribute('aria-invalid', 'true');
    await expect(field).toHaveAccessibleDescription(/control characters/);
    await expect(field).toBeFocused();
    await expect(page.getByRole('alert').filter({ hasText: /./ })).toHaveCount(0);
  });

  test('Changed meanwhile', async ({ page }) => {
    await stub(page, 'accountant', { detail: openFees, waive: 409 });
    await page.goto(url);
    await toConfirmation(page);
    await inDialog(page, 'Waive fees').click();
    await expect(
      dialogOf(page, 'Waive late fees')
        .getByRole('alert')
        .filter({ hasText: /changed by someone else/i }),
    ).toHaveCount(1);
    await expect(page.getByRole('alert').filter({ hasText: /./ })).toHaveCount(1);
    await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveValue(waiverReason);
  });

  test('Not offered', async ({ page }) => {
    await stub(page, 'sales', { detail: openFees });
    await page.goto(url);
    await expect(page.getByRole('table', { name: 'Late fees' })).toBeVisible();
    await expect(opener(page, 'Waive late fees')).toHaveCount(0);
  });
});

test.describe('Waived fees and late returns in the detail', () => {
  test('Partial waiver reads clearly', async ({ page }) => {
    await stub(page, 'accountant', { detail: waived });
    await page.goto(`/billing/invoices/${waived.id}`);
    await expect(page.getByText('10.32, waived 6.99')).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Late fees waived' })).toBeVisible();
    await expect(page.getByRole('table', { name: 'Late fees' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Waive late fees' })).toHaveCount(0);
  });

  test('Late return in the detail', async ({ page }) => {
    await stub(page, 'accountant', { detail: finalLate });
    await page.goto(`/billing/invoices/${finalLate.id}`);
    for (const [label, value] of [
      ['Contract end', '2031-01-01'],
      ['Days late', '10'],
      ['Monthly payment', '316.67'],
      ['Late-return rent', '105.56'],
    ] as const)
      await expect(
        page.locator('dl div').filter({ has: page.getByText(label, { exact: true }) }),
      ).toContainText(value);
  });
});

// Contract: button "Issue credit note" opens the dialog "Issue credit note" with textbox "Amount" (hint "Up to
// {creditable}"), textbox "Reason", "Cancel" and "Continue"; the confirmation step has "Back" and "Issue"; POST
// .../credit-notes {amount, reason, version}; status "Credit note issued"; table "Credit notes"; facts "Credited" and
// "Contract credit balance"; "Credit balance" in Recorded by.
test.describe('Issue a credit note from the detail', () => {
  const url = `/billing/invoices/${paidCreditable.id}`;
  const fillForm = async (page: Page) => {
    await opener(page, 'Issue credit note').click();
    await expect(dialogOf(page, 'Issue credit note')).toBeVisible();
    await page.getByRole('textbox', { name: 'Amount' }).fill('10.32');
    await page.getByRole('textbox', { name: 'Reason' }).fill(creditReason);
  };

  test('Credit note issued', async ({ page }) => {
    await stub(page, 'accountant', { detail: paidCreditable });
    await page.goto(url);
    await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveCount(0);
    await fillForm(page);
    await expect(page.getByText('Up to 326.99')).toBeVisible();
    await inDialog(page, 'Continue').click();
    const dialog = dialogOf(page, 'Issue credit note');
    await expect(dialog).toContainText('Issue a credit note of 10.32?');
    const sent = page.waitForRequest((r) => r.method() === 'POST');
    await inDialog(page, 'Issue').click();
    const req = await sent;
    expect(req.url()).toMatch(/\/credit-notes$/);
    expect(req.postDataJSON()).toEqual({ amount: '10.32', reason: creditReason, version: 3 });
    await expect(dialog).toHaveCount(0);
    await expect(page.getByRole('status').filter({ hasText: 'Credit note issued' })).toHaveCount(1);
    await expect(page.getByRole('heading', { level: 1, name: 'Invoice' })).toBeFocused();
    const notes = page.getByRole('table', { name: 'Credit notes' });
    await expect(notes).toContainText('10.32');
    await expect(notes).toContainText(creditReason);
    await expect(page.getByText('Contract credit balance')).toBeVisible();
    await opener(page, 'Issue credit note').click();
    await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('');
    await expect(page.getByText('Up to 316.67')).toBeVisible();
  });

  test('Cancel the confirmation', async ({ page }) => {
    await stub(page, 'accountant', { detail: paidCreditable });
    await page.goto(url);
    await fillForm(page);
    await inDialog(page, 'Continue').click();
    await expect(inDialog(page, 'Issue')).toBeVisible();
    await inDialog(page, 'Back').click();
    await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('10.32');
    await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveValue(creditReason);
    await expect(inDialog(page, 'Continue')).toBeFocused();
    await inDialog(page, 'Continue').click();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('10.32');
    await expect(inDialog(page, 'Continue')).toBeFocused();
  });

  test('Dismissed', async ({ page }) => {
    await stub(page, 'accountant', { detail: paidCreditable });
    await page.goto(url);
    const o = opener(page, 'Issue credit note');
    for (const dismiss of [
      () => page.keyboard.press('Escape'),
      () => inDialog(page, 'Close').click(),
      () => inDialog(page, 'Cancel').click(),
    ]) {
      await o.click();
      await expect(dialogOf(page, 'Issue credit note')).toBeVisible();
      await dismiss();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(o).toBeFocused();
    }
  });

  test('Fields missing or wrong', async ({ page }) => {
    await stub(page, 'accountant', { detail: paidCreditable });
    await page.goto(url);
    await opener(page, 'Issue credit note').click();
    await inDialog(page, 'Continue').click();
    const amount = page.getByRole('textbox', { name: 'Amount' });
    await expect(inDialog(page, 'Issue')).toHaveCount(0);
    await expect(amount).toHaveAttribute('aria-invalid', 'true');
    await expect(amount).toHaveAccessibleDescription(/Enter an amount up to 326\.99/);
    await expect(amount).toBeFocused();
    await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveAttribute(
      'aria-invalid',
      'true',
    );
  });

  for (const status of [403, 409, 422] as const) {
    test(`Server answers ${status}`, async ({ page }) => {
      await stub(page, 'accountant', { detail: paidCreditable, credit: status });
      await page.goto(url);
      await fillForm(page);
      await inDialog(page, 'Continue').click();
      await inDialog(page, 'Issue').click();
      await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveValue('10.32');
      await expect(page.getByRole('textbox', { name: 'Reason' })).toHaveValue(creditReason);
      const messages = page.getByRole('alert').filter({ hasText: /./ });
      if (status === 422) {
        await expect(messages).toHaveCount(0);
        await expect(page.getByRole('textbox', { name: 'Amount' })).toBeFocused();
        await expect(page.getByRole('textbox', { name: 'Amount' })).toHaveAccessibleDescription(
          'Amount exceeds the creditable amount',
        );
      } else {
        await expect(messages).toHaveCount(1);
        await expect(dialogOf(page, 'Issue credit note').getByRole('alert')).not.toBeEmpty();
        await expect(inDialog(page, 'Continue')).toBeFocused();
        if (status === 409) await expect(messages).toContainText(/changed by someone else/i);
      }
    });
  }

  test('Not offered to sales', async ({ page }) => {
    await stub(page, 'sales', { detail: paidCreditable });
    await page.goto(url);
    await expect(page.getByText('Details')).toBeVisible();
    await expect(opener(page, 'Issue credit note')).toHaveCount(0);
  });
});

test.describe('Credit notes and the balance on the detail', () => {
  test('Seen by an accountant', async ({ page }) => {
    await stub(page, 'accountant', { detail: credited });
    await page.goto(`/billing/invoices/${credited.id}`);
    const notes = page.getByRole('table', { name: 'Credit notes' });
    await expect(notes.getByRole('columnheader', { name: 'Reason' })).toBeVisible();
    await expect(notes).toContainText(creditReason);
  });

  test('Seen by a reader', async ({ page }) => {
    const note = { ...credited.creditNotes[0], reason: undefined }; // JSON drops it
    await stub(page, 'sales', { detail: { ...credited, creditNotes: [note] } });
    await page.goto(`/billing/invoices/${credited.id}`);
    const notes = page.getByRole('table', { name: 'Credit notes' });
    await expect(notes).toBeVisible();
    await expect(notes.getByRole('columnheader', { name: 'Reason' })).toHaveCount(0);
  });

  test('Paid from the balance', async ({ page }) => {
    await stub(page, 'accountant', { detail: fromBalance });
    await page.goto(`/billing/invoices/${fromBalance.id}`);
    const row = page.getByRole('table', { name: 'Payments' }).getByRole('row').nth(1);
    await expect(row).toContainText('2027-02-15');
    await expect(row).toContainText('10.32');
    await expect(row).toContainText('Credit balance');
    await expect(page.getByText('306.35').first()).toBeVisible();
  });
});

test.describe('Swap invoices in the list and detail', () => {
  const swapUrl = `/billing/invoices/${swapInvoice.id}`;

  test('Swap invoice in the list', async ({ page }) => {
    await stub(page, 'accountant', { list: [swapSummary] });
    await page.goto('/billing');
    const row = page.getByRole('table', { name: 'Invoices' }).getByRole('row').nth(1);
    await expect(row).toContainText('Swap');
    await expect(row).toContainText('2027-05-24');
    await expect(row).toContainText('607.50');
    await expect(row).toContainText('Issued');
  });

  test('Swap invoice detail', async ({ page }) => {
    await stub(page, 'accountant', { detail: swapInvoice });
    await page.goto(swapUrl);
    await expect(page.getByText('Swap invoice', { exact: true })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Swap', exact: true })).toBeVisible();
    for (const v of ['2027-05-10', '15,000', '6,250', '7,500', '1,250', '0.15', '187.50'])
      await expect(page.getByText(v, { exact: true }).first()).toBeVisible();
    await expect(page.getByText(/excess km billed before/i)).toHaveCount(0);
    const rows = page.getByRole('table', { name: 'Damages' }).getByRole('row');
    await expect(rows).toHaveCount(2);
    await expect(rows.nth(1)).toContainText('Dented door');
    await expect(rows.nth(1)).toContainText('420.00');
    await expect(page.getByText('607.50').first()).toBeVisible();
  });

  test('Final invoice after a billed swap', async ({ page }) => {
    await stub(page, 'accountant', { detail: finalAfterSwap });
    await page.goto(`/billing/invoices/${finalAfterSwap.id}`);
    await expect(page.getByRole('heading', { name: 'Return' })).toBeVisible();
    await expect(
      page.getByText('Excess km billed at swaps', { exact: true }).locator('..'),
    ).toContainText('1,250');
  });
});
