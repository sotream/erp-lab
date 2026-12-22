# Security

Users sign in at Keycloak. The gateway is the OIDC client and holds the tokens. The browser holds only cookies. The decision is in [ADR 0005](adr/0005-bff-through-the-gateway.md).

## Login, relay and logout

```mermaid
sequenceDiagram
    participant B as Browser
    participant S as Shell origin (:3000)
    participant G as Gateway
    participant K as Keycloak (behind /auth)
    participant F as fleet-service

    B->>S: GET /api/me
    S->>G: proxy
    G-->>B: 401 problem+json (no session)
    B->>S: GET /oauth2/authorization/keycloak
    S->>G: proxy, X-Forwarded-Host = shell
    G-->>B: 302 to Keycloak (redirect_uri on the shell origin)
    B->>S: GET /auth/realms/erp-lab/protocol/openid-connect/auth
    S->>K: proxy (allowlist, app cookies stripped)
    K-->>B: login page, then the form posts to /auth/.../login-actions/authenticate
    K-->>B: 302 /login/oauth2/code/keycloak?code=...
    B->>S: follow
    S->>G: proxy
    G->>K: code for tokens (back channel)
    G-->>B: 302 /?login=ok, Set-Cookie ERP_SESSION and XSRF-TOKEN
    B->>S: POST /api/fleet/vehicles (cookies, X-XSRF-TOKEN)
    S->>G: proxy
    G->>F: Authorization: Bearer access token (cookies removed)
    F-->>G: 201
    G-->>B: 201
    B->>S: POST /logout (_csrf)
    G-->>B: 302 Keycloak end-session (id_token_hint), then back to /
```

The shell calls `/api/me` first. A 401 sends the browser to `/oauth2/authorization/keycloak`. After login the shell returns the user to the page they asked for. Only same-origin paths are accepted as a return path.

The gateway marks the end of every login round trip: success redirects to `/?login=ok`, any failure (unknown or expired state, `error=` from Keycloak such as `access_denied`, failed token exchange, issuer mismatch) redirects to `/?login=failed` with no session. The shell reads the marker once and removes it from the address with `history.replaceState`. Signed in: the marker is ignored. Signed out with a marker: the shell shows "Sign-in failed" with Retry and does not redirect. Signed out without a marker: it always starts a login, so an abandoned login (Back from the login page) never gets stuck. The shell HTML is served with `Cache-Control: no-store`, and a `pageshow` handler starts a login when a signed-out page is restored from the back-forward cache.

No access, ID or refresh token is sent to the browser. The gateway refreshes an expired access token itself. If the refresh fails (the Keycloak session ended), it ends the session and answers 401.

## Session, CSRF and cookies

| Cookie        | Set by  | Flags                                  | Purpose                               |
|---------------|---------|----------------------------------------|---------------------------------------|
| `ERP_SESSION` | gateway | httpOnly, `SameSite=Lax`, not `Secure` | The session. Idle timeout 30 minutes. |
| `XSRF-TOKEN`  | gateway | readable by scripts                    | The CSRF token the SPA echoes back.   |

`POST`, `PUT`, `PATCH` and `DELETE` need the header `X-XSRF-TOKEN` with the cookie's value. Without it the answer is 403 `application/problem+json` and nothing reaches a service. `apiFetch` from `@erp/auth` adds the header. The logout form sends the token as `_csrf`.

## 401 contract

Every `/api/**` call without a valid session gets `401` with `application/problem+json`. It is never a redirect, so `fetch` callers can handle it. `apiFetch` turns a 401 into a new login. A service called directly without a valid token also answers 401. A valid token without the needed role gets 403. An unsafe request without a valid CSRF token gets 403 `application/problem+json` before the session check, so it never reaches the 401 path.

## Tenant

