## Context

Billing stores each invoice as one row with `amount`, `late_fees` and `paid` (sums of their lines) and a `version`
that every writer bumps: payments (`InvoiceService.pay`), the daily `BillingJob` and the contract-event handlers all
use `update ... where version = ?`. Outstanding is computed (`amount + late_fees - paid`) in the row mapper, the job
and the payment check; V1 backs it with an unnamed check `paid >= 0 and paid <= amount + late_fees`.
`LateFees.newLines` derives the missing lines from the stored ones (a `ONE_OFF` exists or not, daily lines start
after the last one), so deleting lines would make the job write them again.

For a return, `ContractClient` already reads the contract's status, customer, schedule rows (number, due date,
payment), `returnId`, vehicle id, `startDate` and `kmPerYear`. contract-service also serves `termMonths` and
`monthlyPayment` on the same detail; Billing ignores them today. `FinalCharge.compute(start, returnDate, kmPerYear,
startKm, odometerKm)` is a pure function; `ContractEventHandler.returned` stores its result.

Fleet's return endpoint checks role and `preferred_username` in a `RECORDER` authorization rule in its
`SecurityConfig`, so 403 comes before the body is read; Billing's payment endpoint checks the username in the
controller after deserialization (documented order, kept as is).

## Goals / Non-Goals

**Goals:** the rules in `specs/`, with the fewest new moving parts: no new table, no event, no new service call.

**Non-Goals:** a general adjustment or credit-note model, partial waivers, refunds, recomputing old final invoices,
moving the payment endpoint to the recorder rule.

## Decisions

### D1. The waiver lives on the invoice row; fee lines stay

V5 adds `fees_waived numeric(19,2) not null default 0`, `waiver_reason varchar(500)`, `waived_by varchar(255)`,
`waived_at timestamptz` to `invoice`, with named checks:

- `invoice_waiver_shape_check`: `waived_at`, `waived_by`, `waiver_reason` are all null with `fees_waived = 0`, or all
  set with `fees_waived > 0`;
- `invoice_fees_waived_check`: `fees_waived <= late_fees`;
- the V1 multi-column check on `paid`, which Postgres named `invoice_check` (verified), is replaced:
  `alter table invoice drop constraint invoice_check;` then `invoice_paid_check`:
  `paid >= 0 and paid <= amount + late_fees - fees_waived`. The migration test asserts `invoice_check` is gone.

Outstanding becomes `amount + late_fees - fees_waived - paid` in the row mapper, the job's overdue test and therefore
the payment check. `late_fees` keeps meaning "fees charged", so the late fees table and its sum still agree.

Rejected: deleting the fee lines (the job would charge them again and the record is lost); a separate `fee_waiver`
table (one row per invoice at most, and every list query would need a join to compute outstanding).

### D2. Waived amount is the unpaid part of the fees

`waived = min(late_fees, outstanding)`. Payments are not allocated to amount or fees, so "fees already paid" is
whatever was paid above the amount. Waiving more would push `paid` above the new total and need a refund or credit,
which is out of scope. An `OVERDUE` invoice always has outstanding above 0.00, so a waiver with fees above 0.00 always
waives something. The new status is `PAID` when the new outstanding is 0.00, else it stays `OVERDUE` (the amount is
still past due).

### D3. A second waiver is 409, not a no-op

Every write is version-guarded, so a retried request after success already carries a stale version and gets 409. A
no-op 200 would need a second rule and could hide that the stored reason is not the one just typed. 409 also covers
"nothing to waive" (no fees, or status other than `OVERDUE`), matching payments on `SCHEDULED`, `PAID` or `VOID`
invoices. The UI never offers the action in those states, so a 409 there means someone else got there first: the
detail reloads, as for payments. One problem detail for all: "The invoice was changed or has no late fees to waive".

### D4. Endpoint and check order

`POST /api/billing/invoices/{id}/fee-waiver`, body `{reason, version}`, answer 200 with the invoice detail (a state
change of the invoice, not a new addressable resource, so no 201 or `Location`). `WaiverRequest(@NotNull Long
version, @NotBlank @Size(max = 500) String reason)` with the reason trimmed in the compact constructor, null-safe
(`reason == null ? null : reason.strip()`), so an absent or null reason reaches `@NotBlank` (422) instead of a
`NullPointerException`. The existing `ApiExceptionHandler.unreadable` decides the body errors: unknown fields and wrong
types are 422 naming the field, a malformed body is 400 "Malformed request body". Order: 401, 403, 400, 422, 404,
409.

`SecurityConfig` gets a `WAIVER` authorization rule copied from fleet's `RECORDER`: role `accountant` or `admin`, and
`preferred_username` present, not blank, at most 255 characters (`waived_by` is `varchar(255)`). It is matched before
the generic rules, so 401 and 403 come before the body is read.

### D5. One versioned update, raced like a payment

`InvoiceService.waive` in one transaction: load the row (404), compare the version and check waivable (409), then
`update invoice set fees_waived = ?, waiver_reason = ?, waived_by = ?, waived_at = ?, status = ?, version = version + 1
where id = ? and version = ? and waived_at is null`; 0 rows is 409. `waived_at` comes from the injected clock.

The job reads `waived_at` and, when it is set, adds no fee line (no call to `LateFees.newLines`). A waiver committing
between the job's read and write makes the job's versioned update fail; the job retries on fresh state and sees the
waiver. A job commit before the waiver bumps the version, so the waiver gets 409. Two waivers or a waiver and a
payment on the same version: the second update matches 0 rows.

