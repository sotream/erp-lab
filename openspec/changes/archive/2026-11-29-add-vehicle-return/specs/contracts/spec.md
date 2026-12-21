## ADDED Requirements

### Requirement: Vehicle returned

On `VehicleReturned` for a `SIGNED` contract whose vehicle is the event's `vehicleId`, contract-service SHALL, in one
transaction, set the status `RETURNING`, store the event's `returnId` and `returnedAt` (time of handling), and
publish `ContractReturned` keyed by the contract id. For a contract in any other status, or with another vehicle, the
event SHALL change nothing and publish nothing. The contract is the saga log; the return itself stays in Fleet.

#### Scenario: Signed contract is returned

- **WHEN** a `SIGNED` contract receives `VehicleReturned` for its vehicle
- **THEN** it is `RETURNING` with the event's `returnId`, its version grows by one, and one `ContractReturned` with
  that `returnId` is published

#### Scenario: Returned event for a cancelled contract

- **WHEN** a `CANCELLED` contract receives `VehicleReturned`
- **THEN** it stays `CANCELLED` and nothing is published

#### Scenario: Wrong vehicle

- **WHEN** a `SIGNED` contract receives `VehicleReturned` with another `vehicleId`
- **THEN** it stays `SIGNED` and nothing is published

#### Scenario: Returned twice

- **WHEN** the same `VehicleReturned` is delivered twice, and later another `VehicleReturned` with a new `eventId`
  arrives for the now `RETURNING` contract
- **THEN** the contract becomes `RETURNING` once and exactly one `ContractReturned` is published

#### Scenario: Reserved and returned in one burst

- **WHEN** a contract is still `SIGNING` and `VehicleReserved` and then `VehicleReturned` for it arrive one after the
  other
- **THEN** it ends `RETURNING` with one `ContractSigned` and one `ContractReturned` published, in that order

### Requirement: Contract closed after the final invoice

On `FinalInvoiceIssued` from `billing.billing-events` for a `RETURNING` contract, contract-service SHALL, in one
transaction, set the final status `CLOSED`, store `closedAt` and the event's `invoiceId` as `finalInvoiceId`, and
publish `ReleaseVehicle` for the contract's vehicle. A `FinalInvoiceIssued` for a contract in any other status SHALL
change nothing.

#### Scenario: Close on the final invoice

- **WHEN** a `RETURNING` contract receives `FinalInvoiceIssued`
- **THEN** it is `CLOSED` with `closedAt` and `finalInvoiceId`, and one `ReleaseVehicle` keyed by the vehicle id is
  published

#### Scenario: Late or repeated reply

- **WHEN** a `CLOSED` contract receives `FinalInvoiceIssued` again with a new `eventId`, and a `SIGNED` contract
  receives one
- **THEN** neither changes and nothing is published

#### Scenario: Billing is down

- **WHEN** a contract is `RETURNING` and no `FinalInvoiceIssued` arrives
- **THEN** it stays `RETURNING`; it cannot be cancelled and nothing times out

### Requirement: Billing replies are applied once

Each `FinalInvoiceIssued` SHALL be applied at most once by its `eventId`. Malformed events (bad JSON, unknown `type`,
a missing or non-UUID `eventId`, `contractId` or `invoiceId`) SHALL be skipped without logging their payload. A reply
that loses a concurrent write SHALL be retried on fresh state.

#### Scenario: Same reply twice

- **WHEN** the same `FinalInvoiceIssued` is delivered twice
- **THEN** the contract is closed once and one `ReleaseVehicle` is published

#### Scenario: Malformed reply

- **WHEN** events with an unknown `type` and with a non-UUID `invoiceId` arrive on `billing.billing-events`, followed
  by a valid `FinalInvoiceIssued`
- **THEN** both are skipped, the captured log does not contain their payload text, and the valid one closes its
  contract

### Requirement: Contract shows its return

A contract response SHALL show `returnId` and `returnedAt` once the contract is `RETURNING`, and `closedAt` and
`finalInvoiceId` once it is `CLOSED`; otherwise these fields are absent. The `billing-service` role SHALL read them on
the contract detail like the schedule.

#### Scenario: Closed contract detail

- **WHEN** a user reads a `CLOSED` contract
- **THEN** the answer has status `CLOSED`, `returnId`, `returnedAt`, `closedAt` and `finalInvoiceId`, and its terms,
  totals and schedule are unchanged

