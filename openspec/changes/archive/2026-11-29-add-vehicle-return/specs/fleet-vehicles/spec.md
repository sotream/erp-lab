## ADDED Requirements

### Requirement: Reserve records the lease start

When Fleet reserves an `IN_STOCK` vehicle it SHALL also record the command's `startDate` as the lease start date and
the vehicle's current mileage as the handover mileage. A command without `startDate` SHALL reserve with an unknown
lease start. A repeated reserve by the holder SHALL keep both values. The vehicle response SHALL show `leaseStartDate`
(null when not leased or unknown).

#### Scenario: Lease start and handover mileage

- **WHEN** `ReserveVehicle` with `startDate` 2027-01-01 arrives for an `IN_STOCK` vehicle with mileage 12
- **THEN** the vehicle shows `leaseStartDate` 2027-01-01, and a later return of it has start km 12

#### Scenario: Command without a start date

- **WHEN** `ReserveVehicle` without `startDate` arrives for an `IN_STOCK` vehicle
- **THEN** it is `LEASED` with `leaseStartDate` null and `VehicleReserved` is published

#### Scenario: Lease from before this change

- **WHEN** a vehicle was `LEASED` with mileage 4200 when this change was deployed
- **THEN** it shows `leaseStartDate` null, its handover mileage is 4200, and a return of it is accepted on any date,
  also before its contract's start date

#### Scenario: Km between reserve and start count as driven

- **WHEN** a vehicle is reserved with mileage 12 for a lease starting a month later, a reading of 60 is recorded before
  the start, and the vehicle is returned at 1060
- **THEN** the return's start km is 12 and km driven is 1048

#### Scenario: Repeated reserve keeps the handover

- **WHEN** the holder's mileage was raised to 500 and a second `ReserveVehicle` from the holder arrives
- **THEN** the lease start is unchanged and a later return still has start km 12

## MODIFIED Requirements

### Requirement: Fleet access by role
Reading vehicles (list, lookup) SHALL require any of the five erp-lab roles. Registering a vehicle, changing its
status, recording mileage and recording a return SHALL require `fleet-manager` or `admin`; other roles SHALL get 403
and nothing changes. Authorization SHALL be checked after authentication (401) and before request validation (400).
The service role `billing-service` SHALL get 403 on every vehicle path; it may only read a return.

#### Scenario: Sales reads, cannot write
- **WHEN** a `sales` user lists vehicles and then registers one
- **THEN** the list is 200 and the registration is 403 with no vehicle created

#### Scenario: Fleet manager writes
- **WHEN** a `fleet-manager` user registers a vehicle and sends it to service
- **THEN** both calls succeed

#### Scenario: Admin writes
- **WHEN** an `admin` user records mileage
- **THEN** the call succeeds

#### Scenario: Forbidden before invalid
- **WHEN** an `accountant` user posts an invalid registration
- **THEN** the response is 403, not 400

#### Scenario: Service role cannot read vehicles
- **WHEN** a token with only `billing-service` lists vehicles
- **THEN** the response is 403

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

On a `ReleaseVehicle` command Fleet SHALL move a `LEASED` vehicle back to `IN_STOCK`, clear its holder, its lease
start and its handover mileage, and mark an open return of that lease `COMPLETED` with `completedAt`, only when the
command's contract is the holder; otherwise the vehicle SHALL stay unchanged. The mileage SHALL stay as recorded.
No reply is sent.

#### Scenario: Release by the holder

- **WHEN** `ReleaseVehicle` arrives from the contract that holds a `LEASED` vehicle
- **THEN** the vehicle is `IN_STOCK` with `contractId` and `leaseStartDate` null

#### Scenario: Release after a return

- **WHEN** `ReleaseVehicle` arrives from the holder of a vehicle with an open return that read 11262 km
- **THEN** the vehicle is `IN_STOCK` with mileage 11262, `returnId` null, and the return is `COMPLETED`

#### Scenario: Release by another contract

- **WHEN** `ReleaseVehicle` arrives from a contract that does not hold the vehicle
- **THEN** the vehicle and its open return are unchanged

#### Scenario: Leased again after a return

- **WHEN** a vehicle released after a return is reserved by a new contract and returned again
- **THEN** the second return is accepted and has the mileage at the second handover as its start km

### Requirement: Duplicate commands

Fleet SHALL apply each command at most once, by its `eventId`. A command that loses a concurrent write SHALL be
retried on fresh state. Malformed messages (unknown `type`, a missing or non-UUID `eventId`, `contractId` or
`vehicleId`, or a `startDate` that is present but not an ISO date) are skipped without logging their payload.

#### Scenario: Same command twice

- **WHEN** the same `ReserveVehicle` event is delivered twice
- **THEN** the vehicle changes once and one reply is published

#### Scenario: Same release twice

- **WHEN** the same `ReleaseVehicle` after a return is delivered twice
- **THEN** the vehicle is `IN_STOCK` and the return `COMPLETED` once, with one `completedAt`

#### Scenario: Malformed message

- **WHEN** messages with an unknown `type`, with a missing `vehicleId` and with `startDate` "01.01.2027" arrive on the
  command topic, followed by a valid command
- **THEN** all three are skipped, the captured log does not contain their payload text, and the valid command is
  handled

### Requirement: Fleet events and outbox

Every event Fleet publishes SHALL carry only `eventId`, `type`, `occurredAt`, `contractId`, `vehicleId` and, for a
rejection, `reason`, and for a return, `returnId`, matching `docs/events/<Type>.json`. Events SHALL be written to the
outbox in the business transaction and sent by a relay that retries until the broker accepts them; delivery is at
least once.

#### Scenario: Event fields

- **WHEN** a `VehicleReserved`, a `VehicleReservationRejected` and a `VehicleReturned` are published
- **THEN** each has exactly the fields of its catalog example and no names, km or amounts

#### Scenario: Broker unavailable

- **WHEN** the relay cannot send a reply and later can
- **THEN** the reply is published afterwards and its row is marked sent

#### Scenario: Rollback leaves no reply

- **WHEN** a reserve transaction that wrote a reply rolls back
- **THEN** no outbox row remains and nothing is published
