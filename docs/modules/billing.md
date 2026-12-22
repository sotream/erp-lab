# Billing

Billing turns a signed contract's payment schedule into monthly invoices, issues them, marks unpaid ones overdue and charges late fees. When the car comes back it issues one final invoice for excess mileage, damages and late-return rent. It is a Spring service (`services/billing-service`, package `lab.erp.billing`, database `billing`, port 8084). It owns its data; it learns about contracts from Kafka and reads contract-service (and, for a return or a swap, fleet-service) with its service token. It publishes one reply event through its own outbox.

## Tenants

Invoices, payments, late fees, damages, credit notes and credit balances belong to the tenant in the caller's token
([ADR 0023](../adr/0023-tenant-model.md), [ADR 0024](../adr/0024-tenant-data-isolation.md)). Another tenant's invoice is a 404
and a token without a valid `tenant_id` gets 403. The service connects as `billing_app`, which owns nothing, so row-level
security applies to every query, `JdbcTemplate` included.

The daily job walks the tenants one by one. It lists them through the `billing_sys` login (it can only read `invoice` and
`credit_balance`, [ADR 0025](../adr/0025-system-login.md)), then runs each tenant's pass in that tenant's context. A tenant
that fails is logged and the others still run. The overdue gauge counts all tenants through the same login.

A Kafka event runs as the tenant in its `tenantId`; an event without a valid one is skipped as malformed. The reads of
Contracts and Fleet use the service token, which has no tenant, so each call names the tenant of the event it handles in
`X-Tenant-Id` ([ADR 0026](../adr/0026-tenant-in-events.md)). `outbox` and `processed_event` carry `tenant_id` too.

## Invoice states

```mermaid
stateDiagram-v2
    [*] --> SCHEDULED: ContractSigned
    SCHEDULED --> ISSUED: job, issue date reached
    SCHEDULED --> VOID: ContractCancelled
    SCHEDULED --> VOID: ContractReturned, due after the return date
    SCHEDULED --> VOID: ContractBoughtOut, due after the buyout date
    ISSUED --> OVERDUE: job, due date passed and something is outstanding
    ISSUED --> PAID: payment covers the amount
    OVERDUE --> PAID: payment covers amount and fees
    OVERDUE --> PAID: waiver leaves nothing outstanding
    ISSUED --> PAID: credit balance covers the outstanding amount
    OVERDUE --> PAID: credit balance covers the outstanding amount
    PAID --> [*]
    VOID --> [*]
```

A final invoice is a separate row of kind `FINAL` (see below): it is created `ISSUED`, or `PAID` when it is 0.00, and then follows the same states from `ISSUED`. A swap invoice (kind `SWAP`, see "Swap invoice") is created `ISSUED` and follows the same states.

One invoice per schedule row. Issue date = due date minus 14 days (a constant, part of the specs). Outstanding = `amount + late_fees - fees_waived - paid`, computed. `late_fees` and `paid` are sums of their lines, kept on the invoice row (`late_fees` stays the fees charged; `fees_waived` is 0.00 until a waiver); every change bumps `version`.

### The OVERDUE trap

An `OVERDUE` invoice whose amount is fully paid but whose fees are still open stays `OVERDUE`. It becomes `PAID` only when amount and fees are both paid. The detail screen says so in words. Daily fees stop at once (no unpaid base), the one-off and earlier daily fees remain to be paid. A waiver of the open fees ends the trap: the invoice becomes `PAID` when nothing is outstanding (see Waiving late fees).

## Final invoice

When the vehicle is returned, `contract-service` publishes `ContractReturned {contractId, returnId}`. Billing reads the contract and the return and stores one invoice of kind `FINAL` per contract (a partial unique index backs "at most one"). Its `installment` and `installments` are null. The amount is the excess-mileage charge plus the damage lines of the inspection plus, for a return after the contract end, the rent for the extra days, plus, for an early termination, the payoff of the voided installments.

```
whole     = largest m with startDate.plusMonths(m) <= returnDate      (clamps like the schedule)
months    = max(1, whole + (startDate.plusMonths(whole) < returnDate ? 1 : 0))
allowance = kmPerYear x months / 12, rounded half-even to whole km
leaseKm   = priorKm + odometer - startKm                              (priorKm: km of earlier cars, 0 without a swap)
billedKm  = sum of km_excess of the contract's stored SWAP invoices (0 without a swap)
excess    = max(0, leaseKm - allowance - billedKm)                    (no tolerance)
charge    = excess x 0.15 EUR (constant), 2 decimals half-even
contractEnd = due date of the last schedule row
daysLate  = max(0, days from contractEnd to returnDate)               (Berlin calendar dates)
rent      = monthlyPayment x daysLate / 30, rounded once, 2 decimals half-even (only when daysLate > 0)
remainingPrincipal = sum of the stored principal of the installments this invoice voids (exact)
penalty   = remainingPrincipal x 0.03 (PENALTY_RATE, constant), 2 decimals half-even, the only rounding of the payoff
amount    = charge + sum of damages + rent + remainingPrincipal + penalty
```

