# vehicle-return Specification

## Purpose

The return inspection of a leased vehicle in Fleet: who records it, when it is allowed, the odometer and damage
rules, the stored return record that Billing reads, and the event that starts closing the contract.

## Requirements

### Requirement: Record a return inspection

A `fleet-manager` or `admin` SHALL record the return of a `LEASED` vehicle on `POST /api/fleet/vehicles/{id}/return`
with the `version` they read, an odometer reading `odometerKm` and `damages`, a list of lines with a `description`
and an `amount`. The return date SHALL be today in Europe/Berlin (injected clock). The answer SHALL be 201 with
`Location: /api/fleet/returns/{returnId}` and the return.

#### Scenario: Return date is the Berlin date

- **WHEN** the injected clock says 2027-08-14T22:30:00Z and a return is recorded
- **THEN** its return date is 2027-08-15

#### Scenario: Amount as string or number

- **WHEN** one damage amount is sent as `"350"` and another as `420.5`
- **THEN** they are stored and returned as `"350.00"` and `"420.50"`

#### Scenario: Return without damages

- **WHEN** a return is recorded with `damages` `[]`
- **THEN** the answer is 201, the return has no lines and damages total 0.00

### Requirement: A recorded return updates the vehicle

In one transaction Fleet SHALL store the return as `RECORDED` with the holder's contract id, start km (mileage at
handover), odometer, km driven (odometer minus start km), the damage lines in the order sent, damages total and
`recordedBy` (`preferred_username`), set the vehicle's mileage to the reading, raise its `version` by 1 and write
`VehicleReturned` to the outbox. The vehicle SHALL stay `LEASED` with its holder and show the open return as
`returnId`.

#### Scenario: Return with two damages

- **WHEN** on 2027-08-15 (Berlin) user `fleet` records a return for a `LEASED` vehicle with mileage 12 at handover,
  `odometerKm` 11262 and damages "Scratched rear bumper" 350.00 and "Cracked windscreen" 420.55
- **THEN** the answer is 201 with return date 2027-08-15, start km 12, odometer 11262, km driven 11250, the two lines
  in that order, damages total 770.55, status `RECORDED` and `recordedBy` "fleet"; the vehicle is `LEASED` with the
  same holder, mileage 11262, `version` one higher and `returnId` set

#### Scenario: Reading equal to the recorded mileage

- **WHEN** the vehicle's mileage is 15000 and the return reads `odometerKm` 15000
- **THEN** the answer is 201, the mileage stays 15000 and the vehicle's `version` still grows by 1

### Requirement: A return is allowed from the lease start date

Fleet SHALL accept a return only when today in Europe/Berlin is on or after the lease start date it recorded when it
reserved the vehicle; otherwise the answer SHALL be 409 with a detail that names the start date and nothing changes.
A vehicle leased before lease start dates were recorded has no known start and SHALL accept a return.

#### Scenario: Before the start date

- **WHEN** the lease starts 2027-01-01 and the injected clock says 2026-12-31T22:30:00Z (23:30 on 2026-12-31 in
  Berlin)
- **THEN** the answer is 409 with the detail "The lease starts on 2027-01-01. A return is possible from that day.",
  no return is stored, the vehicle and its `version` are unchanged and nothing is published

#### Scenario: On the start date in Berlin

- **WHEN** the lease starts 2027-01-01 and the injected clock says 2026-12-31T23:30:00Z (00:30 on 2027-01-01 in
  Berlin)
- **THEN** the answer is 201 and the return date is 2027-01-01

#### Scenario: Lease start unknown

- **WHEN** a vehicle was `LEASED` before this change and a return is recorded, also before its contract's start date
- **THEN** the answer is 201

### Requirement: Return input is validated

`version` SHALL be present; `odometerKm` a whole number from 0 to 2,000,000; `damages` present with 0 to 10 lines;
each `description` 1 to 200 characters after trimming; each `amount` above 0, at most 20000.00, with at most 2
decimals, written as a plain decimal (a third decimal is rejected, not rounded). A shape error SHALL be 400 with
`errors: [{field, message}]`.
An odometer below the vehicle's recorded mileage SHALL be 422 naming both readings.

#### Scenario: Odometer below the recorded mileage

- **WHEN** the vehicle's mileage is 15000 and the return reads `odometerKm` 14999
- **THEN** the answer is 422 naming both readings, and no return is stored

#### Scenario: Damage limits

- **WHEN** a return has 11 damage lines, or a line with amount 20000.01, 0.00 or 10.005, or a blank description, or
  a description of 201 characters
- **THEN** each answer is 400 naming the field, for example `damages[0].amount`

#### Scenario: Malformed body

- **WHEN** a return has `damages` missing or null, a null line, an amount of `"abc"`, `"1e3"` or `-5`, an
  `odometerKm` of 100.5 or -1, no `version`, or a description containing a NUL character
- **THEN** each answer is 400 with the field named and the sent value not echoed in the body, and nothing changes

#### Scenario: Odometer upper bound

- **WHEN** a return reads `odometerKm` 2000000, and another 2000001
- **THEN** the first is accepted and the second is 400 on `odometerKm`

#### Scenario: Largest allowed damage

- **WHEN** a return has 10 lines of 20000.00 each
- **THEN** the answer is 201 with damages total 200000.00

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

### Requirement: Return event

Fleet SHALL publish `VehicleReturned` keyed by the contract id on `fleet.vehicle-events`, carrying only `eventId`,
`type`, `occurredAt`, `contractId`, `vehicleId` and `returnId`, matching `docs/events/VehicleReturned.json`. It SHALL
be written to the outbox in the transaction that stores the return; a rolled-back return publishes nothing.

#### Scenario: Event fields

- **WHEN** a return is recorded
- **THEN** one `VehicleReturned` with exactly the fields of its catalog example is published, with no odometer, km,
  damage text or amount

#### Scenario: Rollback leaves no event

- **WHEN** the transaction that stores a return rolls back
- **THEN** no return, no outbox row and no event remain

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
