# vehicle-swap Specification

## Purpose

Replacing the vehicle of an active lease with a like-for-like one in Contracts, with the saga across Fleet that moves both vehicles at once. It covers the km carried over, the checks and their order, who may swap, and the event Billing uses for the swap invoice.

## Requirements

### Requirement: Swap the vehicle of an active lease

A `fleet-manager` or `admin` SHALL swap a leased vehicle on `POST /api/fleet/vehicles/{id}/swap` with the `version`
read, a `replacementVehicleId`, the leased vehicle's `odometerKm` and `damages` (as for a return). The swap date
SHALL be today in Europe/Berlin. The answer SHALL be 201 with `Location: /api/fleet/swaps/{swapId}` and the swap.

#### Scenario: Swap with one damage

- **WHEN** on 2027-05-10 (Berlin) user `fleet` swaps a `LEASED` vehicle (list price 24000.00, handover mileage 12,
  lease start 2027-01-01) for an `IN_STOCK` vehicle with list price 25500.00 and mileage 300, with `odometerKm` 7512
  and one damage "Dented door" 420.00
- **THEN** the answer is 201 with swap date 2027-05-10, start km 12, odometer 7512, km driven 7500, prior km 0, the
  new vehicle's start km 300, the damage line, damages total 420.00, old vehicle status `IN_SERVICE` and `recordedBy`
  "fleet"

#### Scenario: Swap without damages

- **WHEN** a swap is recorded with `damages` `[]`
- **THEN** the answer is 201, the swap has no lines, damages total 0.00 and old vehicle status `IN_STOCK`

#### Scenario: Swap date is the Berlin date

- **WHEN** the injected clock says 2027-05-09T22:30:00Z and a swap is recorded
- **THEN** its swap date is 2027-05-10

### Requirement: A swap moves both vehicles at once

In one transaction Fleet SHALL store the swap, give the old vehicle the reading, clear its lease and move it to
`IN_SERVICE` when at least one damage was recorded or `IN_STOCK` otherwise, move the replacement to `LEASED` with the
same holder and lease start and its mileage as handover, raise both `version`s by 1 and write `VehicleSwapped` to
the outbox. Either everything is stored or nothing.

#### Scenario: Both vehicles after the swap

- **WHEN** the scenario "Swap with one damage" succeeds
- **THEN** the old vehicle is `IN_SERVICE` with mileage 7512, `contractId` and `leaseStartDate` null and `version`
  one higher; the replacement is `LEASED` with the old vehicle's `contractId`, `leaseStartDate` 2027-01-01, mileage
  300 and `version` one higher

#### Scenario: Old vehicle without damages

- **WHEN** a swap without damage lines succeeds
- **THEN** the old vehicle is `IN_STOCK` with no holder

#### Scenario: Rollback moves nothing

- **WHEN** the outbox insert of a swap fails (fault injected in the test) and the transaction rolls back
- **THEN** both vehicles are unchanged, no swap and no outbox row remain and nothing is published

### Requirement: Km driven carry over to the replacement

The replacement SHALL carry the km already driven in the lease: the swap's prior km is the old vehicle's carried km
(0 for the first vehicle of a lease), and the replacement's carried km become prior km plus the old vehicle's km
driven. A later swap or return of the replacement SHALL show these carried km as `priorKm`. A reserve starts a lease
with 0 carried km; a release clears them.

#### Scenario: Return after a swap

- **WHEN** after the scenario "Swap with one damage" the replacement is returned at 4300 km
- **THEN** the return has start km 300, odometer 4300, km driven 4000 and `priorKm` 7500

#### Scenario: Second swap of the same lease

- **WHEN** the replacement (start km 300, prior 7500) is swapped again at 2300 km for a third vehicle
- **THEN** the second swap has prior km 7500 and km driven 2000, and a later return of the third vehicle shows
  `priorKm` 9500

#### Scenario: Lease without swaps

- **WHEN** a vehicle reserved by a contract is returned without any swap
- **THEN** the return has `priorKm` 0

### Requirement: The replacement is like for like

The replacement SHALL be another existing vehicle in `IN_STOCK` whose `listPrice` differs from the leased vehicle's
`leaseListPrice` by at most 10 % of that price, both bounds included, compared exactly.
The band is stated in cents: the lower bound rounded up, the upper bound rounded down. An unknown
replacement, the leased vehicle itself, or a price outside the band SHALL be 422 on `replacementVehicleId`; the price
detail SHALL name the band. A replacement that is not `IN_STOCK` SHALL be 409.

#### Scenario: Band edges

- **WHEN** the leased vehicle's list price is 24000.00 and replacements cost 21600.00, 26400.00, 21599.99 and
  26400.01