Every user has a `tenant_id` attribute in Keycloak. The `erp-gateway` client maps it into the access and ID tokens
([ADR 0023](adr/0023-tenant-model.md)). For each `/api/**` call the gateway reads the claim from the ID token. A missing,
blank or unknown tenant gets `403` `application/problem+json` and nothing reaches a service. Otherwise the gateway sets
`X-Tenant-Id` (it overwrites a client-sent value) and writes `tenant=<id>` in its access log. `/api/me` returns
`tenant: {id, name, accent, initials}`. The shell shows the name in the user menu, and a 403 from `/api/me` shows "No access" instead of
starting another login. Known tenants are rows of the gateway's `tenant` table ([ADR 0027](adr/0027-tenant-registry.md)). The gateway reads the row on every request, so a change or removal applies at once on every instance ([ADR 0029](adr/0029-gateway-multiple-instances.md)).

### Tenant admin API

`GET /api/tenants`, `GET /api/tenants/{id}` and `PUT /api/tenants/{id}` (name, accent, initials) are served by the gateway
for the role `admin` only and only for the tenant of the caller's token: any other id, existing or not, is `403`, a
non-admin is `403`, a bad body is `400`. The shell's Settings screen (`/settings`, admins) uses them. An accent is a preset
(`tokens.css`, `data-accent`) or a custom `#rrggbb` that the shell adjusts to readable shades ([ADR 0028](adr/0028-custom-tenant-accent.md)); no inline style is injected, so the strict
CSP stays.

### Onboarding a tenant

`scripts/tenant-add.sh <id> "<Name>" <admin-username> [initials]` creates the Keycloak admin user (`tenant_id`, role
`admin`, a one-time password it prints once) and the tenant row, on the running stack.

### Tenant isolation in a service

A service reads `tenant_id` itself from the access token ([ADR 0024](adr/0024-tenant-data-isolation.md)): `TenantFilter` from
`services/tenancy` answers 403 for a missing or malformed claim, and never reads `X-Tenant-Id`. The service's database
login owns nothing, every tenant table has `tenant_id` and a forced row-level-security policy, and each transaction
sets `app.tenant_id`, so a query sees only its tenant's rows even if the code forgets a `where`. A request with no
tenant sees no rows. fleet, customer, contract and billing do this today, and so does the gateway for its `tenant` table ([ADR 0027](adr/0027-tenant-registry.md)). Service-to-service HTTP calls forward
the caller's token, so the tenant travels with them. Every event carries `tenantId` and consumers run as it
([ADR 0026](adr/0026-tenant-in-events.md)). The billing service account has no tenant: billing names the tenant of the event it
handles in `X-Tenant-Id`, and fleet and contract read that header only from a token with the role `billing-service` and no
`tenant_id` claim. Every other token uses its claim and the header is ignored.

## Roles

Five realm roles: `sales`, `credit-officer`, `fleet-manager`, `accountant`, `admin`. `admin` may do everything the others may. Services read the roles from `realm_access.roles` in the access token. The gateway reads the same claim from the ID token for `/api/me`. Keycloak's own roles (`default-roles-*`, `offline_access`, `uma_authorization`) are ignored.

| Operation                                | sales | credit-officer | fleet-manager | accountant | admin |
|------------------------------------------|:-----:|:--------------:|:-------------:|:----------:|:-----:|
| Fleet: read (list, detail)               | yes   | yes            | yes           | yes        | yes   |
| Fleet: write (register, status, mileage) | no    | no             | yes           | no         | yes   |
| Fleet: record a return                   | no    | no             | yes           | no         | yes   |
| Fleet: read a return                     | no    | no             | yes           | yes        | yes   |
| Fleet: swap a vehicle                    | no    | no             | yes           | no         | yes   |
| Fleet: read a swap                       | no    | no             | yes           | yes        | yes   |
| Customers: read (customers, applications) | yes  | yes            | no            | yes        | yes   |
| Customers: register, submit application  | yes   | no             | no            | no         | yes   |
| Customers: decide a review               | no    | yes            | no            | no         | yes   |
| Contracts: read (list, detail), quote    | yes   | yes            | no            | yes        | yes   |
| Contracts: prepare, sign, cancel         | yes   | no             | no            | no         | yes   |
| Contracts: buy out                       | yes   | no             | no            | no         | yes   |
| Billing: read (invoices, detail)         | yes   | yes            | no            | yes        | yes   |
| Billing: record a payment                | no    | no             | no            | yes        | yes   |
| Billing: waive late fees                 | no    | no             | no            | yes        | yes   |
| Billing: issue a credit note             | no    | no             | no            | yes        | yes   |

