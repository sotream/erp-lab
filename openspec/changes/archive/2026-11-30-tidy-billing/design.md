## Context

Follow-ups from the security and code review of `add-billing-adjustments`. All in `billing-service`, no API change.

## Decisions

**D1. V6 replaces the check by name.** `alter table invoice drop constraint invoice_waiver_shape_check, add constraint
invoice_waiver_shape_check check (... or (fees_waived > 0 and waived_at is not null and waived_by is not null and
waiver_reason is not null and length(btrim(waiver_reason)) > 0))`. The unwaived branch is unchanged. `btrim` trims
spaces only, which matches the API (it trims with `String.strip()` before `@NotBlank`; a reason of only tabs or other
Unicode whitespace never reaches the database). A database with a blank stored reason would fail V6; none exists,
since the API is the only writer.

**D2. Migration test.** A V5 database with a valid waived invoice migrated to V6: the row survives, the check keeps its
name, and inserts with reason `''` and `'   '` on the waived branch are rejected by `invoice_waiver_shape_check`. The
V5 test's existing rejected shapes keep holding (they run against the latest schema).

**D3. Plain decimal, one pattern for all three places.** `ContractClient` gets one package-private `Pattern`
`PLAIN_DECIMAL` `[0-9]{1,17}(\.[0-9]{1,2})?` (17 integer digits, as the row check); `ContractClient` (row `payment`, `monthlyPayment`) and `FleetClient` (damage
`amount`, same package) check it with `matcher(...).matches()` before `new BigDecimal(...)`. The range checks stay
(row: above 0, at most 17 integer digits; monthly: above 0, at most 1,000,000.00; damage: above 0, at most
20000.00). "100" and "100.5" stay valid. Reason: every money string Contracts and Fleet emit is plain; accepting exponents only widens the input at a trust
boundary for no use.

## Risks / Trade-offs

- A contract or fleet service that ever emits exponent notation would have its events skipped. Neither does: their
  amounts are `@JsonFormat(STRING)` `BigDecimal`s read back from `numeric(...,2)` columns (scale 2), and `toString`
  uses an exponent only for a negative scale or tiny values.
