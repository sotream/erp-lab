## Why

A customer who brings the car back before the contract end today pays nothing for it: Billing voids the unissued
installments and the final invoice charges only mileage and damages (ADR 0012, "no early-return penalty"). The
company loses the capital it financed and has not recovered yet. The owner wants an early termination to pay off that
capital plus a fixed penalty.

## What Changes

- **A return before the contract end is an early termination.** No new action: the fleet manager's return inspection
  stays the trigger, and the existing vehicle-return saga runs unchanged (inspection, `ContractReturned`, final
  invoice, contract `CLOSED`, vehicle back `IN_STOCK`). The contract end is the due date of the last schedule row, as
  for late-return rent.
- **Payoff on the final invoice.** When the final invoice voids at least one installment, it gets an early-termination
  part: the remaining principal (the sum of the `principal` of the schedule rows whose installments it voids, without
  their interest part) and a penalty of 3 % of that remaining principal, rounded once half-even to cents. Worked
  example (48 months, returned 2027-08-15, installments 8 to 48 voided): remaining principal 10420.98, penalty 312.63
  (312.6294), final invoice 958.05 + 10733.61 = 11691.66.
- Installments already issued, overdue or paid stay as debt and are not part of the payoff. Months of use, km
  allowance, excess mileage and damages are unchanged (the allowance already counts only the months of use).
- Billing additionally reads each schedule row's `principal` for a `ContractReturned`; a contract whose rows lack a
  valid one is skipped like a missing monthly payment.
- **UI.** The final invoice detail shows "Installments voided", "Remaining principal" and "Early termination penalty
  (3 %)" in its Return section. The fleet return confirmation warns that a return before the contract end is an
  early termination. Contracts is unchanged.
- `tidy-billing` merges first and owns billing-service migration V6 (waiver reason not blank), so this change
  adds V7.
- **BREAKING (amounts):** every early-return final invoice is larger than before. Final invoices issued before this
  change are not recomputed. A `ContractReturned` still in flight at deploy, or a contract stuck in `RETURNING` that is
  handled after it, gets the payoff although its return was recorded before the change; accepted.
- ADR 0017 supersedes the "no early-return penalty" sentence of ADR 0012. Docs: `docs/modules/billing.md`,
  `docs/domain.md`, `docs/modules/fleet.md`, `docs/security.md`.

Out of scope: a request or approval step for early termination in Contracts, a payoff quote before the return,
waiving or negotiating the penalty, a penalty that depends on the remaining term, recomputing old final invoices,
README and screenshots (deferred by the owner).

## Capabilities

### New Capabilities

- `early-termination`: when a return counts as an early termination, the remaining principal, the 3 % penalty and its
  rounding, how both appear on the final invoice, the principal check on the contract read, and the behaviour with
  issued installments and the billing job.

### Modified Capabilities

- `final-invoice`: the amount includes the early-termination part; the worked-example amounts and the fee cap change;
  an early return is no longer free.
- `billing`: the final invoice detail carries `earlyTermination` and the worked-example amount 11691.66.
- `local-environment`: the full-stack return test is an early termination, so its final invoice includes the payoff.
- `fee-waiver`: the final-invoice waiver example is reworded to a 958.05 final invoice returned on the contract end.
- `billing-ui`: final invoice amounts in the list and detail; early-termination rows in the Return section.
- `fleet-ui`: the return confirmation text.
- `accessibility`: the early-termination final invoice is audited.

## Impact

- `services/billing-service`: Flyway V7 (three nullable columns and a shape check on `invoice`), the principal in
  `ContractClient`/`ContractData`, the `ContractReturned` handler (lock, payoff, void), `final.earlyTermination` in
  the invoice detail. The fixture `frontend/fixtures/invoice-final.json` is regenerated: the worked example is an
  early return, so it now carries the payoff.
- `frontend/remotes/billing`: Return section rows, types; Vitest and Playwright audit.
- `frontend/remotes/fleet`: one sentence in the return confirmation; Vitest.
- `scripts/infra.test.sh`: the full-stack return expects 13026.79. `ContractSigned` and `ContractReturned` share the
  contract's partition, so the installments exist before the return is handled and all 36 are voided.
- No change to contract-service, fleet-service, events, the gateway, Keycloak or Compose. contract-service already
  serves `principal` on every schedule row of the contract detail to the `billing-service` role.
