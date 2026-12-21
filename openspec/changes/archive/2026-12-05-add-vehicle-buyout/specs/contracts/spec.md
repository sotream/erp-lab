## ADDED Requirements

### Requirement: Sign facts on a contract

A contract SHALL show `signedBy` and `signedAt` once the sign was requested. The buyout block is defined in the `vehicle-buyout` capability.

#### Scenario: Signed facts

- **WHEN** a user reads a contract whose sign was requested by `sales`
- **THEN** it shows `signedBy` "sales" and `signedAt`

## MODIFIED Requirements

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
