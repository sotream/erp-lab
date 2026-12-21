## ADDED Requirements

### Requirement: A damaged return sends the vehicle to service

When a returned vehicle is released at the close of its contract, it SHALL go to `IN_SERVICE` if its return recorded
at least one damage line and to `IN_STOCK` otherwise, by the same rule as the old vehicle of a swap. From
`IN_SERVICE` a fleet manager moves it back to `IN_STOCK` with the existing status change.

#### Scenario: Return with a damage

- **WHEN** the contract of a vehicle returned with one damage is closed and Fleet handles the `ReleaseVehicle`
- **THEN** the vehicle is `IN_SERVICE` with no holder and the return is `COMPLETED`

#### Scenario: Return without damages

- **WHEN** the contract of a vehicle returned with `damages` `[]` is closed and Fleet handles the `ReleaseVehicle`
- **THEN** the vehicle is `IN_STOCK` with no holder

#### Scenario: From the workshop back to stock

- **WHEN** user `fleet` moves that `IN_SERVICE` vehicle to `IN_STOCK` with its current version
- **THEN** the answer is 200 and the vehicle is `IN_STOCK`

## MODIFIED Requirements

### Requirement: Return checks run in a fixed order

A return request SHALL be checked in this order, and only the first failure is reported: token (401), role (403),
token without `preferred_username` (403), request shape (400), vehicle exists (404), `version` is current (409),
vehicle is `LEASED` (409), no open return for the lease (409), lease start reached (409), odometer not below the
recorded mileage (422). A failed request SHALL change nothing and publish nothing.

#### Scenario: Vehicle not leased

- **WHEN** a return is recorded for an `IN_STOCK`, `IN_SERVICE` or `SOLD` vehicle
- **THEN** the answer is 409 and nothing changes

#### Scenario: Contract cancelled or closed

- **WHEN** a return is recorded for a vehicle whose contract was cancelled before its start, or whose contract is
  already `CLOSED`, after Fleet handled the `ReleaseVehicle`
- **THEN** the answer is 409 and nothing is published; the vehicle is `IN_STOCK` after the cancel and after a close
  whose return had no damages, and `IN_SERVICE` after a close whose return recorded a damage

#### Scenario: Return twice

- **WHEN** a return is recorded for a vehicle that already has an open return, with the vehicle's current `version`
- **THEN** the answer is 409, the first return is unchanged and no second `VehicleReturned` is published

#### Scenario: Two returns at the same time

- **WHEN** two requests record a return for the same vehicle with the same `version` in parallel
- **THEN** one gets 201 and the other 409, and exactly one return and one `VehicleReturned` exist

#### Scenario: Stale version

- **WHEN** a return carries a `version` other than the vehicle's current one
- **THEN** the answer is 409 and nothing changes

#### Scenario: Unknown vehicle wins over a bad version

- **WHEN** a return for an unknown vehicle id carries a stale `version`
- **THEN** the answer is 404

#### Scenario: Before the start date wins over a low reading

- **WHEN** a return before the lease start also reads below the recorded mileage
- **THEN** the answer is 409

### Requirement: Read a return

`GET /api/fleet/returns/{id}` SHALL return `id`, `vehicleId`, `contractId`, `returnDate`, `startKm`, `odometerKm`,
`kmDriven` (this vehicle), `priorKm` (km on vehicles swapped out before, else 0), `damages`, `damagesTotal`, `status`
(`RECORDED` or `COMPLETED`), `recordedBy`, `recordedAt` and `completedAt`. Amounts are two-decimal strings. An unknown
or non-UUID id SHALL give 404 with the detail "Return not found".

#### Scenario: Read after recording

- **WHEN** a user reads the return of the scenario "Return with two damages"
- **THEN** the answer is 200 with the same values, `priorKm` 0 and status `RECORDED`

#### Scenario: Return after a swap

- **WHEN** a user reads the return of a vehicle that replaced another one in the lease after 7500 km
- **THEN** `priorKm` is 7500 and `kmDriven` counts only the km on the returned vehicle

#### Scenario: Unknown return

- **WHEN** a user reads a return id that does not exist, or `abc`
- **THEN** the answer is 404 with the detail "Return not found"

### Requirement: Return access by role

Recording a return SHALL need `fleet-manager` or `admin`. Reading a return SHALL need `fleet-manager`, `admin`,
`accountant` or the service role `billing-service`; other users only see on the vehicle that a return is open. The
`billing-service` role SHALL get 403 on every other Fleet path except reading a swap. Checks run before validation.
Error bodies and logs SHALL NOT contain damage descriptions or amounts.

#### Scenario: Sales cannot record a return

- **WHEN** user `sales` records a return, also with an invalid body
- **THEN** the answer is 403 and nothing changes

#### Scenario: Admin records a return

- **WHEN** user `admin` records a valid return
- **THEN** the answer is 201

#### Scenario: Who reads a return

- **WHEN** users `fleet`, `admin` and `accountant` read a return, and users `sales` and `credit` read it
- **THEN** the first three get 200 and the other two 403; `sales` still sees `returnId` on the vehicle

#### Scenario: Billing reads a return

- **WHEN** a token with only `billing-service` reads a return
- **THEN** the answer is 200

#### Scenario: Billing cannot use the rest of Fleet

- **WHEN** a token with only `billing-service` lists vehicles, reads a vehicle, records a return or records a swap
- **THEN** each answer is 403

#### Scenario: No token

- **WHEN** a return is recorded or read without a token or with an invalid one
- **THEN** the answer is 401
