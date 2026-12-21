## Why

Signing in sends the browser to Keycloak's own host and port (`localhost:8180`) and shows Keycloak's stock page, so
users see that they leave the app and which product handles identity. Keycloak's whole surface (admin console, other
realms, discovery, management endpoints) sits on a published port. Separately, the shell shows "Sign-in failed" for any
401 after a login was started, even when that login was only abandoned, instead of sending the user to log in.

The owner chose to keep Keycloak's hosted login (passwords never pass through app code, ADR 0005) but serve it on the
app origin, in the app's look, with Keycloak's other endpoints closed.

## What Changes

- Serve Keycloak's login under `/auth` on the shell origin: nginx in containers and the rspack dev server in dev
  proxy an allowlist of login paths straight to Keycloak; every other `/auth` path is 404. Keycloak runs with
  `KC_HTTP_RELATIVE_PATH=/auth` and hostname `http://localhost:<SHELL_PORT>/auth`, so the issuer is on the app origin;
  the admin console stays on the loopback-only Keycloak port.
- A login theme `erp-lab`: the app's tokens, base styles and Inter font mounted live from `@erp/tokens`, the erp-lab
  mark and wordmark, glass card, accessible form and errors.
- Realm: brute-force detection (temporary lockout after 5 failures), `displayName`, `loginTheme`, client `baseUrl`.
- nginx hides its version.
- The gateway marks the end of a login with `login=ok` or `login=failed`; the shell shows "Sign-in failed" only when it
  is still signed out with one of those markers, and an abandoned login always goes back to the login page.
- The app's cookies are stripped from requests to `/auth`; a dedicated `lockout` test user.
- ADR 0010 and the security, development and accessibility docs.

Out of scope: HTTPS and Secure cookies, Keycloak production mode, `SameSite=Strict`,
MFA/WebAuthn, password policy, reset-password email, account/admin/email themes, nginx rate limiting, CSP tightening,
login for a standalone remote without the shell, README and screenshots (deferred by the owner).

This branch stacks on `adopt-inter-typeface` (#10), which stacks on `add-logo` (#9): the theme uses their font and
mark. Merge #9 and #10 first.

## Capabilities

### Modified Capabilities

- `user-sessions`: the login page is on the shell origin; a failed login returns to the shell; lockout.
- `frontend-shell`: when "Sign-in failed" is shown; `/auth` on the shell origin; Keycloak internals closed; branded
  login page.
- `accessibility`: the login page's screens and states.
- `local-environment`: Keycloak on loopback, realm theme and brute-force settings.

## Impact

- `docker-compose.yml` (Keycloak env, port, theme mounts; app services' Keycloak URLs), `infra/docker/nginx-spa.conf`,
  `infra/docker/frontend-app.Dockerfile`, `infra/keycloak/realm-erp-lab.json`, new `infra/keycloak/themes/erp-lab/`, new `infra/auth-allowlist.json` (outside the Keycloak import dir),
  `.env.example`.
- `services/*/src/main/resources/application.yml` (Keycloak URL defaults), gateway `SecurityConfig.java` (failure
  handler).
- `frontend/shell/rspack.config.ts`, `frontend/shell/src/App.tsx`, `frontend/packages/auth/src/index.ts`.
- Tests: `frontend/stack-e2e`, `scripts/infra.test.sh`, shell unit and e2e, gateway `UserSessionsTest`, icons
  copies test.
- Docs: `docs/adr/0010-keycloak-on-the-app-origin.md`, `docs/security.md`, `docs/development.md`,
  `docs/accessibility.md`.