- **THEN** the first two swaps are accepted and the last two get 422 with the detail "The replacement's list price
  must be between 21600.00 and 26400.00"

#### Scenario: Band of a price with cents

- **WHEN** the leased vehicle's list price is 24000.05 and replacements cost 21600.05, 26400.05, 21600.04 and 26400.06
- **THEN** the first two are accepted and the last two get 422 with the detail "The replacement's list price must be
  between 21600.05 and 26400.05"

#### Scenario: Replacement not in stock

- **WHEN** the replacement is `LEASED` for another contract, `IN_SERVICE` or `SOLD`
- **THEN** the answer is 409 with the detail "The replacement vehicle is not in stock" and nothing changes

#### Scenario: Unknown or same vehicle

- **WHEN** `replacementVehicleId` names no vehicle, or names the leased vehicle itself
- **THEN** the answer is 422 on `replacementVehicleId` and nothing changes

#### Scenario: Band after an earlier swap

- **WHEN** a lease calculated on 24000.00 was swapped to a vehicle with list price 26400.00, and that vehicle is
  swapped again for replacements costing 21600.00, 26400.00, 26400.01 and 29000.00
- **THEN** the first two are accepted and the last two get 422 with the detail "The replacement's list price must be
  between 21600.00 and 26400.00", although 29000.00 is within 10 % of 26400.00

### Requirement: A swap is allowed only on an active lease

Fleet SHALL accept a swap only when the vehicle is `LEASED`, has no open return, and today in Europe/Berlin is on or
after its lease start date; a lease with an unknown start date SHALL be accepted. Otherwise the answer SHALL be 409
and nothing changes.

#### Scenario: Before the lease start

- **WHEN** the lease starts 2027-01-01 and the injected clock says 2026-12-31T22:30:00Z
- **THEN** the answer is 409 with the detail "The lease starts on 2027-01-01. A swap is possible from that day."

#### Scenario: Return already recorded

- **WHEN** the vehicle has an open return
- **THEN** the answer is 409 with the detail "A return is already recorded for this lease" and no swap is stored

#### Scenario: Vehicle not leased

- **WHEN** a swap is requested for an `IN_STOCK`, `IN_SERVICE` or `SOLD` vehicle, including an old vehicle of an
  earlier swap
- **THEN** the answer is 409 and nothing changes

### Requirement: Swap input is validated

`version` and a UUID `replacementVehicleId` SHALL be present; `odometerKm` and `damages` follow the return's input
rules. A shape error SHALL be 400 with `errors: [{field, message}]` without echoing the value. An odometer below the
leased vehicle's mileage, or one that makes the km driven in the lease (carried km + odometer − handover) exceed
2,000,000, SHALL be 422.

#### Scenario: Malformed body

- **WHEN** a swap has no `version`, a `replacementVehicleId` of "abc", `damages` null, an amount of "1e3" or 10.005,
  or 11 damage lines
- **THEN** each answer is 400 naming the field and nothing changes

#### Scenario: Odometer below the recorded mileage

- **WHEN** the leased vehicle's mileage is 7600 and the swap reads 7599
- **THEN** the answer is 422 naming both readings and nothing changes

#### Scenario: Km in the lease above the limit

- **WHEN** the leased vehicle carries 1,999,000 km from earlier vehicles, its handover was 300 and the swap reads 1301
  (2,000,001 km driven in the lease)
- **THEN** the answer is 422 on `odometerKm` with the detail "The lease would exceed 2000000 km" and nothing changes

#### Scenario: Km in the lease exactly at the limit

- **WHEN** the same swap reads 1300 (2,000,000 km in the lease)
- **THEN** the answer is 201

#### Scenario: Reading equal to the recorded mileage

- **WHEN** the leased vehicle's mileage is 7600 and the swap reads 7600
- **THEN** the answer is 201

### Requirement: Swap checks run in a fixed order

A swap request SHALL be checked in this order, reporting only the first failure: token (401), role (403), username
claim (403), shape (400), vehicle exists (404), current `version` (409), `LEASED` (409), no open return (409), lease
start reached (409), replacement exists and differs (422), replacement `IN_STOCK` (409), price band (422), odometer
(422). A failed request SHALL change nothing and publish nothing.

#### Scenario: Stale version wins over a bad replacement

- **WHEN** a swap has a stale `version` and an unknown replacement
- **THEN** the answer is 409

#### Scenario: Not in stock wins over the price band

- **WHEN** the replacement is `SOLD` and outside the band
- **THEN** the answer is 409

#### Scenario: Price band wins over a low reading

- **WHEN** the replacement is outside the band and the reading is below the mileage
- **THEN** the answer is 422 on `replacementVehicleId`

### Requirement: Concurrent swaps, returns and reserves

