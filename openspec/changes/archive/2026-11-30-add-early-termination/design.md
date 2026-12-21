## Context

The vehicle-return saga (ADR 0012) already ends a lease at any date from the start on: Fleet records the inspection,
Contracts moves the contract to `RETURNING`, Billing issues the final invoice and voids every `SCHEDULED` installment
due after the return date, Contracts closes the contract and Fleet puts the car back in stock. ADR 0012 made an early
return free on purpose ("no early-return penalty"). ADR 0016 added rent for a late return and defined the contract end
as the due date of the last schedule row.

What exists that this change reuses:

- contract-service stores the full schedule per row (`number, dueDate, payment, interest, principal, balance`, ADR
  0006) and serves it on `GET /api/contracts/{id}` to the `billing-service` role. Principal and interest are already
  split, so **no annuity maths is needed in Billing**: the remaining principal is a sum of stored row values.
- `ContractClient.check` parses the schedule rows (number, due date, payment) and ignores the rest.
- `ContractEventHandler.returned` inserts the final invoice (`on conflict do nothing` on the unique `FINAL` index),
  then voids the later `SCHEDULED` installments with a version bump, then writes `FinalInvoiceIssued` to the outbox,
  all in one transaction. `BillingJob` issues installments with version-guarded writes and retries on a conflict.
- `FinalCharge.compute` is a pure function for months of use, allowance, excess and rent.
- Payments are only accepted on `ISSUED` or `OVERDUE` invoices; a `SCHEDULED` or `VOID` one gets 409.

Worked example (`frontend/fixtures/quote-worked-example.json`): 24000.00 car, 4800.00 down, 48 months, 30 % residual
(7200.00), 5.90 %, start 2027-01-01, monthly payment 316.67, row 48 316.75. Balance after row 7 is 17620.98, after
row 8 17390.95; row 48 has principal 279.97; the principal of all 48 rows sums to 12000.00 (19200.00 - 7200.00).

## Goals / Non-Goals

**Goals:** the payoff rule in `specs/`, inside the existing saga, with no new event, no new endpoint, no new service
call and no change outside Billing except one sentence in the fleet remote.

**Non-Goals:** a request or approval flow in Contracts, a payoff quote before the return, waiving the penalty,
recomputing old final invoices, changing the km allowance rule.

## Decisions

### D1. The return before the contract end is the termination; nobody requests it in Contracts

An early termination is a return whose final invoice voids at least one installment (D4). The fleet manager's return
inspection stays the only trigger; sales agrees the termination with the customer outside the system, as it does for
an on-time return today. Contracts, its remote and its states are unchanged.

Rejected: a "Terminate early" action for sales on a `SIGNED` contract (new status or flag, confirmation dialog). The
car still has to come back through Fleet, so the request would only be a second record of the same intent. Either an
unrequested early return stays free (the loophole the owner wants closed), or Fleet must learn about requests (a new
command or a Fleet read of Contracts, both rejected in ADR 0012 for less). **Owner decision (2026-11-30):** automatic
on return, no request in Contracts.

### D2. Remaining principal = principal of the installments this final invoice voids

`remainingPrincipal = Σ principal` of the schedule rows whose installment the final invoice voids: kind
`INSTALLMENT`, status `SCHEDULED`, due date after the return date. It is exact (a sum of 2-decimal values, no
rounding). The interest part of those rows is forgiven, and the residual value is not charged because the car is
back. Equivalently it is the schedule balance after the last row not voided minus the residual value
(17620.98 - 7200.00 = 10420.98 in the worked example), but Billing sums rows and never subtracts balances, so the
last row's rounding (ADR 0006) is carried by its stored principal.

Installments that are `ISSUED`, `OVERDUE` or `PAID` stay payable in full (with interest and late fees) and are not in
the payoff, so nothing is charged twice. An installment issued 14 days before its due date is therefore paid as a
normal installment even when its due date is after the return.

Rejected: recomputing the balance with the annuity formula in Billing (a second copy of ADR 0006, half-up, that can
drift from the stored schedule); all rows due after the return date whatever their status (double-charges an issued
installment).

### D3. Penalty and rounding points

