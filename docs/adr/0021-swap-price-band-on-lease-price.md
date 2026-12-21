# ADR 0021: Swap price band on the lease price

Status: Accepted, 2026-12-04

## Context

[ADR 0020](0020-vehicle-swap.md) checked the swap band against the list price of the car being swapped out, so a
chain of swaps could drift beyond 10 % of the price the lease was calculated on, and named the fix: store the leased
price on the vehicle.

## Decision

- **The band uses `vehicle.lease_list_price`.** The replacement must satisfy `|new - lease| x 10 <= lease` in
  `BigDecimal`, inclusive, with the same cent band and message as before.
- **Lifecycle:** reserve sets it to the car's `list_price`; a repeated reserve by the holder keeps it; a swap gives the
  replacement the old car's value and clears the old car; release clears it. It is not null exactly while `LEASED`
  (check `vehicle_lease_list_price_check`).
- **Backfill (Fleet V7):** a lease swapped before V7 gets the list price of the old car of its first swap (by
  `recorded_at`), any other `LEASED` car its own `list_price`. List prices never change, so both are exact.
- This supersedes in part ADR 0020: its bullet "Price band on the current car" and its consequence "Chained swaps
  can drift beyond 10 % of the leased price". The rest of ADR 0020 stands and is not edited.
- **Library unit tests:** `services/messaging` may have plain unit tests without a Spring context. This narrows the
  "Library tests" point of [ADR 0013](0013-shared-messaging-library.md), which is not edited either.

## Consequences

- The band never drifts; one more nullable column on the vehicle row.
- Deploy fleet-service and the fleet remote together: a remote that reads `leaseListPrice` cannot send a swap against
  a fleet-service without V7.
