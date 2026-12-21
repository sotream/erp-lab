## ADDED Requirements

### Requirement: A swapped-out vehicle is not reserved again by its lease

A `ReserveVehicle` whose contract swapped the named vehicle out, and does not hold it now, SHALL be answered
`VehicleReservationRejected` with `NOT_IN_STOCK` and SHALL leave the vehicle unchanged, also when it is `IN_STOCK`. A late or repeated reserve of a
lease can therefore never take back its old vehicle.

#### Scenario: Late reserve after a swap

- **WHEN** contract C swapped V1 for V2, V1 is `IN_STOCK`, and a `ReserveVehicle` from C for V1 with a new `eventId`
  arrives
- **THEN** V1 stays `IN_STOCK` with no holder and `VehicleReservationRejected` with reason `NOT_IN_STOCK` is published

#### Scenario: Swapped back to the first vehicle

- **WHEN** contract C swapped V1 for V2 and later V2 back for V1, so C holds V1 again, and a repeated `ReserveVehicle`
  from C for V1 arrives
- **THEN** it is answered `VehicleReserved` like any repeated reserve by the holder, and V1 is unchanged

#### Scenario: Another contract may lease the old vehicle

- **WHEN** after that swap contract D sends `ReserveVehicle` for V1
- **THEN** V1 is `LEASED` for D and `VehicleReserved` is published

### Requirement: List vehicles by price

`GET /api/fleet/vehicles` SHALL accept optional `minListPrice` and `maxListPrice`, plain decimals from 0 with at most
2 decimals, and return only vehicles whose `listPrice` lies between them, both included, together with the `status`
filter and paging. A malformed value or a minimum above the maximum SHALL get 400.

#### Scenario: In stock within a band

- **WHEN** in-stock vehicles cost 21600.00, 26400.00, 21599.99 and 26400.01 and a client gets
  `?status=IN_STOCK&minListPrice=21600.00&maxListPrice=26400.00`
- **THEN** `items` holds the first two and `total` is 2

#### Scenario: Only one bound

- **WHEN** a client gets `?maxListPrice=21600.00`
- **THEN** only vehicles costing at most 21600.00 are returned

#### Scenario: Invalid price filter

- **WHEN** a client gets `?minListPrice=abc`, `?minListPrice=-1`, `?maxListPrice=1e3`, `?minListPrice=10.005` or
  `?minListPrice=200&maxListPrice=100`
- **THEN** each response is 400

## MODIFIED Requirements

### Requirement: Duplicate commands

Fleet SHALL apply each command at most once, by its `eventId`. A command that loses a concurrent write SHALL be
retried on fresh state. Malformed messages (unknown `type`, a missing or non-UUID `eventId`, `contractId` or
`vehicleId`, or a `startDate` that is present but not an ISO date) are skipped without logging their payload.

#### Scenario: Same command twice

- **WHEN** the same `ReserveVehicle` event is delivered twice
- **THEN** the vehicle changes once and one reply is published

#### Scenario: Same release twice

- **WHEN** the same `ReleaseVehicle` after a return is delivered twice
- **THEN** the vehicle is `IN_STOCK` after a return without damages, or `IN_SERVICE` after a damaged one, and the
  return `COMPLETED` once, with one `completedAt`

#### Scenario: Malformed message

- **WHEN** messages with an unknown `type`, with a missing `vehicleId` and with `startDate` "01.01.2027" arrive on the
  command topic, followed by a valid command
- **THEN** all three are skipped, the captured log does not contain their payload text, and the valid command is
  handled


### Requirement: Reserve records the lease start

When Fleet reserves an `IN_STOCK` vehicle it SHALL also record the command's `startDate` as the lease start date, the
current mileage as the handover mileage and 0 carried km. Without `startDate` the lease start is unknown. A repeated
reserve by the holder SHALL keep all three. The vehicle response SHALL show `leaseStartDate` (null when not leased or
unknown).

#### Scenario: Lease start and handover mileage

- **WHEN** `ReserveVehicle` with `startDate` 2027-01-01 arrives for an `IN_STOCK` vehicle with mileage 12
- **THEN** the vehicle shows `leaseStartDate` 2027-01-01, and a later return of it has start km 12 and `priorKm` 0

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