Every started month counts in full: 7 months and 14 days earn the allowance of 8 months.

### Final invoice after a vehicle swap

The excess is counted over the whole lease, not per car. `priorKm` comes from Fleet's return (the km the earlier cars drove; absent means 0, any value that is not an integer from 0 to 2,000,000 skips the event). `billedKm` is the sum of `km_excess` over every stored `SWAP` invoice of the contract, so km already billed at a swap are not billed again. Nothing is ever refunded: if the customer drives less after a swap the excess just falls to 0 and the swap invoice stands. A waiver or credit note on a swap invoice does not change its `km_excess`; it still counts as billed. `km_driven` on the final invoice is the lease km. The final invoice stores `km_excess_billed` and the API shows `final.kmExcessBilled` only when the contract has swap invoices (omitted otherwise).

Example (worked-example contract): a swap on 2027-05-10 billed 1250 km. Return on 2027-08-15 with start km 300, odometer 4300 and prior km 7500: months 8, allowance 10000, lease km 11500, billed 1250, excess 250, charge 37.50, `kmExcessBilled` 1250.

Before the final invoice reads `billedKm`, the `ContractReturned` handler takes the contract's `credit_balance` row lock (`CreditBalance.lock`). The swap handler follows the same rule, so returns and swaps of one contract are handled one after the other.

Worked example: 15000 km a year, start 2027-01-01, returned 2027-08-15 with start km 12 and odometer 11262. Months of use 8, allowance 10000 km, driven 11250, excess 1250, charge 187.50. Damages 350.00 (scratched rear bumper) and 420.55 (cracked windscreen) make 770.55, so the charges are 958.05. Installments 8 to 48 are voided: their principal is 10420.98, the penalty 312.63 (312.6294 rounded), so the final invoice is 958.05 + 10420.98 + 312.63 = 11691.66.

Late-return example: monthly payment 316.67, contract end 2031-01-01, returned 2031-01-11. Days late 10, rent 316.67 x 10 / 30 = 105.56 (105.5567 rounded once). With no excess and no damages the final invoice is 105.56. A rent that rounds to 0.00 is still stored and shown as a line.

- **Dates and status.** Issue date and `issuedOn` are today in Europe/Berlin when Billing handles the event, which can be later than the return date; the due date is the issue date + 14 days. Months of use still count to the return date. An amount above 0.00 is `ISSUED`. An amount of 0.00 is `PAID` at once and takes no payment (409).
- **Voiding.** In the same transaction, every `SCHEDULED` installment due after the return date becomes `VOID` (version bumped, so a job run racing with it retries on fresh state). Installments due on the return date, and all `ISSUED`, `OVERDUE` or `PAID` ones, stay and remain payable. The worked example voids installments 8 to 48 (41) when 1 to 7 are issued or paid. An early termination, a final invoice that voids at least one installment, adds `remainingPrincipal` (the principal of exactly the rows it voids, read from the contract schedule, no annuity maths in Billing) and a 3 % `penalty` on it; the interest of those rows is forgiven. The three values are stored on the invoice (`installments_voided`, `remaining_principal`, `termination_penalty`, all null or all set; old final invoices keep nulls). A return on or after the contract end, or one whose later installments are all issued, has no such part. The started month still earns its full allowance. The voided rows are locked with `select ... for update` before the insert, so the payoff always equals what was voided. If the schedule rows matching the locked installments differ in number from the locked ones, nothing is inserted or voided: only the dedupe row is written and the usual skip ERROR is logged (ids only). The database also requires `amount >= remaining_principal + termination_penalty` on a stored payoff.
- **Late return.** The months of use have no upper limit at the term end: a vehicle returned after the term earns a larger allowance (2027-01-01 to 2029-03-10 on a 24-month contract counts 27 months) and pays rent for each day after the contract end, a 30th of the monthly payment per day (ADR 0016). The columns `contract_end`, `days_late`, `monthly_payment` and `late_return_charge` are null unless the return was late; final invoices issued before this rule keep them null (no backfill).
- **A lease from before this change** has no recorded start date at Fleet, so it can be returned before the contract's start date. Billing then counts 1 month of use.
- **Late fees.** The job and the late-fee rule work on any `ISSUED` or `OVERDUE` invoice, so a final invoice earns the same fees and is paid like an installment. The cap is 10 % of its amount (11691.66 gives 1169.17; 958.05 gives 95.80; a final invoice of 4.95 gives 0.50).
- **Reply.** In the transaction that stores the invoice Billing writes `FinalInvoiceIssued {contractId, invoiceId}` to its outbox; the shared relay (`services/messaging`) publishes it on `billing.billing-events`, key `contractId`. Contracts closes the contract on it. A second `ContractReturned` for a contract that already has its final invoice reads nothing and publishes the reply again.

## Swap invoice

When the vehicle of a lease is swapped, `contract-service` publishes `ContractVehicleSwapped {contractId, swapId}` (ids only). Billing reads the contract and the swap from Fleet and stores one invoice of kind `SWAP` per swap (a partial unique index on `swap_id` backs "at most one"). It voids and changes no installment, it is not a final invoice and publishes no event. `installment`, `installments` and `return_id` are null.

