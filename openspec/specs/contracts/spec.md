# contracts Specification

## Purpose
The lease contract in the Contracts service: preparing a draft from an approved application, signing it through the reservation saga with Fleet, cancelling it, and reacting to returns, swaps and Billing replies. It also covers the events Contracts publishes and who may read or change a contract.

## Requirements

### Requirement: Prepare a draft contract

The service SHALL create a `DRAFT` contract on `POST /api/contracts` from `applicationId`, `residualPercent`,
`kmPerYear` and an optional `startDate`, taking term, down payment, customer and vehicle from the application (read
from the customer service with the caller's identity). The contract stores the terms, rate, customer name, vehicle
snapshot, quote results and schedule; the answer is 201 with `Location` and `version`.

#### Scenario: Terms come from the application

- **WHEN** the prepare request also sends `termMonths`
- **THEN** the response is 422 naming `termMonths`

#### Scenario: Draft from an approved application

- **WHEN** a `sales` user prepares a contract for an approved application with 30 % residual and 15000 km per year
- **THEN** the response is 201 with status `DRAFT`, the application's term and down payment, the vehicle snapshot,
  the monthly payment and a schedule with one row per month

### Requirement: Only approved applications become contracts

The service SHALL answer 422 naming `applicationId` when the application does not exist, 409 when it is not
`APPROVED` or already has a contract that is not `CANCELLED`, 422 naming `residualPercent` when the application's
down payment plus the residual value would not leave anything financed, and 503 when the customer service cannot be
reached, fails or cannot find the application's customer. Nothing is stored in those cases.

#### Scenario: Application in review

- **WHEN** the application is `IN_REVIEW`
- **THEN** the response is 409 and no contract exists

#### Scenario: Second contract for one application

- **WHEN** a draft already exists for the application
- **THEN** a second prepare gives 409

#### Scenario: After a cancelled draft

- **WHEN** the only contract for the application is `CANCELLED`
- **THEN** a new draft can be prepared

#### Scenario: Parallel prepares

- **WHEN** two prepares for the same approved application arrive at the same time
- **THEN** one gets 201 and the other 409

#### Scenario: Nothing financed

- **WHEN** the application's down payment is 20000.00 on a 24000.00 car and the residual is 20 %
- **THEN** the response is 422 naming `residualPercent`

#### Scenario: No token

- **WHEN** a prepare has no token
- **THEN** the response is 401

#### Scenario: Customer service down

- **WHEN** the customer service does not answer
- **THEN** the response is 503 problem+json and nothing is stored

#### Scenario: Invalid fields first

- **WHEN** the residual is 60 % and the customer service is down
- **THEN** the response is 422 naming `residualPercent`

### Requirement: Prepare checks run in a fixed order

Preparing SHALL check in the order 401, 403, field validation (422), application lookup (422 or 503), customer
lookup (503), status (409), financing (422), so field errors never wait for the customer service.

#### Scenario: Field errors before the lookup

- **WHEN** the residual is 60 % and the application is in review
- **THEN** the response is 422 naming `residualPercent`

### Requirement: Customer snapshot

The contract SHALL copy only the customer's id and display name: "First Last" for a person, the company name for a
company.

#### Scenario: Customer names

- **WHEN** drafts are prepared for a person Olena Koval and for the company Nordlicht Logistik GmbH
- **THEN** their `customerName` is "Olena Koval" and "Nordlicht Logistik GmbH", and no email or date of birth is
  stored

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
`BUYING_OUT`, `RETURNING`, `CLOSED`, `CANCELLED`), `customerId` and `applicationId`, with `page` (from 0) and `size`
(1 to 100, default 20). Bad paging, an unknown status or a non-UUID id SHALL give 400.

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

- **WHEN** a user lists contracts with `status=SIGNED`, then with `status=CLOSED`, then with `status=BUYING_OUT`
- **THEN** only signed contracts are returned, then only closed ones, then only buying-out ones

