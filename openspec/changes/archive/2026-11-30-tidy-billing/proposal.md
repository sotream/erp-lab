## Why

The security review of `add-billing-adjustments` (archived tasks 5.1) left minors open. Two were declined then and are
picked up now: the database lets a stored waiver reason be blank (the API's `@NotBlank` is the only guard). Code
review also noted that Billing accepts money strings in exponent notation ("1E+3" passes as 1000.00) from the contract
service (monthly payment, schedule rows) and from Fleet (damage amounts), although every money string in the system
is a plain decimal.

## What Changes

- **DB guard.** Migration V6 replaces `invoice_waiver_shape_check`: the waived branch also needs
  `length(btrim(waiver_reason)) > 0` (and keeps `waiver_reason is not null`, since a CHECK passes on NULL).
- **Plain decimals from Contracts and Fleet.** `ContractClient` accepts a schedule row `payment` and `monthlyPayment`,
  and `FleetClient` a damage `amount`, only as a plain decimal string (digits, optionally a point and 1 or 2 decimals; no sign, exponent or spaces). Other values
  fail the existing checks, with the existing skip.
- Docs: `docs/modules/billing.md` (contract and return checks, the waiver's stored reason).

Of the other 5.1 minors, the `FinalCharge` cast (`Math.toIntExact`) and the `docs/security.md` line are already fixed.
The log check for a 200 waiver is already covered: `nothingPrivateInErrorsAndLogs` attaches its `ListAppender` before
the 200 call.

Out of scope: any API or UI change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `fee-waiver`: a blank stored reason is refused by the database.
- `final-invoice`: the monthly payment and damage amounts must be plain decimal strings.
- `billing`: schedule row payments must be plain decimal strings.

## Impact

`services/billing-service`: `db/migration/V6__waiver_reason_not_blank.sql`, `contracts/ContractClient.java`,
`contracts/FleetClient.java`, tests (`FeeWaiverMigrationTest` or a new V6 migration test, `FinalInvoiceTests`,
`ContractReadCheckTests`). `docs/modules/billing.md`. No API, event or frontend change. Existing rows are unaffected
(the API never stored a blank reason).