The formula is the final invoice's, with the swap date as the end: months of use from the contract start (every started month counts in full), allowance = `kmPerYear` x months / 12, lease km = `priorKm + odometerKm - startKm`, excess km = lease km - allowance - km already billed (the sum of `km_excess` over every stored `SWAP` invoice of the contract), at least 0, charge = excess km x 0.15 (half-even, 2 decimals). The amount is the charge plus the damage lines (in order, as `invoice_damage`). The invoice is issued today in Europe/Berlin (`issue_date` = `issued_on`), due 14 days later, status `ISSUED`. Late fees, the job, payments, waivers and credit notes treat it like any issued invoice; none of them changes `km_excess`, so a credited swap invoice still counts as billed km.

Worked example (15000 km a year, start 2027-01-01): a swap on 2027-05-10 with start km 12, odometer 7512, prior km 0 and one damage "Dented door" 420.00. Months 5, allowance 6250, lease km 7500, billed 0, excess 1250, charge 187.50, amount 607.50, due 2027-05-24. A second swap on 2027-08-15 with prior km 7500, start km 300, odometer 4300: months 8, allowance 10000, lease km 11500, billed 1250, excess 250, charge 37.50.

Zero case: when the amount is 0.00 (within the allowance and no damages, or the customer drove less since a billed swap) nothing is stored and nothing is logged as an error; the event is only marked handled. Nothing is ever refunded.

`km_excess_billed` is always a number on a `SWAP` row (0 when the contract had no swap invoice yet). The detail's `swap{swapId, swapDate, monthsOfUse, kmPerYear, kmAllowance, kmDriven, kmExcessBilled, kmExcess, ratePerKm, excessCharge, damages, damagesTotal}` is the same shape as `final`'s excess part.

