## Decisions

**D1. Same recipe as fleet (ADR 0024), no new decisions.** Library `services/tenancy`, V-migration with backfill
`acme`, forced RLS, `@TenantId` on entities, `<svc>_app` login, strict isolation tests.

**D2. One service per PR.** Each PR leaves the stack working. Service-to-service calls forward the caller's token, so the
tenant travels with it (customer to fleet, contract to customer). Messages and the billing service account are handled
in `tenant-events`.

**D3. Shared test base by copy.** Each service's `TestcontainersConfiguration` creates `<svc>_owner` and `<svc>_app`
from `tenancy/roles.sql`, with the fixture-mode default tenant `acme` (D6 of `tenant-data-core`).