Two writes that touch the same vehicle SHALL not both succeed: of a swap and a return of the same leased vehicle, of
two swaps of the same leased vehicle, and of two swaps to the same replacement, exactly one SHALL get 201 and the
other 409. A swap and a `ReserveVehicle` for the same replacement SHALL leave the replacement held by exactly one
contract.

#### Scenario: Swap and return at the same time

- **WHEN** a swap and a return of the same vehicle with the same `version` run in parallel
- **THEN** one gets 201 and the other 409, and exactly one of a swap or a return exists with one event

#### Scenario: Two swaps of the same vehicle

- **WHEN** two swaps of the same leased vehicle with the same `version` and different replacements run in parallel
- **THEN** one gets 201 and the other 409, one swap and one `VehicleSwapped` exist, and the loser's replacement stays
  `IN_STOCK`

#### Scenario: Two leases want the same replacement

- **WHEN** two swaps of different leased vehicles name the same replacement in parallel
- **THEN** one gets 201 and the other 409 "The replacement vehicle is not in stock", and the loser's vehicle is
  unchanged

#### Scenario: Swap and reserve race for the replacement

- **WHEN** a swap names a replacement while a `ReserveVehicle` for it is handled for another contract
- **THEN** either the swap gets 201 and the reserve is answered `VehicleReservationRejected` with `NOT_IN_STOCK`, or
  the reserve wins and the swap gets 409

### Requirement: Read a swap

`GET /api/fleet/swaps/{id}` SHALL return the swap: `id`, `contractId`, `oldVehicleId`, `newVehicleId`, `swapDate`,
`startKm`, `odometerKm`, `kmDriven`, `priorKm`, `newStartKm`, `damages[{description, amount}]`, `damagesTotal`,
`oldVehicleStatus`, `recordedBy` and `recordedAt`. Amounts are strings with two decimals. An unknown or non-UUID id
SHALL give 404 problem+json with the detail "Swap not found".

#### Scenario: Read after recording

- **WHEN** a user reads the swap of the scenario "Swap with one damage"
- **THEN** the answer is 200 with the same values

#### Scenario: Unknown swap

- **WHEN** a user reads a swap id that does not exist, or `abc`
- **THEN** the answer is 404 with the detail "Swap not found"

### Requirement: Swap access by role

Recording a swap SHALL need `fleet-manager` or `admin`. Reading a swap SHALL need `fleet-manager`, `admin`,
`accountant` or the service role `billing-service`. Checks run before validation. Error bodies and logs SHALL NOT
contain damage descriptions or amounts.

#### Scenario: Sales cannot swap

- **WHEN** user `sales` or `accountant` records a swap, also with an invalid body
- **THEN** the answer is 403 and nothing changes

#### Scenario: Admin swaps

- **WHEN** user `admin` records a valid swap
- **THEN** the answer is 201

#### Scenario: Who reads a swap

- **WHEN** users `fleet`, `admin`, `accountant` and a `billing-service` token read a swap, and users `sales` and
  `credit` read it
- **THEN** the first four get 200 and the other two 403

#### Scenario: Billing cannot swap

- **WHEN** a token with only `billing-service` records a swap
- **THEN** the answer is 403

### Requirement: Swap event

Fleet SHALL publish `VehicleSwapped` keyed by the contract id on `fleet.vehicle-events`, carrying only `eventId`,
`type`, `occurredAt`, `contractId`, `vehicleId` (the old vehicle), `newVehicleId`, `swapId`, `newVin`, `newMake`,
`newModel`, `swapDate`, `odometerKm` (the old vehicle's reading) and `newStartKm`, matching
`docs/events/VehicleSwapped.json`. It SHALL be written to the outbox in the transaction that stores the swap. It
SHALL carry no amount, damage text or person's name.

#### Scenario: Event fields

- **WHEN** the scenario "Swap with one damage" succeeds
- **THEN** one `VehicleSwapped` with exactly the fields of its catalog example is published, with `odometerKm` 7512,
  `newStartKm` 300, `swapDate` "2027-05-10", and no damage text or amount

#### Scenario: Failed swap publishes nothing

- **WHEN** a swap is answered 409 or 422
- **THEN** no `VehicleSwapped` is published

### Requirement: The replacement inherits the lease list price

A swap SHALL give the replacement the old vehicle's `leaseListPrice` (the price the lease was calculated on), not
its own list price, and SHALL clear it on the old vehicle, in the swap's transaction.

#### Scenario: Replacement takes over the lease list price

- **WHEN** the scenario "Swap with one damage" succeeds (leased vehicle with list price and `leaseListPrice` 24000.00,
  replacement with list price 25500.00)
- **THEN** the replacement shows `leaseListPrice` "24000.00" and the old vehicle shows `leaseListPrice` null
