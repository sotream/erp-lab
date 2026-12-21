# ADR 0011: Service-to-service calls with client credentials

Status: Accepted, 2026-11-28

## Context

Billing reads a contract from contract-service when it consumes a `ContractSigned` event. The listener runs on a Kafka
thread, so no user session or token exists. The gateway routes need a user session (`TokenRelay`), and contract-service
already calls customer-service directly. The vehicle-return saga will need the same kind of call.

## Decision

- **The calling service gets its own Keycloak client and realm role.** Client `erp-billing` is confidential, has
  service accounts on, and has the standard flow and direct grants off. Its secret comes from
  `ERP_BILLING_CLIENT_SECRET`. The service account `service-account-erp-billing` holds the realm role
  `billing-service`. The client uses the same realm-roles mapper as `erp-gateway`, so the role lands in the token the
  way every other role does.
- **The caller uses the client-credentials grant.** billing-service has one registration, `contracts`, and a
  `RestClient` with `OAuth2ClientHttpRequestInterceptor`. An
  `AuthorizedClientServiceOAuth2AuthorizedClientManager` works without a request context and caches the token until
  it expires. A 401 removes the cached token, so the next try fetches a new one. The token comes from Keycloak on the
  back channel and carries the public issuer ([ADR 0010](0010-keycloak-on-the-app-origin.md)), so the receiving
  service validates it unchanged.
- **The receiver opens one narrow matcher.** contract-service allows `GET /api/contracts/*` (detail only) for
  `billing-service`, next to the user roles that may read a contract. The list matcher stays as it was. Nothing else
  allows the role, and billing-service does not accept it. `ErpRoles.KNOWN` stays the five user roles, so `/api/me`
  never shows it.
- **The call goes straight to the service, not through the gateway.** Same reason as the customer client in
  contract-service: the gateway serves browser sessions.
- **The receiver checks the role, not the token's `azp`.** Any client given the role is trusted. This keeps the role
  converter of every service reading one claim.

Alternatives rejected: forwarding a user token (a listener has none); a client role in `resource_access` (cleaner
scoping, but every service's role converter would have to read a second claim); a shared static header secret or mTLS
(a second auth mechanism next to OIDC).

## Consequences

- A new calling service needs a client, a service account, a realm role and a matcher in the receiver. The
  vehicle-return saga follows this recipe.
- Limits, also in `docs/security.md`: any client that holds the role is trusted. The local secret is a known default.
  With `--app` the services publish no host port; under `bootRun` contract-service listens on `127.0.0.1:8083`, so a
  local user can still mint a billing token and read contracts there. Dev only.
- Keycloak has no volume, so a realm change is picked up by `scripts/infra.sh stop` and `up`.

## Related decisions

[ADR 0008](0008-transactional-outbox-and-idempotent-consumers.md) said the copied messaging code moves to a shared
module when Billing becomes the third user. That is deferred. Accepted ADRs are not edited, so this ADR records it.

- **What Billing copies from contract-service:** the listener's parse and skip, the dedupe insert, the error handler
  and topic bean, `ApiExceptionHandler` and `FieldErrorsException`, the `SecurityConfig` shape, the `Clock` bean, and
  the test helpers (`TestJwt`, `SettableClockConfig`, `TestcontainersConfiguration`). Billing has no outbox and no
  relay.
- **Why it waits:** the copies are small and differ in their details.
- **New trigger:** a third service that needs the outbox relay, or a fourth copy of the consumer.
