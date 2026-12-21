## ADDED Requirements

### Requirement: Contract events for Billing

contract-service SHALL publish `ContractSigned` in the transaction that makes a contract `SIGNED`, and
`ContractCancelled` in the transaction that cancels a `SIGNED` contract, through its outbox, keyed by the contract id.
Each event SHALL carry only `eventId`, `type`, `occurredAt` and `contractId`, matching `docs/events/<Type>.json`.

#### Scenario: Signed contract is announced

- **WHEN** a `SIGNING` contract receives `VehicleReserved`
- **THEN** it is `SIGNED` and one `ContractSigned` keyed by the contract id is published

#### Scenario: Cancel of a signed contract is announced

- **WHEN** user `sales` cancels a `SIGNED` contract before its start date
- **THEN** a `ContractCancelled` keyed by the contract id and a `ReleaseVehicle` are published

#### Scenario: No event for contracts Billing never saw

- **WHEN** a draft is cancelled, a `SIGNING` contract is cancelled, or a `SIGNING` contract is cancelled by `system`
  after `VehicleReservationRejected`
- **THEN** no `ContractSigned` and no `ContractCancelled` is published

#### Scenario: Duplicate reply

- **WHEN** the same `VehicleReserved` event is delivered twice
- **THEN** exactly one `ContractSigned` is published

#### Scenario: Event fields

- **WHEN** a `ContractSigned` and a `ContractCancelled` are published
- **THEN** each has exactly the fields of its catalog example and no names or amounts

#### Scenario: Rollback leaves no event

- **WHEN** the transaction that makes a contract `SIGNED` rolls back
- **THEN** no `ContractSigned` row remains and nothing is published

### Requirement: Billing service reads a contract

A token with the role `billing-service` SHALL read one contract with its schedule on `GET /api/contracts/{id}` and
nothing else: listing, quoting, preparing, signing and cancelling SHALL give 403.

#### Scenario: Billing reads the schedule

- **WHEN** a token with only `billing-service` reads a signed contract
- **THEN** the response is 200 with status, customer id, customer name and the full schedule

#### Scenario: Billing cannot list or write

- **WHEN** a token with only `billing-service` lists contracts, asks for a quote, or cancels a contract
- **THEN** each response is 403