### Requirement: Contract access by role

Reading contracts SHALL need `sales`, `credit-officer`, `accountant` or `admin`; preparing, signing, cancelling and
requesting a buyout SHALL need `sales` or `admin`. Others get 403 and missing or invalid tokens 401, before any other
check. Error bodies, logs and events SHALL NOT contain customer names or amounts.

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

#### Scenario: Only sales and admin buy out

- **WHEN** users `accountant`, `credit` and `fleet` request a buyout, and `admin` requests one in the window
- **THEN** the first three answers are 403 and the last is 202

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
`vehicleId`, `ReserveVehicle` also the contract's `startDate` and `SellVehicle` also the `buyoutDate` (ISO dates),
matching `docs/events/<Type>.json`. Commands SHALL be written to the outbox in the business transaction and sent by a
relay that retries until the broker accepts them; delivery is at least once.

#### Scenario: Event fields

- **WHEN** a `ReserveVehicle`, a `ReleaseVehicle` and a `SellVehicle` are published
- **THEN** each has exactly the fields of its catalog example and no names or amounts

#### Scenario: Start date on the reserve

- **WHEN** a draft starting 2027-01-01 is signed
- **THEN** its `ReserveVehicle` carries `startDate` "2027-01-01"

#### Scenario: Buyout date on the sale

- **WHEN** a buyout is requested on 2030-12-10 (Berlin)
- **THEN** its `SellVehicle` carries `buyoutDate` "2030-12-10" and is keyed by the vehicle id

#### Scenario: Broker unavailable

- **WHEN** the relay cannot send a command and later can
- **THEN** the command is published afterwards and its row is marked sent

#### Scenario: Rollback leaves no command

- **WHEN** a business transaction that wrote a command rolls back
- **THEN** no outbox row remains and nothing is published

### Requirement: Contract events for Billing

contract-service SHALL publish, through its outbox in the business transaction and keyed by the contract id,
`ContractSigned` (contract `SIGNED`), `ContractCancelled` (a `SIGNED` one cancelled), `ContractReturned` (`RETURNING`),
`ContractVehicleSwapped` (swap applied) and `ContractBoughtOut` (vehicle sold). Events SHALL carry only `eventId`,
`type`, `occurredAt`, `contractId`, plus `returnId` or `swapId`, matching `docs/events/<Type>.json`. Closing publishes
no contract event.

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

#### Scenario: Swap is announced

- **WHEN** a `SIGNED` contract applies a `VehicleSwapped`
- **THEN** one `ContractVehicleSwapped` keyed by the contract id with the event's `swapId` is published on
  `contract.contract-events`

#### Scenario: Buyout is announced

- **WHEN** a `BUYING_OUT` contract receives `VehicleSold`
- **THEN** one `ContractBoughtOut` keyed by the contract id is published on `contract.contract-events`

#### Scenario: No event for contracts Billing never saw

- **WHEN** a draft is cancelled, a `SIGNING` contract is cancelled, or a `SIGNING` contract is cancelled by `system`
  after `VehicleReservationRejected`
- **THEN** no `ContractSigned` and no `ContractCancelled` is published

#### Scenario: Duplicate reply

- **WHEN** the same `VehicleReserved` event is delivered twice
- **THEN** exactly one `ContractSigned` is published

#### Scenario: Event fields

- **WHEN** a `ContractSigned`, a `ContractCancelled`, a `ContractReturned`, a `ContractVehicleSwapped` and a
  `ContractBoughtOut` are published
- **THEN** each has exactly the fields of its catalog example and no names, VINs, km, dates of the buyout or amounts

#### Scenario: Rollback leaves no event

- **WHEN** the transaction that makes a contract `SIGNED` or `RETURNING`, applies a swap, or applies `VehicleSold`
  rolls back
- **THEN** no contract event row remains and nothing is published

### Requirement: Billing service reads a contract

