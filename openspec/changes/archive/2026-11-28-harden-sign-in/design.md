## Context

The gateway is a BFF (ADR 0005): it builds every Keycloak URI from `erp.keycloak.public-url` and `internal-url` plus
`/realms/...` (`services/gateway/.../security/SecurityConfig.java:69-83`) and requires the ID token issuer to equal
`publicUrl/realms/erp-lab` (`:81`, `:87-95`). `oauth2Login` has no failure handler (`:151`). The services validate JWTs
with `KEYCLOAK_PUBLIC_URL` as issuer and `KEYCLOAK_INTERNAL_URL` for JWKS. Compose runs Keycloak with
`KC_HOSTNAME=http://localhost:8180`, backchannel dynamic, the port published on all interfaces
(`docker-compose.yml:46-76`). The shell's nginx (`infra/docker/nginx-spa.conf:11-21`) and rspack dev server
(`frontend/shell/rspack.config.ts:48-54`) forward `api|oauth2|login|logout` to the gateway (ADR 0004). The shell shows
"Sign-in failed" whenever `/api/me` is 401 and the in-flight flag set by `login()` exists (`App.tsx:143-150`,
`packages/auth/src/index.ts:78`). Inter (`packages/tokens/fonts/`, `fonts.css`) and the `Logo` mark
(`packages/icons`) come from the stacked branches.

## Decisions

### D1. The shell server proxies `/auth` straight to Keycloak, not the gateway

nginx proxies to `$kc` (`ERP_KEYCLOAK_URL`, image default `http://keycloak:8080`, set in
`frontend-app.Dockerfile` next to `ERP_GATEWAY_URL`); the rspack dev server proxies `/auth` to
`ERP_KEYCLOAK_URL ?? 'http://localhost:8180'`. Routing through the gateway would need three BFF exceptions
(keep cookies despite the global `RemoveRequestHeader=Cookie`, skip the global `TokenRelay` so no user token reaches
Keycloak, exempt `/auth/**` from CSRF) — three security holes against one allowlist. Same pattern as ADR 0004. Remote
dev servers (3001-3003) get no `/auth` proxy: Keycloak generates every URL on the shell origin.

### D2. Hostname and issuer on the shell origin

```
KC_HTTP_RELATIVE_PATH: /auth
KC_HTTP_MANAGEMENT_RELATIVE_PATH: /
KC_HOSTNAME: http://localhost:${SHELL_PORT:-3000}/auth
KC_HOSTNAME_BACKCHANNEL_DYNAMIC: "true"
ports: ["127.0.0.1:${KEYCLOAK_PORT:-8180}:8080"]
```

`KC_HTTP_RELATIVE_PATH` keeps the path unchanged through the proxy (no rewrite); it is a build option, and `start-dev`
rebuilds on start, so an existing volume needs no reset. With a full-URL hostname, `iss` is
`http://localhost:3000/auth/realms/erp-lab` also for tokens fetched on the backchannel (`keycloak:8080/auth`); a test
asserts this. The management port (9000) keeps `/health/ready` for the healthcheck. `KC_PROXY_HEADERS` stays unset, so
Keycloak ignores `Host` and `X-Forwarded-*` and always uses the fixed hostname.

No runtime OIDC discovery is used anywhere: the services set `jwk-set-uri` (internal URL) plus `issuer-uri` (only
compared with `iss`), and the gateway builds its `ClientRegistration` by hand from `public-url` and `internal-url`
(`SecurityConfig.java:69-83`). Only the internal URL must be reachable from the JVMs.

Defaults: gateway and services `${KEYCLOAK_PUBLIC_URL:http://localhost:${SHELL_PORT:3000}/auth}` and
`${KEYCLOAK_INTERNAL_URL:http://localhost:${KEYCLOAK_PORT:8180}/auth}`. Compose sets, for each of gateway,
fleet-service, customer-service and contract-service, `KEYCLOAK_PUBLIC_URL=http://localhost:${SHELL_PORT:-3000}/auth`
and `KEYCLOAK_INTERNAL_URL=http://keycloak:8080/auth`. No Java change for the issuer.

