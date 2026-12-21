# vehicle-buyout Specification

## Purpose

The lessee's buyout of the leased vehicle at the end of the lease: who may request it, the window it is open in, and the saga across Contracts, Fleet and Billing that sells the vehicle, issues the buyout invoice and closes the contract, or rejects the buyout when a return or swap comes first.

## Requirements

### Requirement: Request a buyout

A `sales` or `admin` user SHALL request the buyout of a `SIGNED` contract on `POST /api/contracts/{id}/buyout`
with the current `version` and get 202 with the contract. In one transaction the contract SHALL become `BUYING_OUT`,
store the buyout date (today in Europe/Berlin, injected clock), who requested it and when, and publish `SellVehicle`
for its vehicle. Terms, schedule and money stay unchanged.

#### Scenario: First day of the window

- **WHEN** the injected clock says 2030-12-01 (Berlin) and user `sales` requests the buyout of the worked-example
  contract (start 2027-01-01, 48 months, end 2031-01-01) with its current version
- **THEN** the answer is 202, the contract is `BUYING_OUT` with `buyout.date` 2030-12-01, `buyout.requestedBy`
  "sales" and `buyout.requestedAt`, its version is one higher, and one `SellVehicle` keyed by the vehicle id with
  `buyoutDate` "2030-12-01" is published

### Requirement: Buyout window

A buyout SHALL be accepted from the window start, `startDate` plus `termMonths − 1` months clamped like the schedule
(the due date of installment n−1), with no end: after the contract end a `SIGNED` contract, whose car is not returned,
can still be bought out. Earlier, only a return (early termination) ends the lease.

#### Scenario: One day before the window

- **WHEN** the injected clock says 2030-11-30 (Berlin) and the worked-example contract is bought out
- **THEN** the answer is 409, the contract stays `SIGNED` and nothing is published

#### Scenario: Berlin date decides

- **WHEN** the injected clock says 2030-11-30T23:30:00Z (2030-12-01 in Berlin) and the worked-example contract is
  bought out
- **THEN** the answer is 202 with `buyout.date` 2030-12-01

#### Scenario: Window start on a short month

- **WHEN** a 12-month contract starting 2027-03-31 (window start 2028-02-29: start plus 11 months, clamped) is bought
  out on 2028-02-28 and then on 2028-02-29 (Berlin)
- **THEN** the first answer is 409 and the second 202

#### Scenario: After the contract end

- **WHEN** the injected clock says 2031-01-11 and the worked-example contract is still `SIGNED`
- **THEN** the answer is 202 with `buyout.date` 2031-01-11

### Requirement: Buyout request checks

Checks SHALL run 401, 403, 422 (`version` missing), 404, then 409 for a stale version, a status other than `SIGNED`,
or a date before the window start. A 409 or any failed check SHALL change nothing and publish nothing.

#### Scenario: Contract not signed

- **WHEN** a `DRAFT`, a `SIGNING`, a `BUYING_OUT`, a `RETURNING`, a `CLOSED` and a `CANCELLED` contract are bought out
  with their current versions inside the window
- **THEN** every answer is 409 and nothing is published

#### Scenario: Stale version and parallel requests

- **WHEN** a buyout carries an older version, and two buyouts with the same current version run in parallel
- **THEN** the first answer is 409; of the parallel pair one is 202 and one is 409, and exactly one `SellVehicle` is
  published

#### Scenario: Unknown contract and bad body

- **WHEN** a buyout targets an unknown id, and another has no `version`
- **THEN** the answers are 404 and 422 problem+json

#### Scenario: Roles

- **WHEN** users `credit`, `accountant` and `fleet` request a buyout, and a request has no token
- **THEN** the answers are 403, 403, 403 and 401, before any other check

### Requirement: A buying-out contract cannot be cancelled

A `BUYING_OUT` contract SHALL NOT be cancelled (409). Because a `SIGNED` contract can only be cancelled before its
start and the buyout window starts at least 11 months after it, a cancel and a buyout never compete for the same
contract.

#### Scenario: Cancel while buying out

- **WHEN** user `sales` cancels a `BUYING_OUT` contract with its current version
- **THEN** the answer is 409 and nothing is published

### Requirement: Buyout outcome

contract-service SHALL apply Fleet's answer to a `BUYING_OUT` contract whose vehicle is the event's `vehicleId`:
`VehicleSold` publishes `ContractBoughtOut` and the contract waits for its closing invoice; `VehicleSaleRejected`
makes it `SIGNED` again without its buyout block. Answers for a contract in any other status, or for another vehicle,
SHALL change nothing and publish nothing. Closing on the invoice is in the `contracts` capability.

#### Scenario: Sold and closed

- **WHEN** a `BUYING_OUT` contract receives `VehicleSold` for its vehicle, and later `FinalInvoiceIssued` with an
  invoice id
