# Tasks

Each task is one Conventional Commit on branch `add-contract-signing-saga`, committed by the orchestrator with explicit
paths only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit
tester files. Every implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use` and Java 25,
never read `.env`, stop every server and container they start, and never run `scripts/infra.sh reset` or
`docker compose down -v` on the dev project. Only one agent at a time uses ports 3000-3003, 8080-8083 or Docker. No
README or screenshot tasks (owner decision); docs that describe behaviour change in the same task.

## 1. Messaging foundation

- [x] 1.1 [sonnet] Catalog entries for the Spring Kafka starter (check the Boot 4.2 name), Testcontainers Kafka and
  Awaitility in `gradle/libs.versions.toml`; add them to fleet-service and contract-service, a `KafkaContainer`
  `@ServiceConnection` bean in both test configurations, and `spring.kafka.bootstrap-servers` with the default of
  design D9. Verify: `./gradlew :services:fleet-service:test :services:contract-service:test` green with no test changes
- [x] 1.2 [sonnet] ADR 0008 and ADR 0009 (design D5, D11). Verify: links resolve, lint

## 2. Fleet reserve and release

- [x] 2.1 [sonnet][tester] Fleet tests for every new `fleet-vehicles` scenario: `VehicleReservationTests` with a test
  producer and consumer and Awaitility, the event-field check against `docs/events`, the malformed-message log-capture
  check, relay retry and rollback, and the existing 409 for API moves out of `LEASED`. Verify: red
- [x] 2.2 [sonnet] Fleet messaging: V2 outbox and processed_event tables, relay, dedupe, listener, error handler,
  topics (design D5), and `docs/events/VehicleReserved.json` and `VehicleReservationRejected.json`. Verify: the relay,
  dedupe, malformed-message and event-field tests green
- [x] 2.3 [sonnet] Fleet reserve and release: V2 holder column and check, handler, `contractId` on the vehicle
  response (design D6); update `docs/modules/fleet.md` and the events and outbox part of `docs/architecture.md`.
  Verify: all fleet tests green, `scripts/test-affected.sh`

## 3. Contract signing

- [x] 3.1 [sonnet][tester] Contract tests for "Sign a contract", "Reservation outcome", "Duplicate and late replies",
  "Contract events and outbox" and the changed cancel, find and role scenarios: injected clock in Europe/Berlin,
  deterministic reply-vs-cancel races, log capture, event fields against `docs/events`. Verify: red
- [x] 3.2 [sonnet] Contract messaging: V2 outbox and processed_event tables, relay, dedupe, listener, error handler,
  topics (design D5), and `docs/events/ReserveVehicle.json` and `ReleaseVehicle.json`. Verify: the relay, dedupe,
  malformed-message and event-field tests green
- [x] 3.3 [sonnet] Contract saga: V2 statuses and signed columns, sign endpoint and security matcher, cancel changes,
  reply handler (design D3, D7); update `docs/modules/contracts.md`, `docs/domain.md` (saga sequence, contract state
  machine, customer-service not involved) and `docs/security.md` (sign role). Verify: all contract tests green,
  `scripts/test-affected.sh`

## 4. Contracts remote

- [x] 4.1 [sonnet][tester] Vitest and Playwright for "Sign from the detail" and the changed "Contract list and
  detail" (fake or mocked timers for the poll), with audit entries for the signing, signed and cancel-contract states.
  Verify: red
- [x] 4.2 [sonnet] Implement design D8 in `frontend/remotes/contracts`. Verify: contracts unit and e2e (audit
  included), lint, typecheck

## 5. Full stack

- [x] 5.1 [sonnet][tester] Full-stack tests: Kafka reachable from the services in `scripts/infra.test.sh --app` and the
  sign and cancel flow in `frontend/stack-e2e`. Verify: only the new tests fail
- [x] 5.2 [sonnet] Compose Kafka listener, service env and `depends_on` (design D9); note the Kafka listener in
  `docs/development.md`. Verify: `scripts/infra.test.sh --app` exits 0 and no `erp-lab-test` containers remain
- [x] 5.3 [haiku] `docs/development.md`: `pnpm -C frontend dev` starts the shell and all three remotes, not only Fleet.
  Verify: the doc matches the `dev` script in `frontend/package.json`

## 6. Checks

- [x] 6.1 [sonnet] Security review of the branch (sign roles, no names or amounts in event payloads or logs, payloads
  carry only ids). It only records findings; each fix becomes its own `fix:` task with a test. Verify: findings listed.
  Findings: Kafka PLAINTEXT published on 0.0.0.0 (6.2); replies ignore `vehicleId` (6.3); fleet-service logs Postgres
  "Failing row" text (6.4). Accepted as known limits: `processed_event` is never pruned, and the unlimited
  `FixedBackOff` has no recoverer (no non-transient path reaches it today); both need broker access, which 6.2 narrows
- [x] 6.2 [sonnet][tester] then [sonnet] `fix:` publish the Kafka host listener on `127.0.0.1` only. Test:
  `scripts/infra.test.sh` asserts `host_ip: 127.0.0.1` for the kafka port in `docker compose config`. Verify:
  `scripts/infra.test.sh --app`
- [x] 6.3 [sonnet][tester] then [sonnet] `fix:` `VehicleReserved` and `VehicleReservationRejected` change a contract
  only when `vehicleId` matches the contract's vehicle; otherwise the event is ignored. Test: `ContractSigningTests`,
  a wrong `vehicleId` leaves the contract `SIGNING`. Verify: contract-service tests
- [x] 6.4 [sonnet][tester] then [sonnet] `fix:` fleet-service silences `org.hibernate.orm.jdbc.error` and
  `SqlExceptionHelper` like contract-service. Test: a forced `vehicle_holder_check` violation logs no VIN. Verify:
  fleet-service tests
- [x] 6.5 [orchestrator] Run `./gradlew test --rerun-tasks`, `scripts/test-affected.sh --full`, `pnpm -C frontend lint`
  and `scripts/infra.test.sh --app`; verify all pass

## Workflow follow-up

- Push `add-contract-signing-saga` and open a PR into `main`. The owner merges. Then archive.
