# ADR 0015: Kafka authentication

Status: Accepted, 2026-11-29

## Context

Kafka ran `PLAINTEXT` with no ACLs. The host listener is loopback, but `kafka:19092` was open to every container on
the compose network, so anyone there could forge `ContractCancelled`, `VehicleReturned` or `FinalInvoiceIssued`
(see [security](../security.md#known-limits)). Consumers trust the topic they read, so the fix is to control who may
write to it. [ADR 0008](0008-transactional-outbox-and-idempotent-consumers.md) and
[ADR 0013](0013-shared-messaging-library.md) are unchanged.

## Decision

- **SASL PLAIN, not SCRAM.** PLAIN users live in the broker's JAAS config, which compose builds from `.env`. SCRAM
  credentials live in the KRaft metadata log and must be created at storage format or by an admin after start. The
  broker has no volume, so that would be every start, and the image's format step takes no SCRAM option. Without TLS,
  SCRAM would protect only the passwords, never the records. PLAIN passwords cross only loopback and the compose
  network.
- **SASL on every listener**: host, internal and controller (`SASL_PLAINTEXT`). The controller accepts `admin` only.
  Spike: the image runs a KRaft controller over SASL PLAIN, so no fallback and no anonymous super user.
- **One principal per service**: `fleet`, `contract`, `billing`, plus `admin`. customer-service does not use Kafka and
  has no principal. Names match the Postgres logins and contain no `-`, which JAAS option keys do not parse reliably.
  Passwords come from `.env` (`FLEET_KAFKA_PASSWORD`, `CONTRACT_KAFKA_PASSWORD`, `BILLING_KAFKA_PASSWORD`,
  `KAFKA_ADMIN_PASSWORD`), with no default in compose or in `application.yml`, and must not contain `"` or `;`.
- **Super user: `admin` only.** It is used by the start wrapper, the healthcheck and the tests. No service uses it.
  `allow.everyone.if.no.acl.found` stays `false`.
- **ACLs are literal, per topic, owned by the producer** (no wildcard, no prefix):

| Principal | Write | Read | Group (read) | Create and describe |
|---|---|---|---|---|
| `fleet` | `fleet.vehicle-events` | `fleet.vehicle-commands` | `fleet-service` | `fleet.vehicle-commands`, `fleet.vehicle-events` |
| `contract` | `fleet.vehicle-commands`, `contract.contract-events` | `fleet.vehicle-events`, `billing.billing-events` | `contract-service` | the four topics |
| `billing` | `billing.billing-events` | `contract.contract-events` | `billing-service` | `contract.contract-events`, `billing.billing-events` |

  Create and Describe stay with the services because they declare their topics as `NewTopic` beans. The idempotent
  producer needs only Write on the topic in Kafka 4.x (KIP-679), so there is no cluster ACL.
- **ACLs are applied by the start wrapper on every start.** The broker has no volume, so the ACLs vanish with it.
  `infra/kafka/start.sh` is the container command: it starts the broker, waits until it answers as `admin`, applies the
  table with `kafka-acls.sh` and then touches a ready marker. The healthcheck requires the marker, and services
  `depends_on` a healthy broker, so no service connects before its ACLs exist. A compose one-shot would clash with
  `up --wait`, and doing it in `scripts/infra.sh` would race the `--app` services.
- **Client settings live in each service's `application.yml`**, not in `services/messaging`: the user name and the
  password variable are per service, a library cannot ship an `application.yml` without clashing with the service's
  own, and an `EnvironmentPostProcessor` would hide settings that belong in the config file. Messaging stays
  code-only.
- **Service tests keep plaintext Testcontainers Kafka.** Each `TestcontainersConfiguration` overrides the security
  protocol to `PLAINTEXT`. Those tests check service behaviour, and a SASL test broker would copy the compose settings
  into three test configs. Authentication and ACLs are checked once, against the compose broker, in
  `scripts/infra.test.sh`, and its `--app` saga checks exercise the three client configs.
- **Upgrade path: SCRAM plus TLS** (or OAUTHBEARER with Keycloak), and prefixed ACLs only if topics become dynamic. A
  dead-letter topic would need its own ACL row.

## Consequences

- A forged event needs the producer credentials of that topic. A compromised service can still forge on its own
  topics, and a leaked `.env` gives every credential.
- PLAIN passwords are in clear on loopback and the compose network.
- The Kafka start takes longer (about 20 s for the ACL calls), so the healthcheck `start_period` is 40 s.
- **Breaking locally**: an older `.env` lacks the four keys, and `up` and even `stop` fail until they are added
  ([development](../development.md)).
- Under `bootRun` a missing password is not named: Boot keeps the unresolved `${...}` as literal text and the broker
  refuses it with a SASL authentication error. Only compose fails fast with the variable name.
- A new topic or a new consumer group needs a row in the ACL table in `infra/kafka/start.sh`.
