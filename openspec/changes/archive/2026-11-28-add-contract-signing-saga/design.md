## Context

- Contracts are `DRAFT | CANCELLED` (`ContractStatus.java:3`, check constraint `V1__contract.sql:21`). The partial
  unique index `contract_application_live_idx` (V1:31) frees an application once its contract is `CANCELLED`. The
  schedule is built at prepare (`ContractService.java:93-95`); prepare is not transactional because of its HTTP lookup
  (`:41`); cancel accepts only `DRAFT` with a version check (`:131-150`).
- Applications never touch the vehicle: submit only checks `IN_STOCK` (`ApplicationService.java:54-56`). An `APPROVED`
  application cannot change, and two approved applications for the same car can exist.
- The fleet API cannot move a vehicle into or out of `LEASED` (`VehicleStatus.java:6-12`). Writes use `@Version`
  (`Vehicle.java:36`); a lost update maps to 409. Mileage may change on `LEASED`.
- No service has a Kafka dependency yet. The compose broker advertises only `PLAINTEXT://localhost` (`docker-compose.yml:30-31`),
  so services under `--app` cannot reach it.
- Tests use a fixed clock (`FixedClockConfig.java:16`), so ordering cannot rely on timestamps.

## Decisions

### D1. Reserve at signing

Drafts are quotes that may be abandoned; holding a car for a draft would block stock, and Fleet has no `RESERVED`
status. "Sign" means sales records that the customer signed; the contract binds once Fleet confirms the vehicle.
customer-service stays out: nothing is held before signing, so a scoring rejection has nothing to release
(`docs/domain.md` is clarified).

### D2. Orchestration by contract-service

contract-service drives the saga and the `contract` row is the saga log (no saga table). Fleet stays generic: it
reserves or releases for a holder id and knows nothing of contract states. With two participants choreography would
look similar; the explicit orchestrator is easier to read and prepares the vehicle-return saga. Recorded in ADR 0009.

### D3. Contract states

`DRAFT → SIGNING → SIGNED`; `CANCELLED` from `DRAFT`, `SIGNING`, and `SIGNED` while `startDate` is after today.

| From | Trigger | To | Outbox |
| --- | --- | --- | --- |
| DRAFT | `POST /sign` | SIGNING | `ReserveVehicle` |
| SIGNING | `VehicleReserved` | SIGNED | – |
| SIGNING | `VehicleReservationRejected` | CANCELLED by `system`, reason "The vehicle is no longer available" | – |
| DRAFT | cancel | CANCELLED | – |
| SIGNING, SIGNED before start | cancel | CANCELLED | `ReleaseVehicle` |
| CANCELLED | `VehicleReserved` (late) | CANCELLED | `ReleaseVehicle` (compensation) |
| SIGNED, CANCELLED | any other duplicate or late reply | unchanged | – |

The schedule stays as prepared and becomes binding at `SIGNED`. Sign checks run 401, 403, 422 (`version` missing),
404, 409 (stale version, not a draft, or `startDate` before today). "Today" comes from the injected `Clock` in zone
Europe/Berlin; tests move that clock to set up start-date cases. A reply that arrives after the start date still
makes a `SIGNING` contract `SIGNED` (accepted: the car is held and the contract is binding). A contract auto-cancelled
after a rejection keeps `signedBy` and `signedAt`. Sign needs no customer-service call, so it is one
`@Transactional` method. A `SIGNED` contract whose start date has come cannot be cancelled (409).

### D4. Topics, keys and payloads

| Topic | Producer → consumer | Types | Key |
| --- | --- | --- | --- |
| `fleet.vehicle-commands` | contract → fleet | `ReserveVehicle`, `ReleaseVehicle` | `vehicleId` |
| `fleet.vehicle-events` | fleet → contract | `VehicleReserved`, `VehicleReservationRejected` | `contractId` |