`fleet-manager` has no access to Customers, Contracts or Billing: the services answer 403 and the shell hides the modules. contract-service forwards the caller's own token to customer-service when it prepares a draft; it holds no service account. billing-service is the one service with a service account (below).

customer-service checks a vehicle in Fleet with the caller's own bearer token, which the gateway relays and customer-service forwards unchanged. Fleet applies its normal read rule, so any role that may submit an application may also read the vehicle. customer-service holds no service account and never writes to Fleet.

A Fleet return holds free damage text that may name a person, so `GET /api/fleet/returns/{id}` is limited to `fleet-manager`, `accountant`, `admin` and the service role `billing-service` (Billing reads it to build the final invoice). `sales` and `credit-officer` only see on the vehicle that a return is open (`returnId`). `GET /api/fleet/swaps/{id}` has the same four roles (Billing reads it for the swap invoice) and `billing-service` gets 403 on every other Fleet path. Recording a return or a swap also needs a `preferred_username` claim (it becomes `recordedBy`); a token without it gets 403, before the body is validated. The damage text of a return or a swap is stored in Fleet and copied into Billing's invoices, appears in no event, error body or log, and has no retention rule.

The `billing-service` role is not a user role: billing-service answers 403 to it on every API path. A new module adds its rules in three places: the service's security filter chain (the real check), `hasRole` in its remote (hide what the user cannot do), and `roles` in its `remotes.json` entry (hide the module).

Waiving late fees (`POST /api/billing/invoices/{id}/fee-waiver`) needs the role and a `preferred_username` claim of at most 255 characters (it becomes `waivedBy`); a token without it gets 403, before the body is read, as for a Fleet return. The waiver reason is free text that may name a person, so, like the damage text, only accountant and admin see it in the detail; every reader sees amount, `waivedBy` and `waivedAt`. The reason appears in no log, event, error body, metric, span or list answer.
Issuing a credit note (`POST /api/billing/invoices/{id}/credit-notes`) follows the same rule: role plus a `preferred_username` of at most 255 characters (it becomes `issuedBy`), 403 before the body is read. Its reason is free text too: only accountant and admin see it in the detail, every reader sees amount, `issuedBy` and `issuedAt`, and it appears in no log, event, error body, metric, span or list answer.

## Dev users

The realm `erp-lab` is a committed file, `infra/keycloak/realm-erp-lab.json`. Keycloak imports it on start.

| User         | Role             |
|--------------|------------------|
| `sales`      | `sales`          |
| `credit`     | `credit-officer` |
| `fleet`      | `fleet-manager`  |
| `accountant` | `accountant`     |
| `admin`      | `admin`          |
| `lockout`    | none             |

`lockout` exists only for the brute-force test, so no other user gets locked.

The first five share one password, `ERP_DEV_PASSWORD`, which `scripts/init-env.sh` generates into `.env` (read it with `grep '^ERP_DEV_PASSWORD=' .env`). The gateway's client secret is `ERP_GATEWAY_CLIENT_SECRET` (generated the same way). Both are for local use only.

## Keycloak on the app origin

Keycloak runs under `/auth` and the browser sees only `http://localhost:3000/auth/...`. The token issuer is `http://localhost:3000/auth/realms/erp-lab` (`SHELL_PORT`). Changing `SHELL_PORT` changes the issuer: start Keycloak, the gateway and the shell with the same value, or every login fails. The reasons are in [ADR 0010](adr/0010-keycloak-on-the-app-origin.md).

```mermaid
flowchart LR
    B[Browser] -->|"/api, /oauth2, /login, /logout"| S[Shell server :3000]
    B -->|"/auth allowlist only"| S
    S --> G[Gateway]
    S -->|"/auth, cookies stripped"| K[Keycloak]
    G -->|"keys and tokens, internal URL"| K
    A[Admin, loopback only] -->|":8180/auth"| K
```

