# Spec Delta

## ADDED Requirements

### Requirement: A message continues the trace of the change that wrote it

A service SHALL store the trace context of the transaction that writes an outbox row with the row. The relay SHALL
publish the row with a W3C `traceparent` header of that trace id, however late it sends. A consumer SHALL handle the
message in that trace, so the messages it writes carry the same trace id. A row with no stored context SHALL be
published in a new trace.

#### Scenario: Message written during a request

- **WHEN** a request with trace id T signs a contract and the relay later publishes `ReserveVehicle`
- **THEN** the record on `fleet.vehicle-commands` has a `traceparent` header with trace id T

#### Scenario: Consumer continues the trace

- **WHEN** contract-service consumes a `VehicleReserved` reply whose `traceparent` has trace id T and writes
  `ContractSigned`
- **THEN** the record on `contract.contract-events` has a `traceparent` header with trace id T

#### Scenario: Row without a trace context

- **WHEN** an outbox row has no stored trace context (written outside any trace, or before this change)
- **THEN** the relay publishes it and marks it sent, with a `traceparent` header of a new trace id

#### Scenario: Resent row keeps its trace

- **WHEN** a row of trace id T fails to send and is sent on a later run
- **THEN** the published record has a `traceparent` header with trace id T

### Requirement: Relay polling creates no traces

The relay's polling runs SHALL NOT create traces of their own. Only the send of a row SHALL create a span, in the
row's trace.

#### Scenario: Idle relay

- **WHEN** a service with an empty outbox runs for several relay intervals
- **THEN** no span is exported

### Requirement: Unsent outbox rows are measured

Every service with an outbox SHALL expose the number of its unsent outbox rows as the gauge `erp_outbox_unsent` on
`/actuator/prometheus`. The value SHALL be the count at the time of the scrape.

#### Scenario: Nothing to send

- **WHEN** every outbox row of fleet-service, contract-service or billing-service is sent
- **THEN** that service's `erp_outbox_unsent` is 0

#### Scenario: A row cannot be sent

- **WHEN** one outbox row cannot be sent (the broker refuses it)
- **THEN** `erp_outbox_unsent` is 1 while it stays unsent, and 0 after it is fixed and sent