#### Scenario: Billing reads a returning contract

- **WHEN** a token with only `billing-service` reads a `RETURNING` contract
- **THEN** the answer is 200 with status, `returnId`, km per year, start date, vehicle id, customer id and name

## MODIFIED Requirements

### Requirement: Cancel a contract

A `sales` or `admin` user SHALL cancel a `DRAFT`, a `SIGNING` contract, or a `SIGNED` one whose start date is after
today (injected clock, zone Europe/Berlin), on `POST /api/contracts/{id}/cancel` with the current `version` and a
reason of 1 to 500 characters. Cancelling a `SIGNING` or `SIGNED` contract SHALL publish `ReleaseVehicle`. Any other
state or a stale version SHALL give 409; an unknown id 404; checks run 401, 403, 422, 404, 409. Money stays unchanged.

#### Scenario: Cancel a draft

- **WHEN** user `sales` cancels a draft with reason "Customer changed the car"
- **THEN** the status is `CANCELLED` with the reason, who cancelled and when, its terms, totals and schedule are
  unchanged, and no command is published

#### Scenario: Cancel while signing

- **WHEN** user `sales` cancels a `SIGNING` contract before Fleet has replied
- **THEN** it is `CANCELLED` and a `ReleaseVehicle` command keyed by the vehicle id is published

#### Scenario: Cancel a signed contract before its start

- **WHEN** the injected clock says 2026-12-15 and user `sales` cancels a `SIGNED` contract starting 2026-12-16
- **THEN** it is `CANCELLED` and a `ReleaseVehicle` command keyed by the vehicle id is published

#### Scenario: Signed contract that has started

- **WHEN** the injected clock says 2026-12-15 and a `SIGNED` contract starting 2026-12-15 is cancelled
- **THEN** the response is 409 and the contract stays `SIGNED`

#### Scenario: Returning or closed contract

- **WHEN** user `sales` cancels a `RETURNING` contract and a `CLOSED` one with their current versions
- **THEN** both responses are 409 and nothing is published

#### Scenario: Stale version

- **WHEN** a cancel carries a version other than the stored one
- **THEN** the response is 409 and the contract is unchanged

#### Scenario: Cancel twice

- **WHEN** a cancelled contract is cancelled again
- **THEN** the response is 409

### Requirement: Find contracts

The service SHALL return one contract on `GET /api/contracts/{id}` (404 when unknown) and a page on
`GET /api/contracts`, newest first then by id, filtered optionally by `status` (`DRAFT`, `SIGNING`, `SIGNED`,
`RETURNING`, `CLOSED`, `CANCELLED`), `customerId` and `applicationId`, with `page` (from 0) and `size` (1 to 100,
default 20). Bad paging, an unknown status or a non-UUID id SHALL give 400. A contract shows `signedBy` and `signedAt`
once the sign was requested.

#### Scenario: Paging out of range

- **WHEN** a user lists contracts with `size=101` or `page=-1`
- **THEN** the response is 400 problem+json

#### Scenario: Newest first

- **WHEN** three drafts were prepared one after another
- **THEN** the list returns them newest first

#### Scenario: Contracts of an application

- **WHEN** a user lists contracts with an application's id
- **THEN** only that application's contracts are returned

#### Scenario: Filter by a new status

- **WHEN** a user lists contracts with `status=SIGNED`, and then with `status=CLOSED`
- **THEN** only signed contracts are returned, and then only closed ones

### Requirement: Duplicate and late replies

Each Fleet reply SHALL be applied at most once, by its `eventId`. A `VehicleReserved` for a `CANCELLED` contract SHALL
publish `ReleaseVehicle`; any other reservation reply for a contract that is not `SIGNING` changes nothing. A reply
that loses a concurrent write SHALL be retried on fresh state. Malformed messages (unknown `type`, a missing or
non-UUID `eventId`, `contractId`, `vehicleId`, or `returnId` on `VehicleReturned`) are skipped without logging their
payload.

#### Scenario: Duplicate reply

- **WHEN** the same `VehicleReserved` event is delivered twice
- **THEN** the contract becomes `SIGNED` once and its version grows by one only

#### Scenario: Reserved after cancel

- **WHEN** a contract cancelled while `SIGNING` then receives `VehicleReserved`
- **THEN** it stays `CANCELLED` and a `ReleaseVehicle` command is published

