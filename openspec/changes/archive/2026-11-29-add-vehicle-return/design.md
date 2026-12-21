## Context

- Fleet keeps `contract_id` as the holder of a `LEASED` vehicle with `check ((status = 'LEASED') = (contract_id is not
  null))` (`V3__vehicle_holder.sql`). `VehicleReservations.reserve/release` join the consumer's transaction;
  `CommandDispatcher` dedupes and writes replies through `Outbox.reply(type, contractId, vehicleId, reason)`. The API
  can never move a vehicle into or out of `LEASED`; a `LEASED` vehicle accepts mileage readings. Fleet knows neither
  the contract's start date nor the mileage at handover. Validation errors are 400 here (422 in contract and billing).
- contract-service is the saga orchestrator (ADR 0009); the `contract` row is the saga log. Statuses `DRAFT, SIGNING,
  SIGNED, CANCELLED` (`V3__signing.sql`). `ContractReplies` applies Fleet replies and writes `ContractSigned`;
  `Outbox.command(type, contractId, vehicleId)` and `Outbox.event(type, contractId)` write ids only. A `SIGNED`
  contract whose start date has come cannot be cancelled. The contract has `km_per_year` and `start_date`, and its
  detail returns both.
- billing-service consumes `contract.contract-events` only, reads the contract with a client-credentials token
  (`ContractClient`, ADR 0011), has no outbox and no relay. `invoice` rows are installments (`installment not null`,
  `amount > 0`, `unique (contract_id, installment)`). `ContractClient` accepts the four current statuses only, so a
  `RETURNING` contract would fail its check today.
- Compose: contract-service depends on customer-service, which depends on fleet-service. billing-service has
  `CONTRACT_SERVICE_URL`, no Fleet address.
- Event payloads carry ids only (ADR 0008); `docs/events/<Type>.json` is the catalog the tests compare against.

## Goals / Non-Goals

**Goals:** one inspection screen for the fleet manager; a synchronous 409 before the lease start and 422 for a low
reading; the saga survives duplicates, reordering inside a key, and any service being down; money computed in one
place (Billing) with numbers anyone can recompute; no amounts, km or free text in Kafka; no new Keycloak client.

**Non-Goals:** correcting or cancelling a recorded return, a return history screen, compensation after the
inspection (the car is physically back), timeouts or a dead-letter topic for a stuck saga, rent for a return after
the term end, the shared messaging module, fee waiving.

## Decisions

### D1. Saga shape: contract-service orchestrates, Fleet and Billing stay generic

```mermaid
sequenceDiagram
    actor FM as Fleet manager (fleet remote)
    participant F as fleet-service
    participant K as Kafka
    participant C as contract-service
    participant B as billing-service
    FM->>F: POST /api/fleet/vehicles/{id}/return {version, odometerKm, damages}
    F->>F: checks, return RECORDED, mileage, version+1, outbox VehicleReturned (one tx)
    F-->>FM: 201 return
    F->>K: fleet.vehicle-events VehicleReturned {contractId, vehicleId, returnId}
    K->>C: VehicleReturned
    C->>C: SIGNED to RETURNING, outbox ContractReturned
    C->>K: contract.contract-events ContractReturned {contractId, returnId}
    K->>B: ContractReturned
    B->>C: GET /api/contracts/{id} (service token)
    B->>F: GET /api/fleet/returns/{returnId} (service token)
    B->>B: FINAL invoice, void SCHEDULED after return date, outbox FinalInvoiceIssued (one tx)
    B->>K: billing.billing-events FinalInvoiceIssued {contractId, invoiceId}
    K->>C: FinalInvoiceIssued
    C->>C: RETURNING to CLOSED, outbox ReleaseVehicle
    C->>K: fleet.vehicle-commands ReleaseVehicle (key vehicleId)
    K->>F: ReleaseVehicle
    F->>F: IN_STOCK, holder cleared, return COMPLETED
```

- contract-service orchestrates, as ADR 0009 prepared: it turns Fleet's fact into Billing's work and Billing's reply
  into the close. Fleet and Billing never consume each other's events.
- The close reuses `ReleaseVehicle`: "free the car for the holder" is exactly the last step. Release additionally
  completes an open return of that holder. No new command type.
