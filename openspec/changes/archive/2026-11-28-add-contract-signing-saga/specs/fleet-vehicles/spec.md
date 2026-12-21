## ADDED Requirements

### Requirement: Reserve a vehicle for a contract

On a `ReserveVehicle` command Fleet SHALL move an `IN_STOCK` vehicle to `LEASED`, record the contract as its holder,
and reply `VehicleReserved`. A vehicle already `LEASED` for the same contract SHALL be answered `VehicleReserved`
again. Any other vehicle SHALL be answered `VehicleReservationRejected` with `NOT_IN_STOCK`, an unknown one with
`NOT_FOUND`. The reply goes through the outbox in the same transaction. The vehicle response SHALL show the holder as
`contractId` (null when none).

#### Scenario: Reserve an in-stock vehicle

- **WHEN** `ReserveVehicle` arrives for an `IN_STOCK` vehicle
- **THEN** `GET /api/fleet/vehicles/{id}` shows `LEASED` with the command's `contractId`, and `VehicleReserved` keyed
  by the contract id is published

#### Scenario: Same contract reserves again

- **WHEN** a second `ReserveVehicle` with a new `eventId` arrives from the contract that already holds the vehicle
- **THEN** the vehicle is unchanged and `VehicleReserved` is published again

#### Scenario: Vehicle not in stock

- **WHEN** `ReserveVehicle` arrives for a vehicle that is `LEASED` for another contract, `IN_SERVICE` or `SOLD`
- **THEN** the vehicle is unchanged and `VehicleReservationRejected` with reason `NOT_IN_STOCK` is published

#### Scenario: Unknown vehicle

- **WHEN** `ReserveVehicle` names a vehicle that does not exist
- **THEN** `VehicleReservationRejected` with reason `NOT_FOUND` is published

#### Scenario: Two contracts want the same vehicle

- **WHEN** two contracts send `ReserveVehicle` for the same `IN_STOCK` vehicle
- **THEN** exactly one gets `VehicleReserved` and the other `VehicleReservationRejected`

#### Scenario: Moved to service before the reserve

- **WHEN** a fleet manager moves an `IN_STOCK` vehicle to `IN_SERVICE` and then `ReserveVehicle` for it is handled
- **THEN** `VehicleReservationRejected` with reason `NOT_IN_STOCK` is published and the vehicle stays `IN_SERVICE`

#### Scenario: Manual move after the reserve

- **WHEN** a vehicle was reserved and a fleet manager then moves it with the version read before the reserve
- **THEN** the move gets 409 and the vehicle stays `LEASED` with its holder

### Requirement: Release a vehicle

On a `ReleaseVehicle` command Fleet SHALL move a `LEASED` vehicle back to `IN_STOCK` and clear its holder only when
the command's contract is the holder; otherwise the vehicle SHALL stay unchanged. No reply is sent.

#### Scenario: Release by the holder

- **WHEN** `ReleaseVehicle` arrives from the contract that holds a `LEASED` vehicle
- **THEN** the vehicle is `IN_STOCK` with `contractId` null

#### Scenario: Release by another contract

- **WHEN** `ReleaseVehicle` arrives from a contract that does not hold the vehicle
- **THEN** the vehicle is unchanged

### Requirement: Duplicate commands

Fleet SHALL apply each command at most once, by its `eventId`. A command that loses a concurrent write SHALL be
retried on fresh state. Malformed messages (unknown `type`, or a missing or non-UUID `eventId`, `contractId` or
`vehicleId`) are skipped without logging their payload.

#### Scenario: Same command twice

- **WHEN** the same `ReserveVehicle` event is delivered twice
- **THEN** the vehicle changes once and one reply is published

#### Scenario: Malformed message

- **WHEN** messages with an unknown `type` and with a missing `vehicleId` arrive on the command topic, followed by a
  valid command
- **THEN** both are skipped, the captured log does not contain their payload text, and the valid command is handled

### Requirement: Fleet events and outbox

Every reply Fleet publishes SHALL carry only `eventId`, `type`, `occurredAt`, `contractId`, `vehicleId` and, for a
rejection, `reason`, matching `docs/events/<Type>.json`. Replies SHALL be written to the outbox in the business
transaction and sent by a relay that retries until the broker accepts them; delivery is at least once.

#### Scenario: Event fields

- **WHEN** a `VehicleReserved` and a `VehicleReservationRejected` are published
- **THEN** each has exactly the fields of its catalog example and no names or amounts

#### Scenario: Broker unavailable

- **WHEN** the relay cannot send a reply and later can
- **THEN** the reply is published afterwards and its row is marked sent

#### Scenario: Rollback leaves no reply

- **WHEN** a reserve transaction that wrote a reply rolls back
- **THEN** no outbox row remains and nothing is published
