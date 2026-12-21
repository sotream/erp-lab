// Contract: `billing-ui` "Buyout invoices in the list and detail" through the shell on 3000 with the real Billing
// remote on 3004 (stubs from ./support; the invoices come from `frontend/fixtures/invoice-buyout.json` and
// `invoice-buyout-late.json`, read when a test runs). Same labels as test/buyout.test.tsx.
import { expect, test } from '@playwright/test';
import { buyoutFree, buyoutInvoice, buyoutLate, buyoutSummary, stub } from './support';

test('Buyout invoice in the list', async ({ page }) => {
  await stub(page, 'accountant', { list: [buyoutSummary()] });
  await page.goto('/billing');
  const row = page.getByRole('table', { name: 'Invoices' }).getByRole('row').nth(1);
  await expect(row).toContainText('Buyout');
  await expect(row).toContainText('2030-12-24');
  await expect(row).toContainText('7479.97');
  await expect(row).toContainText('Issued');
  await expect(row).not.toContainText(' of ');
});

test('Buyout invoice detail', async ({ page }) => {
  const invoice = buyoutInvoice();
  await stub(page, 'accountant', { detail: invoice });
  await page.goto(`/billing/invoices/${invoice.id}`);
  await expect(page.getByText('Buyout invoice', { exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Buyout', exact: true })).toBeVisible();
  for (const v of ['2030-12-10', '7200.00', '279.97'])
    await expect(page.getByText(v, { exact: true }).first()).toBeVisible();
  await expect(page.getByText('Installments voided', { exact: true }).locator('..')).toContainText(
    '1',
  );
  await expect(page.getByText('Remaining principal', { exact: true }).locator('..')).toContainText(
    '279.97',
  );
  await expect(page.getByText(/km driven|excess km|excess mileage/i)).toHaveCount(0);
  await expect(page.getByRole('table', { name: 'Damages' })).toHaveCount(0);
  await expect(page.getByText(/contract end|rent/i)).toHaveCount(0);
  await expect(
    page.getByText('Unpaid invoices of this contract stay payable.', { exact: true }),
  ).toBeVisible();
  await expect(page.getByText('7479.97').first()).toBeVisible();
  await expect(page.getByRole('button', { name: 'Record payment' })).toBeVisible();
});

test('Buyout after the contract end', async ({ page }) => {
  const invoice = buyoutLate();
  await stub(page, 'accountant', { detail: invoice });
  await page.goto(`/billing/invoices/${invoice.id}`);
  await expect(page.getByText('Buyout invoice', { exact: true })).toBeVisible();
  for (const v of ['2031-01-11', '2031-01-01', '10', '105.56', '7305.56'])
    await expect(page.getByText(v, { exact: true }).first()).toBeVisible();
  await expect(page.getByText(/installments voided|remaining principal/i)).toHaveCount(0);
});

test('A buyout invoice of 0.00', async ({ page }) => {
  const invoice = buyoutFree();
  await stub(page, 'accountant', { detail: invoice });
  await page.goto(`/billing/invoices/${invoice.id}`);
  await expect(page.getByText('Buyout invoice', { exact: true })).toBeVisible();
  await expect(page.getByText('Nothing to pay', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Record payment' })).toHaveCount(0);
});