- No compensation after the inspection: the car is back, so nothing is undone. Failure means waiting (D9).
- Alternative rejected: choreography (Billing listening to Fleet). It hides the order of steps across three services
  and skips the contract's `RETURNING` state that guards cancel and the close.

### D2. The inspection lives in Fleet; the start check uses data Fleet already receives

- The fleet manager records the return in the fleet remote, where the car is (`docs/domain.md` gives Fleet the return
  inspection). `fleet-manager` has no access to Contracts and keeps none.
- The 409 "before the lease start" must be synchronous. `ReserveVehicle` gains `startDate` (the contract's start date,
  an ISO date: not a name, not an amount), and Fleet stores it at reserve as `lease_start_date`, with the current
  mileage as `lease_start_km` (the handover reading). Fleet then decides the 409 alone. "LEASED and held by contract
  X on or after its start" implies X is `SIGNED`: a `SIGNED` contract can be cancelled only before its start, and
  Fleet's events for one contract are ordered (key `contractId`), so a pending `VehicleReserved` is applied before the
  `VehicleReturned`.
- Alternative rejected: Fleet reads the contract synchronously with its own service account (ADR 0011 recipe). It
  works, but costs a Keycloak client, a secret, compose wiring and a 503 path for a single date. Recorded in ADR 0012.
- Alternative rejected: the return endpoint in contract-service. It would give `fleet-manager` access to Contracts
  and move the inspection away from its owner.
- The vehicle stays `LEASED` with its holder until the close, instead of `IN_SERVICE` as the old domain diagram
  showed. `LEASED` is locked against API moves, so nobody can put the car back in stock by hand mid-saga, and the
  holder check of `ReleaseVehicle` keeps working. `docs/domain.md` changes its diagram to `Leased → In stock: contract
  closed` (with the return in progress shown on the vehicle). The mileage takes the reading at the inspection, so the
  "≥ recorded mileage" check is the existing mileage rule.

### D3. Who computes what: Billing owns the money

- Billing computes months of use, allowance, excess km and the charge, because it already reads the contract (km per
  year, start date, customer snapshot) and it owns every amount. Fleet stores raw facts (dates, km, damage lines);
  contract-service stores only the saga state. `docs/domain.md` step 2 ("Contracts compares the actual mileage…")
  changes to Billing.
- Amounts, km and damage descriptions never travel in Kafka. Billing reads the return with the token it already has
  (ADR 0011): Fleet adds one matcher `GET /api/fleet/returns/*` for `billing-service`, nothing else. Damage
  descriptions are free text typed by a user and may hold personal data, so keeping them out of the topic matters
  more than the convenience of a fat event. Alternative rejected: amounts in the event (breaks ADR 0008's rule and
  puts free text on an unauthenticated broker, see `docs/security.md` Known limits).

### D4. Months of use, allowance and charge

A pure function in `lab.erp.billing.invoice.FinalCharge` (or similar), constants in code:

```
whole  = max m with startDate.plusMonths(m) <= returnDate      (plusMonths clamps like the schedule)
months = max(1, whole + (startDate.plusMonths(whole) < returnDate ? 1 : 0))
allowance = (kmPerYear × months / 12).setScale(0, HALF_EVEN)    // BigDecimal, DECIMAL128 for the division
excessKm  = max(0, odometer − startKm − allowance)
charge    = (excessKm × 0.15).setScale(2, HALF_EVEN)
amount    = charge + Σ damages
```

- `whole` is found by counting up from `ChronoUnit.MONTHS.between(start, return)` with the clamped `plusMonths`, not
  by `MONTHS.between` alone: that returns 0 for 2027-01-31 → 2027-02-28, while the schedule calls that one month.
- Every started month counts in full (owner: "months of use from the start date to the return date"): a customer who
  keeps the car 7 months and 14 days pays the allowance of 8 months. Days would give fractional km and an allowance
  nobody can check on a calendar.
- Whole km: kmPerYear is a multiple of 5000, so kmPerYear × m / 12 has the fractions .0, .333 or .667, never .5.
  HALF_EVEN is stated for consistency with the money rule. The charge of whole km × 0.15 is exact.
- No upper limit at the term end. Owner decision: a late return earns a larger allowance and no rent or fee for the
  extra months; `docs/modules/billing.md` says so.
- An early return voids the rent installments due after the return date, while the started month still counts in
  full for the allowance. This follows from "no early-return penalty" and is written into ADR 0012.
