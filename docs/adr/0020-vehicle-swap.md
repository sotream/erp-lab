# ADR 0020: Vehicle swap

Status: Accepted, 2026-12-03

## Context

A customer on an active lease may need another car (breakdown, a recall, a change of mind). Fleet holds both cars in
one database, so the swap can be one local transaction there. The follow-up (contract snapshot, billing of the old
car's excess km and damages) crosses services and needs events.

ADR 0015 changed the Kafka premise of [ADR 0008](0008-transactional-outbox-and-idempotent-consumers.md) and
[ADR 0012](0012-vehicle-return-saga.md): topics are no longer an open PLAINTEXT broker but SASL with per-topic ACLs,
and only the owning service may write a topic (`fleet.vehicle-events` only by `fleet`, `contract.contract-events` only
by `contract`). See [ADR 0015](0015-kafka-authentication.md). That lets an event carry a little more than ids.

## Decision

- **Fleet swaps both cars in one transaction; contract-service orchestrates the follow-up.** `POST
  /api/fleet/vehicles/{id}/swap` puts the old car out of `LEASED`, the replacement into `LEASED` with the same holder,
  stores the swap and writes `VehicleSwapped` to the outbox, all in one commit. contract-service updates its vehicle
  snapshot and history and publishes `ContractVehicleSwapped`; billing-service reads the swap from Fleet and issues a
  `SWAP` invoice when the amount is above 0. Fleet and Billing never consume each other's events, and Billing sends no
  reply. Rejected: starting the swap in contract-service with `ReserveVehicle` and `ReleaseVehicle` (two commands, a
  window with two cars held, compensation, and the fleet manager has no access to Contracts), and choreography
  (same reason as ADR 0012).
- **"Active" is decided in Fleet,** as for the return: the car is `LEASED`, has no open return and today (Berlin) is on
  or after `lease_start_date`. Fleet's events of one contract are ordered by key, so the contract is `SIGNED`. The one
  race left is a contract cancelled before its start whose `ReleaseVehicle` is still unconsumed. For any `CANCELLED`
  contract, whoever cancelled it, contract-service writes `ReleaseVehicle` for the replacement (the compensation
  `reserved()` already does for a late `VehicleReserved`) and sends no `ContractVehicleSwapped`, so nothing is billed.
  Any other mismatch is logged as one ERROR (ids only) and changes nothing: a stuck swap.
- **A lease cannot reserve a car it swapped out.** Reserve answers `NOT_IN_STOCK` for a vehicle that a
  `vehicle_swap` row of the command's contract names as `old_vehicle_id`, even when it is `IN_STOCK`, so a late
  `ReserveVehicle` cannot take the old car back.
- **Price band on the current car.** The replacement's `list_price` must satisfy `|new - old| x 10 <= old` in
  `BigDecimal`, inclusive, with `old` the list price of the car being swapped out. In cents the effective band is
  `old x 0.9` rounded up to `old x 1.1` rounded down. "Current car" is literal (owner decision), so a chain of swaps
  can drift more than 10 % from the car the lease was priced on. Accepted; storing the leased price on the vehicle
  would be the fix. The contract keeps its original `list_price`.
- **A car that leaves a lease after an inspection with at least one damage line goes to `IN_SERVICE`,** for the swap
  and for the return alike (owner decision); without damage it goes `IN_STOCK`. A release without an open return
  (cancel, compensation) stays `IN_STOCK`. This supersedes the "back `IN_STOCK`" end state of ADR 0012, which is not
  edited.
- **Excess mileage is cumulative over the lease.** Fleet carries `lease_prior_km` (km driven in earlier cars of the
  lease, capped so the lease total stays at most 2,000,000 or the swap is a 422). A swap or return invoice computes
  `excessKm = max(0, priorKm + odometer - startKm - allowance - billedKm)`, with the allowance from the started months
  to that date and `billedKm` the sum of `km_excess` of the contract's earlier `SWAP` invoices. Excess billed at a swap
  is settled: nothing is refunded if the customer drives less afterwards. Per-car segments were rejected because the
  month of the swap would count twice.
- **Event payload rule: vehicle facts may travel in events; amounts, names and free text never.** `VehicleSwapped`
  carries VIN, make, model, km and dates of the replacement because contract-service has no way to read Fleet. This
  narrows ADR 0008's "ids only" rule, it does not replace it. Damage text and amounts stay in Fleet and Billing reads
  them over REST. Rejected: a Keycloak service account for contract-service to read the swap (ADR 0011 recipe): a
  client, a secret, `init-env`, compose wiring and a 503 path for four strings and two numbers, rejected the same way
  ADR 0012 rejected it for one date.
- ADR 0008 and ADR 0012 are not edited. Examples: [VehicleSwapped](../events/VehicleSwapped.json) and
  [ContractVehicleSwapped](../events/ContractVehicleSwapped.json).

## Consequences

- The swap is atomic and answers 409 for every state conflict; the contract and Billing follow within seconds, and
  survive duplicates and a service being down. No new topic, ACL, Keycloak client or compose change.
- Fleet shows the new car leased while Contracts still shows the old one until contract-service catches up.
- A skipped swap event (404 or failed check in Billing, corrupt data) loses that swap's damages; the km are still
  counted at the return. No automatic fix.
- A damaged returned car now ends `IN_SERVICE`; the fleet manager moves it back with the existing status change.
- Chained swaps can drift beyond 10 % of the leased price.
- Deploy fleet, contract and billing services together: an old consumer skips the new events as unknown.
- Vehicle facts in an event are acceptable only while the topic stays writable by `fleet` alone (ADR 0015).