#### Scenario: Rejected for a settled contract

- **WHEN** a `CANCELLED`, `SIGNED`, `RETURNING` or `CLOSED` contract receives `VehicleReservationRejected`
- **THEN** it is unchanged and no command is published

#### Scenario: Reserved again for a returning or closed contract

- **WHEN** a `RETURNING` or `CLOSED` contract receives `VehicleReserved` with a new `eventId`
- **THEN** it is unchanged and no command is published

#### Scenario: Reply races a cancel

- **WHEN** a cancel is committed for a `SIGNING` contract and its `VehicleReserved` is delivered afterwards, and in a
  second case `VehicleReserved` is applied first and then a cancel arrives with the version read before it
- **THEN** in the first case the contract stays `CANCELLED` and `ReleaseVehicle` is published; in the second the cancel
  gets 409 and the contract is `SIGNED`

#### Scenario: Malformed message

- **WHEN** messages with an unknown `type`, with a non-UUID `contractId` and a `VehicleReturned` without `returnId`
  arrive on the reply topic, followed by a valid reply
- **THEN** all three are skipped, the captured log does not contain their payload text, and the valid reply is handled

### Requirement: Contract events and outbox

Every command contract-service publishes SHALL carry only `eventId`, `type`, `occurredAt`, `contractId` and
`vehicleId`, and `ReserveVehicle` also the contract's `startDate` (ISO date), matching `docs/events/<Type>.json`.
Commands SHALL be written to the outbox in the business transaction and sent by a relay that retries until the
broker accepts them; delivery is at least once.

#### Scenario: Event fields

- **WHEN** a `ReserveVehicle` and a `ReleaseVehicle` are published
- **THEN** each has exactly the fields of its catalog example and no names or amounts

#### Scenario: Start date on the reserve

- **WHEN** a draft starting 2027-01-01 is signed
- **THEN** its `ReserveVehicle` carries `startDate` "2027-01-01"

#### Scenario: Broker unavailable

- **WHEN** the relay cannot send a command and later can
- **THEN** the command is published afterwards and its row is marked sent

#### Scenario: Rollback leaves no command

- **WHEN** a business transaction that wrote a command rolls back
- **THEN** no outbox row remains and nothing is published

### Requirement: Contract events for Billing

contract-service SHALL publish `ContractSigned` in the transaction that makes a contract `SIGNED`,
`ContractCancelled` in the transaction that cancels a `SIGNED` contract, and `ContractReturned` in the transaction
that makes a contract `RETURNING`, through its outbox, keyed by the contract id. Each event SHALL carry only
`eventId`, `type`, `occurredAt` and `contractId`, and `ContractReturned` also `returnId`, matching
`docs/events/<Type>.json`. Closing a contract publishes no contract event.

#### Scenario: Signed contract is announced

- **WHEN** a `SIGNING` contract receives `VehicleReserved`
- **THEN** it is `SIGNED` and one `ContractSigned` keyed by the contract id is published

#### Scenario: Cancel of a signed contract is announced

- **WHEN** user `sales` cancels a `SIGNED` contract before its start date
- **THEN** a `ContractCancelled` keyed by the contract id and a `ReleaseVehicle` are published

#### Scenario: Return is announced

- **WHEN** a `SIGNED` contract receives `VehicleReturned`
- **THEN** one `ContractReturned` keyed by the contract id with the event's `returnId` is published on
  `contract.contract-events`

#### Scenario: No event for contracts Billing never saw

- **WHEN** a draft is cancelled, a `SIGNING` contract is cancelled, or a `SIGNING` contract is cancelled by `system`
  after `VehicleReservationRejected`
- **THEN** no `ContractSigned` and no `ContractCancelled` is published

#### Scenario: Duplicate reply

- **WHEN** the same `VehicleReserved` event is delivered twice
- **THEN** exactly one `ContractSigned` is published

#### Scenario: Event fields

- **WHEN** a `ContractSigned`, a `ContractCancelled` and a `ContractReturned` are published
- **THEN** each has exactly the fields of its catalog example and no names, km or amounts

#### Scenario: Rollback leaves no event

- **WHEN** the transaction that makes a contract `SIGNED` or `RETURNING` rolls back
- **THEN** no contract event row remains and nothing is published