- **THEN** one `ContractBoughtOut` is published, then the contract is `CLOSED` with `closedAt`, `finalInvoiceId` and
  its `buyout` block, and no `ReleaseVehicle` is published

#### Scenario: Sale rejected

- **WHEN** a `BUYING_OUT` contract receives `VehicleSaleRejected` with reason `NOT_HELD`
- **THEN** it is `SIGNED` again without a `buyout` block, its version is one higher, and nothing is published

#### Scenario: Late answers

- **WHEN** a `SIGNED` contract receives `VehicleSold`, and a `CLOSED` one receives `VehicleSaleRejected`
- **THEN** neither changes and nothing is published

#### Scenario: Answers applied once

- **WHEN** the same `VehicleSold` is delivered twice, and later another `VehicleSold` with a new `eventId` arrives for
  the now `CLOSED` contract
- **THEN** exactly one `ContractBoughtOut` is published

#### Scenario: Fleet is down

- **WHEN** a contract is `BUYING_OUT` and Fleet does not answer
- **THEN** it stays `BUYING_OUT`; it cannot be cancelled and nothing times out

### Requirement: A return or a swap that wins against a buyout

Fleet SHALL decide which of a buyout, a return and a swap of one lease comes first: a return or swap recorded
before the sale makes Fleet reject the sale, a sale first makes a later return or swap 409. contract-service SHALL
apply `VehicleReturned` to a `BUYING_OUT` contract as to a `SIGNED` one, and a `VehicleSwapped` SHALL make it
`SIGNED` again without its buyout block; the late rejection for the old car then changes nothing.

#### Scenario: Return recorded first

- **WHEN** a fleet manager records the return of the car of a contract whose buyout was just requested, before Fleet
  handles `SellVehicle`
- **THEN** Fleet answers `VehicleSaleRejected` with reason `RETURNED`, the car stays `LEASED` with its open return, and
  the contract ends `RETURNING` (the return saga runs as before) with no `buyout` block

#### Scenario: Swap recorded first

- **WHEN** a fleet manager swaps the car of a contract whose buyout was just requested, before Fleet handles
  `SellVehicle`
- **THEN** the contract takes the new car, becomes `SIGNED` without a `buyout` block and publishes
  `ContractVehicleSwapped`; Fleet answers `VehicleSaleRejected` with reason `NOT_HELD` for the old car, which changes
  nothing; both cars keep their swap outcome

#### Scenario: Second buyout before the late rejection

- **WHEN** after the swap above sales requests the buyout again (new car V2) and only then the `VehicleSaleRejected`
  for the old car V1 arrives
- **THEN** the contract stays `BUYING_OUT` with V2 and its new `buyout` block, nothing is published for the
  rejection, and the `SellVehicle` for V2 proceeds

#### Scenario: Sale first

- **WHEN** Fleet has sold the car and then a fleet manager records a return or a swap of it with the version read
  before the sale
- **THEN** both answers are 409 and the car stays `SOLD`

### Requirement: Contract shows its buyout

The contract detail and list SHALL show a `buyout` block (`date`, `requestedBy`, `requestedAt`) while the contract is
`BUYING_OUT` and once it is `CLOSED` by a buyout; it SHALL be absent otherwise. A `CLOSED` contract with a `buyout`
block was bought out; one without was returned. The `billing-service` role SHALL see the block on the detail it may
read. The detail (not the list) SHALL also show `buyoutFrom`, the window start computed from `startDate` and
`termMonths`.

#### Scenario: Bought-out contract

- **WHEN** a user reads a contract closed by a buyout on 2030-12-10
- **THEN** the response has status `CLOSED`, `finalInvoiceId`, and `buyout` with date 2030-12-10, and no `returnId`

#### Scenario: Returned contract

- **WHEN** a user reads a contract closed by a return
- **THEN** the response has no `buyout` block

#### Scenario: Window start on the detail

- **WHEN** a user reads the worked-example contract
- **THEN** the response has `buyoutFrom` 2030-12-01

### Requirement: Sale replies are validated

contract-service SHALL apply each `VehicleSold` and `VehicleSaleRejected` at most once by its `eventId`. A
`VehicleSaleRejected` SHALL carry a `reason` of `NOT_FOUND`, `NOT_HELD` or `RETURNED`. Malformed replies (a missing or
non-UUID `eventId`, `contractId` or `vehicleId`, or another `reason`) SHALL be skipped without logging their payload.

#### Scenario: Malformed sale replies

- **WHEN** a `VehicleSold` with a non-UUID `vehicleId` and a `VehicleSaleRejected` with reason "SOLD_OUT" arrive,
  followed by a valid `VehicleSold`
- **THEN** both are skipped, the captured log does not contain their payload text, and the valid one is applied