- A lease from before this change has no recorded start, so it can be returned before its contract's start date;
  Billing then counts months of use as 1 (the minimum).
- Worked example in the specs: 15000 km/year, 2027-01-01 to 2027-08-15, 8 months, 10000 km, 11250 driven, 1250
  excess, 187.50, damages 770.55, total 958.05.

### D5. Fleet data and API (V4)

```sql
alter table vehicle add column lease_start_date date, add column lease_start_km integer;
update vehicle set lease_start_km = mileage_km where status = 'LEASED';  -- best guess for leases before this change
alter table vehicle add constraint vehicle_lease_km_check check ((status = 'LEASED') = (lease_start_km is not null));
create table vehicle_return (
  id uuid primary key, vehicle_id uuid not null references vehicle (id), contract_id uuid not null unique,
  return_date date not null, start_km integer not null, odometer_km integer not null check (odometer_km >= start_km),
  damages_total numeric(19,2) not null, status varchar(10) not null check (status in ('RECORDED','COMPLETED')),
  recorded_by varchar(255) not null, recorded_at timestamptz not null, completed_at timestamptz
);
create unique index vehicle_return_open_idx on vehicle_return (vehicle_id) where status = 'RECORDED';
create table vehicle_return_damage (
  return_id uuid not null references vehicle_return (id), position integer not null,
  description varchar(200) not null, amount numeric(19,2) not null check (amount > 0 and amount <= 20000),
  primary key (return_id, position)
);
```

- `unique (contract_id)`: one return per lease, also after completion. The partial index gives at most one open
  return per vehicle. Both back the "return twice" 409 and the parallel-request race; a violation of either maps to
  409 like the VIN constraint.
- `POST /api/fleet/vehicles/{id}/return` (`ReturnRequest {Long version, Integer odometerKm, List<DamageLine>
  damages}` with Bean Validation, `@Size(max = 10)`, `@Valid` lines, `description` trimmed, `@DecimalMin(exclusive 0)`,
  `@DecimalMax("20000.00")`, `@Digits(integer = 5, fraction = 2)`). Checks in the order of the spec; the controller
  reads `preferred_username` (403 when missing) like contract-service. One `@Transactional` method in package
  `vehicle`: load, version, `LEASED`, open return, `leaseStartDate <= today(Berlin)` (skipped when null), mileage
  rule; insert the return and lines; `mileageKm = max(mileageKm, odometer)`; force the version bump
  (`LockModeType.OPTIMISTIC_FORCE_INCREMENT` or touching a column) so a stale UI always gets 409; `Outbox.reply`
  gains an optional `returnId`. 201 with `Location`.
- `GET /api/fleet/returns/{id}`: 404 problem with the exact detail "Return not found" (Billing matches on it).
- Handover km is taken at reserve, not at the start date (owner decision): a car reserved on signing and driven or
  moved before the start date has those km counted as driven. Accepted and documented in `docs/modules/fleet.md`.
- Migration test (task 2.1): Flyway migrates to V3, inserts an `IN_STOCK` and a `LEASED` vehicle (mileage 4200),
  migrates to V4, and checks the leased one has `leaseStartDate` null and handover km 4200, the in-stock one neither,
  and that a return of the leased one is accepted at any date.
- `VehicleResponse` gains `leaseStartDate` and `returnId` (the open return, a lookup by the partial index).
- `SecurityConfig`: `GET /api/fleet/returns/*` for `fleet-manager`, `admin`, `accountant` and `billing-service` only
  (owner decision: damage text may hold personal data), placed before the existing `GET /api/fleet/**` matcher for the
  five roles; `POST /api/fleet/**` stays `fleet-manager, admin`. So `billing-service` gets 403 on vehicles, and `sales`
  and `credit-officer` see only that a return exists (`returnId` on the vehicle), not its content.
- Reserve: `IN_STOCK → LEASED` also sets `lease_start_date` (nullable) and `lease_start_km = mileage_km`. Release by
  the holder clears both and sets the open return of that contract `COMPLETED`, `completed_at = now`.
- `VehicleCommandListener`: `startDate` optional; present but not `yyyy-MM-dd` is malformed (skip, no payload in the
  log).
- A test writes `frontend/fixtures/vehicle-return.json` (the worked-example return) and
  `frontend/fixtures/vehicle-returning.json` (the vehicle with `returnId`) when `ERP_WRITE_FIXTURES=1`.

