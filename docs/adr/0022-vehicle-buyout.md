# ADR 0022: Vehicle buyout

Status: Proposed, 2026-12-04

## Context

The owner wants a lessee to be able to buy the leased car: from the last month of the term until the car is returned,
initiated by sales. The sale must close the lease, bill the buyout and leave the car `SOLD` in Fleet, without an
inspection. contract-service already orchestrates signing ([ADR 0009](0009-contract-signing-saga-orchestration.md))
and the return ([ADR 0012](0012-vehicle-return-saga.md)); Billing already knows the late-return rent
([ADR 0016](0016-rent-for-a-late-return.md)) and the voiding of later installments
([ADR 0017](0017-early-termination-payoff.md)). A buyout can race with a return, a swap (ADR 0020) and a cancel.
ADR 0021 (`tidy-followups`) adds the leased list price to the vehicle; the sale clears it with the other lease columns.

## Decision

- **Saga: contract-service orders the sale, Fleet decides, Billing bills, the contract closes.** `POST
  /api/contracts/{id}/buyout` moves `SIGNED` to `BUYING_OUT` and writes `SellVehicle` in one transaction. Fleet
  answers `VehicleSold` or `VehicleSaleRejected` (`NOT_FOUND`, `NOT_HELD`, `RETURNED`). On `VehicleSold`
  contract-service publishes `ContractBoughtOut`; Billing issues the `BUYOUT` invoice and answers with the existing
  `FinalInvoiceIssued`, which closes the contract without `ReleaseVehicle`. Fleet and Billing never consume each
  other's events.
- **Sell before billing.** The sale is the only step that can be refused (the car was returned or swapped meanwhile).
  Doing it first means nothing is billed for a buyout that cannot happen and nothing is compensated. Rejected:
  billing first (a refused sale would leave an issued invoice to void), a "sale pending" Fleet state (a second state
  for what the vehicle version check already guarantees), choreography (ADR 0012's reasons).
- **Fleet is the arbiter** between buyout, return and swap. `sell` needs a `LEASED` car held by the contract and no
  open return; the vehicle's optimistic version makes one of two concurrent changes lose. A return or swap recorded
  first rejects the sale (the contract goes back to `SIGNED`, or on to `RETURNING`); a sale first makes the return
  and the swap answer 409. A repeated `SellVehicle` for a car already sold to that contract answers `VehicleSold`.
- **`FinalInvoiceIssued` is reused as the closing-invoice reply.** contract-service branches on its own status:
  `RETURNING` closes and releases, `BUYING_OUT` closes. No new reply type and no listener change for Billing.
- **The window:** from `startDate.plusMonths(termMonths - 1)` (the last month of the term) in Europe/Berlin, and
  after the contract end for as long as the contract is `SIGNED`, because a lessee who keeps the car is the one who
  wants to buy it. A recorded return ends the window (`RETURNING`). Cancel (before the start) and buyout never
  overlap; `BUYING_OUT` is not cancellable.
- **The price:** `residualValue + remainingPrincipal + rent`. Installments `SCHEDULED` and due after the buyout date
  are voided and their stored principal charged, their interest forgiven, without the 3 % penalty of ADR 0017: the
  buyout in the window is the contractual end, not a breach. After the contract end the rent per day of ADR 0016
  (`monthlyPayment x days / 30`, half-even, once) is added, so buying late costs what returning late costs. Installments
  already issued, overdue or paid, swap invoices and late fees stay their own invoices with their due dates; the
  buyout invoice does not repeat them. Status at handling time decides the voiding, as in ADR 0017.
- **Status naming:** the transient `BUYING_OUT` mirrors `SIGNING` and `RETURNING`; the final status stays `CLOSED`
  because every reader of it means "the lease is over". A `buyout` block (date, requestedBy, requestedAt) says how;
  a closed contract has either `buyout` or `returnId`, enforced by a check. Rejected: a final `BOUGHT_OUT` status.
- **Events carry ids and dates only:** `SellVehicle` (`contractId`, `vehicleId`, `buyoutDate`), `VehicleSold`,
  `VehicleSaleRejected` (plus `reason`) and `ContractBoughtOut` (`contractId`). No amount, residual, name or VIN;
  Billing reads the residual over REST. Examples: [SellVehicle](../events/SellVehicle.json),
  [VehicleSold](../events/VehicleSold.json), [VehicleSaleRejected](../events/VehicleSaleRejected.json),
  [ContractBoughtOut](../events/ContractBoughtOut.json). No new topic, ACL or Keycloak client.
- ADR 0009, 0012, 0016 and 0017 are not edited.

## Consequences

- A buyout is a request that Fleet may refuse seconds later; the remote polls like for `SIGNING` and shows a message
  without a reason when the contract is back to `SIGNED`.
- The car is `SOLD` before the invoice is paid; the contract closes on issue, not payment. Title transfer is out of
  scope.
- A permanent Billing skip (404, failed check, row mismatch) leaves a stuck buyout: contract `BUYING_OUT`, car `SOLD`,
  one ERROR line; a documented manual remedy re-publishes `ContractBoughtOut`.
- A requested buyout cannot be withdrawn.
- The dialog shows only what the contract knows; Billing adds the remaining principal and rent.
- Deploy fleet, contract and billing services together: an old Fleet skips `SellVehicle` as unknown and the contract
  stays `BUYING_OUT`.
