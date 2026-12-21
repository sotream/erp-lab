## Context

- Fleet holds both cars of a swap in one database. A `LEASED` vehicle has a holder (`contract_id`), `lease_start_date`
  and `lease_start_km` (`V3`, `V4`); the API can never move a car into or out of `LEASED`. The return
  (`VehicleReturns.record`) bumps the version in SQL (`update ... where version = ?`), stores `vehicle_return` with
  damage lines and writes `VehicleReturned` through `Outbox.reply`. The car stays `LEASED` until the close, and
  `ReleaseVehicle` always puts it back `IN_STOCK`. Fleet's only price is `vehicle.list_price` (`numeric(19,2)`).
- contract-service orchestrates the return (ADR 0012): `VehicleEventListener` → `ReplyEventHandler` (dedupe) →
  `ContractReplies`. The contract keeps a snapshot of the vehicle taken at prepare from customer-service: `vehicle_id`,
  `vin`, `make`, `model`, `list_price`. The pricing (`monthly_payment`, schedule) was computed from that `list_price`.
- billing-service reads the contract and the return with its service token (`ContractClient`, `FleetClient`,
  `UpstreamReader`), stores one `FINAL` invoice per contract (`FinalCharge` for months, allowance and excess) and has
  an outbox. Invoice kinds are `INSTALLMENT` and `FINAL`; `invoice_final_shape_check` says `FINAL` exactly when the
  installment numbers are null.
- Kafka has SASL and per-service ACLs (ADR 0015). `fleet.vehicle-events` is written only by `fleet`,
  `contract.contract-events` only by `contract`. Event payloads are ids only (ADR 0008, ADR 0012).
- Latest migrations: fleet V5, contract V5, billing V8.

## Goals / Non-Goals

**Goals:** one synchronous, atomic swap in Fleet with a 409 for every state conflict; the contract follows within
seconds; old-car charges computed by Billing with the return formula and never double counted by a later swap or the
final invoice; survives duplicates, reordering inside a key and any service being down; no new Keycloak client, topic
or ACL.

**Non-Goals:** swap before the lease start, a swap requested in Contracts, overdue or credit checks, a new price or
schedule, undoing a swap, a Fleet swap-history screen, a timeout or dead-letter topic for a skipped swap event.

## Decisions

### D1. Saga shape: Fleet swaps atomically, contract-service orchestrates the rest

```mermaid
sequenceDiagram
    actor FM as Fleet manager (fleet remote)
    participant F as fleet-service
    participant K as Kafka
    participant C as contract-service
    participant B as billing-service
    FM->>F: POST /api/fleet/vehicles/{id}/swap {version, replacementVehicleId, odometerKm, damages}
    F->>F: checks; old car out (IN_SERVICE or IN_STOCK), replacement LEASED, swap stored, outbox VehicleSwapped (one tx)
    F-->>FM: 201 swap
    F->>K: fleet.vehicle-events VehicleSwapped (key contractId)
    K->>C: VehicleSwapped
    C->>C: SIGNED: vehicle and history updated, outbox ContractVehicleSwapped
    C->>K: contract.contract-events ContractVehicleSwapped {contractId, swapId}
    K->>B: ContractVehicleSwapped
    B->>C: GET /api/contracts/{id} (service token)
    B->>F: GET /api/fleet/swaps/{swapId} (service token)
    B->>B: SWAP invoice when amount > 0 (one tx with the dedupe row)
```

- Both cars live in Fleet, so the "release old, lease new" step is one local transaction: there is no window where
  the contract holds two cars or none. This is the owner's "atomically".
- contract-service stays the orchestrator (ADR 0009, ADR 0012): it turns Fleet's fact into Billing's work. Fleet and
  Billing never consume each other's events.
- Billing sends no reply: the contract does not wait for the swap invoice, and nothing closes.
- Alternative rejected: the swap started in contract-service with `ReserveVehicle` for the new car and
  `ReleaseVehicle` for the old one. Two commands, a window with two cars held, compensation when the reserve is
  rejected, and the fleet manager has no access to Contracts.
