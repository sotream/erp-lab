# ADR 0025: System login for cross-tenant work

Status: Accepted, 2026-12-21

## Context

[ADR 0024](0024-tenant-data-isolation.md) makes every database session see only the tenant it set. Some work belongs
to no tenant: a gauge that counts contracts per saga state, the outbox relay that sends every tenant's messages. They
run with no tenant, so they would see nothing.

## Decision

- **One extra login per service, `<service>_sys`.** It owns nothing, is no superuser and has no `BYPASSRLS`. Row-level
  security applies to it like to every login.
- **Cross-tenant reads are opt-in per table and per command.** A migration grants `<service>_sys` only the privilege it
  needs (for example `select` on `contract`) and adds a policy `for <command> to <service>_sys using (true)` on exactly
  that table. Every other table stays invisible to it, so it sees nothing there.
- **Used through `SysJdbc`.** The library builds a small separate pool from `erp.tenancy.sys.*`. Code that needs it
  asks for `SysJdbc`, so the normal `JdbcTemplate` and every request path keep the tenant rule.
- **Provisioned with the other roles** by `infra/postgres/init/02-app-roles.sh` (key `<SVC>_SYS_DB_PASSWORD`), before any
  service starts, so a migration can grant to it.

Alternatives rejected: `BYPASSRLS` on a role (sees every table, needs a superuser to grant); a `SECURITY DEFINER`
function owned by a bypass role (hides the same power in code); looping over tenants in the gauge (needs a tenant list
the service does not have).

## Consequences

- A new background job asks first which tables it needs, and the migration that adds them also adds the policy.
- The sys login is a second connection pool per service that uses it (2 connections).
