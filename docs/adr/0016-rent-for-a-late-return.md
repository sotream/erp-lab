# ADR 0016: Rent for a late return

Status: Accepted, 2026-11-30

## Context

[ADR 0012](0012-vehicle-return-saga.md) says "A late return earns a larger allowance and no extra rent". A customer
who keeps the car past the contract end then pays only for the extra kilometers, and the car sits in a lease that no
longer pays for it. The owner wants the extra days charged. Accepted ADRs are not edited, so this ADR supersedes that
one sentence. The rest of ADR 0012 stands, including the started-month allowance.

## Decision

- **Rent = `monthlyPayment × daysLate / 30`.** A day is 1/30 of a month, whatever the calendar month. The rent is a
  line of the final invoice, next to excess mileage and damages.
- **Rounded once, half-even.** `monthlyPayment × daysLate` is exact, then `divide(30, 2, HALF_EVEN)` rounds the
  quotient to cents a single time. There is no per-day rounding. A rent that rounds to 0.00 is a real line.
- **`daysLate = max(0, days between contract end and return date)`.** Both are Berlin calendar dates. The contract
  end is the due date of the last schedule row, which Billing already reads. It equals start date + term months,
  clamped like the schedule, so Billing needs no `termMonths` and no second clamp. A return on or before the contract
  end owes no rent.
- **`monthlyPayment` comes from the contract.** Billing reads the named term, not row 1, because row 1 equals it only
  while the last row absorbs the rounding. The value must be above 0, at most 1,000,000.00 and have at most 2
  decimals. The cap keeps `monthlyPayment × daysLate` far inside `numeric(19,2)` and rejects input like "1e400"
  before any arithmetic. A missing or invalid value skips `ContractReturned`, like a missing `kmPerYear`.
- **No backfill.** Final invoices issued before this change keep no rent and are not recomputed.

## Consequences

- A contract-service that stops sending `monthlyPayment` leaves every return stuck in `RETURNING`, the known limit of
  ADR 0012.
- Rent counts to the return date Fleet recorded. A return recorded days after the car came back costs extra days.
- A late return now pays twice for the time: the larger allowance and the rent. This is intended.
