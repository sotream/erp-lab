# ADR 0013: Shared messaging library

Status: Accepted, 2026-11-29

## Context

[ADR 0008](0008-transactional-outbox-and-idempotent-consumers.md) and
[ADR 0011](0011-service-to-service-calls-with-client-credentials.md) set the trigger for a shared messaging module: a
third service that needs the outbox relay. Billing's final invoice reply was that third relay
([ADR 0012](0012-vehicle-return-saga.md)), so fleet-service, contract-service and billing-service each held a copy
of the relay, the outbox insert, the error handler and the `processed_event` insert. Only Javadoc differed. This ADR
carries out that decision; the accepted ADRs are not edited.

## Decision

- **Location: `services/messaging`, Gradle project `:services:messaging`, package `lab.erp.messaging`.** The settings
  scan, the Dockerfile and `scripts/test-affected.sh` already handle any project under `services/`, so it needs no
  extra wiring. A top-level `libs/` would need a settings include and a new `test-affected.sh` case.
- **Build: a new convention plugin `erp.java-library`** (toolchain, Spring Boot and Spring Cloud BOMs, JUnit).
  `erp.java-service` builds on it and keeps its `bootJar` settings. The library declares `implementation`
  dependencies only. Services add `implementation(project(":services:messaging"))`.
- **The library holds** `OutboxWriter.append(topic, key, type, fields)` (mandatory transaction, builds `eventId`,
  `type` and `occurredAt`, rejects null parts), `OutboxRelay`, `ProcessedEvents.markProcessed(eventId)` (mandatory
  transaction, `true` on first delivery) and `MessagingConfiguration` (the beans, `@EnableScheduling` and the
  `DefaultErrorHandler` with a 1 s fixed back-off and no attempt limit). A service opts in with
  `@Import(MessagingConfiguration.class)`; there is no auto-configuration.
- **DDL stays per service.** The library ships no SQL: a shared migration would collide with each service's version
  numbers and with the checksums of applied migrations. The required columns are in the Javadoc and in
  [architecture](../architecture.md).
- **Each service keeps its typed `Outbox` facade**, topic constants, `NewTopic` beans, listeners, handlers and
  Flyway migrations. Payload knowledge stays with the owner of the event.
- **Deliberately not extracted, with the point to revisit:**
  - Listener parse and skip. The shared part is one `UUID.fromString` line and one log line, and the rules differ per
    listener. Revisit when a fourth consumer copies it.
  - `UpstreamReader`. One user (billing). It moves when a second service needs service-token reads.
  - Test helpers (`TestJwt`, clock configs, `TestcontainersConfiguration`). Test-only and different per service.
    Revisit when a fix has to land in every copy.
  - Library tests. The library has no own test context; the services' integration tests cover it, and a library
    change runs them through `buildDependents`.
- **The pins found a bug.** The relay published the first rows of a batch but did not mark them sent when a later
  row failed, so they were resent on every retry. All three copies were fixed to mark the confirmed prefix before
  the extraction.

## Consequences

- One copy carries the messaging guarantees. Changing it runs the tests of all three services.
- The relay's WARN line now logs under `lab.erp.messaging.OutboxRelay` instead of `lab.erp.<service>.messaging`. No
  spec or test depends on the logger name; the message text is unchanged.
- A service that loses its `@Import` gets Spring Boot's default error handler and no relay. Its broker-unavailable
  test fails, and code review checks each `MessagingConfig`.
- A row the broker always refuses synchronously (e.g. a record over `max.request.size`) stays unsent and blocks the
  rows behind it on the relay, as before the extraction (pinned by `confirmedPrefixOnly`). Upgrade path: a size check
  at write time, or a dead-letter table.
- The limits of ADR 0008 stay: no dead-letter topic, no outbox pruning, one relay instance, no Kafka transactions.
- Topics, payloads, keys, consumer groups, table DDL and `application.yml` settings do not change.
