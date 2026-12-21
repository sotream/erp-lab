# fleet-vehicles Specification

## Purpose
Keeps the register of vehicles the company owns: what each one is, what it is worth, how far it has driven and
whether it is free to lease.

## Requirements

### Requirement: Register a vehicle
`POST /api/fleet/vehicles` SHALL register a vehicle from `vin`, `make`, `model`, `year`, `listPrice` (EUR) and
`mileageKm`. A new vehicle SHALL get status `IN_STOCK`, a generated `id`, `version` 0 and a `Location` header, with
HTTP 201 and the vehicle in the body.

#### Scenario: Valid registration
- **WHEN** a client posts `{"vin":"WVWZZZ1KZAW000001","make":"Volkswagen","model":"Golf","year":2024,"listPrice":"28990.00","mileageKm":12}`
- **THEN** the response is 201 with `Location: /api/fleet/vehicles/<id>`
- **AND** the body has that `id`, `status` `IN_STOCK`, `version` 0 and `listPrice` `"28990.00"`

#### Scenario: VIN is normalised
- **WHEN** the posted `vin` is `"wvwzzz1kzaw000002 "` (lower case, trailing space)
- **THEN** the vehicle is stored and returned with `vin` `"WVWZZZ1KZAW000002"`

### Requirement: Registration input is validated
The service SHALL reject a registration with HTTP 400 and an `application/problem+json` body listing each invalid
field in `errors` (`field` and `message`) when: the VIN is not 17 characters of `A-H J-N P R-Z 0-9` (no I, O or Q,
check digit not validated); `make` or `model` is blank or over 60 characters; `year` is outside 1990 to next
calendar year; `listPrice` is not above 0 and at most 10,000,000.00 with up to 2 decimals; `mileageKm` is outside
0 to 2,000,000.

#### Scenario: Price as a JSON number
- **WHEN** `listPrice` is sent as the number `28990`
- **THEN** the vehicle is registered and `listPrice` is returned as the string `"28990.00"`

#### Scenario: VIN with a forbidden letter
- **WHEN** the posted `vin` is `"WVWZZZ1KZAW00000O"`
- **THEN** the response is 400 and `errors` contains an entry for `vin`

#### Scenario: Several invalid fields
- **WHEN** a registration has a 16-character VIN, `year` 1989 and `listPrice` `"0"`
- **THEN** the response is 400 and `errors` has entries for `vin`, `year` and `listPrice`

#### Scenario: Price with three decimals
- **WHEN** `listPrice` is `"28990.001"`
- **THEN** the response is 400 with an entry for `listPrice`

#### Scenario: Year boundaries
- **WHEN** `year` is 1990, or next calendar year
- **THEN** the vehicle is registered
- **AND** `year` two calendar years ahead gets 400 with an entry for `year`

#### Scenario: Out-of-range numbers
- **WHEN** `mileageKm` is 2000001 or `listPrice` is `"10000000.01"`
- **THEN** the response is 400 with an entry for that field

### Requirement: A VIN is registered once
The service SHALL reject a registration whose normalised VIN already exists with HTTP 409 and a problem body naming
the VIN, regardless of the existing vehicle's status.

#### Scenario: Duplicate VIN
- **WHEN** a vehicle with VIN `WVWZZZ1KZAW000001` exists and another registration posts `"wvwzzz1kzaw000001"`
- **THEN** the response is 409 and only one vehicle with that VIN exists

#### Scenario: Concurrent duplicate registrations
- **WHEN** two registrations with the same new VIN arrive at the same time
- **THEN** exactly one gets 201 and the other gets 409

### Requirement: Look up a vehicle
`GET /api/fleet/vehicles/{id}` SHALL return the vehicle with all its fields, or HTTP 404 with a problem body when no
vehicle has that id. An id that is not a UUID SHALL also get 404.

#### Scenario: Existing vehicle
- **WHEN** a client gets the id returned by a registration
- **THEN** the response is 200 with the same fields

#### Scenario: Unknown id
- **WHEN** a client gets `/api/fleet/vehicles/00000000-0000-0000-0000-000000000000` or `/api/fleet/vehicles/abc`
- **THEN** the response is 404 with `application/problem+json`