#### Scenario: Leased again after a swap

- **WHEN** a vehicle that carried 7500 km as a replacement is released and later reserved by a new contract
- **THEN** a return in the new lease has `priorKm` 0

### Requirement: Release a vehicle

On a `ReleaseVehicle` from the holder Fleet SHALL clear the vehicle's holder, lease start, handover mileage and
carried km, mark an open return of that lease `COMPLETED` with `completedAt`, and move the vehicle to `IN_SERVICE`
when that return recorded at least one damage, otherwise to `IN_STOCK` (the swap's rule for the old vehicle). A
release from another contract SHALL change nothing. The mileage stays as recorded. No reply is sent.

#### Scenario: Release by the holder

- **WHEN** `ReleaseVehicle` arrives from the contract that holds a `LEASED` vehicle
- **THEN** the vehicle is `IN_STOCK` with `contractId` and `leaseStartDate` null

#### Scenario: Release after a return

- **WHEN** `ReleaseVehicle` arrives from the holder of a vehicle with an open return that read 11262 km and recorded
  two damages
- **THEN** the vehicle is `IN_SERVICE` with mileage 11262, no holder, `returnId` null, and the return is `COMPLETED`

#### Scenario: Release after a return without damages

- **WHEN** `ReleaseVehicle` arrives from the holder of a vehicle with an open return without damage lines
- **THEN** the vehicle is `IN_STOCK` with no holder and the return is `COMPLETED`

#### Scenario: Back in stock after the workshop

- **WHEN** a vehicle released to `IN_SERVICE` after a damaged return is moved to `IN_STOCK` with its current version
- **THEN** the answer is 200, the vehicle is `IN_STOCK` and it can be reserved again

#### Scenario: Release of a replacement

- **WHEN** `ReleaseVehicle` arrives from the holder of a replacement that carries 7500 km
- **THEN** the vehicle is `IN_STOCK` and no longer carries km

#### Scenario: Release by another contract

- **WHEN** `ReleaseVehicle` arrives from a contract that does not hold the vehicle
- **THEN** the vehicle and its open return are unchanged

#### Scenario: Release of a swapped-out vehicle

- **WHEN** a contract swapped V1 for V2 and a late `ReleaseVehicle` from that contract for V1 arrives
- **THEN** V1 is unchanged and V2 stays `LEASED`

#### Scenario: Leased again after a return

- **WHEN** a vehicle released after a return without damages is reserved by a new contract and returned again
- **THEN** the second return is accepted and has the mileage at the second handover as its start km


### Requirement: Fleet access by role
Reading vehicles (list, lookup) SHALL require any of the five erp-lab roles. Registering a vehicle, changing its
status, recording mileage, recording a return and recording a swap SHALL require `fleet-manager` or `admin`; other
roles SHALL get 403 and nothing changes. Authorization SHALL be checked after authentication (401) and before request
validation (400). The service role `billing-service` SHALL get 403 on every vehicle path; it may only read a return
or a swap.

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

### Requirement: Fleet events and outbox

Every event Fleet publishes SHALL carry only `eventId`, `type`, `occurredAt`, `contractId`, `vehicleId` and the
fields of its type (`reason`, `returnId`, or the swap fields), matching `docs/events/<Type>.json`, and never an
amount, damage text or a person's name. Events SHALL be written to the outbox in the business transaction and sent
by a relay that retries until the broker accepts them; delivery is at least once.

#### Scenario: Event fields

- **WHEN** a `VehicleReserved`, a `VehicleReservationRejected`, a `VehicleReturned` and a `VehicleSwapped` are
  published
- **THEN** each has exactly the fields of its catalog example; none has names or amounts, and only `VehicleSwapped`
  has km

#### Scenario: Broker unavailable

- **WHEN** the relay cannot send a reply and later can
- **THEN** the reply is published afterwards and its row is marked sent

#### Scenario: Rollback leaves no reply

- **WHEN** a reserve transaction that wrote a reply rolls back
- **THEN** no outbox row remains and nothing is published