Rule: the key is the id of the aggregate the consumer changes, so all commands for one car are ordered. 3 partitions,
replication 1, created by `NewTopic` beans in both services. Payloads are flat JSON strings without Spring type headers:

```json
{"eventId":"<uuid>","type":"ReserveVehicle","occurredAt":"2026-12-15T10:00:00Z","contractId":"<uuid>","vehicleId":"<uuid>"}
{"eventId":"<uuid>","type":"VehicleReservationRejected","occurredAt":"…","contractId":"…","vehicleId":"…","reason":"NOT_IN_STOCK"}
```

`ReleaseVehicle` and `VehicleReserved` carry the same ids; `reason` is `NOT_IN_STOCK` or `NOT_FOUND`. Payloads carry
only ids, never names or amounts. Consumers ignore unknown fields; a breaking change gets a new `type`. No
`VehicleReleased` reply (a release cannot fail). `docs/events/<Type>.json` holds one example per type and is the
event catalog.

### D5. Outbox, relay and idempotent consumer

Both services get the same tables (fleet V2, contract V2):

```sql
create table outbox (
  seq bigserial primary key, event_id uuid not null unique, topic varchar(100) not null,
  message_key varchar(100) not null, payload text not null, created_at timestamptz not null, sent_at timestamptz
);
create index outbox_unsent_idx on outbox (seq) where sent_at is null;
create table processed_event (event_id uuid primary key, processed_at timestamptz not null);
```

- Relay: `@Scheduled(fixedDelay = 500)` in a transaction, `select … where sent_at is null order by seq limit 100 for
  update skip locked`, send each with `kafkaTemplate.send(topic, key, payload)`, wait on every future, set `sent_at`.
  Any failure rolls back and the next tick resends from the same `seq` (at-least-once). `seq` order is not commit
  order: a later `seq` can commit and be relayed first. That is harmless here because the rows for one key are
  written in causal order by one transaction after another. Producer `acks=all`,
  idempotence on. `ponytail:` notes: sent rows are not pruned; one relay instance per service.
- Consumer: `@KafkaListener` (group = service name, `earliest`, String deserializer) calls a `@Transactional` handler
  that first inserts into `processed_event … on conflict do nothing`; 0 rows means duplicate and it returns. Otherwise
  the business change and any reply go into the same DB transaction. Offsets commit after the listener returns.
- Errors: `DefaultErrorHandler` with `FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS)` for transient failures
  (optimistic lock, DB down), so a record is never dropped after a few tries. Malformed messages (bad JSON, unknown
  `type`, a missing or non-UUID `eventId`, `contractId` or `vehicleId`) are not retried: logged with the type and
  offset only, never the payload, and skipped. A log-capture test proves the payload is absent.
- Unlimited retries mean a poison record that is not recognised as malformed blocks its partition; ADR 0008 records
  this risk (a dead-letter topic is the later fix).
- No Kafka transactions, no dead-letter topic. The messaging code (about 80 lines) is copied into both services and
  extracted when Billing becomes the third user (`ponytail:` note).

### D6. Fleet reserve and release

V2 adds `vehicle.contract_id uuid` with `check ((status = 'LEASED') = (contract_id is not null))` (no `LEASED` row
can exist today). The handler lives in package `vehicle`:

- Reserve: unknown vehicle → `Rejected(NOT_FOUND)`; `LEASED` for the same contract → `Reserved` again; `IN_STOCK` →
  `LEASED` with the holder, `Reserved`; anything else → `Rejected(NOT_IN_STOCK)`.
- Release: only when `LEASED` and the holder equals the command's `contractId`, back to `IN_STOCK` and clear the
  holder; otherwise nothing.
- The vehicle response gains `contractId` (null when not held) so tests and operators can see the holder; the fleet
  UI does not use it.
- `VehicleStatus.canMoveTo` is unchanged, so the API still cannot touch `LEASED`. A concurrent manual change and the
  handler both go through `@Version`; the loser either gets 409 (API) or rolls back and retries (consumer).

