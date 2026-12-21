# observability Specification

## Purpose

States what an operator can rely on from the gateway and every service: one trace per request, logs that carry the
trace id, named metrics on a narrow actuator surface, and no personal data or amounts in any of them.

## Requirements

### Requirement: A request keeps one trace across the gateway and the services

The gateway SHALL continue a W3C `traceparent` it receives, or start a new trace when none comes, and SHALL pass the
trace to the service it routes to. A service SHALL pass the trace on every HTTP call it makes to another service.
Every span of the request SHALL carry the same trace id and SHALL be exported to the trace store when export is on.

#### Scenario: Request through the shell

- **WHEN** a signed-in user calls `GET /api/fleet/vehicles` on the shell origin with a `traceparent` header of trace
  id T
- **THEN** the trace store holds trace T with spans from the gateway and from fleet-service

#### Scenario: Request without a trace header

- **WHEN** a request reaches the gateway without a `traceparent` header
- **THEN** the gateway starts a new trace and the routed request reaches the service with a `traceparent` of that
  trace id

#### Scenario: Service-to-service call keeps the trace

- **WHEN** a request of trace id T makes contract-service call customer-service (or customer-service call
  fleet-service, or billing-service call contract-service or fleet-service)
- **THEN** the outgoing call carries a `traceparent` header with trace id T

### Requirement: Every log line written in a trace carries its trace id

A log line written while a request or a consumed message is handled SHALL carry that trace's trace id and span id.
In containers each log line SHALL be one JSON object with at least the timestamp, level, logger, message, service
name and, inside a trace, the trace id and span id.

#### Scenario: Log line during a request

- **WHEN** a service writes a log line while it handles a request of trace id T
- **THEN** the line carries trace id T

#### Scenario: Structured line in a container

- **WHEN** a service runs with the container log settings and writes a log line inside a trace
- **THEN** the line parses as one JSON object with the service name (for example `fleet-service`), the level, the
  message, the trace id in `trace.id` and the span id in `span.id`

### Requirement: The gateway writes one access line per routed request

The gateway SHALL write one log line per request it routes, with the route id, HTTP method, response status,
duration and trace id. The line SHALL NOT contain the path, the query string, headers, cookies or tokens.

#### Scenario: Access line

- **WHEN** a signed-in user calls `GET /api/fleet/vehicles/{id}` through the gateway with trace id T
- **THEN** the gateway writes one line with route `fleet`, method `GET`, the status, a duration and trace id T
- **AND** the line contains neither the vehicle id nor `/api/fleet`

### Requirement: Metrics are exposed for scraping

The gateway and every service SHALL expose `/actuator/prometheus` on their own port without a token. A service SHALL
expose HTTP server request count, latency and errors per route template and status. The gateway SHALL expose
request count and latency per route id and status. A service that consumes Kafka SHALL expose consumer lag per topic.

#### Scenario: HTTP metrics after a request

- **WHEN** fleet-service answered `GET /api/fleet/vehicles/{id}` and `/actuator/prometheus` is read without a token
- **THEN** the answer is 200 in the Prometheus text format and has an HTTP server request series for the route
  template `/api/fleet/vehicles/{id}` with its status

#### Scenario: Gateway metrics per route

- **WHEN** the gateway routed a request to Fleet and its `/actuator/prometheus` is read without a session
- **THEN** the answer is 200 and has a request series for route id `fleet` with the status

#### Scenario: Consumer lag

- **WHEN** fleet-service's listener on `fleet.vehicle-commands` has an assigned partition and has polled at least once
- **THEN** within about 60 seconds of that poll, `/actuator/prometheus` has a consumer lag series for topic
  `fleet.vehicle-commands` (the per-topic series is created lazily and Kafka meters are bound about once a minute)

### Requirement: Actuator exposes only health and metrics

The gateway and every service SHALL expose only the `health` and `prometheus` actuator endpoints. The shell origin
and the gateway's `/api` routes SHALL NOT serve the metrics.

#### Scenario: Other endpoints are not exposed

- **WHEN** `/actuator/env`, `/actuator/beans`, `/actuator/loggers` or `/actuator/metrics` is called on a service or
  the gateway port
- **THEN** the answer is 404 or 401, never 200

#### Scenario: Metrics are not reachable through the shell

- **WHEN** `/actuator/prometheus` or `/api/actuator/prometheus` is called on the shell origin, signed in or not
- **THEN** the answer contains no metric series

### Requirement: Traces, metrics and logs hold no personal data or amounts

Span attributes, span names, metric names, metric tags and log lines SHALL NOT contain a customer's name, email or
date of birth, a query string, a money amount from a request or response body, or the damage text of a return. They
MAY contain ids, statuses, route templates, topic names and HTTP methods and status codes.

#### Scenario: Customer registered

- **WHEN** `sales` registers a person customer with a known first name, last name, email and date of birth
- **THEN** none of those values appears in any span attribute or span name of that trace, or in any log line the
  service wrote

#### Scenario: Customer search

- **WHEN** `sales` calls `GET /api/customers?q=<last name>` through the gateway
- **THEN** the last name appears in no span attribute or span name of the gateway or customer-service spans of that
  trace, and no span attribute holds the query string

#### Scenario: Return recorded

- **WHEN** `fleet` records a return with a damage description and amount
- **THEN** neither the description nor the amount appears in any span attribute of that trace, in any log line the
  service wrote, or in the headers or payload of the published `VehicleReturned` message

#### Scenario: Metric tags

- **WHEN** requests with vehicle, contract and invoice ids in their paths have been answered
- **THEN** no tag value on `/actuator/prometheus` of any service or the gateway is a UUID

### Requirement: Probes create no traces

Health checks and metric scrapes SHALL NOT create traces.

#### Scenario: Scrape and health check

- **WHEN** `/actuator/health` and `/actuator/prometheus` are called on a service
- **THEN** no span is exported for those calls

### Requirement: Saga states are measured

contract-service SHALL expose the number of contracts in `SIGNING`, in `BUYING_OUT` and in `RETURNING` as a gauge
tagged by status.
billing-service SHALL expose the number of invoices in `OVERDUE` as a gauge. Each value SHALL be the count at the time
of the scrape.

#### Scenario: Contracts by saga state

- **WHEN** contract-service holds two contracts in `SIGNING`, one in `RETURNING` and others in `SIGNED`
- **THEN** `/actuator/prometheus` shows `erp_saga_contracts` 2 for status `SIGNING` and 1 for status `RETURNING`

#### Scenario: Buyouts in flight

- **WHEN** contract-service holds one contract in `BUYING_OUT`
- **THEN** `erp_saga_contracts` shows 1 for status `BUYING_OUT`

#### Scenario: State changes between scrapes

- **WHEN** a `SIGNING` contract becomes `SIGNED` after a scrape
- **THEN** the next scrape shows the `SIGNING` value one lower

#### Scenario: Overdue invoices

- **WHEN** billing-service holds three `OVERDUE` invoices and one becomes `PAID`
- **THEN** `erp_invoices_overdue` shows 3 before the payment and 2 after it
