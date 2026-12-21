# Tasks

Each task is one Conventional Commit on branch `add-observability`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit
tester files; a test that looks wrong goes back to the tester. Every implementation task gets a `code-reviewer` pass
before commit. Agents run `nvm use` and Java 25, never read `.env`, stop every server and container they start, and
never run `scripts/infra.sh reset` or `docker compose down -v` on the dev project. Only one agent at a time uses ports
3000-3004, 3200, 3300, 8080-8084, 9090 or Docker. No README or screenshot tasks (owner decision); docs that describe
behaviour change in the same task. Where the design says a Boot 4.2 or Spring Cloud Gateway name is "confirmed in
task X", that task checks the reference docs and records the name in a code comment next to its use.

## 1. Decision

- [x] 1.1 [sonnet] `docs/adr/0014-observability.md` (Status, Context, Decision, Consequences) from design D1, D2, D3,
  D5 and D7: Micrometer Tracing with the OTel bridge and OTLP export switched per environment, `traceparent` stored
  with the outbox row and the `outbox send` span, no traces for relay ticks and probes, ECS structured logs in
  containers, exposure `health,prometheus` on the main port and never through the shell, query strings stripped
  from every span (D9), each with the rejected alternatives. `docs/security.md`: a "Traces, metrics and logs" section (ids only; no names, emails, birth dates,
  amounts or damage text in span attributes, metric tags or log lines; `/actuator/prometheus` open on the app ports,
  not on the shell origin) and Known limits lines for the client-chosen trace id and the metrics on the published
  service ports. `.claude/rules/backend.md`: one rule line (new log lines, span attributes and metric tags carry ids,
  never personal data or amounts; own metrics are named `erp.*`). Commit `docs: record the observability decisions`.
  Verify: every relative link in ADR 0014 resolves (`for l in $(grep -oE '\]\([^)#:]+' docs/adr/0014-*.md | cut
  -c3-); do test -e "docs/adr/$l" || echo "broken: $l"; done` prints nothing).

## 2. Traces, logs and endpoints