- **Allowlist.** The shell server proxies only the paths in `infra/auth-allowlist.json`: the authorization and logout endpoints, `login-actions/*` and the exact theme files. Everything else under `/auth` answers 404: admin console, other realms, and the token, keys, userinfo, discovery, health and metrics endpoints. The same table drives the unit, container and stack tests.
- **Raw-URI guard.** nginx forwards the raw URI, so a request with a dot-segment, `;`, `//` or an encoded `/` or `\` in the path answers 404 before it is proxied. Matching is case-sensitive, so `/AUTH/...` never reaches Keycloak. nginx sends no version (`server_tokens off`).
- **Stripped cookies and headers.** `ERP_SESSION` and `XSRF-TOKEN` are removed from the `Cookie` header, and `Forwarded` and `X-Forwarded-*` are cleared, on every request to `/auth`. Keycloak ignores forwarded headers anyway (`KC_PROXY_HEADERS` unset). Keycloak's cookies are scoped to `/auth/realms/erp-lab/` and never reach `/api`.
- **Brute force.** The realm locks a user after 5 failed passwords, for 60 s rising to 15 min (Keycloak defaults, reset after 12 h). A locked user sees the same "Invalid username or password", so the lockout is not revealed. A Keycloak restart clears it.
- **Login page.** The `erp-lab` theme (`infra/keycloak/themes/erp-lab/login`) uses the app's tokens and font. It has no script and no external resource.

### Admin console

The Keycloak admin console is at http://localhost:8180/auth (bound to loopback only) with `KEYCLOAK_ADMIN` and `KEYCLOAK_ADMIN_PASSWORD` from `.env`. It works there because `scripts/infra.sh up` sets the `frontendUrl` attribute of the `master` realm to `http://localhost:8180/auth` (`kcadm.sh update realms/master`, idempotent, re-applied on every `up`). Without that step the console login would land on the shell origin and answer 404.

## Realm import

Keycloak imports the file only when the realm does not exist yet. After you edit `realm-erp-lab.json`, or change the two values above, restart Keycloak with fresh data:

```bash
scripts/infra.sh reset
scripts/infra.sh up
```

`reset` also deletes the Postgres data. Keycloak keeps no data volume, so `scripts/infra.sh stop` followed by `up` also re-imports the realm, and anything you created in the console is lost.

## Call the API with curl

The API needs a session, so sign in as a dev user with a cookie jar. This follows the login redirect, posts the credentials to Keycloak's form and ends on the shell origin:

```bash
ERP_DEV_PASSWORD=$(grep '^ERP_DEV_PASSWORD=' .env | cut -d= -f2-)
JAR=$(mktemp)
FORM=$(curl -sS -L -c "$JAR" -b "$JAR" http://localhost:3000/oauth2/authorization/keycloak)
ACTION=$(grep -o 'action="[^"]*"' <<<"$FORM" | head -1 | sed -e 's/^action="//' -e 's/"$//' -e 's/&amp;/\&/g')
printf %s "$ERP_DEV_PASSWORD" | curl -sS -L -c "$JAR" -b "$JAR" -o /dev/null --data-urlencode username=fleet \
  --data-urlencode password@- "$ACTION"
curl -b "$JAR" http://localhost:3000/api/me
```

For `POST` calls, read the CSRF token from the jar and send it as a header:

```bash
XSRF=$(awk '$6=="XSRF-TOKEN"{print $7}' "$JAR" | tail -1)
```

## Service account for Billing

billing-service reads the contract detail with its own token, because no user is on a Kafka listener thread. The Keycloak client `erp-billing` is confidential and uses the client-credentials grant only: no standard, implicit or direct-access flow, so no browser sign-in and no user password can get a token for it. Its secret comes from `ERP_BILLING_CLIENT_SECRET` in `.env` (Compose has no default). Its service account holds the realm role `billing-service`, and no dev user has it. contract-service allows that role on `GET /api/contracts/{id}` only; billing-service answers 403 to it on every API path (health is open), and `/api/me` never lists it. billing-service calls contract-service directly (`contract-service:8083`), not through the gateway.

## Rate limits

