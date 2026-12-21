# ADR 0005: BFF through the gateway

Status: Accepted, 2026-11-26

## Context

Fleet writes, and later credit decisions, contracts and billing, must be limited to roles. Users sign in at Keycloak (OIDC). The open question is who holds the tokens: the browser or the gateway. The shell and every remote share one origin through the API proxy ([ADR 0004](0004-same-origin-api-proxy.md)).

## Decision

The gateway is the OIDC client (Authorization Code flow, confidential client `erp-gateway`). It keeps the tokens in its session. The browser holds only the `ERP_SESSION` cookie (httpOnly, `SameSite=Lax`) and a readable `XSRF-TOKEN` cookie. For every `/api/**` call the gateway relays the user's access token to the service (`TokenRelay`) and drops the browser's cookies. Services are resource servers: they check signature, issuer and expiry and enforce the roles themselves. See [security](../security.md).

Alternatives rejected:

- **SPA with tokens (Authorization Code with PKCE in the browser).** Access and refresh tokens would live in JavaScript, readable by any script that runs in the page, and every remote would need token storage and refresh logic. Rejected because a single XSS would leak long-lived credentials.
- **Per-remote auth.** Each remote logging in on its own gives several sessions and several login redirects, although the remotes already share one origin. Rejected because "who is signed in" must have one answer. The shell and the remotes share one `@erp/auth` package instead.

## Consequences

- No token ever reaches the browser. A stolen cookie is limited by the session timeout and the `SameSite` flag.
- Unsafe requests need CSRF protection, because a cookie authenticates them. The gateway checks `X-XSRF-TOKEN`.
- Sessions live in gateway memory. A gateway restart signs everyone out, and a second gateway instance would need a shared store (Spring Session with Redis).
- The login, callback and logout paths must stay on the shell origin, so both proxies forward them.
- Services stay safe when called directly, because they validate the token themselves.
- One issuer: Keycloak signs tokens with its public URL while containers reach it by an internal name.
