# ADR 0002: One Postgres database per service

Status: Accepted, 2026-11-26

## Context

erp-lab plans four services: `fleet`, `customer`, `contract`, `billing`. Each owns its data. The local stack must run on a laptop with other projects open, so it should use little RAM and stay simple to learn.

## Decision

Run one Postgres container. Create one database and one login per service, named after the service. Each login owns its database. Revoke `CONNECT` on each database from `PUBLIC`, so only the owner login can connect.

Alternative rejected: one Postgres container per service. Four containers cost more RAM and add nothing to the boundary. The database-per-service boundary is the same in both cases.

## Consequences

- A service login cannot connect to another service's database. Cross-service data access needs an API or events, not SQL joins.
- All services share one Postgres instance locally. If it stops, every service loses its database. This is a single point of failure, but only on a developer machine, which is fine for a lab.
- Moving a service to its own Postgres instance later needs only a new connection setting and a data migration.