The gateway limits two things with a token bucket in Redis, shared by all gateway instances: a bucket holds `capacity` tokens and refills evenly at
`capacity` per `period`; a request takes one token.

| Limit | Counts | Key |
| --- | --- | --- |
| writes | `POST`, `PUT`, `PATCH`, `DELETE` under `/api` (one allowance for all four) | the OIDC `sub` of the session, so two sessions of one user share it |
| sign-in | `/oauth2/authorization/**` and `/login/oauth2/code/**` together | the client address, without the port |

Reads (`GET`, `HEAD`, `OPTIONS`) and all other paths never count. The writes limit runs after CSRF and authorization,
so a 401 or 403 uses no allowance. A request with no known address shares the key `unknown`. The address is the first
`X-Forwarded-For` value, which nginx sets to the connection address (it replaces what the client sent).

Over the limit the gateway answers `429` `application/problem+json` with the body
`{"type":"about:blank","title":"Too Many Requests","status":429}` and `Retry-After` in whole seconds (rounded up, at
least 1). The request does not reach a service or start a login. The 429 carries the CORS headers.

Settings (defaults 60 and `1m`, in `.env` and passed by compose): `ERP_RATE_LIMIT_WRITES_CAPACITY`,
`ERP_RATE_LIMIT_WRITES_PERIOD`, `ERP_RATE_LIMIT_SIGN_IN_CAPACITY`, `ERP_RATE_LIMIT_SIGN_IN_PERIOD`
(`erp.rate-limit.writes|sign-in.capacity|period`).

## Security headers

The shell and remote servers send these headers on every response they serve themselves, each once, with no `Strict-Transport-Security` (the stack is HTTP-only):

- `Content-Security-Policy`: `default-src 'self'; script-src 'self' R; style-src 'self' R; font-src 'self'; img-src 'self'; connect-src 'self' R; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'`. `R` is the list of origins of the `url` entries in `remotes.json` (file order, no duplicates). A remote's policy is the same with an empty `R`.
- `X-Content-Type-Options: nosniff`, `Referrer-Policy: same-origin`, `Permissions-Policy: camera=(), microphone=(), geolocation=(), payment=(), usb=()`.

Where they come from in containers: `infra/docker/nginx-spa.conf` builds the policy in the `$erp_csp` map. `infra/docker/security-headers.conf` holds the four `add_header` lines and is included in `/`, `/index.html` and `/remotes.json`, because a location with its own `add_header` drops the inherited ones. `infra/docker/15-erp-remote-origins.envsh` reads the origins from `remotes.json` when the container starts and exports `ERP_REMOTE_ORIGINS` (empty in the remote images). API responses proxied to the gateway keep the gateway's own headers.

Keycloak pages under `/auth` keep Keycloak's own headers (CSP, `X-Frame-Options`, `nosniff`, referrer policy, `X-Robots-Tag`). The shell proxy adds only `Permissions-Policy` to them.

## Kafka

Kafka uses SASL PLAIN on every listener (host, internal and controller). Each Kafka-using service has its own principal (`fleet`, `contract`, `billing`) with literal ACLs for the topics it writes, reads and declares, and its own consumer group. `admin` is the only super user and is used by the start wrapper and the tests. The passwords come from `.env`; there is no default. The ACL table is in [ADR 0015](adr/0015-kafka-authentication.md).

- The broker has no volume, so `infra/kafka/start.sh` applies the ACLs on every start, and the broker is healthy only after that.
- A client that authenticates as `fleet` cannot write to `contract.contract-events`, `billing` cannot write to either fleet topic, and `contract` cannot write to `billing.billing-events`. `scripts/infra.test.sh` checks these refusals and the exact ACL list.
- customer-service does not use Kafka and has no principal.
- Service tests use plaintext Testcontainers brokers. Authentication is checked against the compose broker.

## Traces, metrics and logs

Traces, metrics and logs hold ids only. No names, emails, birth dates, amounts or damage text appear in span
attributes, metric tags or log lines, and no request or response body is recorded. Query strings are stripped from
every span, because `GET /api/customers?q=` takes free text. See [ADR 0014](adr/0014-observability.md).

