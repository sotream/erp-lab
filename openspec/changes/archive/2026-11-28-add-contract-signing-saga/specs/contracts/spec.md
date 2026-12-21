## ADDED Requirements

### Requirement: Sign a contract

A `sales` or `admin` user SHALL sign a `DRAFT` on `POST /api/contracts/{id}/sign` with the current `version`. In one
transaction the contract SHALL move to `SIGNING` with who signed and when, answer 202, and write a `ReserveVehicle`
command to the outbox. A stale version, a contract that is not a draft, or a start date before today SHALL give 409;
an unknown id 404; checks run in the order 401, 403, 422, 404, 409. Terms, totals and schedule stay unchanged.

#### Scenario: Sign a draft

- **WHEN** user `sales` signs a draft at its current version
- **THEN** the response is 202, the contract is `SIGNING` with `signedBy` and `signedAt`, its terms, totals and
  schedule are unchanged, and a `ReserveVehicle` command keyed by the vehicle id is published

#### Scenario: Stale version

- **WHEN** a sign carries a version other than the stored one
- **THEN** the response is 409, the draft is unchanged and no command is published

#### Scenario: Not a draft

- **WHEN** a contract that is `SIGNING`, `SIGNED` or `CANCELLED` is signed, including a second sign of the same draft
- **THEN** the response is 409 and no further command is published

#### Scenario: Unknown contract

- **WHEN** a sign names a contract id that does not exist
- **THEN** the response is 404

#### Scenario: Missing version

- **WHEN** a sign has no `version`
- **THEN** the response is 422

#### Scenario: Start date today and before today

- **WHEN** the injected clock (zone Europe/Berlin) says 2026-12-15, and drafts starting 2026-12-15 and 2026-12-14
  are signed
- **THEN** the first is 202 and `SIGNING`, the second is 409 and stays `DRAFT`

#### Scenario: Save fails

- **WHEN** the outbox insert throws inside the sign transaction
- **THEN** the contract stays `DRAFT` and no outbox row or command exists for it

### Requirement: Reservation outcome

When Fleet replies `VehicleReserved` for a `SIGNING` contract, the contract SHALL become `SIGNED`, also when its start
date has passed meanwhile. When Fleet replies `VehicleReservationRejected`, the contract SHALL become `CANCELLED` by
`system` with the reason "The vehicle is no longer available", keeping `signedBy` and `signedAt`, and its application
can take a new draft.

#### Scenario: Vehicle reserved

- **WHEN** a `SIGNING` contract receives `VehicleReserved`
- **THEN** it is `SIGNED`, its version grows by one, and its terms, totals and schedule are unchanged

#### Scenario: Reserved after the start date

- **WHEN** a contract signed on its start date receives `VehicleReserved` after the injected clock moved to the next day
- **THEN** it is `SIGNED`

#### Scenario: Vehicle no longer available

- **WHEN** a `SIGNING` contract receives `VehicleReservationRejected`
- **THEN** it is `CANCELLED` by `system` with the reason "The vehicle is no longer available", still shows `signedBy`
  and `signedAt`, and a new draft can be prepared from the same application

### Requirement: Duplicate and late replies

Each Fleet reply SHALL be applied at most once, by its `eventId`. A `VehicleReserved` for a `CANCELLED` contract SHALL
publish `ReleaseVehicle`; any other reply for a contract that is not `SIGNING` changes nothing. A reply that loses a
concurrent write SHALL be retried on fresh state. Malformed messages (unknown `type`, or a missing or non-UUID
`eventId`, `contractId` or `vehicleId`) are skipped without logging their payload.

#### Scenario: Duplicate reply

- **WHEN** the same `VehicleReserved` event is delivered twice
- **THEN** the contract becomes `SIGNED` once and its version grows by one only

#### Scenario: Reserved after cancel

- **WHEN** a contract cancelled while `SIGNING` then receives `VehicleReserved`
- **THEN** it stays `CANCELLED` and a `ReleaseVehicle` command is published

#### Scenario: Rejected for a settled contract

- **WHEN** a `CANCELLED` or `SIGNED` contract receives `VehicleReservationRejected`
- **THEN** it is unchanged and no command is published

#### Scenario: Reply races a cancel

- **WHEN** a cancel is committed for a `SIGNING` contract and its `VehicleReserved` is delivered afterwards, and in a
  second case `VehicleReserved` is applied first and then a cancel arrives with the version read before it
- **THEN** in the first case the contract stays `CANCELLED` and `ReleaseVehicle` is published; in the second the cancel
  gets 409 and the contract is `SIGNED`

#### Scenario: Malformed message

- **WHEN** messages with an unknown `type` and with a non-UUID `contractId` arrive on the reply topic, followed by a
  valid reply
- **THEN** both are skipped, the captured log does not contain their payload text, and the valid reply is handled

### Requirement: Contract events and outbox

Every command contract-service publishes SHALL carry only `eventId`, `type`, `occurredAt`, `contractId` and
`vehicleId`, matching `docs/events/<Type>.json`. Commands SHALL be written to the outbox in the business transaction
and sent by a relay that retries until the broker accepts them; delivery is at least once.

#### Scenario: Event fields

- **WHEN** a `ReserveVehicle` and a `ReleaseVehicle` are published
- **THEN** each has exactly the fields of its catalog example and no names or amounts

#### Scenario: Broker unavailable

- **WHEN** the relay cannot send a command and later can
- **THEN** the command is published afterwards and its row is marked sent

#### Scenario: Rollback leaves no command

- **WHEN** a business transaction that wrote a command rolls back
- **THEN** no outbox row remains and nothing is published

## RENAMED Requirements

- FROM: `### Requirement: Cancel a draft`
- TO: `### Requirement: Cancel a contract`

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

#### Scenario: Stale version

- **WHEN** a cancel carries a version other than the stored one
- **THEN** the response is 409 and the contract is unchanged

#### Scenario: Cancel twice

- **WHEN** a cancelled contract is cancelled again
- **THEN** the response is 409

### Requirement: Find contracts

The service SHALL return one contract on `GET /api/contracts/{id}` (404 when unknown) and a page on
`GET /api/contracts`, newest first then by id, filtered optionally by `status` (`DRAFT`, `SIGNING`, `SIGNED`,
`CANCELLED`), `customerId` and `applicationId`, with `page` (from 0) and `size` (1 to 100, default 20). Bad paging,
an unknown status or a non-UUID id SHALL give 400. A contract shows `signedBy` and `signedAt` once the sign was
requested.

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

- **WHEN** a user lists contracts with `status=SIGNED`
- **THEN** only signed contracts are returned

### Requirement: Contract access by role

Reading contracts SHALL need `sales`, `credit-officer`, `accountant` or `admin`; preparing, signing and cancelling
SHALL need `sales` or `admin`. Others get 403 and missing or invalid tokens 401, before any other check. Error bodies,
logs and events SHALL NOT contain customer names or amounts.

#### Scenario: Credit officer reads but cannot prepare

- **WHEN** user `credit` lists contracts and then prepares one
- **THEN** the list is 200 and the prepare is 403

#### Scenario: Credit officer cannot sign

- **WHEN** user `credit` signs a draft
- **THEN** the response is 403

#### Scenario: Sign without a token

- **WHEN** a sign request has no token or an invalid one
- **THEN** the response is 401

#### Scenario: Fleet manager has no access

- **WHEN** user `fleet` lists contracts
- **THEN** the response is 403
