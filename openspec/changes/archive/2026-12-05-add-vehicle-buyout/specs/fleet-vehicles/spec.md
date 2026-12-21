## ADDED Requirements

### Requirement: Sell a vehicle for a buyout

On `SellVehicle` for a `LEASED` vehicle held by the command's contract with no open return, Fleet SHALL, in one
transaction, make it `SOLD`, clear its holder and lease data, store the contract and `buyoutDate` as its sale, and
publish `VehicleSold`. A car already sold to that contract SHALL get `VehicleSold` again. Otherwise nothing changes
and Fleet publishes `VehicleSaleRejected`: `NOT_FOUND`, `RETURNED` (open return) or `NOT_HELD`. No inspection is made.

#### Scenario: Leased car is sold

- **WHEN** `SellVehicle` for contract C and its `LEASED` vehicle arrives with `buyoutDate` 2030-12-10
- **THEN** the vehicle is `SOLD` with no holder, lease start, lease km or lease list price, its mileage unchanged, its
  version one higher, its sale names contract C and 2030-12-10, and one `VehicleSold` keyed by C is published

#### Scenario: Open return

- **WHEN** `SellVehicle` arrives for a vehicle held by the contract with a `RECORDED` return
- **THEN** it stays `LEASED` with its return and `VehicleSaleRejected` with reason `RETURNED` is published

#### Scenario: Swapped-out car

- **WHEN** `SellVehicle` of contract C arrives for a car C swapped out (now `IN_STOCK` or `IN_SERVICE`)
- **THEN** it is unchanged and `VehicleSaleRejected` with reason `NOT_HELD` is published

#### Scenario: Another lease or unknown car

- **WHEN** `SellVehicle` of contract C arrives for a car leased to contract D, and for an unknown vehicle id
- **THEN** nothing changes and the answers are `VehicleSaleRejected` `NOT_HELD` and `NOT_FOUND`

#### Scenario: Sold again for the same contract

- **WHEN** a second `SellVehicle` with a new `eventId` for the same contract and car arrives after the sale
- **THEN** the vehicle is unchanged and `VehicleSold` is published again

#### Scenario: Sale races a return

- **WHEN** a return of the car and its sale are recorded at the same time
- **THEN** either the return gets 201 and the sale is rejected `RETURNED`, or the car is `SOLD` and the return gets 409

#### Scenario: Sale races a swap

- **WHEN** a swap of the car and its sale run at the same time
- **THEN** either the swap gets 201 and the sale is rejected `NOT_HELD`, or the car is `SOLD`, the swap gets 409 and
  the replacement stays `IN_STOCK`

### Requirement: A sold vehicle shows its sale

A vehicle sold through a buyout SHALL show `soldOn` (the buyout date) on `GET /api/fleet/vehicles/{id}` and in the
list. A vehicle set to `SOLD` through the status API has no `soldOn`. A sold vehicle takes no status change, mileage
reading, return or swap (409).

#### Scenario: Sale on the detail

- **WHEN** a fleet manager reads the vehicle sold on 2030-12-10
- **THEN** the response has status `SOLD` and `soldOn` 2030-12-10, and no holder

#### Scenario: Nothing moves a sold car

- **WHEN** a fleet manager changes the status of that vehicle, records its mileage, a return or a swap
- **THEN** every answer is 409

## MODIFIED Requirements

### Requirement: Fleet events and outbox

Every event Fleet publishes SHALL carry only `eventId`, `type`, `occurredAt`, `contractId`, `vehicleId` and the
fields of its type (`reason`, `returnId`, or the swap fields), matching `docs/events/<Type>.json`, and never an
amount, damage text or a person's name. Events SHALL be written to the outbox in the business transaction and sent
by a relay that retries until the broker accepts them; delivery is at least once.

#### Scenario: Event fields

- **WHEN** a `VehicleReserved`, a `VehicleReservationRejected`, a `VehicleReturned`, a `VehicleSwapped`, a
  `VehicleSold` and a `VehicleSaleRejected` are published
- **THEN** each has exactly the fields of its catalog example; none has names or amounts, and only `VehicleSwapped`
  has km

#### Scenario: Broker unavailable

- **WHEN** the relay cannot send a reply and later can
- **THEN** the reply is published afterwards and its row is marked sent

#### Scenario: Rollback leaves no reply

- **WHEN** a reserve or sale transaction that wrote a reply rolls back
- **THEN** no outbox row remains, the vehicle is unchanged and nothing is published

### Requirement: Duplicate commands

Fleet SHALL apply each command at most once, by its `eventId`. A command that loses a concurrent write SHALL be
retried on fresh state. Malformed messages (unknown `type`, a missing or non-UUID `eventId`, `contractId` or
`vehicleId`, a `startDate` that is present but not an ISO date, or a `SellVehicle` without an ISO `buyoutDate`) are
skipped without logging their payload.

#### Scenario: Same command twice

- **WHEN** the same `ReserveVehicle` event is delivered twice, and the same `SellVehicle` event is delivered twice
- **THEN** each vehicle changes once and one reply per command is published

#### Scenario: Same release twice

- **WHEN** the same `ReleaseVehicle` after a return is delivered twice
- **THEN** the vehicle is `IN_STOCK` after a return without damages, or `IN_SERVICE` after a damaged one, and the
  return `COMPLETED` once, with one `completedAt`

#### Scenario: Malformed message

- **WHEN** messages with an unknown `type`, with a missing `vehicleId`, with `startDate` "01.01.2027" and a
  `SellVehicle` without `buyoutDate` arrive on the command topic, followed by a valid command
- **THEN** all four are skipped, the captured log does not contain their payload text, and the valid command is
  handled
