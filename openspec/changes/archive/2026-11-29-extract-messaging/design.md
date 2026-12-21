# Design

## Context

See proposal.md for why. Today, per service (`lab.erp.<svc>.messaging`):

| Piece | fleet | contract | billing | Same? |
| --- | --- | --- | --- | --- |
| `OutboxRelay` (poll 500 ms, 100 rows, `for update skip locked`, wait in `seq` order, mark the confirmed prefix, 30 s tx, 10 s per send) | yes | yes | yes | identical, only Javadoc differs |
| `Outbox` insert (fresh `eventId`, `type`, `occurredAt` from `Clock`, `LinkedHashMap` to JSON, insert into `outbox`) | `reply(...)` | `command`, `reserve`, `event` x2 | `event(...)` | envelope and insert identical; fields, topic and key differ |
| `DefaultErrorHandler(FixedBackOff(1000, UNLIMITED))`, log level WARN | yes | yes | yes | identical |
| `@EnableScheduling` | MessagingConfig | MessagingConfig | application class (billing job) | |
| `NewTopic` beans and topic constants | own topics | own and fleet topics | own and contract topics | service-specific |
| `insert into processed_event ... on conflict do nothing` | CommandDispatcher | ReplyEventHandler | ContractEventHandler `dedupe()`, plus two `exists` reads | insert identical; billing reads are its own |
| Listener: parse, `uuid(node, field)`, `Skipping malformed message {}-{}@{}` | 1 listener | 2 listeners | 1 listener (plus its own skip lines) | shape alike, rules differ |
| DDL `outbox`, `outbox_unsent_idx`, `processed_event` | V2 | V2 | V1 and V2 | identical columns |

Build facts that shape the approach:

- `settings.gradle.kts` includes every `services/*` directory that has a `build.gradle.kts`.
- `scripts/test-affected.sh` maps a change under `services/<project>/` to `./gradlew :services:<project>:buildDependents`,
  and its spec already has a "Change in a shared library" scenario.
- `infra/docker/spring-service.Dockerfile` copies the whole repo and runs `:services:<svc>:bootJar`.
- `erp.java-service` applies Spring Boot and disables the plain `jar`, so a library cannot use it.

## Goals / Non-Goals

**Goals:**

- One copy of the code that carries the messaging guarantees (specs/messaging): writer envelope and insert, relay,
  error handler, dedupe insert.
- No behaviour change. Existing service tests stay unchanged and green; they are the proof.

**Non-Goals:**

- No dead-letter topic, outbox pruning, multi-instance relay, or Kafka transactions (ADR 0008 limits stay).
- No change to topics, payloads, keys, consumer groups, table DDL or `application.yml` settings.
- No auto-configuration, no properties for poll interval, batch size or backoff (values never change).

## Decisions

### D1. Location: `services/messaging`, project `:services:messaging`, package `lab.erp.messaging`

The settings scan, the Dockerfile and `test-affected.sh` already handle any Gradle project under `services/`, so the
library costs zero wiring there. A top-level `libs/` would need a settings include and a new `test-affected.sh` case
plus its self-test. Rejected for that cost.

### D2. Build: new convention plugin `erp.java-library`

`build-logic/src/main/kotlin/erp.java-library.gradle.kts` applies `java-library` and `io.spring.dependency-management`,
sets the toolchain from the catalog, imports the Spring Boot BOM (`SpringBootPlugin.BOM_COORDINATES`) and the Spring
Cloud BOM, and sets up JUnit. `erp.java-service` applies `erp.java-library` plus `org.springframework.boot` and keeps
its `bootJar`/`jar` settings, so toolchain and BOM stay in one place. The library's build file declares only
dependencies, all as `implementation` (not `api`; every service already declares the starters it needs): the
catalog's `spring-boot-starter-kafka` and `spring-boot-starter-jackson`, and a new version-less catalog entry
`spring-jdbc = { module = "org.springframework:spring-jdbc" }` (BOM-managed). Services add
`implementation(project(":services:messaging"))`.

Rejected: applying `erp.java-service` to the library and re-enabling `jar` (a service plugin on a non-service);
configuring the toolchain in the library build file (breaks the backend rule).

### D3. What the library contains

- `OutboxWriter` with one method, `append(String topic, String key, String type, Map<String, String> fields)`,
  `@Transactional(propagation = MANDATORY)`. It builds `eventId`, `type`, `occurredAt`, then the given fields in
  the map's insertion order (facades pass a `LinkedHashMap`), and runs the existing insert. It rejects a null key,
  type, field name or field value with an exception instead of skipping it silently, so a facade must leave an
  optional field out of the map rather than pass null. Fleet's `reply` (today null `reason`/`returnId` are skipped
  by `if`) builds its map without null entries, as contract-service's `insert` does. Its Javadoc lists the required
  `outbox` columns.
- `OutboxRelay`, moved verbatim (keeps its `ponytail:` note).
- `ProcessedEvents.markProcessed(UUID eventId)`, `MANDATORY`, returns `true` when the row was inserted (first
  delivery) and `false` for a duplicate. Javadoc lists the required `processed_event` columns. `MANDATORY` is safe:
  every call site already runs in a `@Transactional` method (fleet `CommandDispatcher.dispatch`, contract
  `ReplyEventHandler.handle`, billing `ContractEventHandler` `signed`/`cancelled`/`returned`/`returnedKnown`).