### Requirement: List vehicles
`GET /api/fleet/vehicles` SHALL return a page of vehicles ordered by registration time, newest first, as `items`,
`page`, `size` and `total` (ties broken by id, so the order is stable). Query `status` SHALL filter by one status; `page` (from 0) and `size` (1 to 100, default
20) SHALL page the result. An unknown status or an out-of-range size SHALL get 400.

#### Scenario: Filter by status
- **WHEN** three vehicles exist, one of them `IN_SERVICE`, and a client gets `?status=IN_SERVICE`
- **THEN** `items` holds only that vehicle and `total` is 1

#### Scenario: Paging
- **WHEN** 25 vehicles exist and a client gets `?page=1&size=20`
- **THEN** `items` holds the 5 oldest vehicles and `total` is 25

#### Scenario: Empty register
- **WHEN** no vehicles exist
- **THEN** the response is 200 with empty `items` and `total` 0

#### Scenario: Invalid query
- **WHEN** a client gets `?status=PARKED` or `?size=500`
- **THEN** the response is 400

### Requirement: Command requests are checked in a fixed order
Status and mileage requests SHALL be checked in this order, and only the first failure is reported: a missing,
null or malformed field (`status` not one of the four statuses, `version` absent, `mileageKm` not an integer in
range) gives 400; an unknown vehicle gives 404; a stale `version` gives 409; then the lifecycle (409) or mileage rule
(422) applies.

#### Scenario: Unknown status value
- **WHEN** a status request has `status` `"PARKED"` or no `version`
- **THEN** the response is 400 and nothing changes

#### Scenario: Stale and invalid at once
- **WHEN** a mileage request has a stale `version` and a reading below the current mileage
- **THEN** the response is 409, not 422

### Requirement: Status changes follow the lifecycle
`POST /api/fleet/vehicles/{id}/status` with `status` and `version` SHALL move a vehicle only along `IN_STOCK` to
`IN_SERVICE`, `IN_SERVICE` to `IN_STOCK` and `IN_STOCK` to `SOLD`, and return the updated vehicle with `version`
plus one. Any other move, a move to the current status, and any move into or out of `LEASED` SHALL get HTTP 409
naming both statuses. `SOLD` is final.

#### Scenario: Send to service and back
- **WHEN** an `IN_STOCK` vehicle at version 0 is moved to `IN_SERVICE`, then to `IN_STOCK` with version 1
- **THEN** both calls return 200 and the vehicle ends `IN_STOCK` at version 2

#### Scenario: Sold is final
- **WHEN** a `SOLD` vehicle is moved to `IN_STOCK`
- **THEN** the response is 409 and the vehicle stays `SOLD`

#### Scenario: Leased is reserved for contracts
- **WHEN** a client moves an `IN_STOCK` vehicle to `LEASED`
- **THEN** the response is 409 and the vehicle stays `IN_STOCK`

#### Scenario: Selling a vehicle in service
- **WHEN** an `IN_SERVICE` vehicle is moved to `SOLD`
- **THEN** the response is 409

### Requirement: Mileage only grows
`POST /api/fleet/vehicles/{id}/mileage` with `mileageKm` and `version` SHALL record a new odometer reading greater than the
current one when the vehicle is not `SOLD` (a `LEASED` vehicle included, for the return inspection), returning the
vehicle with `version` plus one. A reading equal to the current one SHALL change nothing and return the vehicle as it
is. A lower reading SHALL get HTTP 422 with both values in the problem body; a reading for a `SOLD` vehicle SHALL get
409.

#### Scenario: Higher reading
- **WHEN** a vehicle at 12 km records 1500 km
- **THEN** the response is 200 with `mileageKm` 1500

#### Scenario: Same reading
- **WHEN** a vehicle at 1500 km and version 4 records 1500 km
- **THEN** the response is 200, `mileageKm` stays 1500 and `version` stays 4

#### Scenario: Lower reading
- **WHEN** a vehicle at 1500 km records 1499 km
- **THEN** the response is 422 and `mileageKm` stays 1500

