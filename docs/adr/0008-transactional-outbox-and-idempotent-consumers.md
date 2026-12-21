# ADR 0008: Transactional outbox and idempotent consumers

Status: Accepted, 2026-11-27

## Context

fleet-service and contract-service must exchange commands and replies through Kafka. A service cannot write to its
database and to Kafka atomically. Kafka also delivers a message more than once after a retry or a rebalance. The
design needs a way to publish exactly when the business change commits, and a way to ignore duplicates.

## Decision

### Outbox

- A business change and the message it causes go into the same database transaction. The message is a row in the
  `outbox` table (`seq`, `event_id`, `topic`, `message_key`, `payload`, `created_at`, `sent_at`).
- A polling relay (`@Scheduled(fixedDelay = 500)`) runs in one transaction. It selects up to 100 unsent rows
  `order by seq … for update skip locked`, sends each with `kafkaTemplate.send(topic, key, payload)`, waits for every
  future and sets `sent_at`. Any failure rolls back, and the next tick resends from the same `seq`.
- Delivery is at-least-once. The producer uses `acks=all` with idempotence on.
- `seq` order is not commit order. A transaction with a later `seq` can commit first and be relayed first. This is
  safe here: the rows for one key are written in causal order, one transaction after another, so a later row for a
  key never commits before an earlier one.

### Idempotent consumer

- A `@KafkaListener` (group = service name, `earliest`, String deserializer) calls a `@Transactional` handler.
- The handler first runs `insert into processed_event … on conflict do nothing`. Zero rows means a duplicate, and it
  returns. Otherwise the business change and any reply row go into the same transaction.
- Offsets commit after the listener returns. There are no Kafka transactions.

### Keys and payloads

- The key is the id of the aggregate the consumer changes, so all messages for one aggregate stay ordered in one
  partition. Commands to Fleet use `vehicleId`. Replies to Contracts use `contractId`.
- A payload is flat JSON in a String, without Spring type headers. It carries `eventId`, `type`, `occurredAt` and
  ids, never names or amounts. Consumers ignore unknown fields. A breaking change gets a new `type`.
- `docs/events/<Type>.json` holds one example per type.

### Error handling

- `DefaultErrorHandler` with `FixedBackOff(1000, UNLIMITED_ATTEMPTS)` retries transient failures (optimistic lock,
  database down). A record is never dropped after a few tries.
- A malformed message (bad JSON, unknown `type`, a missing or non-UUID id) is not retried. The consumer logs the type
  and offset, never the payload, and skips it.

## Consequences

- A business change cannot lose its message, and a duplicate cannot apply twice.
- Known risks, accepted for a training project:
  - A poison record that is not recognised as malformed blocks its partition, because retries are unlimited. A
    dead-letter topic is the later fix.
  - Sent outbox rows and `processed_event` rows are never pruned.
  - Only one relay instance per service is supported. Several instances would need a leader or partitioned claims.
- The messaging code (about 80 lines) is copied into both services. It moves to a shared module when Billing becomes
  the third user.
- Every test context starts a Kafka container, so service tests are slower.
