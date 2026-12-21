# ADR 0010: Keycloak on the app origin

Status: Accepted, 2026-11-28

## Context

[ADR 0005](0005-bff-through-the-gateway.md) put sign-in at Keycloak and kept the tokens in the gateway. Keycloak sat on
its own origin (`localhost:8180`), so the login page had another host, port and cookie jar than the app, and the
sign-in could not look like the app. The shell origin already proxies the gateway paths
([ADR 0004](0004-same-origin-api-proxy.md)). Putting Keycloak behind it must not expose its admin console, tokens or
keys to the app origin.

## Decision

- **The shell server proxies `/auth` straight to Keycloak, not through the gateway.** nginx uses `ERP_KEYCLOAK_URL`
  (image default `http://keycloak:8080`), the rspack dev server uses `ERP_KEYCLOAK_URL` or `http://localhost:8180`.
  Through the gateway it would need three BFF exceptions (keep cookies, skip `TokenRelay`, exempt CSRF), which are
  three holes against one allowlist. The remote dev servers (3001 to 3003) have no `/auth` proxy.
- **Keycloak runs under `/auth` with a fixed public hostname on the shell origin.** `KC_HTTP_RELATIVE_PATH=/auth`,
  `KC_HOSTNAME=http://localhost:${SHELL_PORT:-3000}/auth`, backchannel dynamic, and `KC_PROXY_HEADERS` unset, so
  Keycloak ignores `Host` and `X-Forwarded-*`. The issuer is `http://localhost:3000/auth/realms/erp-lab`, also for
  tokens fetched on the backchannel (`keycloak:8080/auth`). Port 8180 is published on loopback only and serves the
  admin console: the `master` realm gets `frontendUrl` `http://localhost:8180/auth`, set by `scripts/infra.sh up`.
- **Only an allowlist of paths is proxied.** `infra/auth-allowlist.json` is the single table: authorization and logout
  endpoints, `login-actions/*` and the exact theme files. Everything else under `/auth` answers 404 (admin console,
  other realms, `token`, `certs`, `userinfo`, discovery, health, metrics). nginx forwards the raw URI, so a guard
  refuses dot-segments, `;`, `//` and encoded `/` or `\` before the proxy. Matching is case-sensitive like Keycloak.
- **The app's cookies never reach Keycloak.** The proxy drops `ERP_SESSION` and `XSRF-TOKEN` from the `Cookie`
  header and clears `Forwarded` and `X-Forwarded-*`. Keycloak's own cookies are scoped to
  `/auth/realms/erp-lab/`, so they never reach `/api`. `ERP_SESSION` stays httpOnly and `SameSite=Lax`.

Alternatives rejected: routing `/auth` through the gateway (above); `KC_HOSTNAME_ADMIN` for the console (a spike showed
the console still builds its URLs on the shell origin, `frontendUrl` on the master realm works); proxying the whole of
`/auth` with a denylist (a new Keycloak path would be public by default).

## Consequences

- This replaces the "one issuer" consequence of ADR 0005 (a public URL for tokens, an internal name for containers).
  There is still one issuer, now `http://localhost:${SHELL_PORT}/auth/realms/erp-lab`. Containers reach Keycloak on
  `KEYCLOAK_INTERNAL_URL` (`keycloak:8080/auth`) for keys and tokens only. ADR 0005 is otherwise unchanged.
- The issuer contains `SHELL_PORT`. Keycloak, the gateway and the shell must start with the same value, or every
  login ends at `/?login=failed`.
- The login page can use the app's tokens and font, and sign-in is one origin.
- Browsers send cookies by host, not port, so `ERP_SESSION` also goes to `localhost:8180`. Dev only, loopback.
- The admin console login works only after `scripts/infra.sh up` has set `frontendUrl`; a plain `docker compose up`
  lands it on the shell origin (404).
- A new Keycloak path the login needs must be added to the allowlist and to the table the tests read.
