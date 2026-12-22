## Why

A second gateway instance would sign users out, grant its own rate limits and serve a stale tenant.

## What Changes

- Sessions and rate-limit buckets live in Redis; the tenant cache is removed.

## Capabilities

### New Capabilities

### Modified Capabilities

- `api-gateway`: any instance serves any request.
- `tenant-settings`: tenant changes apply at once, replacing the brief cache.
- `rate-limits`: instances share one allowance.

## Impact

Gateway, `docker-compose.yml`, `.env` (`REDIS_PASSWORD`). ADR 0029.
