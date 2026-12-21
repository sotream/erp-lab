## ADDED Requirements

### Requirement: Vehicle swap screens are captured

The screenshot command SHALL also write `docs/screenshots/swap-dialog.png` (the filled "Swap vehicle" dialog on a
leased car's Fleet detail, seen by `fleet-manager`), `docs/screenshots/contract-swaps.png` (a signed contract with
its "Vehicle swaps" table in view, seen by `sales`) and `docs/screenshots/invoice-swap.png` (a swap invoice with its
"Swap" section in view, seen by `accountant`), at 1440x900, from fixtures, no backend, fixed date 2031-01-12.

#### Scenario: Swap screenshots

- **WHEN** a developer runs `pnpm -C frontend screenshots` with no backend running
- **THEN** `swap-dialog.png`, `contract-swaps.png` and `invoice-swap.png` are written at 1440x900 and show the
  fixture data, and the dialog in `swap-dialog.png` shows a selected replacement, an odometer reading and one
  damage line

#### Scenario: Swap screenshots are repeatable

- **WHEN** the command runs twice with no UI change in between
- **THEN** each of the three swap images is identical in both runs

#### Scenario: Swap dialog fits the viewport

- **WHEN** the command captures `swap-dialog.png` (checked by the capture itself, not by an automated test)
- **THEN** the whole open dialog lies inside the 1440x900 viewport; otherwise the command exits non-zero and leaves
  the previous `swap-dialog.png` unchanged

#### Scenario: Replacement missing from the fixture

- **WHEN** the command runs with `SCREENSHOT_SHARED_FIXTURES` pointing at a copy of the shared fixtures whose swap
  names a replacement that is not among the offered cars
- **THEN** the command exits non-zero and leaves the previous `swap-dialog.png` unchanged

### Requirement: A dialog is captured on a phone

The screenshot command SHALL also write `docs/screenshots/payment-sheet-phone.png`: the overdue invoice seen by
`accountant` at a 390x844 viewport with the "Record payment" dialog open as a bottom sheet, from fixture data, with
no backend running and the fixed date 2031-01-12.

#### Scenario: Phone sheet screenshot

- **WHEN** a developer runs `pnpm -C frontend screenshots` with no backend running
- **THEN** `payment-sheet-phone.png` is written at exactly 390x844 and shows the open "Record payment" dialog, with
  the page behind it scrolled to the top

#### Scenario: Phone sheet screenshot is repeatable

- **WHEN** the command runs twice with no UI change in between
- **THEN** `payment-sheet-phone.png` is identical in both runs

#### Scenario: Payment date is checked on the phone

- **WHEN** the command captures `payment-sheet-phone.png` (checked by the capture itself, not by an automated test:
  the fixed date cannot be changed from outside)
- **THEN** it first checks that the field labelled "Payment date" has the value 2031-01-12, and if it has another
  value the command exits non-zero and leaves the previous `payment-sheet-phone.png` unchanged

### Requirement: Shared fixtures folder can be overridden

Setting `SCREENSHOT_SHARED_FIXTURES` SHALL make the command read the shared fixtures (normally `frontend/fixtures/`)
from that folder instead, so a test can run the capture against broken data without touching the real fixtures.

#### Scenario: Shared fixtures from another folder

- **WHEN** the command runs with `SCREENSHOT_SHARED_FIXTURES` set to an unchanged copy of `frontend/fixtures/`
- **THEN** it succeeds and writes the same images as without the variable

## MODIFIED Requirements

### Requirement: Screenshots are deterministic
Screenshots SHALL be taken with a fixed viewport (1440x900, except `payment-sheet-phone.png` at 390x844), a fixed
light color scheme, animations disabled and seeded data, so that re-running the command without UI changes produces
visually identical images.

#### Scenario: Re-run without changes
- **WHEN** the command runs twice with no UI change in between
- **THEN** both runs produce images with the same dimensions and no visible differences

### Requirement: Billing screens are captured

The screenshot command SHALL also write `docs/screenshots/billing-list.png` (invoices in several statuses, including
an overdue, a final and a swap invoice), `docs/screenshots/invoice-overdue.png` (an overdue installment with its late
fees and the "Record payment" and "Waive late fees" buttons in view, no dialog open) and
`docs/screenshots/invoice-final.png` (a late-return final invoice with "Late-return rent" in view), all seen by
`accountant`, from fixtures, no backend.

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

#### Scenario: Swap invoice in the list

- **WHEN** the command captures `billing-list.png`
- **THEN** the list shows a row of kind "Swap" next to the overdue and the final invoice rows

#### Scenario: Swap invoice row matches its detail fixture

- **WHEN** the screenshot fixtures are read
- **THEN** the Billing list fixture has exactly one row of kind `SWAP`, and its id equals the id of the shared swap
  invoice fixture

### Requirement: Screenshots show a signed-in user
Screenshots SHALL be taken as a fixture user served in place of `/api/me`, chosen per screen so each shows the
controls of the role that uses it: "Fleet Manager" (`fleet-manager`) for the shell home and Fleet screens, "Sales
Representative" (`sales`) for the customer list and the contract screens, "Credit Officer" (`credit-officer`)
for the application detail, and "Accountant" (`accountant`) for the Billing screens.

#### Scenario: Signed-in header
- **WHEN** the screenshot command runs
- **THEN** every 1440x900 screenshot, the Billing and swap ones included, shows its fixture user's name in the header

#### Scenario: Phone screenshot has no header check
- **WHEN** the screenshot command writes `payment-sheet-phone.png`
- **THEN** it is taken as "Accountant", and the header name check does not apply to it, because a 390 px image has
  no header area where a 1440 px layout draws the user name
