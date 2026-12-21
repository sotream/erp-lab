# ADR 0024: Tenant data isolation

Status: Accepted, 2026-12-21

## Context

[ADR 0023](0023-tenant-model.md) puts a trusted `tenant_id` in every token and decided on a shared database per service,
a `tenant_id` column and Postgres row-level security (RLS). This ADR fixes how a service does it. fleet-service is the
pilot. The code lives in the shared library `services/tenancy` (`lab.erp.tenancy`), so the other services copy nothing.

## Decision

- **Request tenant.** `TenantFilter` runs right after the bearer-token filter and reads `tenant_id` from the access
  token. A token whose claim is missing or not a lowercase slug (`^[a-z0-9][a-z0-9-]{0,62}$`) gets 403 before the role
  check. The `X-Tenant-Id` header is never read: only the signed claim counts. `TenantContext` holds the value in a
  thread-local for the request and is cleared at the end.
- **Columns.** Every tenant-owned table gets `tenant_id varchar(63) not null` with a format check. Rows from before the
  change are backfilled with `acme`. The column default is the transaction's tenant, so raw SQL that does not name the
  tenant still writes its own. Unique keys that a tenant could probe become per tenant (`vehicle (tenant_id, vin)`).
- **RLS.** `ENABLE` and `FORCE ROW LEVEL SECURITY` and one policy per table:
  `tenant_id = nullif(current_setting('app.tenant_id', true), '')`, for reads and writes. With no setting the comparison
  is null, so no row is visible or writable.
- **Roles.** The schema owner (`fleet`) runs Flyway only. The service connects as `fleet_app`, which owns nothing and is
  not a superuser or `BYPASSRLS`. `FORCE` also binds the owner, so a migration tool or a psql session as the owner
  without a tenant sees no rows either. A superuser (the `postgres` login used by `infra.sh seed`) still bypasses RLS.
- **Setting the tenant.** `TenantTransactionManager` calls `set_config('app.tenant_id', tenant, true)` after a
  transaction begins. `true` makes it local to the transaction, so it vanishes at commit or rollback and cannot stay on a
  pooled connection. Every database access goes through a transaction (Spring Data methods are transactional, and
  `JdbcTemplate` joins the JPA transaction), so every statement runs with the setting.
- **JPA.** `@TenantId` on the entity makes Hibernate add `tenant_id = ?` to every query and fill it on insert, from a
  resolver that reads `TenantContext`. With no tenant it answers `-`, which matches nothing. RLS stays the backstop for
  native SQL and `JdbcTemplate`, which Hibernate does not filter.
- **Messages.** Kafka messages carry no tenant yet. fleet-service consumers run as `erp.tenancy.default-tenant`
  (`acme`) until the event envelope has `tenantId` (a later phase). `outbox` and `processed_event` hold ids only and the
  relay reads them for all tenants, so they stay outside RLS for now.
- **Service accounts.** billing-service calls fleet-service with a client-credentials token. Its service account has
  `tenant_id=acme` for now, so it reads Acme's returns and swaps. Billing gets the tenant from the event envelope in a
  later phase.

Alternatives rejected:

- *Set the tenant per connection (a pool or `DataSource` wrapper).* A leaked value serves the next request. The
  transaction-local setting cannot leak.
- *`SET ROLE` per tenant.* A role per tenant does not scale and needs `CREATEROLE`.
- *Hibernate filters only.* They skip native SQL and `JdbcTemplate`. One forgotten query leaks data.
- *Library code in each service.* Five copies of security code drift apart.
- *Run Flyway and the service as the same login.* The service would own the tables and could disable RLS.

## Consequences

- Every non-superuser database session must have a transaction with a tenant to see rows. Background threads, `@Async`
  and schedulers must call `TenantContext.runAs(...)` themselves, and a missing tenant shows an empty table, not an
  error. Code that loops over all tenants (a billing run) needs its own plan in the next phases.
- Tests need two roles. The test base creates them and, by default, gives the app role the default tenant, so tests that
  seed rows with a bare `JdbcTemplate` still work. Isolation tests turn that off (`erp.test.strict-rls=true`).
- A data volume made before this change needs `scripts/infra.sh up` once: it creates `fleet_app` and its grants
  (`infra/postgres/init/02-app-roles.sh`, safe to rerun).
- `scripts/infra.sh seed` fills the default tenant.
- The `vehicle (tenant_id, vin)` key replaces `vehicle_vin_key`.