Coupling: the issuer contains `SHELL_PORT`. A shell on another port than the one Keycloak and the gateway were started
with makes every login fail with `?login=failed` (issuer mismatch); `docs/development.md` says so.

Files that carry the old Keycloak URL and change with D2: `docker-compose.yml` (Keycloak env and port, the `keycloak-init` one-shot, four
`KEYCLOAK_PUBLIC_URL`, four new `KEYCLOAK_INTERNAL_URL`), the four `application.yml`, `.env.example` (comment),
`scripts/infra.test.sh` (`realm_after_reset` and the admin calls on `$KC_PORT/auth`), `frontend/stack-e2e/e2e/stack.spec.ts`
(logout waits, admin API), `docs/security.md` (admin console address and the `frontendUrl` step) and `docs/development.md` (URL table and
defaults). `TestJwt.ISSUER` in the three services builds the tests' own decoder; the tester checks whether it must
follow and only then changes it.

Spike result (task 1.0, Keycloak 26.4.0, throwaway project `erp-lab-spike`, nginx proxy standing in for the shell origin):

(a) `KC_HOSTNAME_ADMIN` alone does not keep the admin console on the Keycloak port. The console page at
`:18180/auth/admin/master/console/` loads, and its config has `authUrl`/`adminBaseUrl` on `:18180`, but `serverBaseUrl`
and `authServerUrl` stay on the shell origin; a headless Chromium login (Playwright from `frontend/stack-e2e`) showed the
master login page, its form action and the token call on the shell origin, which D6 answers with 404. The same happens
without `KC_HOSTNAME_ADMIN`. Solution that works (second spike run): drop `KC_HOSTNAME_ADMIN` and set the realm attribute
`frontendUrl` of the master realm to `http://localhost:${KEYCLOAK_PORT:-8180}/auth`, with `KC_HOSTNAME` still on the shell
origin. Then the console config (`serverBaseUrl`, `adminBaseUrl`, `authUrl`, `authServerUrl`) is all on `:18180`, the
headless login runs entirely on `:18180` (authorization page, form action, token call, final redirect), the master
`admin-cli` token carries `iss=http://localhost:18180/auth/realms/master` and the admin API accepts it, while
`erp-lab` discovery still reports `issuer=http://localhost:13000/auth/realms/erp-lab` (the realm attribute is per realm).
`KC_HOSTNAME_ADMIN` is not needed and is not set.

How it is applied: the master realm is not imported, so a one-shot compose service `keycloak-init` (same image,
`restart: "no"`, `depends_on: keycloak: service_healthy`, `entrypoint` a short `bash -c`) runs
`kcadm.sh config credentials --server http://keycloak:8080/auth --realm master --user "$KEYCLOAK_ADMIN" --password
"$KEYCLOAK_ADMIN_PASSWORD"` and `kcadm.sh update realms/master -s attributes.frontendUrl=http://localhost:${KEYCLOAK_PORT:-8180}/auth`
on every `up`. It is idempotent (the spike ran the same two commands inside the Keycloak container, rc 0, the attribute
reads back as `frontendUrl`) and Keycloak keeps no data volume, so every start begins without the attribute and every
`up` re-applies it. The service itself, as a compose one-shot under `up --wait`, was not run in the spike; task 1.2 checks it, and if
`--wait` objects to an exited service the same two commands move into `scripts/infra.sh up` after the wait. Decision in 1.2: they live in `scripts/infra.sh up` after the wait (via `docker compose exec` in the Keycloak container, `ERP_MASTER_FRONTEND_URL` from compose); a plain `docker compose up` skips them, so the admin console login then lands on the shell origin (404).
`scripts/infra.test.sh` checks the result with `GET /auth/admin/realms/master` (`attributes.frontendUrl`) after a
reset, and the stack e2e checks that the console page's config points at the Keycloak port. The master-realm
authorization endpoint stays unreachable on the shell origin (404), as D6 requires.