```
remainingPrincipal = Σ row.principal                             exact, scale 2
penalty            = (remainingPrincipal × 0.03).setScale(2, HALF_EVEN)   the only rounding
earlyTermination   = remainingPrincipal + penalty                exact
amount             = excessCharge + damagesTotal + rent + remainingPrincipal + penalty   exact
```

`PENALTY_RATE = 0.03` is a constant in code, like `RATE_PER_KM`, served as `penaltyRate "0.03"` and not stored per
invoice. Billing money rounds half-even (late fees, rent); the schedule's half-up (ADR 0006) is not touched.

| Case | Remaining principal | × 0.03 | Penalty | Early part | Final invoice |
| --- | --- | --- | --- | --- | --- |
| Worked example, returned 2027-08-15, 8–48 voided (41) | 10420.98 | 312.6294 | 312.63 | 10733.61 | 958.05 + 10733.61 = 11691.66 |
| Returned 2027-08-20, 8 already issued, 9–48 voided (40) | 10190.95 | 305.7285 | 305.73 | 10496.68 | charges + 10496.68 |
| Returned 2027-01-01 (start), all 48 voided — the maximum | 12000.00 | 360.0000 | 360.00 | 12360.00 | charges + 12360.00 |
| Returned 2030-12-10, only 48 voided | 279.97 | 8.3991 | 8.40 | 288.37 | charges + 288.37 |
| Returned 2030-12-20, 48 issued on 2030-12-18 | none | | | no part | charges only |
| Half-even, stub rows summing 1000.50 | 1000.50 | 30.0150 | 30.02 | 1030.52 | |
| Half-even, stub rows summing 1001.50 | 1001.50 | 30.0450 | 30.04 | 1031.54 | |

The fee cap of the worked-example final invoice becomes 10 % of 11691.66 = 1169.166, rounded 1169.17. **Owner
decision (2026-11-30):** the cap is 10 % of the whole final invoice, payoff included.

### D4. When the part exists

The early-termination part exists exactly when the final invoice voids at least one installment. A return on or after
the contract end voids nothing (the last row is due on the end, and "after the return date" excludes it), so the part
and the late-return rent never appear together. A return a few days before the end whose last installment is already
issued has no part either: nothing is left to pay off. A contract with a 0 % rate has interest 0.00 on every row, so
its remaining principal is the sum of the voided payments.

### D5. Handler order, locking and the job

`ContractEventHandler.returned` changes its order inside the one transaction:

1. `select id, installment from invoice where contract_id = ? and kind = 'INSTALLMENT' and status = 'SCHEDULED' and
   due_date > ? order by installment for update` — locks the rows to void.
2. Sum the `principal` of the contract's schedule rows with those installment numbers; compute the penalty. If the
   number of matched rows differs from the number of locked installments, stop: nothing is inserted or voided, the
   transaction keeps only the dedupe row, and the listener logs the usual skip ERROR (ids, topic, partition, offset;
   no amount). Unreachable today (rows are 1..n and never change), but a silent undercount would bill too little.
3. Insert the final invoice (`on conflict do nothing`), with the three new columns.
4. If inserted: void exactly the locked ids with a version bump; write the damage lines. If not (lost race): void
   nothing, reply with the existing invoice.
5. Outbox `FinalInvoiceIssued`.

Two handlers for the same contract (a duplicate `ContractReturned` with a new `eventId`): the second blocks on the row
locks, then re-evaluates the `where` under READ COMMITTED, finds the rows `VOID`, locks nothing and loses the insert.
The job only meets the handler when Billing lags behind the return: for a return on 2027-08-15, installment 8 is
issued by the job run for 2027-08-18, so the race needs `ContractReturned` handled on 2027-08-18 (Berlin). If the job
commits the issue of installment 8 first, the handler does not see 8 as `SCHEDULED` and the payoff covers 9–48
(10190.95). If the handler locks first, the job's version-guarded write fails, it retries, sees `VOID` and
skips. Payments cannot touch `SCHEDULED` rows, so they never race the payoff; a payment on an issued installment is
unaffected. The payoff therefore always equals the principal of what was actually voided.

