## MODIFIED Requirements

### Requirement: Billing screens are captured

The screenshot command SHALL also write `docs/screenshots/billing-list.png` (invoices in several statuses, including
an overdue and a final invoice), `docs/screenshots/invoice-overdue.png` (an overdue installment with its late fees and
the "Record payment" and "Waive late fees" buttons in view, no dialog open) and `docs/screenshots/invoice-final.png`
(a late-return final invoice with "Late-return rent" in view), all seen by `accountant`, from fixtures, no backend.

#### Scenario: Billing screenshots

- **WHEN** a developer runs `pnpm -C frontend screenshots` with no backend running
- **THEN** `billing-list.png`, `invoice-overdue.png` and `invoice-final.png` are written at 1440x900 and show the
  fixture data

#### Scenario: Billing screenshots are repeatable

- **WHEN** the command runs twice with no UI change in between
- **THEN** each of the three Billing images is identical in both runs

#### Scenario: Billing remote port busy

- **WHEN** the command runs without `SCREENSHOT_BASE_URL` while something listens on port 3004
- **THEN** the command exits non-zero, names port 3004, and no Billing PNG is overwritten

### Requirement: Billing screenshots use a fixed date

Values the Billing screens derive from today, such as the prefilled payment date, SHALL come from a fixed date
(2031-01-12), so the images do not change from one day to the next.

#### Scenario: Payment date is checked before the shot

- **WHEN** the command captures `invoice-overdue.png`
- **THEN** it first opens "Record payment", checks that the field labelled "Payment date" has the value 2031-01-12,
  and closes the dialog; if the field has another value the command exits non-zero and leaves the previous
  `invoice-overdue.png` unchanged
