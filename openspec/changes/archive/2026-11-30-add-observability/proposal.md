# Proposal

## Why

A request now crosses the shell, the gateway, up to three services and two Kafka hops (outbox, relay, listener), and
the only way to follow it is to read five plain-text logs and guess by time. Nothing shows a stuck saga, a growing
outbox or a lagging consumer until a test or a user notices. The owner chose traces, metrics and logs as the next
platform step, so the training project also practises the usual Spring Boot observability stack.

## What Changes

- Every service and the gateway create traces (OpenTelemetry through Micrometer Tracing) and export them over OTLP
  to Tempo. The trace context goes gateway to service, service to service over HTTP, and through Kafka headers.
- The outbox stores the W3C `traceparent` of the transaction that wrote the row, so the relay's send continues the
  original trace instead of starting one per relay tick. New nullable column `outbox.traceparent`: one Flyway
  migration each in fleet-service, contract-service and billing-service.
- In containers every log line is one JSON object (Spring Boot structured logging, ECS format) with the service name
  and the trace and span id. `bootRun` keeps the plain-text format with the trace id in it.
- The gateway writes one access line per proxied request (route, method, status, duration, trace id; no path).
- Actuator exposes only `health` and `prometheus`. `/actuator/prometheus` is open without a token on each service's
  and the gateway's own port; the shell and the gateway's `/api` routes never serve it.
- Metrics: HTTP rate, latency and errors per service (Spring defaults), gateway requests per route, Kafka consumer
  lag (client metrics), and three own gauges: `erp_outbox_unsent` (unsent outbox rows), `erp_saga_contracts` by
  status (`SIGNING`, `RETURNING`) and `erp_invoices_overdue`.
- No personal data in traces, metrics or logs: no names, emails, birth dates, amounts or damage text in span
  attributes, metric tags or log lines. Ids only.
- Compose profile `observability` with Prometheus, Tempo and Grafana, every port on `127.0.0.1`. Grafana starts with
  both data sources and one provisioned dashboard. `scripts/infra.sh up --observability` starts the app stack with it.
- Service-to-service clients use Spring Boot's auto-configured `RestClient.Builder`, so their calls carry the trace.
- ADR 0014 records the tracing and outbox propagation choices, the log format and the endpoint exposure.

## Capabilities

### New Capabilities

- `observability`: what an operator can rely on from every backend process: one trace per request across the
  gateway and services, structured logs that carry the trace id, the named metrics on `/actuator/prometheus`, the
  narrow actuator exposure, and the rule that traces, metrics and logs hold ids, never personal data or amounts.

### Modified Capabilities

- `messaging`: a published message continues the trace of the change that wrote it (through the outbox and the
  consumer), the relay's own polling creates no traces, and the unsent outbox rows are measured.
- `local-environment`: an `observability` compose profile with Prometheus, Tempo and Grafana on loopback, started by
  `scripts/infra.sh up --observability`, scraping every service and the gateway.

## Impact

- Build: `gradle/libs.versions.toml` (OpenTelemetry starter, Prometheus registry, Micrometer Tracing API, OTel SDK
  testing), `erp.java-service` adds the observability dependencies for all five Spring apps, `services/messaging`
  adds the Micrometer Tracing API.
- Code: `services/messaging` (`OutboxWriter`, `OutboxRelay`, `MessagingConfiguration`), each service's
  `application.yml` and `SecurityConfig`, the gateway (access log filter, Reactor context propagation), the three
  HTTP clients (`FleetClient`, `CustomerServiceClient`, `UpstreamReader`), two domain gauges (contract, billing).
- Database: `V5__outbox_traceparent.sql` in fleet and contract, `V3__outbox_traceparent.sql` in billing.
- Infra: `docker-compose.yml` (three services under `observability`, OTLP and log-format env on the app services),
  new `infra/observability/` (Prometheus, Tempo, Grafana provisioning and dashboard), `scripts/infra.sh`,
  `scripts/infra.test.sh`, `.env.example`.
- Docs: ADR 0014, `docs/architecture.md`, `docs/development.md`, `docs/security.md`, `.claude/rules/backend.md`.
- No API, topic, payload or UI change. Out of scope: log storage (Loki), alerting, browser tracing, exemplars.