### D6. Contract data and handlers (V4)

```sql
alter table contract drop constraint contract_status_check;
alter table contract add constraint contract_status_check
  check (status in ('DRAFT','SIGNING','SIGNED','RETURNING','CLOSED','CANCELLED'));
alter table contract add column return_id uuid, add column returned_at timestamptz,
  add column closed_at timestamptz, add column final_invoice_id uuid;
```

- `ContractStatus` gains `RETURNING, CLOSED` (`varchar(10)` fits). The live-contract index (`status <> 'CANCELLED'`)
  keeps a closed contract's application used.
- `Outbox.command` writes `startDate` for `ReserveVehicle`; `Outbox.event` takes an optional `returnId`.
- `VehicleEventListener` accepts `VehicleReturned` (requires a UUID `returnId`); `VehicleEventHandler` dispatches to
  `ContractReplies.returned(contractId, vehicleId, returnId)`: `SIGNED` and same vehicle → `RETURNING`, `return_id`,
  `returned_at`, `ContractReturned`; otherwise nothing.
- New `BillingEventListener` on `billing.billing-events` (group `contract-service`), same parse, skip and dedupe shape
  (`FinalInvoiceIssued` with UUID `contractId` and `invoiceId`), calls `ContractReplies.finalInvoiced(contractId,
  invoiceId)`: `RETURNING` → `CLOSED`, `closed_at`, `final_invoice_id`, `ReleaseVehicle`; otherwise nothing.
- `reserved` and `rejected` keep acting only on `SIGNING` (and `CANCELLED` for the compensation), so they ignore
  `RETURNING` and `CLOSED`. Cancel already refuses anything but `DRAFT`, `SIGNING` and `SIGNED` before start.
- `ContractResponse` gains `returnId`, `returnedAt`, `closedAt`, `finalInvoiceId` (`NON_NULL` already hides them).
  The list filter accepts the two statuses through the enum.
- `MessagingConfig` declares `billing.billing-events` (3 partitions) too, so the listener starts before Billing ran.

### D7. Billing data, outbox and the final invoice (V2)

```sql
-- V1 declared `check (amount > 0)` inline; Postgres named it invoice_amount_check. Every new constraint is named.
alter table invoice add column kind varchar(11) not null default 'INSTALLMENT';
alter table invoice add constraint invoice_kind_values_check check (kind in ('INSTALLMENT','FINAL'));
alter table invoice alter column installment drop not null, alter column installments drop not null;
alter table invoice add constraint invoice_final_shape_check
  check ((kind = 'FINAL') = (installment is null and installments is null));
alter table invoice drop constraint invoice_amount_check;
alter table invoice add constraint invoice_amount_positive_check check (amount > 0 or (kind = 'FINAL' and amount = 0));
alter table invoice add column return_id uuid, add column return_date date, add column months_of_use integer,
  add column km_per_year integer, add column km_allowance integer, add column km_driven integer,
  add column km_excess integer, add column excess_charge numeric(19,2);
create unique index invoice_final_idx on invoice (contract_id) where kind = 'FINAL';
create table invoice_damage (
  invoice_id uuid not null references invoice (id), position integer not null,
  description varchar(200) not null, amount numeric(19,2) not null,
  constraint invoice_damage_amount_check check (amount > 0 and amount <= 20000),
  primary key (invoice_id, position)
);
create table outbox (... same as contract-service V2 ...);
```

- No inline checks in V2: the column is added first and each check is a named table constraint, so a later migration
  can drop them by name. The only generated name V2 relies on is V1's `invoice_amount_check`; the migration test
  (task 4.1) proves the drop works: Flyway migrates a database to V1, inserts an installment, migrates to V2, and
  checks that the row has kind `INSTALLMENT`, that `pg_constraint` lists the three named checks and no
  `invoice_amount_check`, and that a `FINAL` row with an installment number, an `INSTALLMENT` of 0.00 and a second
  `FINAL` for one contract are rejected.
- Columns on `invoice` rather than a side table: one row, one version, and the list query stays unchanged. They are
  null for installments.