- Alternative rejected: choreography (Billing listens to Fleet). Same reason as ADR 0012 D1.

### D2. "Active contract" is decided in Fleet, as for the return

- Fleet accepts a swap only when the current car is `LEASED`, has no open return, and today (Berlin) is on or after
  its `lease_start_date` (a legacy lease with a null start is accepted, like a return). ADR 0012's argument holds: a
  `SIGNED` contract can be cancelled only before its start, the return requires the open-return check, and Fleet's
  events for one contract are ordered by key, so these checks mean the contract is `SIGNED`.
- The one race left: a contract cancelled before its start whose `ReleaseVehicle` is still unconsumed on the start
  day. The swap then succeeds in Fleet, and contract-service sees `VehicleSwapped` for a `CANCELLED` contract. For any
  `CANCELLED` contract, whatever cancelled it (user or `system`), it writes `ReleaseVehicle` for the replacement (key replacement id), exactly the compensation `reserved()` already does
  for a late `VehicleReserved`. The pending release for the old car finds a different holder (none) and is a no-op.
  No `ContractVehicleSwapped` is sent, so the old car's inspection is not billed (a contract cancelled before its
  start was never driven by the customer). A late `ReserveVehicle` of the same contract can no longer take the old
  car back: reserve rejects (`NOT_IN_STOCK`) a vehicle that the command's contract swapped out (a `vehicle_swap` row
  with that `contract_id` and `old_vehicle_id`), even when it is `IN_STOCK`.
