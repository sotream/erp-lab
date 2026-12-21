# Design

## Context

See proposal.md for why. Today:

| Piece | State |
| --- | --- |
| Actuator | starter in all five apps, exposure `health` only; each `SecurityConfig` permits `/actuator/health` |
| Logs | Spring Boot default console pattern; no MDC, no tracing |
| Kafka | `KafkaTemplate<String, String>` used only by `OutboxRelay` (`services/messaging`); `@KafkaListener` in fleet (1), contract (2), billing (1); customer-service has no Kafka |
| Relay | `@Scheduled(fixedDelay = 500)` in one transaction, sends `topic, key, payload`, no headers |
| `outbox` table | `seq, event_id, topic, message_key, payload, created_at, sent_at`; fleet V2, contract V2, billing V2 |
| HTTP clients | `FleetClient` (customer), `CustomerServiceClient` (contract), `UpstreamReader` (billing) build with the static `RestClient.builder()`, so they would not get Boot's observation registry |
| Build | `erp.java-service` (Boot plugin over `erp.java-library`) is applied by all five apps; `services/messaging` applies `erp.java-library` |
| Compose | profile `app` for the apps; Keycloak and Kafka host ports on loopback; services published on all interfaces (harden-platform changes that) |
| Shell | nginx and the dev server proxy only `/api`, `/oauth2`, `/login`, `/logout` and the `/auth` allowlist |

## Goals / Non-Goals

**Goals:**

- One trace id from the gateway through HTTP and Kafka hops, including the outbox delay.
- The smallest set of shared pieces: one build convention, the messaging library, copied yml blocks.

**Non-Goals:**

- No log shipping or storage (Loki), no alert rules, no browser (RUM) tracing, no exemplars, no JDBC spans.
- No change to topics, payloads, APIs, the UI, or the outbox delivery guarantees.
- No tracing of Keycloak, nginx or Postgres.

## Decisions

### D1. Tracing: Micrometer Tracing with the OpenTelemetry bridge, exported over OTLP HTTP

Spring Boot 4's `spring-boot-starter-opentelemetry` brings the Micrometer Tracing OTel bridge, the OTel SDK and the
OTLP exporter. Observations already built into Spring MVC, WebFlux, `RestClient`, Spring Kafka and Spring Cloud
Gateway become spans; W3C `traceparent` is the default propagation. Sampling probability 1.0 (dev stack, low volume).

Export is off by default and switched on per environment, so `bootRun`, tests and `up --app` never try to reach a
missing Tempo (local-environment "App stack without the profile"). The export switch is
`management.tracing.export.otlp.enabled: ${ERP_TRACING_EXPORT:false}`. The endpoint key is
`management.opentelemetry.tracing.export.otlp.endpoint`, fed from `ERP_OTLP_TRACES_URL` (compose: `http://tempo:4318/v1/traces`).
The global `management.tracing.export.enabled` stays at its default: in Boot 4.2, `false` also installs a noop
propagator, which breaks `traceparent`. OTLP metrics push is off (`management.otlp.metrics.export.enabled: false`);
Prometheus scrapes instead.

