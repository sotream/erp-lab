## ADDED Requirements

### Requirement: Billing screens are captured

The screenshot command SHALL also write `docs/screenshots/billing-list.png` (the invoice list with invoices in
several statuses, including an overdue and a final invoice), `docs/screenshots/invoice-overdue.png` (an overdue
installment with its late fees and the "Waive late fees" form in view) and `docs/screenshots/invoice-final.png` (a
final invoice of a late return with "Late-return rent" in view), all seen by `accountant`, from fixture data, with no
backend running.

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
- **THEN** it first checks that the field labelled "Payment date" has the value 2031-01-12, and if it has another
  value the command exits non-zero and leaves the previous `invoice-overdue.png` unchanged

## MODIFIED Requirements

### Requirement: Screenshots show a signed-in user
Screenshots SHALL be taken as a fixture user served in place of `/api/me`, chosen per screen so each shows the
controls of the role that uses it: "Fleet Manager" (`fleet-manager`) for the shell home and Fleet screens, "Sales
Representative" (`sales`) for the customer list and the contract screens, "Credit Officer" (`credit-officer`)
for the application detail, and "Accountant" (`accountant`) for the Billing screens.

#### Scenario: Signed-in header
- **WHEN** the screenshot command runs
- **THEN** every screenshot, the Billing ones included, shows its fixture user's name in the header