A token with the role `billing-service` SHALL read one contract with its schedule on `GET /api/contracts/{id}` and
nothing else: listing, quoting, preparing, signing and cancelling SHALL give 403.

#### Scenario: Billing reads the schedule

- **WHEN** a token with only `billing-service` reads a signed contract
- **THEN** the response is 200 with status, customer id, customer name and the full schedule

#### Scenario: Billing cannot list or write

- **WHEN** a token with only `billing-service` lists contracts, asks for a quote, or cancels a contract
- **THEN** each response is 403

### Requirement: Vehicle returned

On `VehicleReturned` for a `SIGNED` or `BUYING_OUT` contract whose vehicle is the event's `vehicleId`,
contract-service SHALL, in one transaction, set the status `RETURNING`, clear a buyout block, store the event's
`returnId` and `returnedAt` (time of handling), and publish `ContractReturned` keyed by the contract id. For a
contract in any other status, or with another vehicle, the event SHALL change nothing and publish nothing. The
contract is the saga log; the return itself stays in Fleet.

#### Scenario: Signed contract is returned

- **WHEN** a `SIGNED` contract receives `VehicleReturned` for its vehicle
- **THEN** it is `RETURNING` with the event's `returnId`, its version grows by one, and one `ContractReturned` with
  that `returnId` is published

#### Scenario: Buying-out contract is returned

- **WHEN** a `BUYING_OUT` contract receives `VehicleReturned` for its vehicle
- **THEN** it is `RETURNING` without a `buyout` block and one `ContractReturned` is published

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
publish `ReleaseVehicle` for the contract's vehicle. For a `BUYING_OUT` contract it SHALL do the same without
publishing `ReleaseVehicle`. A `FinalInvoiceIssued` for a contract in any other status SHALL change nothing.

#### Scenario: Close on the final invoice

- **WHEN** a `RETURNING` contract receives `FinalInvoiceIssued`
- **THEN** it is `CLOSED` with `closedAt` and `finalInvoiceId`, and one `ReleaseVehicle` keyed by the vehicle id is
  published

#### Scenario: Close on the buyout invoice

- **WHEN** a `BUYING_OUT` contract receives `FinalInvoiceIssued`
- **THEN** it is `CLOSED` with `closedAt`, `finalInvoiceId` and its `buyout` block, and nothing is published

#### Scenario: Late or repeated reply

- **WHEN** a `CLOSED` contract receives `FinalInvoiceIssued` again with a new `eventId`, and a `SIGNED` contract
  receives one
- **THEN** neither changes and nothing is published

#### Scenario: Billing is down

- **WHEN** a contract is `RETURNING` or `BUYING_OUT` and no `FinalInvoiceIssued` arrives
- **THEN** it stays in that status; it cannot be cancelled and nothing times out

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

### Requirement: Vehicle swapped

On `VehicleSwapped` for a `SIGNED` or `BUYING_OUT` contract whose vehicle is the event's `vehicleId`,
contract-service SHALL, in one transaction, make the new vehicle the contract's vehicle (id, VIN, make, model), append
a swap history entry and publish `ContractVehicleSwapped`. A `BUYING_OUT` contract SHALL become `SIGNED` again
without its buyout block. Terms, `listPrice` (the leased price), payment and schedule SHALL stay unchanged.

#### Scenario: Swap applied

- **WHEN** a `SIGNED` contract with vehicle V1 receives `VehicleSwapped` from V1 to V2 with swap date 2027-05-10,
  odometer 7512 and new start km 300
- **THEN** the contract's vehicle is V2 with V2's VIN, make and model, `listPrice`, `monthlyPayment` and the schedule
  are unchanged, its `version` is one higher, the history has one entry with these values and one
  `ContractVehicleSwapped` is published

#### Scenario: Swap of a buying-out contract

- **WHEN** a `BUYING_OUT` contract with vehicle V1 receives `VehicleSwapped` from V1 to V2
- **THEN** its vehicle is V2, it is `SIGNED` without a `buyout` block, its version is one higher, and one
  `ContractVehicleSwapped` is published