Also verified: `KC_HTTP_RELATIVE_PATH=/auth` with `KC_HTTP_MANAGEMENT_RELATIVE_PATH=/` keeps `/health/ready` on 9000.

(c) A token fetched on the backchannel (`http://keycloak:8080/auth/...` from the compose network) and one fetched on
`:18180` both carry `iss=http://localhost:13000/auth/realms/<realm>` (the full-URL `KC_HOSTNAME`). Discovery on the
backchannel returns that issuer with `token_endpoint`/`jwks_uri` on `keycloak:8080/auth`, as D2 expects.

Realm importer: it parses every `*.json` in `/opt/keycloak/data/import` as a realm and fails startup on a non-realm
file (`Unrecognized field "hello" ... RealmRepresentation`). Confirmed that `infra/auth-allowlist.json` must stay outside
`infra/keycloak/`.

(b) See D7: the common theme folder needs no `theme.properties`.

### D3. Cookies, CSRF, framing

`ERP_SESSION` stays httpOnly and Lax. Keycloak cookies get path `/auth/realms/erp-lab/` and never reach `/api`. The
app's own cookies are stripped from requests to `/auth`: nginx sets `Cookie` from a `map $http_cookie $kc_cookie` at http level
(top of the template, outside `server{}`) that drops `ERP_SESSION` and `XSRF-TOKEN` wherever they sit in the header
(start, middle, end, only cookie), and the dev proxy does the same in `onProxyReq`. Tests: `scripts/infra.test.sh` runs
the shell image with `ERP_KEYCLOAK_URL` pointing at a small echo stub that answers with the `Cookie` header it got;
a shell unit test drives the dev proxy against a local `http.createServer` target. Keycloak's form keeps its own
protection (session code, execution, tab id, auth-session cookie); OIDC `state` protects the callback; the gateway's
XSRF handling is unchanged. `frame-ancestors 'self'` now means the app origin. Cookies are host-scoped, not
port-scoped, so the browser also sends `ERP_SESSION` to `localhost:8180`; `docs/security.md` records it as a dev-only
limit (loopback, admin only).

### D4. Realm

Client `erp-gateway` keeps its redirect URIs and gets `"baseUrl": "http://localhost:${SHELL_PORT:3000}/"` for
"Back to application" on Keycloak's error pages. Realm gets `"displayName": "erp-lab"`, `"loginTheme": "erp-lab"`.

### D5. Brute force

`"bruteForceProtected": true, "permanentLockout": false, "failureFactor": 5`; waits stay at Keycloak's defaults
(60 s rising to 15 min, reset after 12 h). A locked user sees the same "Invalid username or password", so the lockout
is not revealed. The realm gets a sixth user `lockout` (no role, same dev password) used only by the lockout test, so
no other test is locked out; the test runs serially and unlocks it in `finally` with
`DELETE /auth/admin/realms/erp-lab/attack-detection/brute-force/users/{id}` on the Keycloak port.

### D6. Allowlist and hidden surface

One table, `infra/auth-allowlist.json` (path and expected status: proxied, 404, or the shell page), is the
single source for the tests: a shell unit test runs the dev middleware against it, and the container e2e and
`scripts/infra.test.sh` request every row on the shell origin. Proxied paths, in nginx and in the dev server:

- `/auth/realms/erp-lab/protocol/openid-connect/auth`
- `/auth/realms/erp-lab/protocol/openid-connect/logout` and `/logout/logout-confirm`
- `/auth/realms/erp-lab/login-actions/*` (authenticate, required actions, reset credentials, restart)
- the exact theme files: `/auth/resources/<ver>/common/erp-lab/{tokens.css,base.css,fonts.css}`,
  `/auth/resources/<ver>/common/erp-lab/fonts/*.woff2`, `/auth/resources/<ver>/login/erp-lab/css/erp-lab.css`

Anything else in a mounted directory is not public, so a later mount cannot leak through the app origin.

