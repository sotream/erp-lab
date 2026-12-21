## ADDED Requirements

### Requirement: Vehicle swapped

On `VehicleSwapped` for a `SIGNED` contract whose vehicle is the event's `vehicleId`, contract-service SHALL, in one
transaction, make the new vehicle the contract's vehicle (id, VIN, make, model), append a swap history entry and
publish `ContractVehicleSwapped`. Status, terms, `listPrice` (the price the lease was calculated on), payment and
schedule SHALL stay unchanged.

#### Scenario: Swap applied

- **WHEN** a `SIGNED` contract with vehicle V1 receives `VehicleSwapped` from V1 to V2 with swap date 2027-05-10,
  odometer 7512 and new start km 300
- **THEN** the contract's vehicle is V2 with V2's VIN, make and model, `listPrice`, `monthlyPayment` and the schedule
  are unchanged, its `version` is one higher, the history has one entry with these values and one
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

## MODIFIED Requirements

### Requirement: Contract events for Billing

contract-service SHALL publish, through its outbox and keyed by the contract id, `ContractSigned` when a contract
becomes `SIGNED`, `ContractCancelled` when a `SIGNED` contract is cancelled, `ContractReturned` when it becomes
`RETURNING` and `ContractVehicleSwapped` when it applies a swap, each in that transaction. Events SHALL carry only
`eventId`, `type`, `occurredAt`, `contractId`, plus `returnId` or `swapId`, matching `docs/events/<Type>.json`.
Closing publishes no contract event.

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

#### Scenario: No event for contracts Billing never saw

- **WHEN** a draft is cancelled, a `SIGNING` contract is cancelled, or a `SIGNING` contract is cancelled by `system`
  after `VehicleReservationRejected`
- **THEN** no `ContractSigned` and no `ContractCancelled` is published

#### Scenario: Duplicate reply

- **WHEN** the same `VehicleReserved` event is delivered twice
- **THEN** exactly one `ContractSigned` is published

#### Scenario: Event fields

- **WHEN** a `ContractSigned`, a `ContractCancelled`, a `ContractReturned` and a `ContractVehicleSwapped` are
  published
- **THEN** each has exactly the fields of its catalog example and no names, VINs, km or amounts

#### Scenario: Rollback leaves no event

- **WHEN** the transaction that makes a contract `SIGNED` or `RETURNING`, or applies a swap, rolls back
- **THEN** no contract event row remains and nothing is published