#### Scenario: Stale write after a swap

- **WHEN** a user sends a cancel with the `version` read before the swap was applied
- **THEN** the answer is 409

#### Scenario: Two swaps

- **WHEN** the contract then receives `VehicleSwapped` from V2 to V3
- **THEN** the vehicle is V3 and the history has two entries, oldest first

#### Scenario: Return after a swap

- **WHEN** `VehicleSwapped` from V1 to V2 and then `VehicleReturned` for V2 arrive back to back
- **THEN** the contract is `RETURNING` with vehicle V2

### Requirement: A swap for a cancelled contract releases the replacement

When `VehicleSwapped` arrives for a `CANCELLED` contract, contract-service SHALL write `ReleaseVehicle` for the event's
new vehicle and change nothing else; no `ContractVehicleSwapped` is published. For any other mismatch (unknown
contract, a status other than `SIGNED` or `CANCELLED`, or a contract whose vehicle is not the event's `vehicleId`)
it SHALL change nothing, publish nothing and log one ERROR line with topic, partition, offset and the ids only.

#### Scenario: Cancelled before the swap arrived

- **WHEN** a contract is `CANCELLED`, however it got there, and `VehicleSwapped` from V1 to V2 arrives for it
- **THEN** one `ReleaseVehicle` for V2 keyed by V2 is published, the contract is unchanged and no
  `ContractVehicleSwapped` is published

#### Scenario: Swap of another vehicle

- **WHEN** a `SIGNED` contract with vehicle V3 receives `VehicleSwapped` from V1 to V2
- **THEN** the contract is unchanged, nothing is published and one ERROR line without payload is logged

### Requirement: Swap replies are applied once

Each `VehicleSwapped` SHALL be applied at most once by its `eventId`, and a swap id already in the history SHALL
change nothing. A `VehicleSwapped` without a UUID `newVehicleId` or `swapId`, with a `newVin` that is not 17 VIN
characters, a blank or over-60-character `newMake` or `newModel`, a `swapDate` that is not an ISO date between 1970
and 2200, or a km value that is not a whole number from 0 to 2,000,000 SHALL be skipped as malformed without logging
the payload.

#### Scenario: Same event twice

- **WHEN** the same `VehicleSwapped` is delivered twice
- **THEN** the history has one entry and one `ContractVehicleSwapped` is published

#### Scenario: Same swap, new event id

- **WHEN** a second `VehicleSwapped` with a new `eventId` and the same `swapId` arrives
- **THEN** nothing changes and nothing is published

#### Scenario: Malformed swap

- **WHEN** `VehicleSwapped` events with `newVin` "ABC", `swapDate` "10.05.2027" and `odometerKm` -1 arrive, followed
  by a valid one
- **THEN** the three are skipped, the log does not contain their payload, and the valid one is applied

### Requirement: Contract shows its swaps

The contract detail SHALL list `swaps`, oldest first, each with `swapId`, `swapDate`, `oldVehicle {id, vin}`,
`newVehicle {id, vin}`, `odometerKm` and `newStartKm`; a contract without swaps has an empty list. The list endpoint
SHALL NOT include them. The `billing-service` role SHALL see them on the detail it may read.

#### Scenario: Detail after a swap

- **WHEN** a user reads the contract of the scenario "Swap applied"
- **THEN** `swaps` has one entry with swap date 2027-05-10, old vehicle V1 with its VIN, new vehicle V2 with its VIN,
  odometer 7512 and new start km 300

### Requirement: Sign facts on a contract

A contract SHALL show `signedBy` and `signedAt` once the sign was requested. The buyout block is defined in the `vehicle-buyout` capability.

#### Scenario: Signed facts

- **WHEN** a user reads a contract whose sign was requested by `sales`
- **THEN** it shows `signedBy` "sales" and `signedAt`