#### Scenario: Any reading on a sold vehicle
- **WHEN** a `SOLD` vehicle at 1500 km records 1500 km or 1600 km
- **THEN** the response is 409 and nothing changes

### Requirement: Stale writes are rejected
A status change or mileage reading whose `version` does not match the vehicle's current version SHALL get HTTP 409
and change nothing.

#### Scenario: Two users edit the same vehicle
- **WHEN** two clients read a vehicle at version 3, the first moves it to `IN_SERVICE` and the second then records
  mileage with version 3
- **THEN** the second call gets 409 and the vehicle keeps the first change and its mileage

### Requirement: Money and data are stored exactly
`listPrice` SHALL be stored and returned as a decimal string with exactly two places, never a binary float, and
every vehicle and its changes SHALL survive a service restart.

#### Scenario: Price round trip
- **WHEN** a vehicle is registered with `listPrice` `"19999.9"`
- **THEN** it is returned as `"19999.90"`

#### Scenario: Restart
- **WHEN** a vehicle is registered and the service restarts
- **THEN** the vehicle is returned unchanged

### Requirement: Fleet access by role
Reading vehicles (list, lookup) SHALL require any of the five erp-lab roles. Registering a vehicle, changing its
status, recording mileage, recording a return and recording a swap SHALL require `fleet-manager` or `admin`; other
roles SHALL get 403 and nothing changes. Authorization SHALL be checked after authentication (401) and before request
validation (400). The service role `billing-service` SHALL get 403 on every vehicle path; it may only read a return
or a swap.

#### Scenario: Sales reads, cannot write
- **WHEN** a `sales` user lists vehicles and then registers one
- **THEN** the list is 200 and the registration is 403 with no vehicle created

#### Scenario: Fleet manager writes
- **WHEN** a `fleet-manager` user registers a vehicle and sends it to service
- **THEN** both calls succeed

#### Scenario: Admin writes
- **WHEN** an `admin` user records mileage
- **THEN** the call succeeds

#### Scenario: Forbidden before invalid
- **WHEN** an `accountant` user posts an invalid registration
- **THEN** the response is 403, not 400

#### Scenario: Service role cannot read vehicles
- **WHEN** a token with only `billing-service` lists vehicles
- **THEN** the response is 403

### Requirement: Reserve a vehicle for a contract

On a `ReserveVehicle` command Fleet SHALL move an `IN_STOCK` vehicle to `LEASED`, record the contract as its holder,
and reply `VehicleReserved`. A vehicle already `LEASED` for the same contract SHALL be answered `VehicleReserved`
again. Any other vehicle SHALL be answered `VehicleReservationRejected` with `NOT_IN_STOCK`, an unknown one with
`NOT_FOUND`. The reply goes through the outbox in the same transaction. The vehicle response SHALL show the holder as
`contractId` (null when none).

#### Scenario: Reserve an in-stock vehicle

- **WHEN** `ReserveVehicle` arrives for an `IN_STOCK` vehicle
- **THEN** `GET /api/fleet/vehicles/{id}` shows `LEASED` with the command's `contractId`, and `VehicleReserved` keyed
  by the contract id is published

#### Scenario: Same contract reserves again

- **WHEN** a second `ReserveVehicle` with a new `eventId` arrives from the contract that already holds the vehicle
- **THEN** the vehicle is unchanged and `VehicleReserved` is published again

#### Scenario: Vehicle not in stock

- **WHEN** `ReserveVehicle` arrives for a vehicle that is `LEASED` for another contract, `IN_SERVICE` or `SOLD`
- **THEN** the vehicle is unchanged and `VehicleReservationRejected` with reason `NOT_IN_STOCK` is published

#### Scenario: Unknown vehicle

- **WHEN** `ReserveVehicle` names a vehicle that does not exist
- **THEN** `VehicleReservationRejected` with reason `NOT_FOUND` is published

#### Scenario: Two contracts want the same vehicle

- **WHEN** two contracts send `ReserveVehicle` for the same `IN_STOCK` vehicle
- **THEN** exactly one gets `VehicleReserved` and the other `VehicleReservationRejected`

#### Scenario: Moved to service before the reserve