### D6. The principal is checked on the contract read

`ContractClient` parses `principal` on every row into `ContractData.Row`, as a nullable value. It reuses
`ContractClient.PLAIN_DECIMAL` (`[0-9]{1,17}(\.[0-9]{1,2})?`, added by `tidy-billing`), matched on the JSON string
before `new BigDecimal`, then caps the value at 9,999,999,999.99 (the list price limit), nulls it when it is above the
row's `payment`, and stores it with `setScale(2)`. ADR 0006 never produces a principal above its payment (principal =
payment − interest, and the last row's payment = principal + interest), so the bound only stops a faulty or forged
contract answer from inflating a final invoice (security review 5.1). So "5" becomes 5.00, "0.00" is accepted, and "-0.01", "-0.00", "1.005", "1e3", "" and a JSON number
are null. A principal of 0.00 does not occur in practice (a row's principal is payment minus interest, above 0 for
every allowed contract, and the payment itself on a 0 % row) but is harmless, so it is allowed. `ContractSigned`
ignores it (installments are created as today). For `ContractReturned` the listener's terms check additionally needs
a non-null principal on every row; otherwise the event is skipped like a missing `monthlyPayment`: one ERROR line with
topic, partition, offset and contract id, no value, no retry, and the known stuck saga of ADR 0012. 120 rows of at
most 10 integer digits keep every sum inside `numeric(19,2)`.

### D7. Storage

V7 adds to `invoice` (V6 belongs to the parallel change `tidy-billing`, which merges first): `installments_voided integer`, `remaining_principal numeric(19,2)`,
`termination_penalty numeric(19,2)`, and a named check `invoice_early_termination_shape_check`: all three null, or
`kind = 'FINAL'` with all three set, `installments_voided > 0`, `remaining_principal >= 0`,
`termination_penalty >= 0` and `amount >= remaining_principal + termination_penalty`, so the stored part can never
exceed the invoice it belongs to. V7 is edited in place for that last clause (owner decision after the security
review): it is not on `main` yet, and Testcontainers builds every test database from scratch. A local database that
already ran this branch's first V7 fails Flyway validation; such a database belongs to the owner, so agents only
report it and never reset it. Existing rows stay null (no backfill). No change to the amount check: a final invoice
with a payoff is above 0.00 unless every voided principal is 0.00, which the existing 0.00 path covers.

### D8. API and UI

The detail's `final` gets `earlyTermination{installmentsVoided, remainingPrincipal, penaltyRate, penalty}` (money as
strings), absent when there is no part. The list is unchanged. The billing remote adds three rows to the Return
section after the excess and damages rows: "Installments voided", "Remaining principal", "Early termination penalty
(3 %)". The labels are fixed text; the "3 %" is not built from `penaltyRate`. No new section, live region or dialog. The amount and the prefilled payment form already follow `amount`.

The fleet remote's return confirmation gets one more sentence: "A return before the contract end can be an early
termination: the final invoice then adds the remaining principal of the installments not yet issued and a 3 %
penalty." "Can" because a return whose later installments are all issued (2030-12-20) has no part (D4). The first
sentence is unchanged, so the fleet e2e and stack-e2e checks, which match it with `toContainText`, stay valid. Fleet does not know the contract end
(it stores only the start), so the sentence is shown for every return. Rejected: sending `endDate` in
`ReserveVehicle` to show the exact date — a command and a column for a warning.

### D9. Events, idempotency, outbox

No new event and no new field: `FinalInvoiceIssued` stays ids only, so amounts never travel. Dedupe by `eventId` and
the "a contract has at most one final invoice" rule are unchanged; a second `ContractReturned` reads nothing and
recomputes nothing.

### D10. Tests and fixtures

`ContractStub` today sends `interest "10.00"`, `principal "1.00"`, `balance "1.00"` on every row. The tester gives
`ContractStub.Row` a `principal` (default "1.00" for the skip and parse tests, which do not care) and updates every
builder (`contract`, `contractAfterReturn`, `workedExampleRows`, `simpleRows`); `workedExampleRows` carries the real
interest, principal and balance read from `frontend/fixtures/quote-worked-example.json`, not retyped.

