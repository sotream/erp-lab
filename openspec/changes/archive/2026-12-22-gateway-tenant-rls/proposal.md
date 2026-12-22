## Why

The gateway's `tenant` table had no row-level security, and the gateway queried it as the table owner. One query with a
missing `where` would show or change another tenant.

## What Changes

- The gateway queries as `gateway_app`, which owns nothing; Flyway keeps the owner login `gateway`.
- Forced row-level security on `tenant`: a transaction reaches only the row of the tenant it names.
- Every lookup names the tenant first: the `tenant_id` claim of the signed token. No system login (ADR 0025) is needed,
  because the gateway never reads across tenants.
- `GATEWAY_APP_DB_PASSWORD`, `02-app-roles.sh`, compose and docs.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `tenant-settings`: the database enforces the own-tenant rule.