- **WHEN** a fleet manager moves an `IN_STOCK` vehicle to `IN_SERVICE` and then `ReserveVehicle` for it is handled
- **THEN** `VehicleReservationRejected` with reason `NOT_IN_STOCK` is published and the vehicle stays `IN_SERVICE`

#### Scenario: Manual move after the reserve

- **WHEN** a vehicle was reserved and a fleet manager then moves it with the version read before the reserve
- **THEN** the move gets 409 and the vehicle stays `LEASED` with its holder

### Requirement: Release a vehicle

On a `ReleaseVehicle` from the holder Fleet SHALL clear the vehicle's holder, lease start, handover mileage and
carried km, mark an open return of that lease `COMPLETED` with `completedAt`, and move the vehicle to `IN_SERVICE`
when that return recorded at least one damage, otherwise to `IN_STOCK` (the swap's rule for the old vehicle). A
release from another contract SHALL change nothing. The mileage stays as recorded. No reply is sent.

#### Scenario: Release by the holder

- **WHEN** `ReleaseVehicle` arrives from the contract that holds a `LEASED` vehicle
- **THEN** the vehicle is `IN_STOCK` with `contractId` and `leaseStartDate` null

#### Scenario: Release after a return

- **WHEN** `ReleaseVehicle` arrives from the holder of a vehicle with an open return that read 11262 km and recorded
  two damages
- **THEN** the vehicle is `IN_SERVICE` with mileage 11262, no holder, `returnId` null, and the return is `COMPLETED`

#### Scenario: Release after a return without damages

- **WHEN** `ReleaseVehicle` arrives from the holder of a vehicle with an open return without damage lines
- **THEN** the vehicle is `IN_STOCK` with no holder and the return is `COMPLETED`

#### Scenario: Back in stock after the workshop

- **WHEN** a vehicle released to `IN_SERVICE` after a damaged return is moved to `IN_STOCK` with its current version
- **THEN** the answer is 200, the vehicle is `IN_STOCK` and it can be reserved again

#### Scenario: Release of a replacement

- **WHEN** `ReleaseVehicle` arrives from the holder of a replacement that carries 7500 km
- **THEN** the vehicle is `IN_STOCK` and no longer carries km

#### Scenario: Release by another contract

- **WHEN** `ReleaseVehicle` arrives from a contract that does not hold the vehicle
- **THEN** the vehicle and its open return are unchanged

#### Scenario: Release of a swapped-out vehicle

- **WHEN** a contract swapped V1 for V2 and a late `ReleaseVehicle` from that contract for V1 arrives
- **THEN** V1 is unchanged and V2 stays `LEASED`

#### Scenario: Leased again after a return

- **WHEN** a vehicle released after a return without damages is reserved by a new contract and returned again
- **THEN** the second return is accepted and has the mileage at the second handover as its start km

### Requirement: Duplicate commands

Fleet SHALL apply each command at most once, by its `eventId`. A command that loses a concurrent write SHALL be
retried on fresh state. Malformed messages (unknown `type`, a missing or non-UUID `eventId`, `contractId` or
`vehicleId`, a `startDate` that is present but not an ISO date, or a `SellVehicle` without an ISO `buyoutDate`) are
skipped without logging their payload.

#### Scenario: Same command twice

- **WHEN** the same `ReserveVehicle` event is delivered twice, and the same `SellVehicle` event is delivered twice
- **THEN** each vehicle changes once and one reply per command is published

#### Scenario: Same release twice

- **WHEN** the same `ReleaseVehicle` after a return is delivered twice
- **THEN** the vehicle is `IN_STOCK` after a return without damages, or `IN_SERVICE` after a damaged one, and the
  return `COMPLETED` once, with one `completedAt`

#### Scenario: Malformed message

- **WHEN** messages with an unknown `type`, with a missing `vehicleId`, with `startDate` "01.01.2027" and a
  `SellVehicle` without `buyoutDate` arrive on the command topic, followed by a valid command
- **THEN** all four are skipped, the captured log does not contain their payload text, and the valid command is
  handled

### Requirement: Fleet events and outbox

Every event Fleet publishes SHALL carry only `eventId`, `type`, `occurredAt`, `contractId`, `vehicleId` and the
fields of its type (`reason`, `returnId`, or the swap fields), matching `docs/events/<Type>.json`, and never an
amount, damage text or a person's name. Events SHALL be written to the outbox in the business transaction and sent
by a relay that retries until the broker accepts them; delivery is at least once.

#### Scenario: Event fields

- **WHEN** a `VehicleReserved`, a `VehicleReservationRejected`, a `VehicleReturned`, a `VehicleSwapped`, a
  `VehicleSold` and a `VehicleSaleRejected` are published
- **THEN** each has exactly the fields of its catalog example; none has names or amounts, and only `VehicleSwapped`
  has km

#### Scenario: Broker unavailable

- **WHEN** the relay cannot send a reply and later can
- **THEN** the reply is published afterwards and its row is marked sent

#### Scenario: Rollback leaves no reply

- **WHEN** a reserve or sale transaction that wrote a reply rolls back
- **THEN** no outbox row remains, the vehicle is unchanged and nothing is published

### Requirement: Reserve records the lease start

When Fleet reserves an `IN_STOCK` vehicle it SHALL also record the command's `startDate` as the lease start date, the
current mileage as the handover mileage and 0 carried km. Without `startDate` the lease start is unknown. A repeated
reserve by the holder SHALL keep all three. The vehicle response SHALL show `leaseStartDate` (null when not leased or
unknown).

#### Scenario: Lease start and handover mileage

- **WHEN** `ReserveVehicle` with `startDate` 2027-01-01 arrives for an `IN_STOCK` vehicle with mileage 12
- **THEN** the vehicle shows `leaseStartDate` 2027-01-01, and a later return of it has start km 12 and `priorKm` 0

#### Scenario: Command without a start date

- **WHEN** `ReserveVehicle` without `startDate` arrives for an `IN_STOCK` vehicle
- **THEN** it is `LEASED` with `leaseStartDate` null and `VehicleReserved` is published

#### Scenario: Lease from before this change

- **WHEN** a vehicle was `LEASED` with mileage 4200 when this change was deployed
- **THEN** it shows `leaseStartDate` null, its handover mileage is 4200, and a return of it is accepted on any date,
  also before its contract's start date

#### Scenario: Km between reserve and start count as driven

- **WHEN** a vehicle is reserved with mileage 12 for a lease starting a month later, a reading of 60 is recorded before
  the start, and the vehicle is returned at 1060
- **THEN** the return's start km is 12 and km driven is 1048

#### Scenario: Repeated reserve keeps the handover

- **WHEN** the holder's mileage was raised to 500 and a second `ReserveVehicle` from the holder arrives
- **THEN** the lease start is unchanged and a later return still has start km 12

#### Scenario: Leased again after a swap

- **WHEN** a vehicle that carried 7500 km as a replacement is released and later reserved by a new contract
- **THEN** a return in the new lease has `priorKm` 0

### Requirement: A swapped-out vehicle is not reserved again by its lease

A `ReserveVehicle` whose contract swapped the named vehicle out, and does not hold it now, SHALL be answered
`VehicleReservationRejected` with `NOT_IN_STOCK` and SHALL leave the vehicle unchanged, also when it is `IN_STOCK`. A late or repeated reserve of a
lease can therefore never take back its old vehicle.

#### Scenario: Late reserve after a swap

- **WHEN** contract C swapped V1 for V2, V1 is `IN_STOCK`, and a `ReserveVehicle` from C for V1 with a new `eventId`
  arrives
- **THEN** V1 stays `IN_STOCK` with no holder and `VehicleReservationRejected` with reason `NOT_IN_STOCK` is published

#### Scenario: Swapped back to the first vehicle

- **WHEN** contract C swapped V1 for V2 and later V2 back for V1, so C holds V1 again, and a repeated `ReserveVehicle`
  from C for V1 arrives
- **THEN** it is answered `VehicleReserved` like any repeated reserve by the holder, and V1 is unchanged

#### Scenario: Another contract may lease the old vehicle

- **WHEN** after that swap contract D sends `ReserveVehicle` for V1
- **THEN** V1 is `LEASED` for D and `VehicleReserved` is published

### Requirement: List vehicles by price

`GET /api/fleet/vehicles` SHALL accept optional `minListPrice` and `maxListPrice`, plain decimals from 0 with at most
2 decimals, and return only vehicles whose `listPrice` lies between them, both included, together with the `status`
filter and paging. A malformed value or a minimum above the maximum SHALL get 400.

#### Scenario: In stock within a band

- **WHEN** in-stock vehicles cost 21600.00, 26400.00, 21599.99 and 26400.01 and a client gets
  `?status=IN_STOCK&minListPrice=21600.00&maxListPrice=26400.00`
- **THEN** `items` holds the first two and `total` is 2

#### Scenario: Only one bound

- **WHEN** a client gets `?maxListPrice=21600.00`
- **THEN** only vehicles costing at most 21600.00 are returned

#### Scenario: Invalid price filter

- **WHEN** a client gets `?minListPrice=abc`, `?minListPrice=-1`, `?maxListPrice=1e3`, `?minListPrice=10.005` or
  `?minListPrice=200&maxListPrice=100`
- **THEN** each response is 400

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

### Requirement: Sell a vehicle for a buyout

On `SellVehicle` for a `LEASED` vehicle held by the command's contract with no open return, Fleet SHALL, in one
transaction, make it `SOLD`, clear its holder and lease data, store the contract and `buyoutDate` as its sale, and
publish `VehicleSold`. A car already sold to that contract SHALL get `VehicleSold` again. Otherwise nothing changes
and Fleet publishes `VehicleSaleRejected`: `NOT_FOUND`, `RETURNED` (open return) or `NOT_HELD`. No inspection is made.

#### Scenario: Leased car is sold

- **WHEN** `SellVehicle` for contract C and its `LEASED` vehicle arrives with `buyoutDate` 2030-12-10
- **THEN** the vehicle is `SOLD` with no holder, lease start, lease km or lease list price, its mileage unchanged, its
  version one higher, its sale names contract C and 2030-12-10, and one `VehicleSold` keyed by C is published

#### Scenario: Open return

- **WHEN** `SellVehicle` arrives for a vehicle held by the contract with a `RECORDED` return
- **THEN** it stays `LEASED` with its return and `VehicleSaleRejected` with reason `RETURNED` is published

#### Scenario: Swapped-out car

- **WHEN** `SellVehicle` of contract C arrives for a car C swapped out (now `IN_STOCK` or `IN_SERVICE`)
- **THEN** it is unchanged and `VehicleSaleRejected` with reason `NOT_HELD` is published

#### Scenario: Another lease or unknown car

- **WHEN** `SellVehicle` of contract C arrives for a car leased to contract D, and for an unknown vehicle id
- **THEN** nothing changes and the answers are `VehicleSaleRejected` `NOT_HELD` and `NOT_FOUND`

#### Scenario: Sold again for the same contract

- **WHEN** a second `SellVehicle` with a new `eventId` for the same contract and car arrives after the sale
- **THEN** the vehicle is unchanged and `VehicleSold` is published again

#### Scenario: Sale races a return

- **WHEN** a return of the car and its sale are recorded at the same time
- **THEN** either the return gets 201 and the sale is rejected `RETURNED`, or the car is `SOLD` and the return gets 409

#### Scenario: Sale races a swap

- **WHEN** a swap of the car and its sale run at the same time
- **THEN** either the swap gets 201 and the sale is rejected `NOT_HELD`, or the car is `SOLD`, the swap gets 409 and
  the replacement stays `IN_STOCK`

### Requirement: A sold vehicle shows its sale

A vehicle sold through a buyout SHALL show `soldOn` (the buyout date) on `GET /api/fleet/vehicles/{id}` and in the
list. A vehicle set to `SOLD` through the status API has no `soldOn`. A sold vehicle takes no status change, mileage
reading, return or swap (409).

#### Scenario: Sale on the detail

- **WHEN** a fleet manager reads the vehicle sold on 2030-12-10
- **THEN** the response has status `SOLD` and `soldOn` 2030-12-10, and no holder

#### Scenario: Nothing moves a sold car

- **WHEN** a fleet manager changes the status of that vehicle, records its mileage, a return or a swap
- **THEN** every answer is 409
