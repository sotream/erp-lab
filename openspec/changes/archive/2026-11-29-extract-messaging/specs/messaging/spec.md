# Spec Delta

## Purpose

States the delivery guarantees that every service publishing or consuming Kafka messages (Fleet, Contracts, Billing)
keeps: transactional outbox publishing, at-least-once relay, unlimited retry of transient consumer failures, safe
skipping of malformed messages, and idempotent handling of duplicates.

## ADDED Requirements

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