### D5a. The reason is shown only to accountant and admin

The reason is free text that may name a person, as Fleet's damage text, and Fleet hides that from `sales` and
`credit-officer`. So `InvoiceService.get` takes whether the caller is `accountant` or `admin` (from the controller's
authentication) and leaves `waiver.reason` null otherwise; `@JsonInclude(NON_NULL)` drops it. Amount, `waivedBy` and
`waivedAt` stay visible to every reader, so the outstanding amount can be explained. The waiver answer goes only to
accountant and admin, so it always has the reason.

### D6. Contract end and monthly payment

Contract end = due date of the last schedule row, which Billing already reads and checks (rows 1 to n in due-date
order). It is by construction start date + term months, clamped like the schedule, so no `termMonths` read and no
second clamp implementation.

The monthly payment is read from the contract's `monthlyPayment` field (a string, like row payments), checked as
above 0, at most 1,000,000.00 and at most 2 decimals (the cap keeps `monthly × days` far inside `numeric(19,2)` and
rejects inputs like "1e400" before any arithmetic; a skip logs ids only, never the value), kept as a nullable `ContractData.monthlyPayment`, and required by
the `ContractReturned` check next to `kmPerYear` and `startDate`. A missing or bad value skips the event, as the
spec's existing "without its terms" rule does.

Rejected: row 1's payment. It equals the monthly payment today, but only because the last row absorbs rounding;
reading the named term does not depend on that.

### D7. FinalCharge computes the rent

`FinalCharge.compute` gains `contractEnd` and `monthlyPayment` and `Charge` gains `daysLate` (0 when not late) and
`lateReturnCharge` (null when not late; 0.00 is a real line when a tiny payment rounds to zero, and is stored
and shown as "0.00"). `daysLate = max(0, DAYS.between(contractEnd, returnDate))`; rent =
`monthlyPayment × daysLate`, then `divide(30, 2, HALF_EVEN)`: `BigDecimal.divide` with a scale rounds the exact
quotient once, so there is no intermediate rounding. Both dates are `LocalDate` Berlin calendar dates (Fleet sets the
return date as today in Europe/Berlin), so no zone conversion happens in Billing. The handler adds the rent to the
amount.

### D8. Late-return storage and response

V4 adds `contract_end date`, `days_late integer`, `monthly_payment numeric(19,2)`, `late_return_charge
numeric(19,2)` to `invoice`, all null unless the return was late, with `invoice_late_return_shape_check`: all null, or
all set with `kind = 'FINAL'`, `days_late > 0`, `monthly_payment > 0`, `late_return_charge >= 0`. The detail's
`final` gets `lateReturn {contractEnd, daysLate, monthlyPayment, charge}` (money as strings), absent when null. Final
invoices issued before this change keep null columns: no backfill, no recomputation.

V4 is the late-return migration (group 2), V5 the waiver migration (group 3), in task order.

### D9. UI

`WaiverForm.tsx` in the billing remote: the reason field and errors follow the contracts cancel form, the
confirmation follows fleet's `ReturnForm` `ConfirmDialog` (`<dialog>` with `showModal()`, Escape and Cancel return
focus to the submit button, after confirm focus goes to the heading). `Detail.tsx` decides when to offer it (role via
`hasRole(user, 'accountant')`, which includes admin; `OVERDUE`, `lateFees` above 0.00, no `waiver`), passes the
shared alert and status callbacks like `PaymentForm`, and shows the "Late fees waived" section with `Facts`, the
"Reason" entry only when `waiver.reason` is present. With a waiver the Late fees fact reads "{lateFees}, waived
{waiver.amount}", so a partial waiver (fees 10.32, waived 6.99) adds up against paid and outstanding. The
amount in the dialog is `min(lateFees, outstanding)` with the existing `cents` helper. The Return section adds four
rows when `final.lateReturn` is present. No new shared dependency.

### D10. ADR only for the rent

The rent reverses the accepted ADR 0012 sentence "A late return earns a larger allowance and no extra rent". ADRs are
not edited, so ADR 0016 "Rent for a late return" records the new rule and supersedes that sentence. The waiver rules
are domain rules that live in the `fee-waiver` spec; no ADR.

## Risks / Trade-offs

- [The reason is free text and may name a person, with no retention rule] → shown only to accountant and admin
  (D5a), never in logs or problem bodies; listed in `docs/security.md` Known limits next to damage text.
- [A waiver cannot be undone] → confirmation dialog naming the amount; a mistake needs a manual database fix.
- [contract-service stops sending `monthlyPayment`] → every `ContractReturned` is skipped and the saga is stuck, as
  for a missing `kmPerYear`; the billing test stub carries the field and the contract-service detail always has it.
- [Fleet records the return days after the car came back] → rent counts to Fleet's return date; accepted, the
  inspection date is the business fact Billing has.
- [The job still scans waived `OVERDUE` invoices daily] → the existing `ponytail:` note on the job's query covers it.

## Migration Plan

Two additive Flyway migrations, deployed with the code. New columns are nullable or default 0, existing rows satisfy
the new checks (V5's paid check is the V1 check with `- 0`). Rollback: deploy the previous build; the extra columns
are ignored by it, but a waived invoice would show its full fees again until the build returns.