- `ContractEventListener` accepts `ContractReturned` (UUID `returnId`). The handler, outside a transaction: skip when
  the `eventId` is processed; if the contract already has a final invoice, write only the dedupe row and the
  `FinalInvoiceIssued` reply, without reading the contract or the return; otherwise read the contract (D8 check), read
  the return (`FleetClient`, D8); then one
  transaction: dedupe insert, `insert … on conflict do nothing` of the final invoice (id from `UUID v7` like the
  others), its damage lines, `update invoice set status = 'VOID', version = version + 1 where contract_id = ? and
  kind = 'INSTALLMENT' and status = 'SCHEDULED' and due_date > ?`, and the outbox row `FinalInvoiceIssued {contractId,
  invoiceId}` with the existing or the new invoice id (a second `ContractReturned` gets the reply again).
- Status `ISSUED` with `issued_on = issue_date = today(Berlin)`, `due_date = +14`; `PAID` when the amount is 0.00.
  The job and `LateFees` need no change: they work on any `ISSUED` or `OVERDUE` invoice and cap by its amount.
- `ContractSigned` stores installments for `SIGNED`, `RETURNING` and `CLOSED`; `ContractClient`'s status set gains
  the two new values.
- Outbox and relay: copies of contract-service's `Outbox` (one method `event(type, contractId, invoiceId)`) and
  `OutboxRelay`, topic bean `billing.billing-events`. This is the third relay. ADR 0011 named "a third service that
  needs the outbox relay" as the trigger for a shared module; ADR 0012 records that the extraction is its own change
  right after this one (D12) so this change does not refactor three services on the way.
- API: `kind` on items and detail, `installment` and `installments` null for `FINAL`; the detail adds `final{...}`
  (the field list of the `billing` delta, "Find invoices"). A test writes `frontend/fixtures/invoice-final.json` (the worked example) when
  `ERP_WRITE_FIXTURES=1`.

### D8. Billing's reads

- `FleetClient` is a second `RestClient` on `${fleet-service.url}` (`FLEET_SERVICE_URL`, default
  `http://localhost:8081`) with the same `OAuth2ClientHttpRequestInterceptor`, the same registration and token cache,
  the same timeouts, no redirects, the body cap and the watchdog. The answer handling of `ContractClient` (200 with
  check, the specific 404 problem as skip, 401 drops the token, everything else throws for a retry, the rate-limited
  ERROR) is extracted into a small shared helper in package `contracts` (renamed `upstream` if it reads better) rather
  than copied, because both clients must behave the same.
- Return check: `id` = event `returnId`, `contractId` = event contract, `vehicleId` = contract vehicle id,
  `returnDate` present, `0 <= startKm <= odometerKm <= 2,000,000`, 0 to 10 lines with description 1 to 200 characters
  (no NUL) and amount above 0, at most 20000.00, scale ≤ 2. Contract check for `ContractReturned`: status `RETURNING`
  or `CLOSED`, `returnId` equal, `vehicle.id`, `startDate`, `kmPerYear` 10000 to 50000.
- Both reads happen outside the transaction; a retry re-reads both (cheap, idempotent).
- A skip of `ContractReturned` logs at ERROR (not WARN as for `ContractSigned`), with topic, partition, offset and
  contract id only, because it leaves a saga stuck: the contract stays `RETURNING` and the vehicle `LEASED` with an
  open return. `docs/modules/contracts.md` gets a "Stuck return" subsection (what it looks like in the three UIs, the
  log line, that there is no automatic fix). Owner accepted this limit.

### D9. Failure paths and idempotency

| Situation | Result |
| --- | --- |
| contract-service down after the inspection | Fleet's relay resends `VehicleReturned`; contract stays `SIGNED`, vehicle `LEASED` with the open return |
| Billing down, or its reads failing | contract `RETURNING`; Billing retries the record every second, partition waits |
| Billing skips (404, failed check) | contract stays `RETURNING` (visible, documented as a stuck saga; no automatic fix) |
| Fleet down at the close | contract `CLOSED`, vehicle `LEASED` until the `ReleaseVehicle` is consumed |
| Duplicate event (same `eventId`) | every consumer dedupes by `processed_event` |
| Same fact, new `eventId` | Fleet: second return 409; contract: not `SIGNED` → nothing; Billing: final invoice exists → reply again; contract `CLOSED` → nothing |
| `ContractSigned` handled after the return (Billing lagged) | installments created (statuses widened), then `ContractReturned` voids the late ones (same partition, in order) |
| Return recorded while a `ReleaseVehicle` for a cancelled contract is still unconsumed | contract ignores `VehicleReturned` for `CANCELLED`; the release frees the car and completes the return |
| A return 409 or 422 | nothing written, nothing published |

