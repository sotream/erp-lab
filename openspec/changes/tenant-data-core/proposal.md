## Why

Phase 1 puts a trusted tenant in every token, but all tenants still share every row. Phase 2 isolates the data in one
service, fleet-service, as the pilot, and extracts the pieces into a shared library for the other services.

## What Changes

- **ADR 0024**: how a service isolates tenant data (token claim, `tenant_id` column, forced RLS, non-owner login,
  transaction-local setting, `@TenantId`), with alternatives and consequences.
- **Library `services/tenancy`**: `TenantContext`, `TenantFilter`, a transaction manager that sets the tenant, a Hibernate
  resolver.
- **fleet-service**: migration V9 adds `tenant_id` (backfill `acme`, `NOT NULL`), RLS on five tables, per-tenant VIN
  uniqueness; the service connects as `fleet_app`, Flyway as the owner; consumers run as the default tenant.
- **Infra**: `fleet_app` role script (also for existing volumes), compose and `.env` variable, demo seed in tenant
  `acme`, a tenant on the billing service account.
- **Tests first**: Testcontainers isolation tests written before the implementation.

Out of scope: the other services, the Kafka envelope, scheduled jobs per tenant, tenant settings UI.

## Capabilities

### New Capabilities

- `tenant-data-core`: tenant context from the token, tenant-scoped data, no cross-tenant access.
