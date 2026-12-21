# ADR 0014: Observability

Status: Accepted, 2026-11-29

## Context

A request crosses the shell, the gateway, up to three services and two Kafka hops (outbox, relay, listener). The only
way to follow it was five plain-text logs and a guess by time. Nothing showed a stuck saga, a growing outbox or a
lagging consumer. This ADR records the choices that every new service and every outbox inherits. The accepted ADRs
are not edited; [ADR 0008](0008-transactional-outbox-and-idempotent-consumers.md) and
[ADR 0013](0013-shared-messaging-library.md) keep their guarantees.

## Decision

- **Tracing: Micrometer Tracing with the OpenTelemetry bridge, exported over OTLP HTTP to Tempo.** Spring MVC,
  WebFlux, `RestClient`, Spring Kafka and Spring Cloud Gateway observations become spans, and W3C `traceparent` is
  the propagation format. Sampling is 1.0 (dev stack). Export is off by default and switched on per environment
  (`ERP_TRACING_EXPORT`, `ERP_OTLP_TRACES_URL`), so `bootRun`, tests and `up --app` never try to reach a missing
  Tempo. Rejected: the OpenTelemetry Java agent (a second instrumentation model next to Micrometer, a JVM flag in the
  shared Dockerfile, and it bypasses the observation conventions the no-personal-data rule relies on); Zipkin (Tempo
  was the owner's choice and speaks OTLP).
- **Trace across the outbox: store `traceparent` with the row.** `OutboxWriter.append` writes the current W3C
  `traceparent` into the nullable column `outbox.traceparent`. The relay extracts it, starts one `outbox send` span
  as its child and calls `kafka.send` inside that span; Spring Kafka's template observation writes the header on the
  record, and the listener observation continues the trace in the consumer. A row without a value is sent in a new
  trace. One Flyway migration per service adds the column; old rows stay null. Rejected: sending synchronously in
  the writer's transaction (breaks ADR 0008); a Kafka producer interceptor (the relay thread has no context of the
  original request); two columns for trace and span id (`traceparent` is the standard carrier and round-trips
  unchanged); copying `tracestate` (nothing sets it).
- **No traces for relay ticks and probes.** An `ObservationPredicate` in the messaging library drops the
  `@Scheduled` observation of `OutboxRelay`, which would otherwise make one trace per 500 ms tick per service.
  Actuator requests (health, scrape) are excluded with Boot's actuator observation switch. Other scheduled jobs keep
  their traces.
- **Logs: Spring Boot structured logging in ECS format, in containers only.** Compose sets
  `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs`. ECS fills `service.name` from `spring.application.name` with no extra
  config and is a published schema; trace and span id come from the MDC that Micrometer Tracing fills. `bootRun` and
  tests keep the text pattern, which carries the trace id. Rejected: the Logstash format (no service name without
  extra config); a custom formatter.
- **Endpoints: actuator exposes `health,prometheus` on the main port, never through the shell.** Each service and
  the gateway permit `/actuator/prometheus` without a token. The shell proxies only `/api`, `/oauth2`, `/login`,
  `/logout` and the `/auth` allowlist, and the gateway has no route for `/actuator/**`, so the shell origin never
  serves it. Prometheus scrapes inside the compose network. Rejected: a separate management port (one more port and
  different health wiring per app; the metrics hold no personal data).
- **Query strings are stripped from every span.** `GET /api/customers?q=` takes free text (names, emails), and the
  default HTTP observations put the full URL into server, gateway and client spans. One `ObservationFilter` per app
  removes the query part from URL-valued key values. Rejected: custom observation conventions (one per observation
  type) and an OTel `SpanProcessor` (runs after Micrometer, and the filter also covers metric key values).
- **Ids only.** Spans, metric tags and log lines hold ids, never names, emails, birth dates, amounts or damage text.

## Consequences

- One trace id follows a request from the gateway through HTTP and Kafka hops, including the outbox delay; the gap
  between the writer's span and `outbox send` shows that delay.
- Every outbox table needs the `traceparent` column; a new service that uses the messaging library adds the
  migration.
- Every app carries a copy of the observability yml block and the query-stripping filter, because customer-service
  and the gateway do not use the messaging library.
- The gateway honours a client-sent `traceparent`. Nothing trusts the trace id, so the worst case is a confusing
  trace. See [security](../security.md).
- `/actuator/prometheus` is readable by anyone who reaches an app port. See [security](../security.md).