- Ordering: `VehicleReturned` shares topic and key with `VehicleReserved`; `ContractReturned` shares them with
  `ContractSigned` and `ContractCancelled`; so per contract the order holds. `ReleaseVehicle` is keyed by vehicle as
  before.
- Concurrency: Fleet's write and the reserve/release consumer meet on `@Version`; the loser retries (consumer) or gets
  409 (API). The void and the job meet on the invoice version, as for cancel (the job retries on fresh state).

### D10. UI

- **Fleet** (`Detail.tsx`, new `ReturnForm.tsx`, rules in `vehicle-rules.ts`): `LEASED` without `returnId`, role
  `fleet-manager` (admin included): before `leaseStartDate` (`todayBerlin()` as in contracts) the text "A return is
  possible from {date}", otherwise "Record return" opening the form (odometer, damage rows, live total, "Add damage"
  up to 10, "Remove"), client checks mirroring the API, the existing confirmation dialog pattern of "Mark as sold".
  Each row's controls have unique visible labels ("Damage 1 description", "Damage 1 amount (EUR)", "Remove damage
  1"); the live total is plain text, not a live region, so typing is not announced. "Add damage" moves focus to the new
  row's description; "Remove" moves it to the next row's description, or to "Add damage" when the last row went.
  201 shows the return panel; a 409 reloads; 422 and 400 mark and focus the named field (`damages[2].amount` maps to
  the row). With `returnId`: fetch the return, show it with "Return recorded. Waiting for the final invoice and the
  contract to close.", poll the vehicle every 1 s for 30 s (same hook shape as contracts' signing poll), then
  "Refresh"; on `IN_STOCK` the status region announces "Vehicle back in stock". Users who may not read the return
  (`sales`, `credit-officer`) see only "Return recorded. Waiting for the final invoice and the contract to close." and
  the poll, with no fetch of the return. `api.ts` gains `recordReturn`,
  `getReturn`. Fixtures from D5 feed the stubs.
- **Contracts**: labels "Returning" and "Closed", filter options, CSS `data-status`. Detail: `RETURNING` →
  "Return registered on {Berlin date of returnedAt}. Waiting for the final invoice." (`returnedAt` is when the
  contract learned of the return; no return date is copied into Contracts); `CLOSED` → "Closed on {date}" and
  `<a href="/billing/invoices/{finalInvoiceId}">Final invoice</a>` (plain link, remotes stay independent). No polling:
  the close follows within seconds and sales is not waiting on the screen.
- **Billing**: list shows "Final" in the installment column; detail shows "Final invoice", the Return facts, the
  Damages table (caption "Damages") or "No damages recorded", and "Nothing to pay" for 0.00 (no form, as `PAID`).
  Numbers are formatted like the rest (`15,000` km with the existing number formatter, money with two decimals).
- Every new state gets an `@audit` entry. No new shared dependency, no `remotes.json` change.

### D11. Infra and docs

- Compose: billing-service gets `FLEET_SERVICE_URL: http://fleet-service:8081` and `depends_on: fleet-service:
  service_healthy`. fleet-service gets no dependency on contract-service (that would close a cycle through
  customer-service). No `.env` or realm change.
