## Why

Messages carry no tenant, so every Kafka listener runs as a fixed default tenant (`acme`), and billing reads fleet and
contract with a service account whose token is pinned to `acme`. A second tenant's saga cannot complete. This change puts
the tenant in the event and removes both fixed values.

## What Changes

- **Envelope**: `OutboxWriter` writes `tenantId` (the current tenant) into every event and into a `tenant_id` column of
  `outbox`. It fails when no tenant is set.
- **Consumers**: fleet, contract and billing listeners read `tenantId`, run the handler in `TenantContext.runAs`, and skip
  a message with a missing or malformed tenant as malformed (ids and offsets only in the log). `processed_event` gets
  a `tenant_id` column. `erp.tenancy.default-tenant` is removed.
- **Relay**: `outbox` and `processed_event` get forced RLS. The relay reads and marks rows of all tenants through the
  `<svc>_sys` login ([ADR 0025](../../../docs/adr/0025-system-login.md)); fleet gets `fleet_sys`.
- **Service account**: the billing service account loses its `tenant_id` attribute and mapper. Billing sends the tenant of
  the event it is handling in `X-Tenant-Id`. fleet and contract accept that header only from a token with the role
  `billing-service` and no `tenant_id` claim; user tokens still ignore it. Damage text is not added to events: events keep
  carrying ids only, so billing still reads the return from fleet.

Out of scope: tenant settings UI (`tenant-ui-settings`).

## Capabilities

### Modified Capabilities

- `tenant-events`: new capability, see the spec.
