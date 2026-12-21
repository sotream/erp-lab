# Proposal

## Why

fleet-service, contract-service and billing-service each hold a copy of the same outbox writer, outbox relay, Kafka
error handler and dedupe insert. ADR 0008 said this code moves to a shared module when a third service needs it, ADR
0011 set the trigger (a third service with an outbox relay), and ADR 0012 records that Billing's relay reached it and
that the owner approved the extraction as its own change. A fix to the relay now has to land three times.

## What Changes

- New Gradle library `services/messaging` (package `lab.erp.messaging`) with the generic messaging code: the outbox
  writer (envelope `eventId`, `type`, `occurredAt` plus the insert), the outbox relay, the consumer error handler
  with unlimited retry, and the `processed_event` dedupe insert.
- New convention plugin `erp.java-library` in `build-logic`; `erp.java-service` builds on it.
- fleet-service, contract-service and billing-service depend on the library and delete their copies. Each keeps its
  own topics, payload fields, keys, listeners, parse rules and Flyway migrations.
- Not extracted: listener parse and skip code, Billing's `UpstreamReader`, and the copied test helpers (`TestJwt`,
  clock configs, `TestcontainersConfiguration`).
- New ADR 0013 records the extraction and what stays copied.
- No behaviour change: same tables, topics, payloads, retry and logging. No migration, no API change.

## Capabilities

### New Capabilities

- `messaging`: the guarantees every service that publishes or consumes Kafka messages keeps: the message commits with
  the state change, the relay marks only the confirmed prefix sent, transient consumer failures retry without limit,
  malformed messages are skipped and logged by position only, and a duplicate event applies once. The domain specs
  already state parts of this per service; this capability states it once, so the refactor has one contract to
  keep.

### Modified Capabilities

None. Domain requirements do not change.

## Impact

- Code: `build-logic/`, new `services/messaging/`, the `messaging` packages and dedupe call sites of fleet-service,
  contract-service and billing-service. customer-service and the gateway are untouched.
- Build: `settings.gradle.kts` already includes every `services/*` directory with a build file, the Dockerfile copies
  the whole repo, and `scripts/test-affected.sh` maps a library change to `buildDependents`. None of them change.
- Docs: `docs/architecture.md`, `docs/development.md`, `docs/modules/billing.md`, ADR 0013, `.claude/rules/backend.md`
  and the layout line in `CLAUDE.md`.
- Tests: existing service tests prove the refactor; a few pins are added where a guarantee had no test.
