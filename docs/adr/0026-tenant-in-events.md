# ADR 0026: The tenant travels in the event

Status: Accepted, 2026-12-22. Supersedes the "Messages" and "Service accounts" bullets of [ADR 0024](0024-tenant-data-isolation.md).

## Context

Until now messages carried no tenant. Listeners ran as a configured default tenant (`acme`) and billing read fleet and
contract with a service account pinned to `acme`. A second tenant's saga could not complete.

## Decision

- **Envelope.** `OutboxWriter` writes `tenantId`, the tenant of the writing transaction, into every payload. It throws when no
  tenant is set, so no event leaves without one. The `outbox` and `processed_event` tables get a `tenant_id` column that
  defaults to the transaction's tenant, with forced row-level security like every tenant table.
- **Consumers.** A listener reads `tenantId` with `MessageTenant.of` and runs the handler in `TenantContext.runAs`. A missing
  or malformed tenant makes the message malformed: it is skipped and logged with topic, partition and offset. The setting
  `erp.tenancy.default-tenant` no longer exists.
- **Relay.** The relay serves all tenants through the `<service>_sys` login ([ADR 0025](0025-system-login.md)). Its grants:
  `select` on `outbox` and `update (sent_at)`, with two policies for that login on `outbox`. fleet-service gets `fleet_sys` for this.
- **Service account.** The Keycloak service account of `erp-billing` has no `tenant_id`. Billing adds `X-Tenant-Id` (the tenant
  of the event it handles) to its reads. `TenantFilter("billing-service")` in fleet and contract takes the header only from a
  token that has that realm role and no `tenant_id` claim; a token with a claim always uses the claim, and a missing or
  malformed header is 403.

Alternatives rejected: putting the damage text or amounts into events so billing needs no read (events carry ids only,
a privacy rule that outlives this change); one service account per tenant (a Keycloak client per tenant, secrets per
tenant); trusting the header from every token (a user could pick any tenant).

## Consequences

- Events written before this change have no `tenantId`; a consumer that still has them in a topic skips them. On a dev stack
  with old unconsumed messages, run `scripts/infra.sh reset`.
- The service-token header is trusted because the token proves the caller is billing. A compromised billing service can read
  any tenant's returns; that is the same power it had before, now explicit.