Rejected: the OpenTelemetry Java agent (a second instrumentation model next to Micrometer, a JVM flag in the shared
Dockerfile, and it bypasses Spring's observation conventions that the PII rule relies on); Zipkin (Tempo was the
owner's choice and speaks OTLP).

### D2. Trace across the outbox: store `traceparent` with the row

`OutboxWriter.append` reads the current trace context with the Micrometer `Tracer` and `Propagator` and stores the
W3C `traceparent` string in a new nullable column `outbox.traceparent text` (null when no span is current). The relay
selects the column; for a row with a value it extracts the context, starts one span named `outbox send` as its child,
and calls `kafka.send` inside that span's scope. Spring Kafka's template observation (on, D4) then creates the
producer span as a child and writes the `traceparent` header. A row without a value is sent inside a fresh
`outbox send` span, so it gets a new trace (messaging "Row without a trace context"). The span ends when `send`
returns; the relay's wait for the broker is unchanged.

Migrations (one per service, never editing an applied one): `V5__outbox_traceparent.sql` in fleet-service and
contract-service, `V3__outbox_traceparent.sql` in billing-service, each `alter table outbox add column traceparent
text;`. Old rows stay null and are sent in new traces. The column lists in `OutboxWriter`'s Javadoc and in
`docs/architecture.md` add `traceparent`.

The library depends on `io.micrometer:micrometer-tracing` and `io.micrometer:micrometer-core` (BOM-managed), and
`MessagingConfiguration` takes `Tracer` and `Propagator` beans, which every service has through the starter (D6).

Rejected: sending synchronously inside the writer's transaction (breaks ADR 0008); a Kafka producer interceptor that
injects the current context (the relay thread has no context of the original request); storing trace and span id in
two columns (the `traceparent` string is the standard carrier and round-trips through the `Propagator` unchanged);
copying `tracestate` (nothing sets it here).

### D3. Relay ticks create no traces

Spring's `@Scheduled` observation would make one trace per relay tick (every 500 ms, three services). The library
registers an `ObservationPredicate` (`skipRelayTicks` in `MessagingConfiguration`) that drops `tasks.scheduled.execution`
observations whose target is `OutboxRelay`. Billing's daily job keeps its trace. Boot 4.2 has no actuator observation
property: each app has an `ObservationPredicate` (`skipActuator`) that skips server observations for `/actuator` and
`/actuator/**` (observability "Probes create no traces"). Spring Security observations are off
(`management.observations.enable.spring.security: false`), otherwise every scrape would create a root trace.

### D4. Kafka spans and consumer lag

Each Kafka service's `application.yml` sets the template and listener observation switches
(`spring.kafka.template.observation-enabled`, `spring.kafka.listener.observation-enabled`). The listener observation
extracts `traceparent` from the record, so the handler, its logs and its outbox rows run in the producer's trace
(messaging "Consumer continues the trace"). Consumer lag comes from the Kafka client metrics Boot binds to Micrometer
for its consumer factory (`kafka_consumer_fetch_manager_records_lag*`, tags include `topic`). The exact series name is
pinned by the fleet test in task 3.1. The per-topic series is created lazily, and Micrometer rebinds new Kafka meters
about once a minute, so it can appear up to about 60 s after the first poll.

Rejected: a `kafka-exporter` container for lag (one more image; the clients already report it).

### D5. Logs: Spring Boot structured logging, ECS format, in containers only

Compose sets `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` on the five app containers. ECS was picked over Logstash because
Boot's ECS formatter fills `service.name` from `spring.application.name` (and `service.version`,
`service.environment` when set), so a line names its service with no extra config, and ECS is a published schema. The
trace and span id come from the MDC that Micrometer Tracing fills; Boot 4.2's ECS writer emits `traceId`/`spanId`;
we rename them to `trace.id`/`span.id` with `logging.structured.json.rename` (no custom formatter). `bootRun` and tests keep the default text pattern,
which includes the correlation ids when tracing is on.

The gateway is WebFlux: `spring.reactor.context-propagation=auto` makes the MDC follow the Reactor context. It needs
`io.micrometer:context-propagation` on the classpath; task 2.3 checks it is transitive (`./gradlew
:services:gateway:dependencies`) and adds a catalog entry if not.

The gateway's access line (observability "access line") is one `GlobalFilter` at lowest precedence that logs, after
the response completes, the route id, method, status and duration at INFO under logger `lab.erp.gateway.access`. No
path, query, header or cookie. A 401, 403 or 429 answered before routing writes no access line (no route matched).

Rejected: Reactor Netty's access log (logs the full URI and its own format); per-request log lines in the services
(noise; any line a service writes inside a request already carries the trace id).

### D6. Shared bits: `erp.java-service` adds the observability dependencies

`erp.java-service` adds, from the catalog, `spring-boot-starter-actuator`, `micrometer-registry-prometheus` and
`spring-boot-starter-opentelemetry` to every app; the explicit actuator lines in the five build files go. The messaging
library adds only the tracing API and `micrometer-core` (D2). New catalog entries (version-less, BOM-managed): `micrometer-registry-prometheus`,
`micrometer-tracing`, `spring-boot-starter-opentelemetry`, test `opentelemetry-sdk-testing`. The clients take the injected
`RestClient.Builder`, which in Boot 4 needs `spring-boot-starter-restclient`.

The `application.yml` block (exposure `health,prometheus`, sampling 1.0, export switch, actuator observation off,
histogram buckets for `http.server.requests`) is copied into the five files. The export switch defaults to off in
every app, so the dependency change in task 2.2 also reaches the gateway safely before task 2.3 configures it: the
gateway creates spans but exports nothing until `ERP_TRACING_EXPORT=true`. The Kafka observation switches (D4) land in
task 2.2 with the rest of the yml, so the billing listener-trace test of task 2.1 can pass there. Rejected: a shared `observability.yml`
on the classpath imported by each app (customer-service and the gateway do not use the messaging library, so it would
need a new library or a resources-only project for twelve lines of config).

### D7. Endpoint exposure and the route

`management.endpoints.web.exposure.include: health,prometheus` in all five apps. Each service's `SecurityConfig`
adds `/actuator/prometheus` to its `permitAll` matcher next to health; the gateway adds it to its `pathMatchers`. The
endpoint stays on the main port: the shell proxies only `/api`, `/oauth2`, `/login` and `/logout`, and the gateway has
no route for `/actuator/**`, so `/api/actuator/prometheus` on the shell origin is a 401 for anonymous and a 404 when
signed in. Prometheus scrapes inside the compose network.

