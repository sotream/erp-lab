# ADR 0006: Lease pricing

Status: Accepted, 2026-11-27

## Context

Quotes and contracts need one pricing rule that gives the same cents every time and that billing can rely on later.

## Decision

- One fixed annual rate per environment (`CONTRACT_ANNUAL_RATE`, default 5.90 %), stored on each contract when it is created. Later rate changes do not touch existing contracts. The rate does not depend on the customer or the score.
- The monthly payment is an annuity that pays the financed amount down to the residual value over the term (balloon at the end). With a rate of 0 it is a straight division.
- All maths is `BigDecimal` (`DECIMAL128` for intermediates). Residual value, payment and each row's interest are rounded half-up to cents.
- The schedule's last row absorbs rounding: its principal is the remaining balance minus the residual value, so the final balance equals the residual exactly. Totals are sums of rows.

Alternatives rejected: a rate per customer or per score (no real scoring, out of scope); banker's rounding (half-up is what people check by hand); a constant last payment (it would leave a few cents of balance).

## Consequences

- The last payment can differ from the others by a few cents (316.75 against 316.67 in the worked example).
- Changing the rate needs a redeploy; a rate table is the upgrade path.
- `kmPerYear` does not affect the price yet.
