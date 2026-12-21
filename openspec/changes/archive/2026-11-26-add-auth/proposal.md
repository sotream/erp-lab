# Proposal

## Why

Anyone who can reach the shell can register, sell or re-mileage a vehicle. Every later module (credit decisions,
contracts, billing) handles money and personal data, so access control has to exist before them. The brief fixes the
roles: `sales`, `credit-officer`, `fleet-manager`, `accountant`, `admin`. The owner chose the BFF pattern: the
gateway logs users in and the browser never holds a token.

## What Changes

- Keycloak gets a committed realm `erp-lab`, imported on start: the five realm roles, a confidential client for the
  gateway, and one throwaway dev user per role.
- The gateway becomes an OIDC client of Keycloak (Authorization Code flow): login, logout (also at Keycloak), an
  httpOnly session cookie, CSRF protection for unsafe requests, `/api/me` with the user's name and roles, and
  `TokenRelay` so services receive the user's access token. API calls without a session get 401 problem+json, never a
  redirect.
- The shell proxy also forwards the gateway's login, callback and logout paths, so the whole flow stays on the shell
  origin.
- `fleet-service` becomes a JWT resource server: every Fleet endpoint needs a signed-in user, writes need
  `fleet-manager` or `admin`, others get 403.
- New shared frontend package `@erp/auth` (a Module Federation singleton): the current user, role checks, a `fetch`
  wrapper that adds the CSRF header and sends a 401 to login.
- Shell: sends signed-out users to login, shows the user and a logout action, shows only the modules a user's roles
  allow (optional `roles` in `remotes.json`).
- Fleet UI: register, status and mileage actions only for `fleet-manager` and `admin`; everyone else sees read-only
  screens.
- Full-stack test with a real browser login through Keycloak. Docs: a security guide with the flow and the role
  matrix, ADR-0005 for the BFF choice.
- Not in scope: roles for modules that do not exist yet (their changes add their rules), user management screens,
  social login, refresh-token rotation tuning, a shared session store for several gateway instances.

## Capabilities

### New Capabilities

- `user-sessions`: signing in and out through the gateway, the session, CSRF, the current-user endpoint and the
  401 contract for the API.
- `role-access`: the roles, the dev identities, and which role may do what across modules.

### Modified Capabilities

- `api-gateway`: routes relay the user's token; unauthenticated API calls get 401.
- `fleet-vehicles`: endpoints require a signed-in user, writes require `fleet-manager` or `admin`.
- `fleet-ui`: write actions appear only for permitted roles; a 403 is shown, not swallowed.
- `frontend-shell`: login redirect, user menu, logout, role-based module visibility, auth paths through the proxy.
- `local-environment`: Keycloak starts with the `erp-lab` realm; the full stack signs a user in end to end.
- `ui-screenshots`: the screenshot set shows a signed-in user.

## Impact

- New: `infra/keycloak/realm-erp-lab.json`, `frontend/packages/auth`, `docs/security.md`, ADR-0005.
- Changed: gateway (security config, session, routes), `fleet-service` (resource server, role checks, tests),
  shell (auth flow, user menu, proxy paths, nginx template), Fleet remote (`api.ts` via `@erp/auth`, role-gated
  actions), compose (Keycloak import and hostname, gateway client secret), screenshots, infra test, docs.
- Every existing Fleet API test now sends a token. Existing shell and Fleet e2e tests stub `/api/me`.
- New dependencies: Spring Security OAuth2 client and resource server, Spring Session (in-memory WebSession).