Rejected: a separate management port (one more port per app and different health check wiring; the metrics hold no
personal data, and after harden-platform the services publish no host port at all).

### D8. Own gauges

- `erp.outbox.unsent` (Prometheus `erp_outbox_unsent`), registered by `MessagingConfiguration`: `select count(*)
  from outbox where sent_at is null` on each scrape; the partial index `outbox_unsent_idx` covers it.
- `erp.saga.contracts` tagged `status` = `SIGNING` and `RETURNING` (Prometheus `erp_saga_contracts`), in
  contract-service: `select count(*) from contract where status = ?`.
- `erp.invoices.overdue` (Prometheus `erp_invoices_overdue`), in billing-service: `select count(*) from invoice where
  status = 'OVERDUE'`.

All are `Gauge`s with a supplier, so the value is read at scrape time and nothing caches it. They are registered with
`strongReference(true)`, because Micrometer holds a plain supplier weakly. A failed query reports
NaN. Rejected: counters updated on each status change (every write path would need it, and restarts reset them).

### D9. Personal data

- Query strings are stripped from every span. `GET /api/customers?q=` takes free text (names, emails), and Spring's
  default HTTP observations put the full URL (`http.url`, `url.query` or the Boot 4.2 equivalent) into server,
  gateway and `RestClient` client spans. One `ObservationFilter` bean per app cuts the query off the URL-valued keys `http.url`, `http.uri`, `url.full`, `uri`,
  `url.path` and `http.target` (at `?`) and drops the `url.query` and `http.query` keys, for server, client and gateway
  observations alike. The Boot 4.2 server observation does not record the query, so the client-call test covers the filter. It lives in
  each app's config (copied, about 15 lines; the gateway and customer-service do not use the messaging library).
  Rejected: custom `ServerRequestObservationConvention`s (one per observation type: MVC, WebFlux, RestClient, gateway
  client), and an OTel `SpanProcessor` (runs after Micrometer, and the filter also covers metric key values).
  Paths hold only ids in this API. No request or response bodies are recorded anywhere.
- Kafka spans carry topic, partition, offset and client id; payloads are never attributes.
- No JDBC instrumentation, so no SQL text or bind values in spans.
- Metric tags are route templates, statuses, route ids, topics and client ids. The gateway's WebFlux
  `http.server.requests` series has no route template for proxied requests; the dashboard uses the gateway's per-route
  metric instead (name pinned by the gateway test in task 2.1).
- Existing log lines already log ids and positions only. `.claude/rules/backend.md` gets the rule for new ones.
- Tests: an in-memory OTel span exporter (`opentelemetry-sdk-testing`) captures spans in customer-service
  (registration) and fleet-service (return); output capture checks the logs; a regex checks for UUID tag values.
  Boot 4 test contexts switch tracing off unless the test opts in (the annotation name for Boot 4.2 is confirmed in
  task 2.1).

### D10. Compose profile `observability`

New directory `infra/observability/` with `prometheus.yml` (static targets `gateway:8080`, `fleet-service:8081`,
`customer-service:8082`, `contract-service:8083`, `billing-service:8084`, path `/actuator/prometheus`, job name = the
service name, 15 s interval), `tempo.yml` (OTLP HTTP receiver on 4318, local storage in the container), and
`grafana/provisioning/` (data sources with fixed uids, a dashboards provider, `dashboards/erp-lab.json` with uid
`erp-lab`). Grafana `depends_on` prometheus and tempo with `condition: service_healthy`.

| Service | Image (exact tag pinned in task 5.2) | Host port | Volume |
| --- | --- | --- | --- |
| prometheus | `prom/prometheus` v3 | `127.0.0.1:${PROMETHEUS_PORT:-9090}` | none |
| tempo | `grafana/tempo` 2.x | `127.0.0.1:${TEMPO_PORT:-3200}` (query API only; 4318 stays internal) | none |
| grafana | `grafana/grafana` 12.3.0 (12.2 answers 404 on the Tempo data source health API) | `127.0.0.1:${GRAFANA_PORT:-3300}:3000` | none |

No data volume: metrics and traces are throwaway and vanish on `stop`. Each has a healthcheck (`/-/ready`, `/ready`,
`/api/health`). Grafana uses `GRAFANA_ADMIN_PASSWORD` (`.env.example`, throwaway default), `GF_USERS_ALLOW_SIGN_UP=false`,
analytics and update checks off, no anonymous access.