- `scripts/infra.test.sh --app`: a `vehicle_return_through_the_shell` flow with curl (prepare and sign a contract
  starting today, `fleet` records a return, wait for `CLOSED`, check vehicle, return and `FINAL` invoice), the 409
  before start, the 403s. `frontend/stack-e2e`: the browser flow (fleet records, "Vehicle back in stock", accountant
  sees "Final", then follows the contract's "Final invoice" link from Contracts to Billing).
- Docs: `docs/modules/fleet.md` (return API, rules, lifecycle note), `contracts.md` (statuses, saga steps, events),
  `billing.md` (final invoice, formula and worked example, voiding, the fleet read and its answer table),
  `docs/domain.md` (vehicle and contract state diagrams, scenario 3 rewritten to the real steps and a sequence
  diagram), `docs/architecture.md` (topics, Billing's fleet read), `docs/security.md` (roles table row "Fleet: record
  a return", the return readers, damage text may hold personal data and is stored in Fleet and copied into Billing
with no retention rule, damage texts never in events or logs, and Known limits lines for a forged `VehicleReturned`
or `FinalInvoiceIssued` on the unauthenticated broker), event catalog
  `VehicleReturned.json`, `ContractReturned.json`, `FinalInvoiceIssued.json` and `ReserveVehicle.json` with
  `startDate`.

### D12. ADR 0012

`docs/adr/0012-vehicle-return-saga.md`: orchestrator and steps (D1), inspection in Fleet with the start date on
`ReserveVehicle` and the rejected service account (D2), vehicle stays `LEASED` (D2), Billing computes and reads the
return over REST, no amounts or free text in events (D3), started months and whole km (D4), no compensation after the
inspection and the stuck-saga limit (D9), the early return that voids later installments while the started month
counts for the allowance (D4), and under "Related decisions" that the ADR 0011 trigger for the shared messaging
module is reached with the third relay and that the owner approved deferring the extraction to its own change.

### D13. Testing

- fleet: `VehicleReturnTests` (API with test JWTs and the settable clock, the parallel 201/409 race with two threads,
  log capture without descriptions), `VehicleReservationTests` additions (lease start, handover km, release completes
  the return, malformed `startDate`), event field set against `docs/events/VehicleReturned.json`.
- contract: `ContractReturnTests` (test producer on `fleet.vehicle-events` and `billing.billing-events`, test consumer
  on the outbound topics, fields against the catalog, duplicates, late and wrong-vehicle events, cancel 409s).
- billing: `FinalChargeTest` (pure function, every number of the `final-invoice` spec), `FinalInvoiceTests` through
  Kafka with the existing JDK `HttpServer` stub extended by `/api/fleet/returns/{id}` (canned return, 503, 404 "Return
  not found", other contract or vehicle, bad body), the void-versus-job race with the latch and row lock of the
  billing D13 pattern, the outbox reply with a test consumer, late fees on a final invoice through the job.
- UI: Vitest and Playwright per remote with stubs from the fixtures, fake timers for the fleet poll, `page.clock` for
  the Berlin date.

## Risks / Trade-offs

- [A skipped `ContractReturned` leaves the contract `RETURNING` forever] Only on a 404 or a failed check, which means
  corrupt data or a forged event. It is visible in both UIs and logged; a manual fix or a dead-letter topic is a later
  change.
- [A wrong inspection cannot be corrected] Out of scope; a correction would need a credit note in Billing.
- [Leases signed before this change have no lease start] Fleet accepts their return at any time and the migration
  sets their handover km to the mileage at migration time. Dev data only; documented in `docs/modules/fleet.md`.
- [An installment issued in the 14 days before a return stays payable] Owner rule: issued invoices stay as debt. A
  Billing that lags behind the return can also let the job issue one more installment first; accepted.
- [Clock skew at midnight between services] The start check uses Fleet's clock only; the contract never re-checks it.
- [Billing now reads Fleet] Another partition stall source while Fleet is down; same retry and logging as the contract
  read.
- [Third copy of the outbox relay] Deliberate; the owner approved extraction as a separate change (D12).
- [Forged `VehicleReturned` or `FinalInvoiceIssued`] Kafka is PLAINTEXT without ACLs (`docs/security.md`). A forged
  `VehicleReturned` moves a `SIGNED` contract to `RETURNING` and makes Billing read a return that does not match (skip,
  stuck saga); a forged `FinalInvoiceIssued` closes a `RETURNING` contract and frees its car before the invoice
  exists. Recorded as Known limits; upgrade path as for the contract events.
- [The `billing-service` role reads damage descriptions] Needed for the invoice; the matcher is detail-only and the
  role is held only by `erp-billing`.

## Migration Plan

Fleet V4, contract V4 and billing V2 add columns and tables only; existing rows keep their meaning (installments get
kind `INSTALLMENT`). Deploy all three services together: an old Billing would skip `ContractReturned` as an unknown
type and an old contract-service would skip `VehicleReturned`, both without retry. `ReserveVehicle` without
`startDate` stays valid. No `.env`, realm or gateway change; `scripts/infra.sh up --app` picks up the compose change.
Rollback: stop recording returns; contracts already `RETURNING` stay so until the new services run again.
