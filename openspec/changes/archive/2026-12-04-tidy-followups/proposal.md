## Why

`add-vehicle-swap` left open points from its design risks and its reviews. The swap's price band follows the current
car, so a chain of swaps drifts away from the price the lease was calculated on (ADR 0020 named the fix: store the
leased price on the vehicle). Fleet's lookup 404 still echoes the path id in its detail. `OutboxWriter` accepts any
value type, so a caller could put an object of unknown JSON shape into an event. One contract-service log test still
matches the partition and offset loosely, unlike its two siblings.

## What Changes

- **Lease list price.** Fleet stores the list price the lease was calculated on as `leaseListPrice` on a `LEASED`
  vehicle: set at reserve from the vehicle's list price, carried to the replacement on a swap, cleared when the car
  leaves the lease. The swap band is computed from it, not from the current car's list price. The vehicle response
  shows it (null when not leased). Migration V7 adds the column with a named check and backfills existing leases. The
  fleet remote's swap dialog computes and states the band from it. A short new ADR 0021 supersedes ADR 0020's
  "Price band on the current car" (ADR 0020 is not edited).
- **404 without the id.** Every Fleet 404 for a vehicle answers "Vehicle not found" (lookup, status change, mileage,
  return, swap); no 404 body (vehicle, return or swap) contains the requested id, also not in `instance`.
- **Event field values.** The shared outbox writer accepts only text, number and boolean field values and refuses
  anything else when it is called, before anything is written. Today's callers pass only strings and integers.
- **Log position test.** `ContractSigningTests.assertLogsPosition` matches the literal `topic-partition@offset`
  followed by a non-digit, like `ContractSwapTests` and `ContractReturnTests`. Test-only.
- Docs: `docs/modules/fleet.md` (band, vehicle fields, 404 row, swap dialog), `docs/development.md` (outbox field
  values), `docs/domain.md` (ADR 0021 link), ADR 0021.

**Flyway: no bump.** Maven Central's newest `flyway-database-postgresql` is still 13.13.0 (checked 2026-12-04,
metadata updated 2026-11-19), the release `upgrade-postgres-19` already found warning on PostgreSQL 19. No newer
release lists 19 as supported, so this change plans no Flyway task.

Out of scope: the `instance` of 401/403 bodies (written by the security handlers from the request path), contract
or billing changes (the contract keeps its own `list_price`), and any event change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `vehicle-swap`: the band is computed from the lease list price, which the replacement inherits.
- `fleet-vehicles`: the vehicle keeps its lease list price while `LEASED`; 404 bodies never echo the requested id.
- `fleet-ui`: the swap dialog's band comes from the lease list price and names it.
- `messaging`: event field values are text, number or boolean only.

## Impact

- `services/fleet-service`: `db/migration/V7__lease_list_price.sql`, `Vehicle`, `VehicleResponse`,
  `VehicleReservations`, `VehicleSwaps`, `VehicleService`, `VehicleReturns`, tests (`VehicleReservationTests`,
  `VehicleSwapTests`, `VehicleApiTests`, `VehicleReturnTests`, a V6-to-V7 migration test, and every test that inserts
  a `LEASED` row by SQL), `frontend/fixtures/vehicle-returning.json` (regenerated).
- `services/messaging`: `OutboxWriter` and its first unit test. All three services' suites run through
  `buildDependents`.
- `services/contract-service`: `ContractSigningTests` only.
- `frontend/remotes/fleet`: `api.ts`, `Detail.tsx`, `SwapForm.tsx`, Vitest and Playwright swap tests.
- API: `GET /api/fleet/vehicles[/{id}]` gains `leaseListPrice` (additive). 404 detail text of the vehicle lookup
  changes from "No vehicle {id}" to "Vehicle not found"; nothing matches on the old text. No event, topic, Compose or
  Keycloak change.