`scripts/infra.sh` usage becomes `up [--app | --observability] | stop | reset`. `up --app --observability` (either
order) is rejected with that usage line and exit 1, because the observability profile already starts the app.
`scripts/infra.sh up --observability` runs `docker compose --profile app --profile observability up -d --build
--wait` with `ERP_TRACING_EXPORT=true` exported, so the app containers export to Tempo; `stop` and `reset` add
`--profile observability`. The five app services get `LOGGING_STRUCTURED_FORMAT_CONSOLE: ecs`,
`ERP_TRACING_EXPORT: ${ERP_TRACING_EXPORT:-false}` and `ERP_OTLP_TRACES_URL: http://tempo:4318/v1/traces`.

Dashboard panels: HTTP rate, p95 latency and 5xx rate per service (`http_server_requests_seconds_*` by `job`) plus the
gateway per route; consumer lag (max by `job`, `topic`); `erp_outbox_unsent` by `job`; `erp_saga_contracts` by
`status`; `erp_invoices_overdue`.

### D11. Tests

| Spec | Where |
| --- | --- |
| observability: trace through gateway, request without header, access line, gateway metrics, exposure | gateway tests with a stub backend that records request headers |
| observability: service-to-service call keeps the trace | contract-service (customer stub), customer-service (fleet stub), billing-service (existing JDK `HttpServer` stub) |
| observability: log line in a trace, structured line, HTTP metrics, consumer lag, exposure, probes, metric tags | fleet-service |
| observability: no personal data | customer-service (registration, customer search through the gateway is covered by the gateway test with a `q` query), fleet-service (return) |
| observability: saga gauges | contract-service, billing-service |
| messaging: request, consumer, no context, resend, idle relay | contract-service (sign saga with test producer and consumer), fleet-service (resend with the oversized row as in `brokerUnavailable`, idle relay) |
| messaging: outbox gauge | fleet-service (0, 1, 0), contract-service and billing-service (one series at 0) |
| local-environment | `scripts/infra.test.sh`: static compose checks in the default run, live checks in a new `--observability` mode |

One library test per guarantee is enough because the relay and writer are shared (ADR 0013).

### D12. ADR 0014

Records D1, D2, D3, D5, D7 and the query-string stripping of D9: they outlive this change (every new service and every outbox inherits them).

## Risks / Trade-offs

- [Overlap with `harden-platform`, planned in parallel] → Both edit `docker-compose.yml`, `.env.example`,
  `scripts/infra.test.sh`, the `spring.kafka` block of three `application.yml` files (its SASL client settings, our
  observation switches), each `SecurityConfig` (its headers, our `permitAll` for `/actuator/prometheus`) and the
  gateway (its rate limit filter, our access filter and matcher). Whichever merges second rebases; conflicts are
  textual. Facts the two plans must keep consistent:
  - After harden-platform, under `--app` the services publish no host port; the gateway is the only app port, on
    loopback. So no check of this change reads metrics on a service host port: `infra.test.sh` uses the Prometheus
    targets API or `docker compose exec`, and the shell origin for the trace check.
  - Kafka ACLs must keep `Describe` on the consumed topics and the consumer groups, or the client lag metrics stay
    empty. This change adds no topic or group.
  - Prometheus, Tempo and Grafana need no Kafka access and no Kafka credentials.
  - A 429 from the rate limiter is answered before routing, so it writes no access line (D5).
  - `/actuator/prometheus` stays open on the internal port; if harden-platform puts auth on actuator, Prometheus needs
    credentials. Agree to keep it open.
- [Client-chosen trace id: the gateway honours an incoming `traceparent`] → Needed for the live check and for
  correlating a browser-reported failure. Nothing trusts the trace id; the worst case is a confusing trace. Recorded in
  `docs/security.md`.
- [Metrics on the app ports are readable by anyone who reaches the port] → They hold no personal data (spec); after
  harden-platform only the gateway port is published, on loopback.
- [Boot 4.2 property and annotation names differ from Boot 3] → Tasks 2.1 and 2.2 confirm them against the Boot 4.2
  reference; the design names behaviour, not keys.
- [Gauge queries on every scrape] → `count(*)` on indexed or small tables every 15 s; acceptable at this volume.
- [Tempo or Grafana images without a shell for healthchecks] → Task 5.2 checks; fall back to the image's own binary
  probe or the `wget` it ships.
- [The `outbox send` span starts long after its parent ended] → That is the point: the gap shows the outbox delay.
- [ponytail: sampling 1.0 and no retention] → Dev only; lower the probability and add Tempo storage if this ever runs
  anywhere real.

## Migration Plan

1. The migrations add a nullable column; old rows are sent in new traces. Rollback is not needed for a dev project;
   the column is ignored by older code.
2. A developer with an older `.env` gets the observability ports from the compose defaults; `GRAFANA_ADMIN_PASSWORD`
   has a default too.

## Open Questions

- Should logs also go to Loki for search in Grafana? Out of scope here; the trace id in the JSON logs makes it a later
  add-on.
- Should the gateway ignore client `traceparent` once harden-platform lands (edge trust)? Today it is honoured
  (Risks).