- Any other mismatch (unknown contract, contract not `SIGNED` and not `CANCELLED`, or the contract's vehicle is not
  the event's old vehicle) is unreachable with ordered events; contract-service changes nothing and logs one ERROR
  with ids only, as a stuck swap. Documented in `docs/modules/contracts.md`.

### D3. The price band

- Price = `vehicle.list_price`, the only price Fleet has. Rule: `|new − old| × 10 ≤ old`, computed with `BigDecimal`
  and no rounding, inclusive. For 24000.00: 21600.00 to 26400.00 accepted, 21599.99 and 26400.01 rejected (422 on
  `replacementVehicleId`, detail names the band; list prices are not secret, every Fleet reader sees them).
- Prices have cents, so the band shown and used for the list filter is the effective cent band: lower =
  `old × 0.9` rounded up (`CEILING`) to cents, upper = `old × 1.1` rounded down (`FLOOR`). For 24000.05 that is
  21600.05 to 26400.05, exactly the prices the exact rule accepts. The remote computes it in integer cents in
  `vehicle-rules.ts` (`lower = ceil(cents × 9 / 10)`, `upper = floor(cents × 11 / 10)` with `BigInt`), never with
  floats.
- The picker reads `GET /api/fleet/vehicles?status=IN_STOCK&minListPrice=…&maxListPrice=…` (new optional filters,
  inclusive, plain decimals, 400 when malformed or min > max) and loads every page of 100, so no ceiling applies.
- "Current vehicle" is literal (owner decision): after a swap the band follows the new car, so a chain of swaps can
  drift more than 10 % from the car the lease was priced on. Accepted and documented; storing the leased price on the
  vehicle would be the fix if it matters.
- The contract keeps `list_price` as the price the lease was calculated on; only `vehicle_id`, `vin`, `make` and
  `model` change. The contracts UI labels it accordingly.

### D4. Fleet data and API (V6)

```sql
alter table vehicle add column lease_prior_km integer;
update vehicle set lease_prior_km = 0 where status = 'LEASED';
alter table vehicle add constraint vehicle_lease_prior_km_check
  check ((status = 'LEASED') = (lease_prior_km is not null) and coalesce(lease_prior_km, 0) >= 0);
alter table vehicle_return add column prior_km integer not null default 0
  constraint vehicle_return_prior_km_check check (prior_km >= 0);
create table vehicle_swap (
  id uuid primary key, contract_id uuid not null,
  old_vehicle_id uuid not null references vehicle (id), new_vehicle_id uuid not null references vehicle (id),
  swap_date date not null, start_km integer not null, odometer_km integer not null, prior_km integer not null,
  new_start_km integer not null, damages_total numeric(19,2) not null, old_vehicle_status varchar(16) not null,
  recorded_by varchar(255) not null, recorded_at timestamptz not null,
  constraint vehicle_swap_km_check check (odometer_km >= start_km and start_km >= 0 and prior_km >= 0
    and new_start_km >= 0 and prior_km + odometer_km - start_km <= 2000000),
  constraint vehicle_swap_damages_total_check check (damages_total is not null and damages_total >= 0
    and damages_total <= 200000),
  constraint vehicle_swap_vehicles_check check (old_vehicle_id <> new_vehicle_id),
  constraint vehicle_swap_old_status_check check (old_vehicle_status in ('IN_STOCK', 'IN_SERVICE')));
create index vehicle_swap_contract_idx on vehicle_swap (contract_id, recorded_at);
create table vehicle_swap_damage (
  swap_id uuid not null references vehicle_swap (id), position integer not null,
  description varchar(200) not null, amount numeric(19,2) not null,
  constraint vehicle_swap_damage_amount_check check (amount > 0 and amount <= 20000),
  primary key (swap_id, position));
```

- `GET /api/fleet/vehicles` gains `minListPrice` and `maxListPrice` (`BigDecimal` query params, checked like the
  damage amounts: plain decimal, scale ≤ 2, ≥ 0, min ≤ max) added to the existing query; no new index (the fleet is
  small, the status index narrows first).
- `POST /api/fleet/vehicles/{id}/swap`, `SwapRequest {Long version, UUID replacementVehicleId, Integer odometerKm,
  List<DamageLine> damages}`; `DamageLine` and the odometer bounds are reused from the return, as is the "plain
  decimal" check in the controller. Security: the existing `RECORDER` rule on `POST /api/fleet/vehicles/*/swap`.
- Checks in the order of the spec, in one `@Transactional` method in a new `VehicleSwaps` (package `vehicle`): old car
  404, version 409, `LEASED` 409, open return 409, lease start 409, replacement found / not the same car (422),
  replacement `IN_STOCK` 409, price band 422, odometer below mileage 422, lease km (`lease_prior_km + odometer −
  lease_start_km`) above 2,000,000 422 (so Billing's cap on `priorKm` never skips a swap or a return). Then two guarded updates, old car first:
  `update vehicle set status = ?, contract_id = null, lease_start_date = null, lease_start_km = null,
  lease_prior_km = null, mileage_km = ?, version = version + 1 where id = ? and version = ?` and
  `update vehicle set status = 'LEASED', contract_id = ?, lease_start_date = ?, lease_start_km = mileage_km,
  lease_prior_km = ?, version = version + 1 where id = ? and status = 'IN_STOCK'`. Zero rows on either → 409 and
  rollback. A concurrent reserve of the replacement meets the same row (JPA `@Version` on the consumer side) and one of
  the two loses; a concurrent return of the old car meets the version update. Old car first, replacement second, and
  the replacement is never a car the other transaction locks first, so there is no lock cycle.
- `prior_km` of the swap = the old car's `lease_prior_km`; the replacement's `lease_prior_km` = that plus
  `odometer − start_km`. Reserve sets `lease_prior_km = 0`, release clears it, a return copies it into
  `vehicle_return.prior_km`.
- One rule for where a car goes when it leaves a lease after an inspection (owner decision, also for the return):
  a static helper in package `vehicle` (`VehicleStatus.afterInspection(int damageLines)`: `IN_SERVICE` when above 0,
  else `IN_STOCK`) used by the swap for the old car and by `release` for a car with an open return (it counts the
  return's damage lines). A release without an open return (cancel, compensation) stays `IN_STOCK`. This changes the
  return saga's end state; ADR 0020 records it (ADR 0012 is not edited).
- Reserve: unless the vehicle is `LEASED` and held by the command's contract (the existing repeated-reserve answer),
  `exists (select 1 from vehicle_swap where contract_id = ? and old_vehicle_id = ?)` → `NOT_IN_STOCK`. So a lease
  that swapped V1 → V2 → V1 still gets `VehicleReserved` for V1.
- `GET /api/fleet/swaps/{id}`: 404 "Swap not found" (Billing matches on it). `SecurityConfig` gets
  `requestMatchers(GET, "/api/fleet/swaps/*").hasAnyRole("fleet-manager", "admin", "accountant", "billing-service")`
  declared next to the returns matcher, before the `GET /api/fleet/**` matcher for the five roles, so `sales` and
  `credit-officer` get 403 and `billing-service` reaches nothing else. `ReturnResponse` gains `priorKm`.
- `Outbox` gets a `swapped(contractId, oldVehicleId, swap)` method writing the fields of D6. The rollback test
  injects a failing outbox insert (a `@MockitoSpyBean` on `OutboxWriter` that throws) and checks both cars unchanged.
- A test writes `frontend/fixtures/vehicle-swap.json` (the worked-example swap) and `vehicle-in-stock-list.json` (a
  page of in-stock cars around the band) when `ERP_WRITE_FIXTURES=1`.

### D5. Excess mileage at a swap: the return formula over the whole lease

```
months     = started months from contract startDate to swapDate (FinalCharge rule, min 1)
allowance  = kmPerYear × months / 12, half-even to whole km
leaseKm    = priorKm + (odometerKm − startKm)
billedKm   = Σ km_excess of all SWAP invoices stored for the contract (the one being computed is not stored yet)
excessKm   = max(0, leaseKm − allowance − billedKm)
charge     = excessKm × 0.15, scale 2 half-even (exact)
amount     = charge + Σ damages
```

- The final invoice uses the same lines with the return date and the returned car's km. For a lease without swaps
  `priorKm = 0` and `billedKm = 0`, so every existing number stays.
- Why cumulative over the lease and not per car: the allowance is a lease-level right that grows with time. Per-car
  segments would restart the started-month count at the swap, so the month of the swap would count twice (up to one
  month of free km per swap). Cumulative counting gives exactly `max(billed, leaseKm − allowance)` excess km over the
  lease: nothing is charged twice and nothing is refunded later if the customer drives less after a swap (an excess
  billed at a swap is settled, like an issued installment).
- Why "started months to the swap date" and not days: it is the return's rule (ADR 0012), anyone can check it on a
  calendar, and no fractional km appear. Pro-rating by days was rejected for a second rounding rule.
- Worked example (worked-example contract: 15000 km/year, start 2027-01-01): swap on 2027-05-10, old car handover 12,
  odometer 7512, prior 0, one damage "Dented door" 420.00 → months 5, allowance 6250, lease km 7500, excess 1250,
  charge 187.50, amount 607.50. Replacement list price 25500.00 (band 21600.00 to 26400.00), mileage 300; it gets
  handover 300 and prior 7500. Return on 2027-08-15 at 4300: months 8, allowance 10000, lease km 11500, billed 1250,
  excess 250, charge 37.50 (total over the lease 1500 = 11500 − 10000).
- `FinalCharge.compute` gains `priorKm` and `billedKm` parameters; the swap invoice calls the same function with the
  swap date (late-return and payoff parts are ignored for a swap).

### D6. Events and ADR 0020

- `VehicleSwapped` on `fleet.vehicle-events`, key contract id: `eventId`, `type`, `occurredAt`, `contractId`,
  `vehicleId` (the old car), `newVehicleId`, `swapId`, `newVin`, `newMake`, `newModel`, `swapDate`, `odometerKm` (old
  car at the swap), `newStartKm`.
- `ContractVehicleSwapped` on `contract.contract-events`, key contract id: `eventId`, `type`, `occurredAt`,
  `contractId`, `swapId`.
- `VehicleSwapped` carries vehicle facts because contract-service must update its vehicle snapshot and history and has
  no way to read Fleet. The facts are a car's catalog data and odometer readings: no person's name, no amount, no
  free text. Kafka now authenticates and only `fleet` may write the topic (ADR 0015), so a forged swap is no longer a
  broker-level risk. Damage text and amounts still never travel; Billing reads them over REST.
- Alternative rejected: a Keycloak service account for contract-service to read the swap (ADR 0011 recipe): a client,
  a secret, `init-env` and compose wiring and a 503 path, for four strings and two numbers. Rejected the same way ADR
  0012 rejected it for one date.
- ADR 0020 records the swap saga, the cumulative excess rule, the "damaged car goes to service" rule for swap and
  return, and this event rule ("vehicle facts may travel; amounts, names and free text never"). Its Context notes
  that ADR 0015 changed the Kafka premise of ADR 0008 and 0012 (SASL and per-topic ACLs instead of an open
  PLAINTEXT broker). It narrows, not replaces, ADR 0008's payload rule; ADR 0008 and 0012 are not edited.

### D7. Contract data and handler (V6)

```sql
create table contract_vehicle_swap (
  swap_id uuid primary key, contract_id uuid not null references contract (id),
  old_vehicle_id uuid not null, old_vin varchar(17) not null, new_vehicle_id uuid not null,
  new_vin varchar(17) not null, swap_date date not null, odometer_km integer not null,
  new_start_km integer not null, swapped_at timestamptz not null,
  constraint contract_vehicle_swap_km_check check (odometer_km is not null and new_start_km is not null
    and odometer_km between 0 and 2000000 and new_start_km between 0 and 2000000),
  constraint contract_vehicle_swap_vehicles_check check (old_vehicle_id <> new_vehicle_id));
create index contract_vehicle_swap_contract_idx on contract_vehicle_swap (contract_id, swapped_at);
```

- `VehicleEventListener` accepts `VehicleSwapped` (UUIDs `newVehicleId`, `swapId`; `newVin` 17 characters of
  `[A-HJ-NPR-Z0-9]`; `newMake`/`newModel` 1 to 60 characters, no control characters; `swapDate` ISO with year 1970 to
  2200; km integers 0 to 2,000,000); anything else is malformed and skipped without the payload in the log.
  `ReplyEvent` gains a nested `Swap` record rather than more positional fields.
- `ContractReplies.swapped`: a known `swapId` → nothing; `SIGNED` with `vehicleId` = event's old car → history row
  (old VIN from the contract), vehicle columns updated through the entity so `@Version` rises by 1 (a cancel or other
  write with the version read before gets 409), `ContractVehicleSwapped`; `CANCELLED` → `ReleaseVehicle` for
  the new car; otherwise nothing and one ERROR line (ids only).
- `ContractResponse` gains `swaps` (detail only, oldest first): `swapId`, `swapDate`, `oldVehicle {id, vin}`,
  `newVehicle {id, vin}`, `odometerKm`, `newStartKm`. The `billing-service` role sees it on the same detail.
- A test writes `frontend/fixtures/contract-swapped.json` (a contract detail with one swap) when
  `ERP_WRITE_FIXTURES=1`.
- `Outbox.event(type, contractId, swapId)` writes `swapId`; the existing 3-arg overload for `returnId` becomes a
  small field map or a second method, whichever reads better.

### D8. Billing data, read and handler (V9)

```sql
alter table invoice drop constraint invoice_kind_values_check;
alter table invoice add constraint invoice_kind_values_check check (kind in ('INSTALLMENT','FINAL','SWAP'));
alter table invoice drop constraint invoice_final_shape_check;
alter table invoice add constraint invoice_installment_shape_check
  check ((kind = 'INSTALLMENT') = (installment is not null and installments is not null)
    and (kind = 'INSTALLMENT' or (installment is null and installments is null)));
alter table invoice add column swap_id uuid, add column swap_date date, add column km_excess_billed integer;
alter table invoice add constraint invoice_swap_shape_check check (
  (kind = 'SWAP' and swap_id is not null and swap_date is not null and return_id is null
     and months_of_use is not null and km_per_year is not null and km_allowance is not null and km_driven is not null
     and km_excess is not null and km_excess_billed is not null and excess_charge is not null and amount > 0)
  or (kind <> 'SWAP' and swap_id is null and swap_date is null));
alter table invoice add constraint invoice_km_excess_billed_check check (
  (km_excess_billed is null or km_excess_billed >= 0) and (kind <> 'INSTALLMENT' or km_excess_billed is null));
create unique index invoice_swap_idx on invoice (swap_id) where kind = 'SWAP';
```

- A SWAP row reuses `months_of_use`, `km_per_year`, `km_allowance`, `km_driven` (lease km), `km_excess`,
  `excess_charge` and `invoice_damage`. `km_excess_billed` is always an integer on a SWAP row (0 when the contract
  has no stored SWAP invoice yet); on a FINAL row it is set only when the contract has SWAP invoices and null
  otherwise, and the API omits `final.kmExcessBilled` when null. Waivers and credit notes never touch it or
  `km_excess`, so a credited swap invoice still counts as billed km.
- `ContractEventListener` accepts `ContractVehicleSwapped` (UUID `swapId`). Reads outside the transaction (contract,
  then `FleetClient.swap`), same answer handling (`UpstreamReader`): 404 "Swap not found" or "Contract not found" →
  skip, other failures retry. Checks: contract `SIGNED`, `RETURNING` or `CLOSED`, start date and km per year as for a
  return, and `swaps` lists the event's `swapId`; the swap's `contractId` matches, `swapDate`, `0 ≤ startKm ≤
  odometerKm ≤ 2,000,000`, `0 ≤ priorKm ≤ 2,000,000`, damages as for a return. A skip logs one ERROR (topic,
  partition, offset, contract id).
- `CreditBalance` (package `invoice`) and its `lock` method become `public` so the handler in package `contracts`
  can call it; no wrapper method.
- One transaction: dedupe row, then `CreditBalance.lock(contractId)` (the existing `insert … on conflict do nothing`
  plus `select … for update` on the contract's `credit_balance` row), then `billedKm`, `FinalCharge.compute`, insert `on conflict do nothing` when the
  amount is above 0.00, damage lines. `ISSUED`, `issued_on = issue_date = today(Berlin)`, `due_date = +14`.
  The job, late fees, payments, waivers and credit notes work on it unchanged (they do not look at the kind).
- Serialisation: the `ContractReturned` handler takes the same `CreditBalance.lock(contractId)` first in its
  transaction, before it sums `billedKm`. So every swap and return of one contract run one after the other even if
  they are handled concurrently (a rebalance, two instances), and each sees the SWAP rows committed before it. A row
  lock on existing SWAP invoices would not do: the first swap has none to lock. The credit-balance row already
  serialises credit allocation per contract, so it adds no new lock order (contract row first, then invoice rows).
- `ContractReturned` gains the same `billedKm` sum and `priorKm` from the return read (absent → 0, so an older Fleet
  still works); `km_driven` on a FINAL row becomes lease km.
- `InvoiceResponse`: `kind` `SWAP`; the detail adds `swap {swapId, swapDate, monthsOfUse, kmPerYear, kmAllowance,
  kmDriven, kmExcessBilled, kmExcess, ratePerKm, excessCharge, damages, damagesTotal}`; `final` gains
  `kmExcessBilled` (omitted without swap invoices). Tests write `frontend/fixtures/invoice-swap.json` (the worked-example
  swap invoice) and `invoice-final-after-swap.json` (the final invoice with `kmExcessBilled` 1250) when
  `ERP_WRITE_FIXTURES=1`.

### D9. Failure paths and idempotency

| Situation | Result |
| --- | --- |
| Replacement not `IN_STOCK` (leased, in service, sold, reserved meanwhile) | 409, nothing written, nothing published |
| Contract not active: car not `LEASED`, open return, before lease start | 409, nothing written |
| Swap and return of the same car in parallel | version update: one 201, the other 409 |
| Swap and a reserve of the replacement in parallel | one wins on the row; the reserve loser gets `VehicleReservationRejected NOT_IN_STOCK` (its contract is cancelled by `system`, existing rule) or the swap gets 409 |
| Contract `CANCELLED` (by a user before the start, or by `system`), release not yet consumed | swap 201; contract-service sends `ReleaseVehicle` for the replacement; old-car release is a no-op; nothing billed |
| contract-service down after the swap | relay resends; Fleet already shows the new car leased; the contract shows the old car until it catches up |
| Billing down or reads failing | retried every second; partition waits; contract already updated |
| Billing skips (404, failed check) | no swap invoice, ERROR line; a later final invoice still counts the km (prior km comes from Fleet), the damages of that swap are lost; no automatic fix |
| Late or repeated `ReserveVehicle` of a lease for a car it swapped out | `VehicleReservationRejected NOT_IN_STOCK`; the car stays free |
| Lease km would pass 2,000,000 | 422 in Fleet, so Billing's `priorKm` cap never skips |
| Duplicate event (same `eventId`) | every consumer dedupes by `processed_event` |
| Same fact, new `eventId` | contract: known `swapId` → nothing; Billing: unique `swap_id` → nothing |
| Return recorded on the new car right after the swap | `VehicleSwapped` and `VehicleReturned` share key and topic, so the contract has the new car before the return; `ContractVehicleSwapped` precedes `ContractReturned`, so the final invoice sees the swap's billed km |

### D10. UI

- **Fleet** (`Detail.tsx`, new `SwapForm.tsx`, rules in `vehicle-rules.ts`, `api.ts`): for `fleet-manager`/`admin`
  on a `LEASED` car without open return and from the lease start, a "Swap vehicle" button next to "Record return"
  (before the start, the existing "A return is possible from {date}" line stays and no swap is offered). The button opens the form in the shared `Dialog` of `@erp/ui` from `adopt-form-dialogs` (titled "Swap
  vehicle"), following ADR 0019 (action forms in dialogs): buttons inside the dialog never repeat the opener's name
  ("Continue", then "Back" / "Confirm"), the confirmation is a step inside the same dialog, not a separate confirm
  component, and server errors (409, 422, 400) stay in the dialog. Focus handling, Escape and the mobile sheet come
  from `Dialog`. The form computes the cent band in `vehicle-rules.ts` (integer cents, D3), loads every page of
  `GET /api/fleet/vehicles?status=IN_STOCK&minListPrice={lower}&maxListPrice={upper}&size=100`, and offers them in a
  native `<select>` labelled "Replacement vehicle" (options "{make} {model} · {VIN} · {listPrice}", the band stated
  above it; "No vehicle in stock between {lower} and {upper}" when empty), then the odometer and damage rows reused from `ReturnForm` (extract the
  damage-row part into a shared component in the same remote rather than copy it). Confirmation: "Swap the vehicle?
  The contract continues with {VIN}. The old vehicle goes to {In service|In stock}, and excess km and damages are
  billed on a separate invoice. This cannot be undone." 201 closes the dialog and the detail shows "Vehicle swapped. The contract now uses {VIN}." with
  a link to the new car and the swap facts for users who may read them; inside the dialog a 409 says what changed
  and reloads the vehicle and the replacement list, and 422/400 go back to the form step and mark the field.
- **Fleet return follow** (`return-hooks.ts`, `Detail.tsx`): the poll ends when the car leaves `LEASED`; the status
  region says "Vehicle back in stock" for `IN_STOCK` and "Vehicle sent to service" for `IN_SERVICE`.
- `docs/accessibility.md` gets the swap dialog, its confirmation step and the new status message.
- **Contracts** (`Detail.tsx`): a "Vehicle swaps" table (caption "Vehicle swaps"; columns Date, From, To, Odometer at
  swap, Handover km of new vehicle) when `swaps` is not empty; the vehicle block label "List price" becomes "Leased at
  list price".
- **Billing** (`List.tsx`, `Detail.tsx`): "Swap" in the installment column; detail "Swap invoice", a "Swap" section
  (swap date, months of use, km per year, km allowance, km driven in the lease, excess km billed before (only when
  above 0), excess km, rate per km, excess mileage charge) and the Damages table; the final invoice's Return section
  gets "Excess km billed at swaps" when set.
- Every new state gets an `@audit` entry.

### D11. Infra and docs

- No Compose, `.env`, realm, ACL or gateway change: Billing already has `FLEET_SERVICE_URL`, topics are unchanged,
  `/api/fleet/**` already routes the new paths.
- `scripts/infra.test.sh --app`: `vehicle_swap_through_the_shell`. `frontend/stack-e2e`: the browser swap.
- Docs: ADR 0020, `docs/events/VehicleSwapped.json` and `ContractVehicleSwapped.json`, `docs/domain.md` (vehicle
  status diagram incl. `Leased → In service: damaged return or swap`, scenario 3's end state, scenario 4 "Vehicle swap" with a sequence diagram, glossary "Vehicle swap", "Excess mileage"
  cumulative), `docs/modules/fleet.md`, `contracts.md` (incl. "Stuck swap"), `billing.md` (swap invoice, formula,
  worked example, final invoice with swaps), `docs/architecture.md` (event list, Billing's swap read),
  `docs/security.md` (roles rows, swap readers, damage text, Known limits for the swap events),
  `docs/accessibility.md` (swap dialog, its confirmation step, "Vehicle sent to service").

### D12. Testing

- fleet: `VehicleSwapTests` (API with test JWTs and the settable clock, every check-order case, price band edges
  incl. cents, the lease-km limit, the list price filters,
  old car `IN_SERVICE`/`IN_STOCK`, replacement fields, two swaps of one lease and the prior km, the swap/return and
  swap/swap races with two threads, the swap/reserve race, event fields against the catalog, rollback, logs without
  damage text, rollback by a failing outbox insert), a V5-to-V6 migration test, additions to `VehicleReservationTests`
  (prior km at reserve and release, a return after a swap carries `priorKm`, the swapped-out reserve rejection, release
  after a damaged return to `IN_SERVICE`). Existing tests that insert `LEASED` rows by SQL (`WriteFixtureTest`,
  `HolderCheckLoggingTests`, migration tests) set `lease_prior_km`, and those that expect `IN_STOCK` after a damaged
  return change to `IN_SERVICE`.
- contract: `ContractSwapTests` (test producer on `fleet.vehicle-events`, consumers on `contract.contract-events` and
  `fleet.vehicle-commands`; apply, history, duplicates, known `swapId`, cancelled compensation, mismatch ERROR,
  malformed fields, swap then return on the new car in one burst).
- billing: `FinalChargeTest` additions (prior and billed km; existing callers move to the new signature), `SwapInvoiceTests` through Kafka with the JDK
  `HttpServer` stub extended by `/api/fleet/swaps/{id}`, the V8-to-V9 migration test, final invoice after a swap.
- UI: Vitest and Playwright per remote with stubs from the fixtures.

## Risks / Trade-offs

- [Chained swaps drift beyond 10 % of the leased price] → owner's literal rule; documented; a stored leased price is
  the fix.
- [A skipped swap event loses that swap's damages] → only on a 404 or failed check (corrupt data); ERROR line, km are
  still counted at the return; documented as a stuck swap with no automatic fix.
- [Excess billed at a swap is never refunded] → by design (D5), stated in `docs/modules/billing.md` and on the
  confirmation.
- [A damaged returned car now ends `IN_SERVICE`, not `IN_STOCK`] → owner decision for swap and return alike; the
  fleet manager moves it back with the existing status change. Existing tests, the stack test and docs that expect
  `IN_STOCK` after a damaged return are updated (tasks 2.1, 2.2a, 5.1, 6.1).
- [Vehicle facts in an event] → ADR 0020; no personal data, no amounts; topic writable only by `fleet`.
- [contract-service lags] → Fleet shows the new car leased while Contracts still shows the old one for seconds;
  the contract detail is not polled.

## Migration Plan

Fleet V6, contract V6 and billing V9 add columns, tables and checks; existing leases get prior km 0, existing returns
prior km 0, existing invoices keep their kind. Cars already released after a damaged return stay where they are; the
new release rule applies from deploy on. Deploy the three services together: an old contract-service skips
`VehicleSwapped` as unknown (the contract would keep the old car), an old Billing skips `ContractVehicleSwapped`. A
new Billing reading an old Fleet return without `priorKm` uses 0. Rollback: stop offering the swap; swaps already
done stay valid data.
