# messaging Specification

## Purpose

States the delivery guarantees that every service publishing or consuming Kafka messages (Fleet, Contracts, Billing)
keeps: transactional outbox publishing, at-least-once relay, unlimited retry of transient consumer failures, safe
skipping of malformed messages, and idempotent handling of duplicates.

## Requirements

### Requirement: A message commits with its state change

A service SHALL write every message it publishes to its outbox in the transaction that makes the state change. A
rolled-back change SHALL leave no outbox row and publish nothing. Each message SHALL carry a fresh `eventId`, its
`type` and `occurredAt` from the service clock.

#### Scenario: Rollback publishes nothing

- **WHEN** a transaction that wrote an outbox row rolls back
- **THEN** no outbox row remains and no message is published

#### Scenario: Envelope fields

- **WHEN** a service publishes a message
- **THEN** the payload has a UUID `eventId` not used by any other message, its `type`, and `occurredAt` equal to the
  service clock at the time of the change

### Requirement: The relay marks only the confirmed prefix as sent

The relay SHALL send unsent outbox rows in outbox order and mark a row sent only after the broker confirmed it and
every row before it. When a row fails, that row and every later row in the batch SHALL stay unsent and be sent again
on a later run. Delivery is at least once: a later row may reach the broker more than once.

#### Scenario: Broker unavailable

- **WHEN** the relay cannot reach the broker and later can
- **THEN** the rows stay unsent while the broker is away, and afterwards they are published and marked sent

#### Scenario: One row cannot be sent

- **WHEN** three unsent rows for one key are relayed and the broker rejects the second one
- **THEN** the first row is marked sent, the second and third stay unsent, and the relay keeps retrying them

#### Scenario: The failed row becomes sendable

- **WHEN** the rejected row of the previous scenario becomes sendable
- **THEN** the second and third rows are marked sent, and each of the three messages was published at least once

### Requirement: Transient consumer failures retry without limit

A consumer whose handling of a well-formed message fails (a lost concurrent write, the database or an upstream
service unavailable) SHALL retry the same message about once per second until it succeeds. It SHALL never drop the
message after a number of attempts, and later messages on the same partition SHALL wait.

#### Scenario: Handling fails for several attempts

- **WHEN** handling of a valid message fails on every attempt for at least three seconds and then succeeds
- **THEN** the message is applied exactly once after the failures stop, and a later message on the same partition is
  handled only after it

### Requirement: Malformed messages are skipped and logged by position

A consumer SHALL skip a malformed message (bad JSON, unknown `type`, a missing or invalid required field) without
retry. It SHALL log one line that names the topic, partition and offset, and SHALL NOT log the payload or any value
taken from it.

#### Scenario: Malformed message followed by a valid one

- **WHEN** a malformed message and then a valid message arrive on one partition
- **THEN** the malformed message is not retried, the valid message is handled, and the log has a line with the
  topic, partition and offset of the malformed message and none of its payload text

### Requirement: A duplicate event applies once

A consumer SHALL record each handled `eventId` in the transaction that applies the event. A message whose `eventId`
was already recorded SHALL change nothing and publish nothing.

#### Scenario: Same event twice

- **WHEN** the same event is delivered twice
- **THEN** the state changes once and at most one reply is published

#### Scenario: Recording rolls back with the change

- **WHEN** applying an event fails and its transaction rolls back
- **THEN** its `eventId` is not recorded, and the retried delivery applies the event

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

### Requirement: Event field values are text, numbers or booleans

A service SHALL put only text, number and boolean values into the fields of a message it writes to its outbox. Any
other value (a date, an id object, a list, a nested object) SHALL be refused when the message is written, before
anything is stored, with an error that names the field and the value's type but not the value.

#### Scenario: Plain values are written

- **WHEN** a message is written with a text, an integer, a long, a decimal and a boolean field
- **THEN** one outbox row is stored and its payload has the text as a JSON string, the numbers as JSON numbers and the
  boolean as a JSON boolean, after `eventId`, `type` and `occurredAt`

#### Scenario: Other values are refused

- **WHEN** a message is written with a field whose value is a UUID object, a date, a list or a map
- **THEN** the write fails, no outbox row is stored, and the error names the field and the type without the value

#### Scenario: Null value is refused

- **WHEN** a message is written with a field whose value is null
- **THEN** the write fails, no outbox row is stored, and the error names the field

#### Scenario: Today's events are unchanged

- **WHEN** Fleet, Contracts and Billing publish their existing events
- **THEN** every payload is the same as before this change
