# ADR 0027: Tenant registry in the gateway

Status: Accepted, 2026-12-22

## Context

[ADR 0023](0023-tenant-model.md) kept the known tenants in `erp.tenancy.tenants` in the gateway config and said a later
phase may move them to a table. A new tenant then needed a redeploy, and a tenant could not change its own name or look.

## Decision

- **The gateway owns the `tenant` table**, in its own database `gateway` (ADR 0002: one database per service), owned by
  the login `gateway`, migrated by Flyway (`V1__tenant.sql`). Columns: `id` (slug), `name`, `accent` (a palette slug),
  `initials` (1-3 characters), `updated_at`. The migration seeds the demo tenants `acme` and `beta`.
- **Why the gateway and not a service.** The gateway needs the row on every `/api/**` call to accept or refuse the
  tenant. In customer-service (or any other) it would be an HTTP hop per call and make that service a dependency of every
  request, including those for modules that never touch it. The gateway already is the gate (ADR 0023).
- **Forced row-level security on the table.** The gateway queries as `gateway_app`, which owns nothing and may only
  select and update; `gateway` owns the table and runs Flyway. The policy shows a transaction only the row whose id is
  `app.tenant_id`, which the gateway sets (`set_config(..., true)`) to the `tenant_id` claim of the signed token before
  every read and write. No system login ([ADR 0025](0025-system-login.md)) is needed, because every lookup is for the
  caller's own tenant. The admin API also derives the tenant from the token only, and a path id that is not the caller's
  tenant is 403 whether or not it exists. RLS is the backstop for a query bug; a compromised gateway could name any
  tenant. `TenantRlsTest` and `TenantAdminTest` cover both. A later migration that changes rows must name each tenant.
- **Admin API** (served by the gateway, not routed): `GET /api/tenants` (a list holding only the caller's tenant),
  `GET /api/tenants/{id}`, `PUT /api/tenants/{id}`. Role `admin` only, otherwise 403. `/api/me` carries `accent` and
  `initials` so the shell reads them at startup with no extra call.
- **Accent is a palette slug**, not a free colour. The strict CSP forbids injected styles, and a free colour needs
  computed hover, soft and dark-theme tokens. Five slugs (`terracotta` default, `ocean`, `forest`, `plum`, `slate`) have
  hand-validated tokens in `tokens.css`, and `contrast.test.ts` checks each in the light and dark theme (text 5:1,
  graphics 3:1, white initials on the brand mark 4.5:1). A database `CHECK` and the API reject any other value, so any
  accent a tenant can pick is accessible. The shell sets only `data-accent` on `<html>`.
- **Onboarding** is `scripts/tenant-add.sh`: Keycloak admin user (attribute `tenant_id`, role `admin`, one-time
  password) and the tenant row.

Alternatives rejected: the table in customer-service (hop and coupling, above); a shared `tenants` schema (breaks one
database per service); a free hex accent computed in the browser (needs `style` writes or `<style>`, and contrast
clamping at runtime); realm per tenant (rejected in ADR 0023).

## Consequences

- The gateway now needs Postgres (`GATEWAY_DB_PASSWORD`, `GATEWAY_APP_DB_PASSWORD`, `scripts/infra.sh up` creates the database also on an old
  volume via `03-gateway-database.sh`).
- The gateway caches found tenants in memory for 30 seconds (`erp.gateway.tenant-cache-ttl`), keyed by id, and drops
  the entry after `PUT /api/tenants/{id}`. Unknown ids are not cached, so a new tenant works at once. A row changed or
  removed by hand (psql), and an update served by another gateway instance, take effect within that time.
- A tenant rename or accent change shows at once for the admin and at the next page load for other users.
- A new tenant needs a Keycloak user with `tenant_id` and a row; users without a row are refused (403).
