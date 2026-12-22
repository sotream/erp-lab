# ADR 0023: Tenant model

Status: Accepted, 2026-12-21

## Context

erp-lab serves one leasing company. We want several companies ("tenants") on one deployment, each seeing only its own
vehicles, customers, contracts and invoices. This ADR fixes the model and the isolation strategy. Phase 1
(`tenant-identity`) only brings the tenant into the token and the gateway. The data layers follow in later phases.

## Decision

- **A tenant is an opaque id** (`acme`, `beta`: a lowercase slug) with a display name. The gateway holds the list of
  known tenants in `erp.tenancy.tenants` (id to name). Moved to a table in [ADR 0027](0027-tenant-registry.md).
- **Identity: one Keycloak realm (`erp-lab`).** Each user has a `tenant_id` attribute, which a protocol mapper on the
  `erp-gateway` client copies into the access and ID tokens as the `tenant_id` claim. A user belongs to exactly one
  tenant. Demo tenants: "Acme Leasing" (`acme`, the default: the existing dev users) and "Beta Fleet" (`beta`,
  `beta-*` users). `no-tenant` is a fixture without the attribute.
- **Gateway is the gate.** For every `/api/**` call it reads `tenant_id` from the ID token. Missing, blank,
  non-string or unknown: 403 `application/problem+json`, nothing reaches a service. Otherwise it sets
  `X-Tenant-Id` for the service (replacing any client value), writes `tenant=<id>` in the access log, and
  `/api/me` returns `tenant: {id, name}`. The tenant is fixed for a session; a change in Keycloak applies at the next sign-in.
- **Data isolation (later phases): shared database per service, a `tenant_id` column on every table, and Postgres
  row-level security** keyed on a per-transaction setting. Services take the tenant from the access token claim, not
  from the header alone (the header is for logs and convenience).
- **Messaging (later phase): shared Kafka topics**, `tenantId` in the event envelope, consumers set the tenant context
  from it.

Alternatives rejected:

- *Database (or schema) per tenant*: ADR 0002 already gives one database per service. Multiplying that by tenants
  makes Flyway, pools and onboarding heavy for a training project.
- *Realm per tenant*: one issuer, client and theme per tenant, and the gateway would need a multi-issuer setup.
  A user attribute is enough because users never belong to two tenants.
- *Topic per tenant*: topic and ACL sprawl, consumers must subscribe dynamically.
- *Application-only filtering (`WHERE tenant_id = ?` by hand)*: one forgotten clause leaks data. RLS is the backstop.
- *Tenant from a header or subdomain chosen by the client*: not trustworthy. Only the signed token counts.

## Risks and mitigations

- **RLS bypass by the owner role.** Table owners and superusers skip RLS. Services must connect as a non-owner role,
  and tables use `FORCE ROW LEVEL SECURITY`. Flyway runs as the owner.
- **Pooled-connection leak.** A tenant setting left on a pooled connection serves the next request. Use
  `SET LOCAL` inside the transaction, never session-level `SET`, and test that a request without a tenant sees nothing.
- **Async and Kafka context loss.** Thread-locals do not cross `@Async`, schedulers, reactive hops or consumers.
  The tenant must be passed explicitly (envelope, method argument) and a missing tenant must fail closed.
- **Scheduled jobs.** Overdue runs and late fees touch all tenants. They iterate tenants and set the context per
  tenant. A job without a tenant context must see no rows.
- **Backfill default tenant.** Existing rows get `acme` (the default tenant) in the migration that adds the column,
  then the column becomes `NOT NULL` with no default, so new code cannot forget it.
- **Stale claim.** Access tokens live 5 minutes and the gateway keeps its own ID token for the session. A user moved to
  another tenant keeps the old one until sign-in. Acceptable here; a forced logout is the fix if needed.
- **Header spoofing.** The gateway overwrites `X-Tenant-Id`. Services must not be reachable except via the gateway
  (already true) and will validate the token claim in phase 2.

## Consequences

- Every Keycloak user needs `tenant_id`, or sign-in ends at a "No access" screen (the shell does not loop to Keycloak).
- Adding a tenant needs a Keycloak user with the attribute and a row in the gateway's tenant table (`scripts/tenant-add.sh`, [ADR 0027](0027-tenant-registry.md)).
- Phase 1 isolates nothing in the data yet: all tenants still see the same rows until phase 2 and 3.