- `MessagingConfiguration`: `@Configuration @EnableScheduling`, registers the three beans above and the
  `DefaultErrorHandler` bean exactly as today (`FixedBackOff(1000, UNLIMITED_ATTEMPTS)`, log level WARN).

The beans need `JdbcTemplate`, `JsonMapper`, `KafkaTemplate<String, String>` and `Clock`, which every user already
has. A second `@EnableScheduling` in billing is harmless.

### D4. Services opt in with `@Import(MessagingConfiguration.class)`

Each service's `MessagingConfig` adds the import and drops its error handler bean and `@EnableScheduling`. Explicit
and greppable; a missing import makes the service's broker-unavailable test fail, because no relay runs. Rejected:
Spring Boot auto-configuration (an imports file and conditions for three known users) and widening component scan
to `lab.erp` (pulls in anything under that root).

### D5. What stays in each service

- Its typed `Outbox` facade keeps its name and public methods (`reply`, `command`, `reserve`, `event`) and only
  builds the field map, topic and key before calling `OutboxWriter.append`. Call sites and tests do not change, and
  payload knowledge stays with the owner.
- Topic constants and `NewTopic` beans, listeners and their parse rules, handlers, billing's `exists` reads.
- Flyway migrations. The DDL stays in each service's existing migration; nothing is added or edited. The library
  does not ship SQL: a shared migration would collide with each service's version numbers and with the checksums of
  applied migrations. The column contract lives in the writer's and dedupe's Javadoc and in `docs/architecture.md`.

### D6. Not extracted

- **Listener parse and skip.** The shared part is one `UUID.fromString` line and one log line. Each parse has its own
  types and rules, and moving the log line would change the logger name and hide the "no payload" rule from the
  listener reader. Revisit when a fourth consumer copies it.
- **`UpstreamReader`.** One user (billing). Moves when a second service needs service-token reads.
- **Test helpers** (`TestJwt` x4, `SettableClockConfig`/`MutableClock`/`FixedClockConfig`,
  `TestcontainersConfiguration` x4). Test-only, they differ per service (customer has no Kafka, clocks differ), and a
  drifted copy cannot break production. A `java-test-fixtures` project would cost a new project and wiring in four
  services for about 150 lines. Stay copied; revisit when a fix has to land in every copy.
- **Library tests.** The library gets no own test context: it would need Postgres, Kafka and a Spring app, i.e. a
  fifth copy of the test setup. The three services' integration tests cover it, and a library change runs them via
  `buildDependents`.

### D7. Order: library, then fleet, contract, billing

One commit each. The library commit adds code no service uses yet, so nothing changes behaviour; each service commit
switches one service and runs its full test suite. A failure points at one service.

### D8. Test coverage before the refactor

| Guarantee (specs/messaging) | fleet | contract | billing |
| --- | --- | --- | --- |
| Rollback publishes nothing | `rollbackLeavesNoReply` | `rollbackLeavesNoEvent` and the sign rollback tests | `rollbackLeavesNoReply` |
| Envelope fields | `eventFields` | `eventFields` | `replyFields` |
| Broker unavailable | `brokerUnavailable` (oversized row) | `brokerUnavailable` (paused broker) | `brokerUnavailable` (paused broker) |
| Confirmed prefix | **pin** | covered by fleet pin (same relay; task 2.1 diffs the three copies) | same as contract |
| Transient retry | **pin**: handling fails at least 3 s, then succeeds once; a later message waits | covered by fleet pin (same handler bean after the switch) | `ServiceTokenReadTests` |
| Malformed skip logs position | **pin** (payload absence only today) | **pin** (payload absence only today) | `malformedEvent` asserts topic and offset; **pin** partition |
| Duplicate applies once | `sameCommandTwice` | `duplicateReply` | `sameEventTwice` |
| Recording rolls back with the change | `rollbackLeavesNoReply` (forced rollback, then the retry applies) and the transient-retry pin | covered by the fleet tests (same `ProcessedEvents` insert, called inside the handler's transaction) | same as contract |

The tester adds the pins marked above: in fleet-service the confirmed-prefix pin (it already builds an oversized row
the producer rejects) and the transient-retry pin; the topic, partition and offset assertion in the malformed tests of
fleet-service and contract-service, and the partition in billing's `malformedEvent`. One fleet pin covers the relay
for all three services because the copies are identical except package and Javadoc, which task 2.1 checks by diff
before any copy is deleted. These pass on today's code:
the task is "green before and after", not red-first.

## Risks / Trade-offs

- [A service silently keeps Spring Boot's default error handler (finite retries) if the import is lost] → the import
  also brings the relay, so `brokerUnavailable` fails; code review checks each `MessagingConfig`.
- [Bean name clash: a service still defines `errorHandler`] → the service commit deletes it; context start fails
  loudly on a clash.
- [Changing `erp.java-service` touches every service build] → the library commit runs all backend tests (a
  `build-logic` change does that in `test-affected.sh`), and `scripts/infra.test.sh --app` builds the images.
- [Logger names change for the relay's WARN line (`lab.erp.messaging.OutboxRelay`)] → not part of any spec or
  test; the message text stays the same.

## Migration Plan

No data or deploy steps: same tables, topics and payloads. Rollback is a revert of the service commits.
