## Why

The gateway reads the tenant row from the database on every `/api/**` call. The row almost never changes.

## What Changes

- A small in-memory cache of tenant rows in the gateway, 30 seconds by default (`erp.gateway.tenant-cache-ttl`),
  keyed by tenant id. A successful `PUT /api/tenants/{id}` evicts that tenant.
- Only found tenants are cached, so a new row is accepted at once.

No new dependency: Caffeine is not on the classpath and the key set is the handful of real tenants.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `tenant-settings`: lookups are cached for a short time.