- [x] 2.1 [sonnet][tester] Tests for the `observability` requirements per design D11 (opt the test contexts into
  tracing with the Boot 4.2 annotation; capture spans with an in-memory OTel exporter bean). Add the test-scope
  dependencies to `gradle/libs.versions.toml` and the five build files (`opentelemetry-sdk-testing` and whatever the
  Boot 4.2 tracing and metrics test annotations need), so the tests compile and fail for the right reason. Pin the
  HTTP server metric name and the gateway per-route metric name and tags from the Boot 4.2 and Spring Cloud Gateway
  2026.0 docs, in a comment next to the assertion. Gateway (a stub backend
  records request headers: incoming `traceparent` continued with the same trace id, a new one when none comes; one
  access line with route `fleet`, method, status, duration and trace id and without the id or `/api/fleet`; anonymous
  `/actuator/prometheus` 200 with a series for route id `fleet`; `/actuator/env`, `beans`, `loggers`, `metrics` answer
  404 or 401; `GET /api/customers?q=<last name>` routed to a stub leaves the name and the query string out of every
  gateway span); fleet-service (a log line written inside a request carries its trace id; with
  `logging.structured.format.console=ecs` a line parses as JSON with `fleet-service`, level, message and trace id;
  anonymous `/actuator/prometheus` 200 with an HTTP series for `/api/fleet/vehicles/{id}`; the other endpoints answer
  404 or 401; no exported span for health and prometheus calls; no UUID tag value after requests with ids; a recorded return
  leaves its damage text and amount out of spans, logs and the `VehicleReturned` record); customer-service (a
  registered person's names, email and birth date in no span attribute, span name or log line; `GET
  /api/customers?q=<last name>` leaves the name and the query string out of every span; the call to the Fleet
  stub carries the request's trace id); contract-service (the call to the customer stub carries the trace id);
  billing-service (the existing `HttpServer` stub sees the listener's trace id on the contract and the return read).
  Verify: red (`scripts/test-affected.sh`), and the tests compile.
- [x] 2.2 [sonnet] Design D1, D5 (structured logging part), D6, D7 and D9 for the four services: catalog entries,
  `erp.java-service` dependencies (remove the now duplicate actuator lines), the copied `application.yml` block
  (exposure, sampling 1.0, export switch from `ERP_TRACING_EXPORT` defaulting to off and `ERP_OTLP_TRACES_URL`,
  actuator observations off, `http.server.requests` histogram, and in the three Kafka services the template and
  listener observation switches of D4), the query-stripping `ObservationFilter` of D9 in each service,
  `/actuator/prometheus` in each `SecurityConfig` `permitAll`, and
  `FleetClient`, `CustomerServiceClient` and `UpstreamReader` built from the injected `RestClient.Builder`. Docs:
  `docs/development.md` "Logs and traces" (text logs with the trace id under `bootRun`, JSON in containers, how to
  find one request's lines by trace id with `docker compose logs`). Commit `feat: trace requests and expose metrics in
  the services`. Verify: the 2.1 service tests green, `scripts/test-affected.sh` (the `build-logic` change runs all
  backend tests) green.
- [x] 2.3 [sonnet] Design D5 and D7 for the gateway: exposure and the yml block, `/actuator/prometheus` in the
  `pathMatchers`, `spring.reactor.context-propagation=auto` (check that `io.micrometer:context-propagation` is on the
  gateway runtime classpath with `./gradlew :services:gateway:dependencies --configuration runtimeClasspath`; add a
  catalog entry and dependency if it is not transitive), the query-stripping `ObservationFilter` of D9, the access `GlobalFilter` (logger
  `lab.erp.gateway.access`), the per-route request metric left on (name confirmed against Spring Cloud Gateway
  2026.0). Docs: the access line in `docs/development.md` "Logs and traces". Commit `feat(gateway): trace routed
  requests and write an access line`. Verify: the 2.1 gateway tests green, `scripts/test-affected.sh` green.

## 3. Traces through Kafka and the outbox backlog

- [x] 3.1 [sonnet][tester] Tests for every scenario of the `messaging` delta per design D11: contract-service (sign
  with a `traceparent` of trace id T, the test consumer on `fleet.vehicle-commands` sees T on `ReserveVehicle`; a test
  producer sends `VehicleReserved` with trace id T2 and `ContractSigned` on `contract.contract-events` carries T2; a row
  inserted with no trace context is sent and marked sent with a `traceparent` of a new trace id); fleet-service (a
  row of trace id T that the broker refuses, as in `brokerUnavailable`, carries T once fixed and sent;
  `erp_outbox_unsent` 0, then 1 while that row is stuck, then 0; no span exported over several relay intervals with an
  empty outbox; a consumer lag series for `fleet.vehicle-commands` once the listener has an assigned partition and
  has polled, awaited with Awaitility, which pins the series name); contract-service and billing-service (one
  `erp_outbox_unsent` series at 0 each). Verify: red.
- [x] 3.2 [sonnet] Design D2, D3 and D4 and the outbox gauge of D8: the three migrations, `traceparent` in
  `OutboxWriter` and its Javadoc, the `outbox send` span in `OutboxRelay`, the `ObservationPredicate` and the
  `erp.outbox.unsent` gauge in `MessagingConfiguration`, the tracing API dependency of the library (the Kafka
  observation switches already landed in 2.2). Docs: the outbox column list and one sentence
  on trace propagation in `docs/architecture.md`; the `traceparent` column and the gauge in the "Shared backend code"
  section of `docs/development.md`. Commit `feat(messaging): carry the trace through the outbox and measure the
  backlog`. Verify: the 3.1 tests green, no existing test changed (`git diff --stat HEAD -- 'services/*/src/test'`
  shows only tester files), `scripts/test-affected.sh` green.

## 4. Saga gauges

- [x] 4.1 [sonnet][tester] Tests for "Saga states are measured": contract-service (contracts put in `SIGNING`,
  `RETURNING` and `SIGNED` through the API and the test producer; `erp_saga_contracts` per status, and one lower for
  `SIGNING` after a contract is signed); billing-service (three `OVERDUE` invoices through the job with the settable
  clock, `erp_invoices_overdue` 3, then 2 after a payment). Verify: red.
- [x] 4.2 [sonnet] Design D8 domain gauges, same pattern as the 3.2 outbox gauge: `erp.saga.contracts` with tag
  `status` for `SIGNING` and `RETURNING` in contract-service, `erp.invoices.overdue` in billing-service. Docs: one line
  each in `docs/modules/contracts.md` and `docs/modules/billing.md` naming the gauge. Commit `feat: measure saga
  states`. Verify: the 4.1 tests green, `scripts/test-affected.sh` green.

## 5. Observability stack in compose

- [x] 5.1 [sonnet][tester] `scripts/infra.test.sh` for every `local-environment` scenario of this change: static
  (default run, `docker compose config` with `--env-file /dev/null`): prometheus, tempo and grafana only under profile
  `observability`, published on `127.0.0.1` with defaults 9090, 3200, 3300; the five app services have
  `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` and `ERP_TRACING_EXPORT` defaulting to false. Live, in a new `--observability`
  mode: `infra up --observability`, all healthy; Prometheus `/api/v1/targets` lists the five jobs all up; one
  `erp_outbox_unsent` series each for fleet, contract and billing; Grafana `/api/dashboards/uid/erp-lab` (admin from
  `.env`) has the seven panels and both data sources pass their health check; a signed-in `GET /api/fleet/vehicles` on
  the shell origin with a fixed `traceparent` is found in Tempo `/api/traces/<id>` with services `gateway` and
  `fleet-service` within 30 s and in a JSON access line of `docker compose logs gateway`; `/actuator/prometheus` and
  `/api/actuator/prometheus` on the shell origin carry no metric series; `stop` leaves no container. Metrics are read
  only through the Prometheus API or `docker compose exec`, never on a service host port (harden-platform removes
  them). `--observability` mode runs only these checks plus the static ones, not the `--app` scenarios. Static:
  `scripts/infra.sh up --app --observability` exits 1 with the usage line. In `--app` mode:
  no prometheus, tempo or grafana container, and no "export" error in the app logs. Update the header comment (names
  and port vars). Verify: red (`scripts/infra.test.sh --observability`), the static part runs in seconds.
- [x] 5.2 [sonnet] Design D10: `infra/observability/` (Prometheus, Tempo, Grafana provisioning and the `erp-lab`
  dashboard with the seven panels), the three compose services with pinned image tags, healthchecks, no volumes, and
  Grafana `depends_on` prometheus and tempo with `service_healthy`, the env vars on the five app services, `scripts/infra.sh` with the usage text `usage: scripts/infra.sh up [--app | --observability] | stop | reset`,
  `up --observability` (app and observability profiles), `up --app --observability` rejected with that line and exit
  1, and `--profile observability` on `stop` and `reset`, `PROMETHEUS_PORT`, `TEMPO_PORT`, `GRAFANA_PORT` and
  `GRAFANA_ADMIN_PASSWORD` in `.env.example`. Docs: `docs/development.md` (the three rows in the local infrastructure
  table, an "Observability" subsection: start, URLs, sign in to Grafana, find a trace by id, what `stop` deletes) and an
  observability line in `docs/architecture.md`. Commit `feat(infra): add the observability compose profile`. Verify:
  `scripts/infra.test.sh`, `scripts/infra.test.sh --app` and `scripts/infra.test.sh --observability` green, every
  command in the new docs runs as written.

## 6. Security review

- [x] 6.1 [sonnet] Security review of the branch against the specs and `docs/security.md`: personal data and amounts
  in span attributes, span names, metric tags, log lines and Kafka headers (grep the captured outputs of 2.1 and 3.1
  and the live Tempo trace of 5.1), actuator exposure on every app, the shell and gateway routes, loopback binding and
  credentials of the three new containers, Grafana sign-up and anonymous access, the client-chosen trace id, query strings (customer search `q`) absent from
  server, gateway and client spans, Tempo's
  OTLP port reachable only inside the network. Findings go into this file as tasks 6.2 onwards (one fix per commit,
  tagged and with a Verify line); no findings means a note under 6.1. Verify: the review notes are in the PR
  description.
  Review notes: no finding at confidence 7 or higher. Checked query stripping, span names, metric tags, the
  access line, actuator exposure and matchers, shell and gateway routes, traceparent from client and DB, gauge SQL,
  container binding, Grafana access, Tempo OTLP port, `infra.sh` flags. One note below the threshold becomes 6.2.
- [x] 6.2 [sonnet] Handled 500s record the exception on the server span (Spring 7.1 `recordHandledException`, OTel
  `span.error(e)`), so `exception.message` and the stack trace reach Tempo; a Postgres constraint message ("Failing
  row contains (...)") would carry personal data. Keep only the exception type on spans: drop `exception.message` and
  `exception.stacktrace` in every app (one `SpanProcessor` or tracing handler per app, same place as the query filter).
  Test (tester first): a request that ends in the last-resort 500 handler exports a span with `exception.type` and
  without `exception.message` or a stack trace. Commit `fix: keep exception messages out of spans`. Verify: the new
  test green, `scripts/test-affected.sh` green.
  Outcome: no code change. The last-resort handlers return a `ResponseEntity`, so Spring does not record the
  exception on the observation; the span has no exception event. `ExceptionSpanTests` (customer-service) stays as a
  guard: a 500 exports no message, no stack trace and no `exception.message`/`exception.stacktrace` key.

## 7. Checks

- [x] 7.1 [orchestrator] `scripts/test-affected.sh --full`, `scripts/infra.test.sh`, `scripts/infra.test.sh --app`,
  `scripts/infra.test.sh --observability`, `npx -y @fission-ai/openspec validate add-observability --strict`. Verify:
  all green.

## Workflow follow-up

- Code review of the whole branch, PR into `main` (owner merges), then archive the change.
- Coordinate the merge order with `harden-platform` (design Risks): the second branch rebases on the first.