```nginx
set $kc "${ERP_KEYCLOAK_URL}";
location ~ ^/auth/(realms/erp-lab/(protocol/openid-connect/(auth|logout(/logout-confirm)?)$|login-actions/)|resources/[^/]+/(common/erp-lab/((tokens|base|fonts)\.css|fonts/[^/]+\.woff2)|login/erp-lab/css/erp-lab\.css)$) {
  # proxy_pass with a variable forwards the raw URI: refuse dot-segments, matrix params, double slashes, encoded / \ .
  if ($request_uri ~ "^[^?]*(;|\.\.|//|%2[eEfF]|%5[cC])") { return 404; }
  proxy_set_header Cookie $kc_cookie;          # map drops ERP_SESSION and XSRF-TOKEN
  proxy_set_header Forwarded "";
  proxy_set_header X-Forwarded-For "";
  proxy_set_header X-Forwarded-Host "";
  proxy_set_header X-Forwarded-Proto "";
  proxy_pass $kc;
}
location /auth/ { return 404; }
location = /auth { return 404; }
```

No `^~ /auth/` (it would skip the regex). Matching is case-sensitive like Keycloak, so `/AUTH/...` falls to the shell
page and never reaches Keycloak. `server_tokens off`, so no response carries an nginx version. Everything else under
`/auth` is 404, among them `/auth/`, `/auth/admin/`, `/auth/admin/master/console/`, `/auth/realms/master/`,
`/auth/realms/erp-lab`, `/auth/realms/erp-lab/.well-known/openid-configuration`,
`/auth/realms/erp-lab/account/`, `/auth/realms/erp-lab/protocol/openid-connect/{token,certs,userinfo}`,
`/auth/health/ready`, `/auth/metrics`. `/admin`, `/health` and `/metrics` outside `/auth`, requested with
`Accept: text/html`, answer the shell's `index.html` (nginx `try_files`, the dev server's history fallback). The dev
server adds the `/auth` proxy and, first in `setupMiddlewares`, a 404 for `/auth` paths that fail the same allowlist and
guard; the cookie strip is in `onProxyReq`.

### D7. Theme `erp-lab`, no build step

```
infra/keycloak/themes/erp-lab/login/
  theme.properties        parent=base, import=common/erp-lab, styles=css/erp-lab.css (no stylesCommon: it resolves to common/keycloak; template.ftl links the three common files)
  template.ftl            copied from Keycloak 26.4.0 base, edited
  login.ftl               copied from Keycloak 26.4.0 base, edited
  messages/messages_en.properties   loginTitle "Sign in · erp-lab", doLogIn "Sign in"
  resources/css/erp-lab.css         page fields (port of shell.css), glass card, inputs on --control, accent button,
                                    errors, 320 px reflow
```

Mounts, both directories and read-only, siblings so neither sits inside the other:

```
- ./infra/keycloak/themes/erp-lab/login:/opt/keycloak/themes/erp-lab/login:ro
- ./frontend/packages/tokens:/opt/keycloak/themes/erp-lab/common/resources:ro
```

Directory mounts survive editors and `git checkout` replacing a file (single-file binds keep the old inode). The
tokens directory brings `tokens.css`, `base.css`, `fonts.css` and `fonts/`; only those are allowlisted (D6). `fonts.css`
points at `./fonts/InterVariable.woff2`, so the same relative URL resolves inside the theme: no copy of the font, no
second `@font-face`, `ss02` comes with `base.css`. `start-dev` disables theme caching.