`/actuator/prometheus` (and `/actuator/health`) is open without a token on each service's and the gateway's own port.
The shell origin does not serve it: `/api/actuator/prometheus` is a 401 for anonymous callers and a 404 when signed in.

## Known limits

- ponytail: a bucket expires from Redis one period after its last request, so spoofed sign-in keys are uncapped within a period (set a Redis `maxmemory` if that matters). Behind Docker Desktop every client may arrive from one gateway-network address, so all browsers share one sign-in allowance. The dev proxy (`xfwd: true`) appends to `X-Forwarded-For`, so a dev client can pick its key. With `bootRun` a local client can call the gateway port directly with any `X-Forwarded-For` and get a fresh sign-in allowance per value.
- ponytail: the `billing-service` role is not tied to the token's `azp`, so any token that carries the role works at contract-service, whichever client got it. Only `erp-billing` has the role here. Check `azp` too if another client ever gets it.
- ponytail: the `erp-billing` secret has a known default (`billing-secret-local`) only in `.env.example`: a generated `.env` has a random secret, and only an `.env` copied by hand from `.env.example` keeps the known one. The `billing-service` role opens contract-service (`GET /api/contracts/{id}`) and fleet-service (`GET /api/fleet/returns/{id}` and `GET /api/fleet/swaps/{id}`, whose damage text may name a person) to whoever holds it. With `--app` the services publish no host port, so only the compose network reaches them. With `bootRun` they listen on `127.0.0.1` (8080 for the gateway, 8081 to 8084), so a local user can still fetch a billing-service token and call them. Dev only; set a real secret.
- ponytail: Testcontainers publish their ports on all interfaces (random host ports) while tests run. Docker's default, not changed here.
- ponytail: a real `ContractReturned` whose return id Fleet does not know (or one forged by a compromised contract-service) makes billing-service read Fleet and the contract, fail the check or get 404 "Return not found", and skip with an ERROR line. That leaves the contract `RETURNING` and the vehicle `LEASED` with no automatic fix (the saga is stuck by design, owner-accepted). Billing never trusts the event's content: it reads the return itself. The contract's per-row `principal` is checked before use like `monthlyPayment` (a plain decimal string, 0.00 to 9,999,999,999.99, matched before `new BigDecimal`); a principal above its row's `payment` counts as bad, which stops a faulty or forged contract answer from inflating a final invoice; a bad one skips `ContractReturned` the same way, with an ERROR line that carries no value. Upgrade path: a timeout or alert for a `RETURNING` contract.
- ponytail: a `VehicleSwapped` forged by a compromised or leaked `fleet` principal (only `fleet` may write `fleet.vehicle-events`) can make contract-service change a `SIGNED` contract's car to any VIN, make and model it names, add a history row and trigger a swap invoice in Billing, which reads the swap from Fleet and skips with an ERROR line when Fleet does not know it. It carries car facts and km only: no names, amounts or text. Contract-service validates the shape strictly and cannot check the facts. Upgrade path: read the swap from Fleet before applying it, as Billing does.
- ponytail: a `VehicleSwapped` forged on a `CANCELLED` contract changes nothing there but makes contract-service send a `ReleaseVehicle`; it is harmless because Fleet releases a vehicle only for its holder. A repeat with a new `eventId` writes a second command, since idempotency is per event id. Upgrade path: skip the event when the contract is not `SIGNED` before writing the command.
- ponytail: a `SellVehicle` forged on `fleet.vehicle-commands` needs the `contract` principal, a forged `VehicleSold` or `VehicleSaleRejected` the `fleet` principal (ADR 0015). `SellVehicle` carries ids and the buyout date, `ContractBoughtOut` ids only, the replies ids and a `reason`: no names, VINs, amounts or text. A forged `VehicleSold` for a `BUYING_OUT` contract starts the buyout invoice, which Billing prices itself from the contract. Upgrade path: Fleet re-read before `ContractBoughtOut`.
- ponytail: a forged Kafka event now needs the producer credentials of that topic. What remains is a leaked `.env` (it holds every Kafka password) or a compromised service forging on its own topics (for example contract-service sending `ContractCancelled`). Upgrade path: per-service secrets outside `.env`, and re-reading the contract on cancel.
- ponytail: Kafka PLAIN passwords and records are in clear on loopback and the compose network (no TLS). Upgrade path: SCRAM plus TLS ([ADR 0015](adr/0015-kafka-authentication.md)).
- ponytail: the damage text of a return (up to 10 lines of 200 characters) is free text that may hold personal data. It is kept in Fleet and in Billing's final invoice with no retention or deletion rule, and is readable by every holder of the roles above. Upgrade path: a retention job, or structured damage codes instead of text.
- ponytail: the credit-note reason (up to 500 characters) is free text that may name a person. It is stored in Billing with no retention or deletion rule and is never logged. Upgrade path: a retention job, or a list of reason codes.
- ponytail: the waiver reason (up to 500 characters) is free text that may name a person. It is stored in Billing with no retention or deletion rule and is never logged. Upgrade path: a retention job, or a list of reason codes.
- The 422 for a return whose odometer reading is below the current mileage names both values (for example `Reading 900 km is below the current 1000 km`). This is accepted: the caller sent the reading, and the vehicle GET shows the current mileage to the roles that can record a return.
- ponytail: a contract that contract-service answers with a persistent 5xx, or with a 4xx other than "Contract not found", stalls its whole partition. The retry is unlimited at 1 s, with a WARN per retry. Upgrade path: a dead-letter topic, or a capped retry with an alert.

