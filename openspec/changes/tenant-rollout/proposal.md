## Why

Phase 2 isolated fleet-service. customer, contract and billing still share rows between tenants. This change rolls the
same recipe out, one service per pull request, and fixes the test flake and the infra self-test found on the way.

## What Changes

- **customer-service** (PR 1): V3 adds `tenant_id`, forced RLS on `customer` and `lease_application`, email and
  registration number unique per tenant; runs as `customer_app`.
- **contract-service** (PR 2) and **billing-service** (PR 3): the same. Billing's scheduled jobs (overdue, late fees)
  iterate tenants explicitly.
- **Infra**: `02-app-roles.sh` creates `<svc>_app` for all four services; new `.env` keys `<SVC>_APP_DB_PASSWORD`.
- **Test**: `VehicleSwapTests.eventFields` no longer checks the raw JSON for "420" (random ids contain it by chance).

Out of scope: the Kafka envelope (change `tenant-events`), tenant settings UI.

## Capabilities

### Modified Capabilities

- `tenant-data-core`: the isolation requirements now hold for every service.
