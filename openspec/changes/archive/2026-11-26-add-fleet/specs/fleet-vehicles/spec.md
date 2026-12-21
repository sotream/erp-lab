# Spec Delta

## Purpose

Keeps the register of vehicles the company owns: what each one is, what it is worth, how far it has driven and
whether it is free to lease.

## ADDED Requirements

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