**The lock.** The handler runs in one transaction: dedupe row, `CreditBalance.lock(contractId)` (creates and locks the contract's `credit_balance` row), the sum of billed km, the insert. The `ContractReturned` handler takes the same lock first, so swaps and the return of one contract are handled one after the other, also when two instances or a rebalance run them at the same time, and each sees the `SWAP` rows committed before it. A row lock on existing swap invoices would not do: the first swap has none to lock.

**The swap read.** `GET /api/fleet/swaps/{swapId}` with Billing's service token, outside the transaction. It goes through the same shared helper as the other reads, with the same answers:

| Answer of the read | Result |
| --- | --- |
| 200, body passes the check | stored (or nothing, at 0.00) |
| 200, body fails the check, or the contract does not list the `swapId`, or the swap names another contract | skipped, one ERROR with topic, partition, offset and contract id |
| 404 problem+json "Swap not found" or "Contract not found" | skipped, same ERROR |
| 503, other 4xx and 5xx, 3xx, timeout | retried every second; the partition waits |
| 401 | cached token dropped, retried |

A skipped event is still marked handled, so it never blocks the partition. Unlike a skipped return, a skipped swap leaves no saga stuck, only a missing invoice.

## Buyout invoice

When the lessee buys the car, `contract-service` publishes `ContractBoughtOut {contractId}` (ids only; see [ADR 0022](../adr/0022-vehicle-buyout.md)). Billing reads the contract (status `BUYING_OUT`, or `CLOSED` when Billing lags; `buyout.date`, `residualValue`, `vehicle.listPrice`, `monthlyPayment`, a principal on every row) and stores one invoice of kind `BUYOUT`. A partial unique index `invoice_closing_idx` allows one `FINAL` or `BUYOUT` invoice per contract. It is issued today in Europe/Berlin, due 14 days later, `ISSUED` (`PAID` at once when the amount is 0.00).

```
voided             = installments SCHEDULED and due after the buyout date (locked for update)
remainingPrincipal = sum of the stored principal of the voided rows
daysLate           = max(0, days from the contract end to the buyout date)
rent               = monthlyPayment x daysLate / 30, half-even, once (only when daysLate > 0)
amount             = residualValue + remainingPrincipal + rent
```

Future installments are voided (version bumped), their principal is charged and their interest forgiven; there is no penalty, the buyout is the contractual end. `ISSUED`, `OVERDUE` and `PAID` installments, swap invoices and late fees stay their own invoices and are not repeated. Rent uses the contract's `monthlyPayment`, as a late return does. The stored parts are `buyout_date`, `residual_value`, `installments_voided` and `remaining_principal` (both null when nothing was voided) and the rent triple `contract_end`, `days_late`, `monthly_payment` with `late_return_charge` (all null when not late). The detail has `buyout {buyoutDate, residualValue, installmentsVoided, remainingPrincipal, contractEnd, daysLate, monthlyPayment, lateUseCharge}`; absent parts are omitted. The late fee cap is 10 % of the buyout amount like any invoice.

Worked example (48 months from 2027-01-01, residual 7200.00, row 48 due 2031-01-01):

| Buyout date | Installment 47 (due 2030-12-01) | Installment 48 (due 2031-01-01) | Buyout invoice |
| --- | --- | --- | --- |
| 2030-12-01 | issued, stays payable | `SCHEDULED` to `VOID`, principal 279.97 | 7200.00 + 279.97 = 7479.97 |
| 2030-12-10, 47 unpaid | `OVERDUE`, stays payable | `VOID` | 7479.97; the customer also owes 47 and its fees |
| 2030-12-20 | paid | issued on 12-18, stays payable | 7200.00 |
| 2031-01-01 (end) | paid | issued | 7200.00 |
| 2031-01-11 | paid | issued | 7200.00 + 105.56 (316.67 x 10 / 30) = 7305.56 |
| residual 0 %, 48 issued | | | 0.00, `PAID` at once |

The status at handling time decides the voiding: a row the job issued before Billing handled the event stays payable in full; a row due on the buyout date is never voided.

**The handler.** One transaction: dedupe row, `CreditBalance.lock(contractId)`, the `SCHEDULED` rows due after the buyout date locked `for update` (balance first, then invoices, as in every handler), the insert with `on conflict do nothing`, the voiding of exactly the locked rows, and the reply `FinalInvoiceIssued {contractId, invoiceId}` through the outbox. A second event for a contract that already has its buyout invoice reads nothing and replies again. A lost insert replies with the existing `BUYOUT` invoice; if the contract's closing invoice is a `FINAL` one the event is skipped with one ERROR and nothing is voided.

**Skip or retry.** Timeouts, connection errors, 5xx and token failures on the contract read, and a lost lock race, throw and the record is retried. A 404, a failed check (status, `buyout.date` before the window start, a residual that is not a plain decimal from 0.00 to the list price, a missing monthly payment or principal) and a mismatch between the locked rows and the schedule rows skip the event with one ERROR line (`topic-partition@offset` and contract id, no amounts). **A return never closes a bought-out contract:** `ContractReturned` for a contract with a `BUYOUT` invoice writes the dedupe row, logs one ERROR and publishes nothing; a return whose final insert loses to a `BUYOUT` invoice is skipped the same way.

## The daily job

`BillingJob.run(businessDate)` runs at 00:05 Europe/Berlin (`BILLING_JOB_CRON`, `-` disables) and once when the service starts, so a service that was down at 00:05 catches up. The business date is today in Berlin from the injected clock.

It selects invoices that may need work (`SCHEDULED` with issue date up to the date, `ISSUED` past due, all `OVERDUE`) and handles each in its own transaction, in this order: issue, mark overdue (with the one-off fee), add the missing daily fees. A late `ContractSigned` can pass all three in one run. It is idempotent: a step fires only from its source status, daily lines start after the last stored one, `late_fee` has the primary key `(invoice, fee date, kind)`, and the update is versioned. A payment or cancel committed meanwhile makes the update fail; the job retries that invoice on fresh state up to three times, any other failure is logged with the invoice id and the next run catches up.

The fourth step is the balance pass, after the per-invoice loop: for every contract with a credit balance above 0.00, one transaction locks the balance row (`CreditBalance.lock`) and then runs `CreditBalance.apply(contract, run date)`, which pays `ISSUED` and `OVERDUE` invoices oldest due first. It takes no balance lock inside the invoice retry loop, is idempotent (a spent balance is 0.00) and logs a failure with the contract id only, leaving it for the next run. A final invoice issued by the event is therefore paid from the balance only at the next 00:05 or start-up run, and a catch-up run charges the one-off fee before the balance pays. One instance only; several would need a lock such as ShedLock.

## Late fees

Constants are in code: one-off 10.00, daily 0.05 %, cap 10 %.

- One-off 10.00, dated due date + 1.
- Daily fee for day `d`: 0.05 % of the amount unpaid at the start of `d` (payments dated before `d`), HALF_EVEN to cents. Fees never earn fees.
- Total fees are capped at 10 % of the invoice amount (HALF_EVEN), including the one-off. The line that crosses the cap is cut to the remainder.
- Lines of 0.00 (also a one-off with no room) are not stored.

Charged the next morning: day `d` is written by the run of `d + 1`, after the day ended. A payment dated and recorded on `d` is never missed, and one dated `d` but recorded on `d + 1` after the run is still exact, because the line for `d` used only payments before `d`.

Worked example (installment 1 of the contracts example, 316.67 due 2027-02-01):

| Run | Result |
| --- | --- |
| 2027-02-02 | `OVERDUE`, one-off 10.00 dated 02-02 |
| 2027-02-03 | daily 0.16 for 02-02 (316.67 x 0.0005 = 0.158) |
| 2027-02-04 | daily 0.16 for 02-03; late fees 10.32 |
| after 200.00 paid on 02-03 | daily for 02-04 is 0.06 (116.67 unpaid) |
| cap | 31.67 (31.667 rounded); the last line is cut, here 0.07 for 2027-06-17 |

If the service misses days, the next run writes all missing lines in one go (run on 02-05: one-off and three daily lines, 10.48).

## Waiving late fees

An accountant or admin can waive the open late fees of an `OVERDUE` invoice once, with a reason.

- The waived amount is `min(late_fees, outstanding)`: payments are not allocated to amount or fees, so fees already paid cannot be waived (a refund of paid fees is a credit note, see Credit notes and the credit balance). The invoice becomes `PAID` when nothing is left outstanding, otherwise it stays `OVERDUE` (the amount is still past due).
- The fee lines stay: `late_fees` and the fees table still show what was charged. The job adds no more lines to an invoice with a waiver, also not for days it missed.
- The waiver is stored on the invoice row (`fees_waived`, `waiver_reason` up to 500 characters, `waived_by`, `waived_at`) and bumps `version`. A stored reason is never blank (a database check, not only the 422). It cannot be undone; a mistake needs a manual database fix.
- 409 "The invoice was changed or has no late fees to waive" for a stale `version`, a status other than `OVERDUE`, no late fees, or a second waiver. A waiver racing with a payment, another waiver or the job gets 409 for the loser (versioned update with `waived_at is null`).
- Check order: token and role, `preferred_username` (401, 403, both before the body is read); deserialization (400 malformed, 422 unknown field or wrong type); 422 for an absent, null, blank (same rule as credit notes) or too long `reason` (trimmed first); 404; 409.
- The detail has `waiver{amount, reason, waivedBy, waivedAt}`. `reason` is only sent to accountant and admin (it is free text that may name a person); sales and credit-officer get no `reason` field. List items carry no `waiver`. Reason, name and amounts appear in no log line or problem body.

## Credit notes and the credit balance

A credit note is a charge reduction on a `PAID` invoice. The cash it no longer needs goes into the contract's credit balance, and the invoice stays `PAID` (its paid amount, outstanding amount and status do not change). It cannot be undone; a mistake needs a manual database fix. Design: [ADR 0018](../adr/0018-credit-notes-and-contract-balance.md).

- **What is creditable.** `cash = paid - allocated` is the sum of the `PAYMENT` entries (money users recorded); `creditable = cash - credited` on a `PAID` invoice, 0.00 on any other status. The server computes `creditable`. Allocations never count as cash, so credit cannot be credited again. Per contract: sum of paid + balance = sum of cash + sum of credited.
- **The balance.** One row per contract, never below 0.00, locked while it changes (lock order: balance row, then the credited invoice, then open invoices by due date, id). It is not paid out; a balance nobody can use stays, also on a closed or cancelled contract, and shows on every invoice of the contract.
- **Allocation.** In the same transaction the balance pays the contract's `ISSUED` and `OVERDUE` invoices (final ones too), oldest due date first, then id: each gets `min(balance, outstanding)` as an `invoice_payment` entry with `source` `CREDIT`, `recordedBy` `system` and `paidOn` today in Berlin; `paid`, `allocated` and `version` grow, and the invoice becomes `PAID` when nothing is outstanding. `SCHEDULED`, `VOID` and `PAID` invoices are never touched. An allocation counts as a payment for outstanding, status, daily fees (the day it is applied still uses the old base) and waivers.
- **Worked numbers.** Installment 1 paid 326.99 cash (316.67 + fees 10.32): a credit note of 10.32 gives `credited` 10.32, `creditable` 316.67 and balance 10.32 (327.00 is 422; after 10.32, 316.68 is 422 and 316.67 is 201). An `OVERDUE` installment 2 with nothing paid gets 200.00 from a credit note of 200.00: outstanding 126.83. A credit note of 300.00 with open invoices of 126.99 and 316.67 pays the first and gives 173.01 to the second (outstanding 143.66); a balance above everything open stays (150.00 against 100.00 leaves 50.00).
- **Check order** of `POST /api/billing/invoices/{id}/credit-notes`: 401; 403 (role, or a `preferred_username` missing, blank or over 255 characters) before the body is read; 400 malformed body; 422 on fields (`amount` above 0 with at most two decimals and 10 integer digits, `reason` not blank after trimming (spaces, Unicode space separators, zero-width space and BOM count as blank) and up to 500 characters, `version` present, no unknown fields); 404; 409 stale `version` (also a concurrent change); 422 on `amount` above `creditable`. A second credit note with the same version gets 409.
- **Database checks.** `credit_note.amount > 0`, `credit_note.reason` not blank, `invoice.credited >= 0 and credited <= paid - allocated`, and `invoice_credited_paid_check` (`credited = 0 or status = 'PAID'`).
- **Privacy.** `reason` is free text: only accountant and admin see it. List items carry no `creditNotes`, `creditBalance` or reason. The reason, customer name and amounts appear in no log line or problem body.

## API

Paths below are served by billing-service on port 8084. Errors are `application/problem+json`; field errors carry `errors: [{field, message}]`. Messages never contain customer names or amounts. Money is a string with two decimals. 401 and 403 come before validation.

| Call | What | Roles |
| --- | --- | --- |
| `GET /api/billing/invoices` | List ordered by due date, then id. Filters `status`, `contractId`, `customerId`; `page` from 0, `size` 1 to 100 (default 20). Returns `{items, page, size, total}`; items have no `payments`, `fees`, `final`, `buyout`, `creditable`, `creditNotes` or `creditBalance`, but carry `credited`. Every invoice has `kind` (`INSTALLMENT`, `FINAL`, `SWAP` or `BUYOUT`); `installment` and `installments` are absent for `FINAL`, `SWAP` and `BUYOUT`. Bad paging, an unknown status or a non-UUID gives 400. | sales, credit-officer, accountant, admin |
| `GET /api/billing/invoices/{id}` | Detail: `amount`, `lateFees`, `paid`, `outstanding`, `status`, `version`, `credited`, `creditable`, `creditNotes[{amount, reason, issuedBy, issuedAt}]` (by `issuedAt`, then id; `reason` only for accountant and admin), `creditBalance` (the contract's), `payments[{amount, paidOn, recordedBy, recordedAt, source}]` (by `paidOn`, then `recordedAt`, then id; `source` is `PAYMENT` or `CREDIT`), `fees[{feeDate, kind, amount}]` (by date, `ONE_OFF` first), `waiver{amount, reason, waivedBy, waivedAt}` after a waiver (`reason` only for accountant and admin). For a `FINAL` invoice also `final{returnId, returnDate, monthsOfUse, kmPerYear, kmAllowance, kmDriven, kmExcess, kmExcessBilled (only with swap invoices), ratePerKm, excessCharge, damages[{description, amount}], damagesTotal, lateReturn{contractEnd, daysLate, monthlyPayment, charge}, earlyTermination{installmentsVoided, remainingPrincipal, penaltyRate, penalty}}` (`lateReturn` only when the return was late, `earlyTermination` only when installments were voided; money as strings). For a `SWAP` invoice also `swap{swapId, swapDate, monthsOfUse, kmPerYear, kmAllowance, kmDriven, kmExcessBilled (a number, 0 when none), kmExcess, ratePerKm, excessCharge, damages[{description, amount}], damagesTotal}`. For a `BUYOUT` invoice also `buyout{buyoutDate, residualValue, installmentsVoided, remainingPrincipal (both only when installments were voided), contractEnd, daysLate, monthlyPayment, lateUseCharge (only when the buyout was after the contract end)}`. 404 for an unknown id. | sales, credit-officer, accountant, admin |
| `POST /api/billing/invoices/{id}/payments` | Body `{amount, paidOn, version}` (`amount` may be a JSON string or number). 201 with `Location` and the detail. | accountant, admin |
| `POST /api/billing/invoices/{id}/fee-waiver` | Body `{reason, version}`. 200 with the detail (a state change, no `Location`), including `waiver` with the reason. | accountant, admin |
| `POST /api/billing/invoices/{id}/credit-notes` | Body `{amount, reason, version}` (`amount` may be a JSON string or number). 201 with `Location` and the detail. | accountant, admin |

```bash
curl -X POST http://localhost:8084/api/billing/invoices/$ID/credit-notes \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"amount": "10.32", "reason": "Bank transfer delayed by the bank", "version": 3}'
```

```bash
curl -X POST http://localhost:8084/api/billing/invoices/$ID/fee-waiver \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"reason": "Bank transfer delayed by the bank", "version": 3}'
```

The gateway routes `/api/billing/**` to billing-service (`BILLING_SERVICE_URL`, default `http://localhost:8084`). Every other path and method, and the `billing-service` role, get 403.

### Recording a payment

Checks run in a fixed order: token and role (401, 403); deserialization (malformed JSON, unknown fields and wrong types are 422, before the username check); a token without `preferred_username` (403); field validation (422: `amount` above 0 with at most two decimals, `paidOn` present and not after today in Berlin, `version` present); unknown invoice (404), stale `version` or a status other than `ISSUED` or `OVERDUE` (409), then 422 on `paidOn` before the issue date and 422 on `amount` above the outstanding amount. Partial payments are allowed. Every payment bumps `version`; the invoice becomes `PAID` when the outstanding amount reaches 0.00. A payment racing with another payment or the job gets 409 (versioned update). `recordedBy` is the token's `preferred_username`.

## Events consumed

Topic `contract.contract-events`, idempotent by `eventId` (`processed_event`). A contract gets its installments at most once and its final invoice at most once, whatever the `eventId`.

- `ContractSigned`: billing reads `GET /api/contracts/{id}` with a client-credentials token (client `erp-billing`, role `billing-service`) and stores installments if the contract is `SIGNED`, `BUYING_OUT`, `RETURNING` or `CLOSED` (Billing may lag behind a return or a buyout).
- `ContractCancelled`: `SCHEDULED` invoices become `VOID`; issued ones stay.
- `ContractReturned {contractId, returnId}`: see the final invoice. Billing first looks at its own tables: a handled `eventId` is ignored, and a contract that already has a final invoice only gets the reply again. Otherwise it reads the contract, checks it, reads the return from fleet-service (`GET /api/fleet/returns/{returnId}`, same token), checks that too, and stores everything in one transaction.

- `ContractBoughtOut {contractId}`: see "Buyout invoice". A handled `eventId` or a contract that already has its buyout invoice is ignored without reads (the reply is published again).

- `ContractVehicleSwapped {contractId, swapId}`: see "Swap invoice". A handled `eventId` or a swap that already has its invoice is ignored without reads. Otherwise Billing reads the contract, checks it (status `SIGNED`, `BUYING_OUT`, `RETURNING` or `CLOSED`, a start date and `kmPerYear` 10000 to 50000, and `swaps` lists the event's `swapId`), reads the swap from fleet-service, checks it (its `id` is the event's `swapId`, its contract is the event's, a swap date not before the contract start, `0 <= startKm <= odometerKm <= 2,000,000`, `priorKm` optional 0 to 2,000,000, damage lines as for a return) and stores everything in one transaction. An event without a UUID `swapId` is malformed and skipped with a WARN.

All reads go through one shared helper, so they behave alike: connect and read timeouts of 2 seconds, a watchdog on stalled bodies, no redirects, a 1 MB body cap.

| Answer of the read | Result |
| --- | --- |
| 200, body passes the check | stored |
| 200, body fails the check | skipped, logged with topic, partition, offset |
| 404 problem+json "Contract not found" (contract) or "Return not found" (return) | skipped |
| other 404, 400, 403, 429, other 4xx, 3xx, 5xx, timeout | retried every second; the partition waits |
| 401 | cached token dropped, retried |

The checks. Contract (all events): a known status (`DRAFT`, `SIGNING`, `SIGNED`, `BUYING_OUT`, `RETURNING`, `CLOSED`, `CANCELLED`), a customer, 1 to 120 schedule rows (each `payment` a plain decimal string: digits with at most 2 decimals, no sign or exponent). For `ContractReturned` also status `RETURNING` or `CLOSED`, the event's `returnId`, a vehicle id, a start date and `kmPerYear` 10000 to 50000 and `monthlyPayment` (a plain decimal string above 0, at most 1,000,000.00, at most 2 decimals; a bad value skips the event with an ERROR that carries ids and offsets, never the value) and a `principal` on every schedule row (a plain decimal string, 0.00 to 9,999,999,999.99, at most 2 decimals, and not above that row's `payment`; checked only for `ContractReturned` and `ContractBoughtOut`, same skip). For `ContractBoughtOut` also status `BUYING_OUT` or `CLOSED`, a `buyout.date` from 1970 to 2200 and not before the window start (the due date of row n-1), a `residualValue` (a plain decimal string from 0.00 up to `vehicle.listPrice`, which must be a plain decimal too), a `monthlyPayment` as above and a `principal` on every schedule row; a failure skips the event with the same ids-only ERROR. Return: its `id` is the event's `returnId`, its contract and vehicle are the contract's, a return date, `0 <= startKm <= odometerKm <= 2,000,000`, `priorKm` (optional, 0 to 2,000,000), 0 to 10 damage lines with a description of 1 to 200 characters and an amount (a plain decimal string, no exponent) above 0 up to 20000.00 with at most 2 decimals.

401 and 403 log one ERROR a minute: wrong secret or role. Skips log ids only, no amounts, damage text or customer data. A skipped `ContractReturned` is logged at ERROR (not WARN as for the others) with topic, partition, offset and contract id: it leaves the saga stuck, the contract `RETURNING` and the vehicle `LEASED` with an open return, and there is no automatic fix (see "Stuck return" in the [Contracts guide](contracts.md)).

## Events published

Topic `billing.billing-events` (3 partitions, key `contractId`), written through the `outbox` table described in [architecture.md](../architecture.md) in the transaction of the change. `FinalInvoiceIssued {eventId, type, occurredAt, contractId, invoiceId}`: ids only, no amount. It names a `FINAL` or a `BUYOUT` invoice, whichever closed the contract.

## Screens

The `billing` remote serves `/billing/*` (port 3004 standalone). Every screen has one `h1`, tables carry a visually hidden caption, errors use `role="alert"`, and loading and "Payment recorded" go through the status live region. The invoice list and the payments and late fees tables have `scope="col"` headers. Their wrapper becomes a focusable named region only while it overflows (`TableRegion` from `@erp/ui`).

![Invoice list](../screenshots/billing-list.png)

![Overdue invoice](../screenshots/invoice-overdue.png)

![Final invoice](../screenshots/invoice-final.png)

![Swap invoice](../screenshots/invoice-swap.png)

![Buyout invoice](../screenshots/invoice-buyout.png)

![Record payment on a phone (390 px)](../screenshots/payment-sheet-phone.png)

| Route | Screen | Who |
| --- | --- | --- |
| `/billing` | Invoices ordered by due date with a Status filter (All, Scheduled, Issued, Overdue, Paid, Void; a final invoice shows "Final" and a swap invoice "Swap" and a buyout invoice "Buyout" in the Installment column instead of "n of m"; changing it returns to page 1), the pager, and loading, empty and retry states. Each row links to the invoice | sales, credit-officer, accountant, admin |
| `/billing/invoices/:id` | Customer, installment, dates, amounts, status, a link to the contract, and the Payments and Late fees tables. An `OVERDUE` invoice whose amount is paid says "Invoice amount paid, late fees of {fees} still open". A swap invoice shows "Swap invoice" instead of "n of m" and a Swap section (swap date, months of use, km per year, km allowance, km driven, "Excess km billed before" only when above 0, excess km, rate per km, excess mileage charge; km with thousands separators) and the Damages table, or "No damages recorded". A final invoice shows "Final invoice" instead of "n of m", a Return section (return date, months of use, km per year, km allowance, km driven, "Excess km billed at swaps" only when the server sent `kmExcessBilled`, excess km, rate per km, excess mileage charge, damages total, and for a late return Contract end, Days late, Monthly payment and Late-return rent; for an early return Installments voided, Remaining principal and "Early termination penalty (3 %)", a fixed label, only when the server sent `earlyTermination`; km with thousands separators) and a Damages table, or "No damages recorded". A buyout invoice shows "Buyout invoice" instead of "n of m", a Buyout section (buyout date, residual value, Installments voided and Remaining principal when the server sent them, Contract end, Days late, Monthly payment and Late-use rent for a buyout after the contract end) and "Unpaid invoices of this contract stay payable.". A final or buyout invoice of 0.00 says "Nothing to pay"; an invoice with nothing outstanding has no payment opener. 404 shows "Invoice not found" with a link back | read: all roles |

The detail shows three openers to accountant and admin, each opening a modal dialog named by its title (the screen heading stays "Invoice"): "Record payment" on `ISSUED` and `OVERDUE` invoices, "Waive late fees" and "Issue credit note" (below). "Record payment" opens "Amount" (prefilled with the outstanding amount) and "Payment date" (today in Europe/Berlin and not later) with "Close", "Cancel" and "Save". After a payment the dialog closes, focus moves to the `h1`, the invoice is replaced by the answer and the status region says "Payment recorded"; opening it again shows the new outstanding amount. A 422 marks the field and focuses it, a 403 or a failure shows one alert in the dialog above the buttons, and the typed values stay. A stale version (409) reloads the invoice and says so in the dialog; the typed values stay, and an Amount that was not edited (or was typed back to the old outstanding amount) follows the reloaded outstanding amount, so the accountant checks it and saves again. If the reload leaves nothing to pay, the dialog closes and the page alert says the invoice changed. Escape, "Close" and "Cancel" close the dialog and discard what was typed; a backdrop click closes it only while nothing was edited; nothing closes it while the request runs.

On an `OVERDUE` invoice with late fees above 0.00 and no waiver, accountant and admin also get the "Waive late fees" opener. Its dialog has Reason (up to 500 characters) and "Close", "Cancel", "Continue". A blank reason marks the field ("Enter a reason") and sends nothing. A valid one shows a confirmation step in the same dialog, "Waive late fees of {amount}? No more late fees will be charged on this invoice. This cannot be undone.", where the amount is the smaller of late fees and outstanding, with "Back" (or Escape) to return to the field with its value and "Waive fees" to send. Only "Waive fees" sends the reason and the version; "Cancel", "Close" and Escape on the form step send nothing and return focus to "Waive late fees". The step stays while the request runs and falls back to the field when it fails. After a waiver the dialog closes, the status region says "Late fees waived", focus moves to the `h1`, the opener is gone and the payment Amount shows the new outstanding amount. A 422 marks Reason with the server message, a 409 reloads and says so in the dialog (the dialog closes with a page alert when the waiver is no longer offered) and keeps the reason, a 403 shows one alert in the dialog. A waived invoice has a "Late fees waived" section (amount, waived by, date in Europe/Berlin, and the reason only when the server sent it, which it does for accountant and admin), and its Late fees fact reads "{late fees}, waived {amount}".

On a `PAID` invoice whose server `creditable` is above 0.00, accountant and admin get the "Issue credit note" opener. Its dialog has Amount (empty, with the hint "Up to {creditable}"), Reason (up to 500 characters) and "Close", "Cancel", "Continue". A wrong amount ("Enter an amount up to {creditable}") or a blank reason ("Enter a reason") marks the field, focuses the first invalid one and sends nothing. A valid pair shows a confirmation step in the same dialog, "Issue a credit note of {amount}? The amount goes to the contract's credit balance and pays its open invoices, oldest first. This cannot be undone.", with "Back" (or Escape) and "Issue". Only "Issue" sends `{amount, reason, version}`; "Cancel", "Close" and Escape on the form step send nothing and return focus to "Issue credit note". After success the dialog closes, the status region says "Credit note issued", focus moves to the `h1` and the dialog opens empty with the new hint. A 422 marks the field with the server message, a 409 reloads and says so in the dialog and keeps the typed values, a 403 shows one alert in the dialog. Every role sees the "Credit notes" table (Date in Europe/Berlin, Issued by, Reason only when the server sent it, Amount), the "Credited" fact (only above 0.00) and the "Contract credit balance" fact (only above 0.00). A payment from the balance reads "Credit balance" in Recorded by.

## Old contracts

Contracts signed before this change have no invoices: billing starts from the events it sees, and there is no backfill. Only a new `ContractSigned` (or a replay of the topic) creates them.

## Metrics

`erp_invoices_overdue` counts invoices in `OVERDUE`, read from the database on every scrape (NaN when the query fails).