Spike result (task 1.0): a common theme folder without `theme.properties` is served, with or without `import=common/erp-lab`
(`/auth/resources/<ver>/common/erp-lab/{tokens,base,fonts}.css` and `fonts/InterVariable.woff2` returned 200 from the
mounted tokens directory; the login page rendered with the mounted `login/erp-lab/css/erp-lab.css`). No empty
`theme.properties` fallback needed. Caveat: `stylesCommon` entries resolve against `url.resourcesCommonPath`
(`.../common/keycloak/`), not the imported theme, so `stylesCommon=tokens.css fonts.css base.css` renders links to
Keycloak's own `common/keycloak/*.css`. The edited `template.ftl` therefore links the three files itself, as
`${url.resourcesCommonPath?replace('/common/keycloak', '/common/erp-lab')}/tokens.css` (and `fonts.css`, `base.css`),
and `theme.properties` drops `stylesCommon` (keep `import=common/erp-lab` for the intent). The same directory also serves
`package.json` (and any other file in it) on the loopback Keycloak port 8180, so the whole tokens directory is readable there; only the D6 allowlist keeps them off the shell origin. The existing
`./infra/keycloak:/opt/keycloak/data/import:ro` stays; the allowlist table sits in `infra/`, outside the import dir, so the importer never sees a non-realm JSON file.

`template.ftl`: header comment naming 26.4.0; header with the erp-lab mark as inline SVG (the `Logo` path,
`aria-hidden`) and the wordmark text; the card in `<main>` with one `<h1>`; page messages `role="alert"` for errors and
`role="status"` for info; keep `lang`; drop PatternFly, the locale menu, the favicon link and every script, style or image reference outside the
allowlist (`common/keycloak`, `${url.resourcesPath}/img/`, `/js/`). The only theme files are those the allowlist
names; `fonts.css` references only `fonts/*.woff2`. `login.ftl`: visible labels, `autocomplete="username"` / `"current-password"` (paste and password
managers, WCAG 3.3.8), on error `aria-invalid` and `aria-describedby` pointing at the message and focus on the first
invalid field, otherwise autofocus on username. A test checks that the rendered login page makes no request that
answers 404. The icons copies-in-sync test (`packages/icons/test/logo.test.tsx`, a list of copy files) gets
`infra/keycloak/themes/erp-lab/login/template.ftl` added, so the inline mark cannot drift.

### D8. Sign-in failure

The gateway marks both ends of the round trip. Success handler: redirect to `/?login=ok` (one-shot marker); the shell
then opens the return path it saved in `sessionStorage`, as today. Failure handler: `RedirectServerAuthenticationFailureHandler("/?login=failed")` for unknown or
expired state, `error=` from Keycloak (for example `access_denied`), a failed token exchange or an issuer mismatch.

The shell `Layout` reads the `login` parameter once into state (StrictMode-safe) and removes it from the address with
`history.replaceState`, so a retry never stores it as the return target (chosen over `navigate(..., { replace: true })`: it needs no router state and runs once; the router location may still show `?login` until the next navigation, which is harmless). Then:

- signed in: ignore the marker;
- signed out with `login=failed`, or with `login=ok` (the session did not stick, for example cookies blocked): show
  "Sign-in failed" with Retry and do not redirect;
- signed out with no marker: always call `login()`.

An abandoned login (Back from the login page, a closed tab) returns without a marker, so it always goes back to the
login page; a real loop is impossible because the failure screen needs a marker the gateway only sets at the end of a
round trip. The in-flight flag (`LOGIN_IN_FLIGHT_KEY`) and its counter are removed. Back can restore the shell from
the bfcache without running effects, so the shell HTML is served with `Cache-Control: no-store` (nginx and the dev
server) and a `pageshow` handler calls `login()` when `event.persisted` and the user is still signed out. A shell unit
test covers the handler (Playwright's Chromium usually has the bfcache off).

## Risks / Trade-offs

- The admin console works only because the master realm's `frontendUrl` is set at start (D2); if the one-shot fails the console login lands on the shell origin and is 404, admin REST on the Keycloak port still works.
- The copied templates are tied to Keycloak 26.4.0 and must be re-diffed on a bump (header comment).
- nginx forwards the raw URI; the guard is the defence against `..`, `;`, `//` and encoded separators, covered by the
  shared allowlist table.
- The issuer depends on `SHELL_PORT` (D2).
- A standalone remote on 3001-3003 needs the shell server on 3000 for login.
- Five typos lock a dev user for 60 s or more; a Keycloak restart clears it.
