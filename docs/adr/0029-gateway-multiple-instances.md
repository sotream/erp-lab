# ADR 0029: The gateway runs as several instances

Status: Accepted, 2026-12-22. Supersedes the in-memory sessions of [ADR 0005](0005-bff-through-the-gateway.md) and the
tenant cache of [ADR 0027](0027-tenant-registry.md).

## Context

The gateway must work, or refuse to start, when a second instance runs. An audit of its per-instance state found:

| State | Where | Verdict |
| --- | --- | --- |
| Tenant cache (30 s) | memory | stale after an update on another instance: removed |
| Login session, OAuth2 `state` and `nonce`, authorized clients (tokens), saved request | `WebSession` in memory | a request on another instance is signed out, a callback there fails: moved to Redis |
| Rate-limit buckets | memory | each instance grants its own allowance: moved to Redis |
| CSRF token | cookie | nothing to share |
| Client registration, JWK set | configuration and a cache of Keycloak's public keys | same on every instance |
| Schedulers, other maps | none | |
| Flyway | takes a Postgres lock | safe to start together |

## Decision

- **Redis** holds sessions (Spring Session) and rate-limit buckets (one Lua script, atomic). It has a password, no
  volume, and listens on loopback and the compose network only.
- **No tenant cache.** One primary-key read per `/api` request, so a `PUT` or a change by hand applies everywhere at once.

Alternatives rejected: a startup guard against a second instance (the owner chose to support several); sticky sessions
(tie a user to one process and still lose them when it stops); sessions in Postgres (Spring Session has no reactive
JDBC store, so it would be our own code); tokens in an encrypted cookie (our own cryptography); Redis pub/sub to evict
a tenant cache (more parts than the read it saves).

## Consequences

- Redis is a required part of the stack. Without it the gateway is unhealthy and no request with a session works.
- A gateway restart no longer signs users out. A Redis restart does.
- Instance clocks feed the rate-limit refill, so they should agree to within a second or so.
- Compose still starts one gateway on one host port. `scripts/infra.test.sh --app` runs a second one next to it.