Existing tests the tester changes (all tester-owned):

- `FinalInvoiceTests.workedExampleBecomesAFinalInvoice` and `earlyReturn`: amount 11691.66, plus the three columns
  (41, 10420.98, 312.63).
- `FinalInvoiceTests.damagesOnly` and `nothingToCharge`: moved to a return on the contract end 2031-01-01 with the
  48-row contract, odometers re-derived for 48 months of use (10000 km a year gives an allowance of 40000 km:
  `damagesOnly` stays below it, `nothingToCharge` drives exactly 40000).
- The `doesNotContain("958.05")` log and event assertions (`whatASkipLogs`, `replyFields`) check 11691.66, 10420.98
  and 312.63 instead.
- `FinalInvoiceStoredTests.finalInvoiceOverdue`: reseeded as 11691.66 with the three columns, cap 1169.17.
- `WriteFinalFixtureTest`: its SQL seed becomes amount 11691.66 with `installments_voided` 41, `remaining_principal`
  10420.98 and `termination_penalty` 312.63 (it must satisfy the V7 shape check). The tester edits it in 2.1; the
  implementer only runs it with `ERP_WRITE_FIXTURES=1` in 2.2.

Not edited: the seeded 958.05 rows in `FinalInvoiceStoredTests` (detail, list), `FeeWaiverTests` and the migration
tests. They insert rows directly, so they stay valid final invoices without an early-termination part.

The billing remote tests that read `invoice-final.json` are updated by the tester in 3.1.

### D11. ADR

`docs/adr/0017-early-termination-payoff.md` records D1 to D4 and, following the ADR 0016 convention, supersedes from
the new ADR the penalty part of ADR 0012's sentence "An early return voids later installments … the customer pays no
early-return penalty and loses no kilometers". ADR 0012 is not edited; the voiding and the started-month allowance
stand.

### D12. Order with `tidy-billing`

`tidy-billing` merges first and owns V6. Its deltas modify `billing` "The contract read is checked", `final-invoice`
"The monthly payment is checked" and "The return read is checked", and add a `fee-waiver` requirement. This change
modifies other requirements (`billing` "Find invoices"; `final-invoice` "Final invoice on a return", "Final invoice
dates and status", "Installments after the return are voided", "Late fees on the final invoice", "Rent for a late
return"; `fee-waiver` "The waived amount is the unpaid part of the fees"), so the deltas do not clash. After
`tidy-billing` is archived, the MODIFIED texts here are re-based on the archived specs before this change is archived,
in case wording around them moved.

## Risks / Trade-offs

- [Large final invoices earn large late fees: the cap is 10 % of the whole amount, 1169.17 in the worked example] →
  Same rule as every invoice; confirmed by the owner.
- [A contract-service that stops sending `principal` makes every return stuck in `RETURNING`] → Same known limit as
  `monthlyPayment`; the ERROR line names the contract.
- [A return recorded by mistake now costs the customer the payoff] → The confirmation says so; nothing is undone
  after the inspection (ADR 0012).
- [Final invoices issued before the change are not recomputed] → Documented; no backfill.
- [A `ContractReturned` in flight at deploy, or a contract stuck in `RETURNING` handled after it, gets the payoff for a
  return recorded before the change] → Accepted; the return date, not the deploy date, decides.

## Migration Plan

Deploy Billing and the remotes together. V7 is additive and nullable and needs `tidy-billing`'s V6 merged first. Rollback: the old code ignores the new columns;
final invoices issued meanwhile keep their higher amount.

## Owner Decisions

- Early termination is automatic on the return; there is no request in Contracts (D1).
- The late-fee cap is 10 % of the whole final invoice, payoff included (D3).
- Three minors of the security review (5.1) are fixed in group 6: the principal bound by the payment (D6), the
  matched-row count (D5) with the amount clause in V7 (D7), and the "can be" fleet wording (D8). The fixed penalty
  label stays as specified.

## Open Questions

- Should the penalty scale with the remaining term (for example 3 % above 12 remaining months, 1 % below)? Default:
  flat 3 % as decided.
