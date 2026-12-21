## ADDED Requirements

### Requirement: A leased vehicle keeps its lease list price

A `LEASED` vehicle SHALL carry `leaseListPrice`, the list price its lease was calculated on, as a two-decimal string;
any other vehicle SHALL show null. A reserve SHALL set it to the vehicle's `listPrice`; a release SHALL clear it. The
database SHALL refuse a `LEASED` row without it and any other row with it, by the named check
`vehicle_lease_list_price_check`.

#### Scenario: Reserve sets the lease list price

- **WHEN** `ReserveVehicle` arrives for an `IN_STOCK` vehicle with list price 24000.05
- **THEN** the vehicle is `LEASED` with `leaseListPrice` "24000.05"

#### Scenario: Repeated reserve keeps it

- **WHEN** a second `ReserveVehicle` from the holder arrives for a replacement whose list price is 25500.00 and whose
  `leaseListPrice` is 24000.00
- **THEN** the vehicle still shows `leaseListPrice` "24000.00"

#### Scenario: Release clears it

- **WHEN** `ReleaseVehicle` arrives from the holder, with or without an open return
- **THEN** the vehicle shows `leaseListPrice` null

#### Scenario: Not leased

- **WHEN** a client reads an `IN_STOCK`, `IN_SERVICE` or `SOLD` vehicle
- **THEN** `leaseListPrice` is null

#### Scenario: Database refuses the wrong shape

- **WHEN** a `LEASED` row without a lease list price, a `LEASED` row with 0.00, or an `IN_STOCK` row with one is
  written directly to the database
- **THEN** the write fails on `vehicle_lease_list_price_check`

#### Scenario: Existing lease is backfilled

- **WHEN** a database at V6 with a never-swapped `LEASED` vehicle of list price 24000.00 is migrated to V7
- **THEN** that vehicle has `leaseListPrice` 24000.00 and the non-leased vehicles have none

#### Scenario: Swapped lease is backfilled from the first car

- **WHEN** a database at V6 holds a lease calculated on a vehicle with list price 24000.00 that was swapped to one
  with 26400.00 and then to one with 28000.00, and it is migrated to V7
- **THEN** the leased vehicle (28000.00) has `leaseListPrice` 24000.00

#### Scenario: Swapped once is backfilled from the old car

- **WHEN** a database at V6 holds a lease calculated on a vehicle with list price 24000.00 that was swapped once to
  one with 25500.00, and it is migrated to V7
- **THEN** the leased vehicle (25500.00) has `leaseListPrice` 24000.00

#### Scenario: Swapped back to the first car

- **WHEN** a database at V6 holds a lease that swapped V1 (24000.00) to V2 (26000.00) and back to V1, and it is
  migrated to V7
- **THEN** V1 is `LEASED` with `leaseListPrice` 24000.00 and V2 has none

#### Scenario: Lease with an open return is backfilled

- **WHEN** a database at V6 holds a never-swapped `LEASED` vehicle with list price 24000.00 and an open return, and it
  is migrated to V7
- **THEN** that vehicle has `leaseListPrice` 24000.00 and its return is unchanged

### Requirement: Not-found answers do not echo the id

Every 404 of the fleet API for a requested id SHALL be problem+json whose body does not contain that id, also not in
`instance`. The detail SHALL be "Vehicle not found" for a vehicle (lookup, status change, mileage reading, return,
swap), "Return not found" for a return and "Swap not found" for a swap. A non-UUID id SHALL get the same answer.

#### Scenario: Unknown vehicle

- **WHEN** a client gets, moves, records mileage for, returns or swaps the vehicle
  `00000000-0000-0000-0000-00000000abcd` or `not-a-uuid-4711`
- **THEN** each answer is 404 with the detail "Vehicle not found" and the body contains neither `abcd` nor `4711`

#### Scenario: Unknown return or swap

- **WHEN** a client reads the return or the swap `00000000-0000-0000-0000-00000000abcd` or `not-a-uuid-4711`
- **THEN** the answer is 404 with the detail "Return not found" or "Swap not found" and the body contains neither
  `abcd` nor `4711`
