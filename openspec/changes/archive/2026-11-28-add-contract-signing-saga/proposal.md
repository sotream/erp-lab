## Why

Contracts stop at `DRAFT` or `CANCELLED`. Nothing reserves the vehicle, so two approved applications for the same car
can both become contracts, and the domain's contract-signing saga (`docs/domain.md`, scenario 1) does not exist. The
services also have no messaging yet, although the architecture promises Kafka events through a transactional outbox
with idempotent consumers.

## What Changes

- Sales signs a draft (`POST /api/contracts/{id}/sign`). The contract moves to `SIGNING` and contract-service, the
  saga orchestrator, asks Fleet to reserve the vehicle through Kafka.
- Fleet reserves an `IN_STOCK` vehicle for the contract (`LEASED`, holder recorded) or rejects. The contract becomes
  `SIGNED`, or is cancelled automatically by `system` with "The vehicle is no longer available".
- Cancelling a `SIGNING` contract, or a `SIGNED` one before its start date, releases the vehicle. Fleet releases only
  for the contract that holds the car.
- Transactional outbox (polling relay) and idempotent consumers (processed-event table) in fleet-service and
  contract-service; JSON events with an example file per type in `docs/events/`.
- The contracts remote gets a "Sign contract" action, the signing and signed states and "Cancel contract".
- The Kafka broker gets an internal listener so services in containers reach it.
- ADR 0008 (outbox and idempotent consumers) and ADR 0009 (saga orchestration).

Out of scope: Billing and a `ContractSigned` event for it, the vehicle-return saga, termination after the start date,
observability (tracing, metrics, outbox lag), a dead-letter topic, outbox pruning, Kafka exactly-once, a schema
registry or Avro, a timeout for contracts stuck in `SIGNING` (users can cancel them), several relay instances, events
from customer-service, showing the holding contract in the fleet UI, README and screenshots (deferred by the owner
until development is finished).

## Capabilities

### Modified Capabilities

- `contracts`: sign, reservation outcome, duplicate and late replies, cancel a contract, statuses in the list, roles.
- `fleet-vehicles`: reserve and release a vehicle for a contract, duplicate commands.
- `contracts-ui`: sign action and the new states on the detail and the list filter.
- `local-environment`: services in containers reach Kafka; the full-stack flow signs a contract.

## Impact

- `services/contract-service`, `services/fleet-service`: Kafka dependency, V2 migrations, messaging package, handlers,
  sign endpoint, security matcher.
- `gradle/libs.versions.toml`, both services' `build.gradle.kts` and Testcontainers configuration.
- `frontend/remotes/contracts` (`api.ts`, `format.ts`, `List.tsx`, `Detail.tsx`, CSS, tests).
- `docker-compose.yml` (Kafka listener, service env), `frontend/stack-e2e`.
- `docs/adr/0008-*.md`, `docs/adr/0009-*.md`, `docs/events/*.json`, `docs/architecture.md`, `docs/domain.md`,
  `docs/modules/contracts.md`, `docs/modules/fleet.md`, `docs/security.md`, `docs/development.md`.
- customer-service and the gateway: no change.
