# Spec Delta

## ADDED Requirements

### Requirement: Observability profile

`scripts/infra.sh up --observability` SHALL start the full app stack plus Prometheus, Tempo and Grafana and return when
all are healthy. Without that flag none of the three SHALL start. Their host ports SHALL come from `.env`
(`PROMETHEUS_PORT`, `TEMPO_PORT`, `GRAFANA_PORT`, defaults 9090, 3200, 3300) and SHALL be bound to loopback only.
`stop` and `reset` SHALL remove them too.

#### Scenario: Started with the flag

- **WHEN** a developer runs `scripts/infra.sh up --observability`
- **THEN** the app stack, Prometheus, Tempo and Grafana are running and healthy

#### Scenario: Not started without the flag

- **WHEN** a developer runs `scripts/infra.sh up` or `scripts/infra.sh up --app`
- **THEN** no Prometheus, Tempo or Grafana container runs

#### Scenario: Loopback only

- **WHEN** the compose configuration is rendered with default ports
- **THEN** Prometheus publishes 9090, Tempo 3200 and Grafana 3300, each on `127.0.0.1` only

#### Scenario: Stop removes them

- **WHEN** the observability stack runs and the developer runs `scripts/infra.sh stop`
- **THEN** no container of the compose project remains

### Requirement: Prometheus scrapes every backend process

Prometheus SHALL scrape `/actuator/prometheus` of the gateway and of every service inside the compose network.

#### Scenario: Targets up

- **WHEN** the observability stack has run for one scrape interval
- **THEN** Prometheus reports five targets (gateway, fleet-service, customer-service, contract-service,
  billing-service), all up

#### Scenario: Outbox gauge per service

- **WHEN** Prometheus is queried for `erp_outbox_unsent`
- **THEN** it returns one series each for fleet-service, contract-service and billing-service

### Requirement: Grafana starts provisioned

Grafana SHALL start after Prometheus and Tempo are healthy, with a Prometheus and a Tempo data source and one dashboard, "erp-lab", with panels for HTTP
request rate, latency and errors per service, Kafka consumer lag, outbox backlog, contracts in `SIGNING` and
`RETURNING`, and overdue invoices. Sign-up and update checks SHALL be off.

#### Scenario: Dashboard provisioned

- **WHEN** the observability stack is healthy and the Grafana API is asked for the dashboard with uid `erp-lab`
  with the admin credentials from `.env`
- **THEN** the dashboard exists and has a panel for each of the seven topics above

#### Scenario: Data sources provisioned

- **WHEN** the Grafana API lists the data sources
- **THEN** a Prometheus and a Tempo data source exist and their health checks pass

### Requirement: Traces reach Tempo

With the observability profile, the gateway and every service SHALL export their spans to Tempo. Without it they SHALL
not try to export.

#### Scenario: Trace of a request through the shell

- **WHEN** the infra self-check calls `GET /api/fleet/vehicles` on the shell origin as a signed-in user with a
  `traceparent` of trace id T
- **THEN** within 30 seconds Tempo returns trace T with spans of the services `gateway` and `fleet-service`
- **AND** the gateway's JSON log has an access line with trace id T

#### Scenario: App stack without the profile

- **WHEN** the stack runs with `scripts/infra.sh up --app`
- **THEN** no service logs a trace export error