- ponytail: sessions, with the users' tokens, are serialized into Redis. It is password-protected, has no TLS and no volume (a Redis restart signs everyone out). Add TLS before it leaves one host.
- ponytail: `ERP_SESSION` is not `Secure`, because local dev is HTTP. Set `server.reactive.session.cookie.secure` when served over HTTPS.
- ponytail: the gateway trusts `X-Forwarded-*` from any caller, so its port must be reached through the shell proxy. Add a trusted-proxy filter before exposing it.
- ponytail: only an OAuth2 authorization error on refresh maps to 401. A Keycloak outage during refresh stays a 5xx.
- ponytail: the dev-server proxies (`xfwd: true`) append to client-supplied `X-Forwarded-*`. This is dev only, and Keycloak's exact redirect URI list bounds the impact.
- ponytail: cookies are host-scoped, not port-scoped, so the browser also sends `ERP_SESSION` to `localhost:8180`. Dev only: that port is loopback and serves only the admin. The shell server strips `ERP_SESSION` and `XSRF-TOKEN` from requests it proxies to `/auth`.
- ponytail: the theme tokens directory is mounted whole, so every file in it (for example `package.json`) is readable on the loopback Keycloak port 8180. Only the allowlist keeps them off the shell origin.
- Keycloak's own error and logout-confirm pages are functional but only partly styled, because the theme overrides the login page only. The theme has no `base` scripts.
- The issuer depends on `SHELL_PORT` (see above). A standalone remote on 3001 to 3004 needs the shell server on 3000 for login.
- ponytail: the XSRF cookie is double-submit, not tied to the session, and not `Secure` (local HTTP).
- Tokens are not audience-restricted per service, and there are no fine-grained scopes.
- No user management screens, no social login.
- ponytail: the remote origins in the CSP are read from `remotes.json` when the shell server starts. Changing a remote's origin needs a shell restart; until then the browser refuses that remote. Labels, routes and roles still change on reload.
- No CSP reporting (`report-to`, `report-uri`): violations show only in the browser console.
- ponytail: the gateway honours an incoming `traceparent`, so a client picks the trace id of its own request. Nothing trusts the trace id; the worst case is a confusing trace. Ignore the header at the edge if that ever matters.
- ponytail: `/actuator/prometheus` is open without a token on the app ports. With `--app` the services publish no host port, so only the compose network reaches them (the gateway's 8080 is published on loopback and serves it too); with `bootRun` the app listens on `127.0.0.1`, so anyone on the host can read the metrics. They hold ids, route templates and counts, no personal data. Do not publish the ports beyond a dev machine.
