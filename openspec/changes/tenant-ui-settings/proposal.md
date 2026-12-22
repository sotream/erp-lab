## Why

Phases 1-3 of multi-tenancy isolate tenants in identity, data and events, but the list of tenants is a static map in
the gateway config (ADR 0023 says "phase 3 may move it to a table"), and a tenant cannot change its own name or look.
Adding a tenant means editing the gateway and redeploying. This final phase makes tenants data, lets a tenant's admin
edit their own tenant, shows the tenant's branding in the shell, and documents how a new tenant is onboarded.

## What Changes

- The gateway reads tenants from a `tenant` table in its own database (Flyway), replacing `erp.tenancy.tenants`.
- New admin API in the gateway: `GET /api/tenants`, `GET /api/tenants/{id}`, `PUT /api/tenants/{id}`. Admin role
  only, always scoped to the caller's own tenant (403 for any other id).
- `/api/me` carries the tenant's accent and logo initials. The shell applies them at startup (accent from a fixed
  palette through `data-accent`, no inline styles) and gets a "Settings" screen for admins.
- Per-tenant onboarding script `scripts/tenant-add.sh` (tenant row, Keycloak admin user) and its docs.
- Docs: ADR 0027, security and development docs, README tenancy section, the dev-stack reset for Kafka messages
  written before `tenantId` existed.

## Capabilities

### New Capabilities
- `tenant-settings`: tenant table, admin API, branding in `/api/me`, onboarding script.

### Modified Capabilities
- `frontend-shell`: settings screen, tenant accent and initials.
- `local-environment`: a `gateway` database and login.

## Impact

`services/gateway` (JDBC, Flyway, new controller), `infra/postgres/init`, `docker-compose.yml`, `.env.example`,
`frontend/shell`, `frontend/packages/{auth,tokens}`, `scripts/`, `docs/`.
