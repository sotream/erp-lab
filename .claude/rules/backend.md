---
paths:
  - "services/**"
  - "build-logic/**"
  - "gradle/**"
  - "*.gradle.kts"
---

# Backend rules

- Every service applies the `erp.java-service` convention plugin. Do not configure toolchain, JUnit or Spring Boot
  plugins in a service build file. Shared backend code is a library project under `services/` (today
  `services/messaging`, package `lab.erp.messaging`) that applies `erp.java-library`; a service adds
  `implementation(project(":services:messaging"))` and `@Import(MessagingConfiguration.class)`.
- Versions come only from `gradle/libs.versions.toml`. No version literals in build files.
- Package root: `lab.erp.<service>`. Package by feature (`vehicle`, `contract`), not by layer.
- Money is `BigDecimal` with scale 2 and `RoundingMode.HALF_EVEN`, stored as `numeric(19,2)`. Never `double`.
  Currency is EUR only, so do not model a currency field.
- Time: `Instant` for timestamps, `LocalDate` for business dates (due date, contract start). Inject a `Clock`, never
  call `now()` directly, so tests can fix time.
- Schema changes only through Flyway migrations (`V<n>__<what>.sql`). Never edit an applied migration.
- Each service owns its database. No cross-service SQL, no shared tables. Services talk over Kafka or HTTP through
  the gateway.
- Events: write to the outbox table in the same transaction as the state change. Consumers are idempotent: record
  the processed event id and skip duplicates.
- Validate input at the controller with Bean Validation. Errors are `ProblemDetail` (`application/problem+json`).
- Observability: new log lines, span attributes and metric tags carry ids, never personal data or amounts. Own metrics are named `erp.*`.
- Tests: integration tests use Testcontainers without reuse. Ryuk removes the containers when the JVM exits, so
  nothing is left running. Never call `.withReuse(true)`. Prefer one realistic integration test over
  many mocks. Run them with `scripts/test-affected.sh`.
