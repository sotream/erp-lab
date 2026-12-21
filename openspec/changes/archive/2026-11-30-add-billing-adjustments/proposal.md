## Why

Billing can only add money to an invoice. An accountant who agrees with a customer to drop the late fees has no way to
do it, so the invoice stays `OVERDUE` and keeps earning fees. And a car kept after the contract end costs the customer
nothing but a larger km allowance, so a late return is free. Both were left out of `add-vehicle-return` as follow-ups.

## What Changes

- **Waive late fees.** An `accountant` or `admin` waives all late fees of an `OVERDUE` invoice in one action, with a
  mandatory reason, on `POST /api/billing/invoices/{id}/fee-waiver` with the invoice's `version`. The fee lines stay
  as a record; the invoice keeps who waived, when, why and how much. The reason is free text, so only accountant and
  admin see it; other readers see amount, who and when. The waived amount is the part of the fees still
  unpaid (fees already paid are not refunded). The outstanding amount drops by it, the invoice becomes `PAID` when
  that reaches 0.00 and stays `OVERDUE` otherwise, and the daily job never adds another fee line to it. A second
  waiver, an invoice without fees and any status other than `OVERDUE` get 409; a stale version gets 409, so a waiver
  racing the job or a payment is applied once on fresh state.
- **Outstanding** becomes amount + late fees − waived fees − paid, everywhere it is shown or checked.
- **Rent for a late return.** When the return date is after the contract end (the due date of the last schedule row),
  the final invoice gets a late-return line: monthly payment × days after the end / 30, rounded once half-even to
  cents. No multiplier, no line for an on-time or early return. Billing additionally reads the contract's
  `monthlyPayment` (above 0, up to 1,000,000.00); a `ContractReturned` whose contract lacks a valid one is skipped
  like a missing km per year.
  This reverses the "no extra rent" decision of ADR 0012 (new ADR 0016).
- **UI.** The invoice detail offers "Waive late fees" (reason field and a confirmation dialog) to accountant and admin
  on an overdue invoice with fees, and shows a waiver once made. A final invoice's Return section shows the contract
  end, days late, monthly payment and the late-return rent.
- Docs: `docs/modules/billing.md`, `docs/domain.md`, `docs/security.md`, ADR 0016.

Out of scope: waiving part of the fees or single lines, undoing a waiver, refunding fees already paid, credit notes,
waiving the invoice amount, any multiplier or penalty on late-return rent, rent for a return before the start or on
time, recomputing final invoices issued before this change, README and screenshots (deferred by the owner).

## Capabilities

### New Capabilities

- `fee-waiver`: who may waive an invoice's late fees, when, the checks and their order, the waived amount, the
  resulting outstanding amount and status, the record of who, when and why, and concurrency with payments and the job.

### Modified Capabilities

- `billing`: the outstanding amount subtracts waived fees.
- `late-fees`: no fee line is added to an invoice whose fees were waived.
- `final-invoice`: the late-return line in the amount and the detail, the monthly payment in the contract read
  check, and final invoices can have their fees waived.
- `billing-ui`: the waive action and the waiver on the invoice detail; the late-return rows in the Return section.
- `accessibility`: the new Billing states are audited.

## Impact

- `services/billing-service`: two Flyway migrations (late-return columns; waiver columns and the `paid` check that
  now subtracts waived fees), `FinalCharge`, the contract read, the `ContractReturned` handler, a waiver endpoint in
  the invoice package, the job, the security rule for the new path, the invoice response.
- `frontend/remotes/billing`: waiver form and dialog, detail and Return section; Vitest and Playwright (audit).
- `frontend/fixtures`: `invoice-waived.json`, `invoice-final-late.json`.
- No change to events, other services, the gateway, Keycloak or Compose. contract-service already serves
  `monthlyPayment` on the contract detail to the `billing-service` role.
