# ADR 0017: Payoff for an early termination

Status: Accepted, 2026-11-30

## Context

[ADR 0012](0012-vehicle-return-saga.md) says "An early return voids later installments ... the customer pays no
early-return penalty and loses no kilometers". A customer who returns the car years before the contract end then
pays nothing for the voided installments, and the lease stops paying for the car. The owner wants the remaining
principal and a penalty charged. Accepted ADRs are not edited, so this ADR supersedes the "no early-return penalty"
part of that sentence. The rest of ADR 0012 stands: the voiding, the started-month allowance and the kilometers.
[ADR 0016](0016-rent-for-a-late-return.md) defined the contract end as the due date of the last schedule row.

## Decision

- **The return is the early termination; nobody requests it in Contracts.** A return whose final invoice voids at
  least one installment is an early termination. The fleet manager's return inspection stays the only trigger, and
  sales agrees the termination with the customer outside the system. Contracts, its remote and its states do not
  change. Owner decision (2026-11-30): automatic on return.
- **Remaining principal = the stored `principal` of the voided installments.** Billing sums the `principal` of the
  schedule rows whose installment the final invoice voids: kind `INSTALLMENT`, status `SCHEDULED`, due date after the
  return date. The sum is exact. The interest of those rows is not charged, and the residual value is not charged
  because the car is back. Billing does no annuity maths, so the rounding of the last row (ADR 0006) is carried by
  its stored principal.
- **Issued installments stay debt.** `ISSUED`, `OVERDUE` and `PAID` installments are payable in full, with interest
  and late fees, and are not in the payoff, so nothing is charged twice.
- **Penalty = remaining principal × 0.03, rounded once, half-even.** `penalty = (remainingPrincipal × 0.03)
  .setScale(2, HALF_EVEN)` is the only rounding. The early-termination part is `remainingPrincipal + penalty`, added
  to the other lines of the final invoice. The rate is a flat 3 % constant in code, not stored per invoice.
- **The part exists exactly when at least one installment is voided.** A return on or after the contract end voids
  nothing, so the payoff and the late-return rent of ADR 0016 never appear together.
- **The fee cap is 10 % of the whole final invoice, payoff included.** Owner decision (2026-11-30).
- **Worked example** (24000.00 car, 4800.00 down, 48 months, 30 % residual, 5.90 %, start 2027-01-01), returned
  2027-08-15 with installments 8 to 48 voided (41): remaining principal 10420.98, penalty 312.63 (10420.98 × 0.03 =
  312.6294), early-termination part 10733.61. The other charges of 958.05 make the final invoice 11691.66, and the fee
  cap is 10 % of it, 1169.17.
- **No backfill.** Final invoices issued before this change keep no payoff and are not recomputed.

## Consequences

- A contract-service that stops sending `principal` on every schedule row leaves every return stuck in `RETURNING`,
  the known limit of ADR 0012.
- A return recorded by mistake now costs the customer the payoff; nothing is undone after the inspection.
- Large final invoices earn large late fees, because the cap follows the whole amount.
- No new event and no new endpoint: `FinalInvoiceIssued` stays ids only.
