## Why

erp-lab is single-company. To serve several leasing companies on one deployment, every request must carry a tenant
that can be trusted. Phase 1 of multi-tenancy brings the tenant into identity and the gateway, before any service or
database changes.

## What Changes

- **ADR 0023**: tenant model, isolation strategy (shared DB + `tenant_id` + RLS later), alternatives, risks.
- **Keycloak**: `tenant_id` user attribute and a mapper into the tokens. Demo tenants "Acme Leasing" (`acme`, the
  existing users) and "Beta Fleet" (`beta`, new `beta-*` users); a `no-tenant` user for the refusal path.
- **Gateway**: checks the claim on `/api/**` (403 when missing or unknown), `/api/me` returns the tenant, `X-Tenant-Id`
  goes to the services, the access log carries the tenant.
- **Shell**: shows the tenant name; a 403 from `/api/me` shows "No access" and does not loop to login.
- **Docs**: README, security and development guides.

Out of scope: RLS, a tenancy library, `tenant_id` columns, Kafka envelope, tenant settings UI, services validating the
claim (phases 2 and 3).

## Capabilities

### New Capabilities

- `tenant-identity`: tenant claim, gateway gate, tenant in `/api/me`, header and log.

### Modified Capabilities

- `frontend-shell`: tenant name in the header; no-tenant account screen.