### D7. Contract API and data

V2 replaces the status check with `('DRAFT','SIGNING','SIGNED','CANCELLED')` and adds `signed_by varchar(255)` and
`signed_at timestamptz` (set at the sign request). `POST /api/contracts/{id}/sign` with `{version}` returns 202 and the
contract in `SIGNING`; roles `sales` and `admin` (security matcher). `ContractResponse` adds `signedBy` and `signedAt`;
the list filter accepts the new statuses. Cancel becomes "Cancel a contract" and writes `ReleaseVehicle` unless the
contract was a draft. The gateway already routes `/api/contracts/**`.

### D8. Contracts remote (minimal)

`api.ts` gets the statuses and `signContract`; `format.ts` labels "Signing" and "Signed"; CSS `data-status` rules; the
list filter options. `Detail.tsx`: "Sign contract" for a draft and a `sales` user; while `SIGNING` it polls the
contract every second for at most 30 s, then offers "Refresh"; the status region announces "Contract signed" or "The
vehicle is no longer available"; "Cancel contract" for `SIGNING` and for `SIGNED` before start ("Cancel draft" stays
for drafts). New states get audit entries. Screenshots are not regenerated in this change (owner decision).

### D9. Infra

Kafka gets an internal listener: `KAFKA_LISTENERS: PLAINTEXT://:${KAFKA_PORT:-9092},INTERNAL://:19092,CONTROLLER://:9093`,
`KAFKA_ADVERTISED_LISTENERS: PLAINTEXT://localhost:${KAFKA_PORT:-9092},INTERNAL://kafka:19092`, `INTERNAL:PLAINTEXT` in
the protocol map and `KAFKA_INTER_BROKER_LISTENER_NAME: INTERNAL`. Services read
`spring.kafka.bootstrap-servers: ${KAFKA_BOOTSTRAP_SERVERS:localhost:${KAFKA_PORT:9092}}`; compose sets `kafka:19092`
for fleet and contract with `depends_on: kafka: service_healthy`. `KAFKA_CONTROLLER_QUORUM_VOTERS` (`1@localhost:9093`)
and the healthcheck on the host listener stay unchanged.

### D10. Testing

- Both services' `TestcontainersConfiguration` gets a `KafkaContainer` with `@ServiceConnection`; async assertions use
  Awaitility. `gradle/libs.versions.toml` gets entries for the Spring Kafka starter, Testcontainers Kafka and
  Awaitility (no version literals in build files).
- Contract-side races are tested deterministically: a reply delivered after a committed cancel, and a cancel sent with
  a version read before an applied reply.
- Fleet `VehicleReservationTests` and contract `ContractSigningTests` publish with a test producer and read replies
  with a test consumer. Producer tests compare the produced JSON field set with `docs/events/<Type>.json`; consumer
  tests publish the fixture with fresh ids. `scripts/test-affected.sh` does not watch `docs/`, so `--full` catches
  fixture edits.
- Full stack: `frontend/stack-e2e` against `scripts/infra.test.sh --app` prepares, signs, sees "Signed" and the car
  `LEASED`, cancels before start and sees the car `IN_STOCK`.

### D11. ADRs

`docs/adr/0008-transactional-outbox-and-idempotent-consumers.md` (polling relay, `seq` order and why it is not commit
order, dedupe table, at-least-once, no Kafka transactions, unlimited retries and the poison-record risk, key rule,
JSON with `type`) and
`docs/adr/0009-contract-signing-saga-orchestration.md` (orchestrator, reserve at sign, holder-guarded release,
auto-cancel on rejection).

## Risks / Trade-offs

- Every test context starts a Kafka container: slower service tests. Accepted for real broker behaviour.
- A contract can stay in `SIGNING` if Fleet is down; the relay keeps resending, and sales can cancel.
- Copied messaging code in two services until Billing arrives.
- Two approved applications for one car: the second signer is rejected and its contract auto-cancelled.
