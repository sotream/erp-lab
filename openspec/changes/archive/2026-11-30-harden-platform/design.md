## Context

See proposal.md for the why. Current state the decisions build on:

- `docker-compose.yml` publishes Postgres, the gateway, the shell, the four services and the four remotes on all host
  interfaces (`"${PORT}:container"`). Only Kafka (`127.0.0.1:9092`) and Keycloak (`127.0.0.1:8180`) are loopback, and
  `scripts/infra.test.sh` checks those two (`kafka_loopback_only`, "Keycloak on loopback only") plus the defaults
  (`default_ports`, `billing_port_overrides`). Spring Boot binds `0.0.0.0` by default; the rspack dev servers set no
  `host`.
- The browser loads remotes from their own origins in both modes: `frontend/shell/public/remotes.json` lists
  `http://localhost:3001` to `3004`, and the same file is bind-mounted into the shell container. Nothing is served
  "through the shell origin" in `--app`, so the CSP has to name the remote origins.
- One nginx config, `infra/docker/nginx-spa.conf`, serves the shell and all remotes (envsubst template, only `ERP_*`).
  Its locations `/index.html`, `/remotes.json` and `/` each have their own `add_header`, so a server-level
  `add_header` would not reach them. The gateway location sets `X-Forwarded-For $proxy_add_x_forwarded_for`, which
  keeps client-supplied values.
- The Keycloak theme `erp-lab` has no script and loads only same-origin CSS and fonts. The realm file sets no
  `browserSecurityHeaders`, so Keycloak sends its defaults (including HSTS and `frame-ancestors 'self'`).
- The gateway (`SecurityConfig`) is a WebFlux BFF. `/oauth2/authorization/**` and `/login/oauth2/code/**` are handled
  by Spring Security filters, not by gateway routes. It writes problem+json with a private `problem(...)` helper. It
  has no `Clock` bean. `server.forward-headers-strategy: framework` is on.
- Kafka 4.1 (KRaft, one combined node, no volume) runs `PLAINTEXT` on the host and internal listeners and the
  controller. Topics are declared by the services as `NewTopic` beans: fleet (`fleet.vehicle-commands`,
  `fleet.vehicle-events`), contract (all four), billing (`contract.contract-events`, `billing.billing-events`).
  Producers use `acks=all` and idempotence; no Kafka transactions. Groups are `fleet-service`, `contract-service`,
  `billing-service`. Service tests use a plain Testcontainers `KafkaContainer` with `@ServiceConnection`.

## Goals / Non-Goals

**Goals:**

- Close the Known limits about published service ports and forged Kafka events.
- A CSP with no `'unsafe-inline'` and no `'unsafe-eval'`, the same in dev and in containers apart from HMR
  WebSockets.
- Each mechanism lives in one place per runtime: nginx config, a shared dev header builder, the realm file, one
  gateway filter, the Kafka start wrapper.

**Non-Goals:**

- TLS, HSTS, `Secure` cookies, SCRAM, Kafka TLS, a distributed or persistent rate limiter, CSP reporting, binding
  Testcontainers ports to loopback, a trusted-proxy filter in the gateway.

## Decisions

### D1. Loopback for everything that keeps a host port; no host port for the services

| Published on `127.0.0.1` | Why it still needs a host port |
|---|---|
| Postgres, Kafka | `bootRun` and host tools |
| Keycloak (8180) | Admin console (unchanged) |
| Gateway (8080) | Health check in `infra.test.sh`; a frontend dev server may proxy to the containerised gateway |
| Shell (3000) | The browser entry |
| Four remotes (3001-3004) | The browser loads `mf-manifest.json` and chunks from their own origins |

fleet-, customer-, contract- and billing-service lose their `ports:` entry. The gateway and `billing-service` reach
them by service name. `FLEET_SERVICE_PORT` and the other three stay in `.env.example`, now commented as the
`bootRun` port only.

Spring: each of the five `application.yml` gets `server.address: 127.0.0.1`. Compose sets `SERVER_ADDRESS: 0.0.0.0`
on the gateway and the four services (relaxed binding), so the compose network and the healthchecks still reach them.
rspack: `host: '127.0.0.1'` under `devServer` and `preview` in the five configs. Playwright base URLs, remote URLs
in `remotes.json` and the Keycloak issuer stay on `localhost`: browsers and Node (happy eyeballs) fall back from `::1`
to `127.0.0.1`, and changing the host name would break the issuer and the CORS origin.

Alternatives: keep the service ports on loopback for debugging (still lets any local user call 8081/8083 with a
billing token, the exact Known limit; `docker compose exec` covers debugging); `host: 'localhost'` for the dev servers
(may bind `::1` only, and then `127.0.0.1` callers fail).

The test for "every host port on loopback" renders `docker compose --profile '*' config`, so it covers profiles that
other changes add (see Risks, `add-observability`).

### D2. One CSP shape, remote origins read from `remotes.json` at server start

Policy for documents and assets the shell and remote servers serve themselves (exact text in the
`security-headers` spec):

```
default-src 'self'; script-src 'self' R; style-src 'self' R; font-src 'self'; img-src 'self';
connect-src 'self' R; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'
```

`R` = origins of the `url`s in `remotes.json`. It covers the manifest fetch (`connect-src`), `remoteEntry.js` and
chunks (`script-src`) and remote CSS chunks (`style-src`). Remotes never import `@erp/tokens` in `App.tsx`, so fonts
stay `'self'`. No screen uses `data:` images. React sets styles through the CSSOM, which `style-src` does not block.
Dev adds the `ws://` origins of the dev servers to `connect-src` for HMR. A remote server uses the same shape with an
empty `R`.

Where `R` comes from:

- Dev: the shell `rspack.config.ts` reads `public/remotes.json` with `node:fs` when the config loads and passes the
  origins to the shared builder. This keeps the frontend rule "never hard-code a remote in the Rspack config".
- Containers: `infra/docker/15-erp-remote-origins.envsh`, copied to `/docker-entrypoint.d/`. The nginx image
  entrypoint sources `*.envsh` files before `20-envsubst-on-templates.sh`. The script extracts the origins from
  `/usr/share/nginx/html/remotes.json` with `grep`/`sed` (the image has no `jq`) and exports `ERP_REMOTE_ORIGINS`.
  If the file is missing (the remote images), the value stays empty. The Dockerfile sets `ERP_REMOTE_ORIGINS=""` as a
  default and copies the script with `COPY --chmod=755`, because the entrypoint skips files without the executable
  bit (spike 2.0 (b): in `nginxinc/nginx-unprivileged:alpine` the entrypoint sources `/docker-entrypoint.d/*.envsh`
before `20-envsubst-on-templates.sh`, the exported value reaches the template, and it overrides the Dockerfile `ENV`
default; a file copied with `COPY --chmod=755` is executable and sourced, one without the bit is skipped with
"Ignoring ..., not executable", read from `/docker-entrypoint.sh`). An empty `R` on the shell would fail quietly, so the exact-policy check in
  `infra.test.sh` (task 2.3) pins the four remote origins.

Consequence: editing a remote's origin in `remotes.json` now needs a shell server restart. Labels, routes and roles
still change on reload (the existing "Remote manifest replaced in the running container" scenario edits labels).

Alternatives: build `R` in compose from `*_MFE_PORT` (a second source of truth that drifts from `remotes.json`);
`http://localhost:*` (not strict, allows any local server); serve the remotes under the shell origin (a routing and
Module Federation change, out of scope); a nonce (needs a server that renders HTML, and nothing here is inline anyway).

### D3. Header plumbing per server

nginx (`nginx-spa.conf`):

- A `map "" $erp_csp { default "...${ERP_REMOTE_ORIGINS}..."; }` at http level builds the policy once (envsubst fills
  it at start).
- A static snippet `infra/docker/security-headers.conf` (copied to `/etc/nginx/snippets/`) holds the four
  `add_header ... always` lines (CSP from `$erp_csp`, `X-Content-Type-Options`, `Referrer-Policy`,
  `Permissions-Policy`). It is `include`d in `location = /index.html`, `location = /remotes.json` and `location /`,
  because each has its own `add_header` and would drop inherited ones.
- `Referrer-Policy` is `same-origin` for the shell and remotes (Keycloak's realm keeps `no-referrer`). Under
  `no-referrer` Chromium sends `Origin: null` on the same-origin form POST to `/logout`, the gateway's CORS filter
  returns 403 and sign-out breaks.
- The gateway location gets no snippet: API responses keep Spring Security's headers (it already sends `nosniff`).
- The `/auth` proxy location adds only `Permissions-Policy` (D4). The `/auth` 404 locations add nothing.
- The gateway location sets `X-Forwarded-For $remote_addr` instead of `$proxy_add_x_forwarded_for` (D5).

Dev: a new workspace package `@erp/security-headers` (`frontend/packages/security-headers`) exports one function,
`securityHeaders({ remoteOrigins, wsOrigins })`, which returns the four headers. A package rather than a root file
`frontend/security-headers.ts`: `scripts/test-affected.sh` maps `frontend/<dir>/...` to the nearest package and its
dependents and ignores a file directly under `frontend/`, so a root file would trigger no test. As a devDependency of
the shell and the four remotes, a change to the package runs all their tests with no script change. It ships plain
`index.js` plus `index.d.ts`, because Node does not strip TypeScript types under `node_modules`, where the configs
import it from. The five `rspack.config.ts` files spread its result into `devServer.headers` and
`preview.headers`, next to the existing `Cache-Control` and `Access-Control-Allow-Origin`. For proxied `/auth`
responses, http-proxy copies Keycloak's headers over the dev server's headers with the same name. That leaves
Keycloak's CSP and the dev `Permissions-Policy`, the same result as nginx. Spike 2.0 (a) confirmed it on the login
page through the shell dev server: one `content-security-policy`, `x-content-type-options` and `referrer-policy`
header each, with Keycloak's values (its lowercase names replace the dev server's), plus the dev
`Permissions-Policy`. No `on.proxyRes` hook is needed.

Spike 2.0 (a), shell and Fleet dev servers with the dev policy of D2 in `devServer.headers`, checked in Chromium on
`/fleet` through the shell (Fleet loaded as a remote) and on the Fleet origin directly:

- The default dev build needs no `eval` and injects no `<style>` or inline script: no violation on either origin. So no
  `devtool` change and no `'unsafe-eval'`.
- The rspack dev overlay (forced with a compile error) renders in an `iframe` that the page fills by script; it raised
  no violation. So `client.overlay` stays as it is.
- The HMR client connects to `ws://<devServer.host>:<port>/ws`. With `host: '127.0.0.1'` (task 1.2) that is
  `ws://127.0.0.1:3000/ws`, which `ws://localhost:3000` in `connect-src` does not match, so the policy blocked HMR.
  Letting it through is not enough: with this host the dev server also answers "Invalid Host/Origin header" and the
  client loops on reconnect, and that happens with no CSP at all (a page on `localhost` connecting to the `127.0.0.1`
  listener). Setting `client: { webSocketURL: 'ws://localhost:<port>/ws' }` in the five dev configs fixes both: HMR
  connects and the policy keeps the `ws://localhost` origins of the spec. Task 2.6 adds this line next to the headers
  (the Fleet remote's client, loaded into the shell page, uses its own `webSocketURL`, so the shell's `connect-src`
  needs `ws://localhost:<remote port>` as in the spec).

### D4. Keycloak owns its headers in the realm file

`realm-erp-lab.json` gets:

```json
"browserSecurityHeaders": {
  "contentSecurityPolicy": "default-src 'none'; script-src 'unsafe-inline'; style-src 'self'; font-src 'self'; img-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'",
  "contentSecurityPolicyReportOnly": "",
  "xFrameOptions": "DENY",
  "xContentTypeOptions": "nosniff",
  "xRobotsTag": "none",
  "referrerPolicy": "no-referrer",
  "strictTransportSecurity": ""
}
```

Why the realm rather than the proxies: one place for dev and containers alike, and it also covers the realm's pages
on the loopback 8180 port. Overriding in two proxies would mean hiding Keycloak's headers in nginx and in http-proxy.
Keycloak has no `Permissions-Policy` setting, so the shell server adds that one header on `/auth`. An empty value
turns a Keycloak header off, which is how HSTS stays off. The login form posts to the same origin and Keycloak then
redirects to `/login/oauth2/code/...` on the same origin, so `form-action 'self'` holds (Chrome checks redirects after
a form post). The master realm is untouched.

Spike 2.0 (c), Keycloak 26.4.0 with the `erp-lab` theme, realm imported with these headers:

- The first draft of the policy (`default-src 'none'` with no `script-src`) raised two violations that no theme change
  removes: after a wrong password Keycloak's server code appends an inline `<script>` to the `login-actions/authenticate`
  response that calls `history.replaceState` (it drops `session_code` from the address bar; its text embeds the URL, so
  no hash fits), and the base theme's logout confirmation page has an inline `onsubmit` handler
  (`confirmLogout.disabled = true`). Blocked, the first leaves the `session_code` URL in the address bar and the second
  only skips disabling the button. Both raise `securitypolicyviolation`, which the guard (D7) fails on. The policy now
  has `script-src 'unsafe-inline'`, which covers the script element and the handler attribute. With it the login page,
  a wrong password and the logout page raise no violation, and the address bar after a wrong password is the short
  `authenticate?execution=...` URL. No remote or `'self'` script source is added: the theme has no script.
- `strictTransportSecurity: ""` removes the header: the master realm answers with
  `Strict-Transport-Security: max-age=31536000; includeSubDomains`, the `erp-lab` realm with none.
- Keycloak also sends `X-Robots-Tag: none` (from `xRobotsTag`); the spec lists it.
- The theme's own CSS, the tokens `fonts.css` and the Inter font load under `style-src 'self'` and `font-src 'self'`.

### D5. Rate limits: one small gateway filter, not `RequestRateLimiter`

A `RateLimitFilter` (WebFilter) with an in-memory token bucket, added twice to the security chain in `SecurityConfig`:

- Sign-in instance: `addFilterAfter(..., SecurityWebFiltersOrder.CORS)`. It runs before the OAuth2 redirect filter
  (HTTP_BASIC slot) and the code-exchange filter (AUTHENTICATION slot), and after CORS, so a 429 still carries the
  CORS headers. It matches `/oauth2/authorization/**` and `/login/oauth2/code/**`. The key is the client address.
- Writes instance: `addFilterAfter(..., SecurityWebFiltersOrder.AUTHORIZATION)`. CSRF and authentication have already
  passed, so 401 and 403 use no allowance. It matches `POST|PUT|PATCH|DELETE /api/**`. The key is the principal name
  (`sub` of the session's ID token). The subject is stable and unique per Keycloak user, while `preferred_username` can
  be renamed or differ in case.

Bucket: capacity `C`, refill `C / period`, state `(tokens, last)` per key in a `ConcurrentHashMap`, updated under the
bucket's lock, time from an injected `Clock` (a new `Clock.systemUTC()` bean in the gateway). `Retry-After` =
`ceil((1 - tokens) / ratePerSecond)`, at least 1. The 429 body comes from the existing `problem(...)` helper, which
gets a `Retry-After` overload. Eviction: at most once per `period`, the request that finds the last sweep older than
`period` wins a compare-and-set on the sweep time and removes buckets idle for at least `period` (full again). No
request scans the map otherwise, and losers of the compare-and-set skip the sweep. `// ponytail: in-memory, per gateway instance; Redis or Bucket4j-JCache once there is more than one instance.`

Client address: `exchange.getRequest().getRemoteAddress()`, keyed by `getAddress().getHostAddress()` (or
`getHostString()` when the address is unresolved), never with the port, since each connection has its own source
port. A null remote address uses the single key `unknown`, so such requests share one allowance instead of escaping
the limit. With `forward-headers-strategy: framework`, Spring's
`ForwardedHeaderTransformer` sets it from the first `X-Forwarded-For` value (Spring Framework 6.1+). The gateway test
proves this; if it does not hold, the filter reads the first `X-Forwarded-For` value itself. nginx sets
`X-Forwarded-For $remote_addr`, so a client cannot choose its own key. The dev proxy (`xfwd: true`) appends, which is
an existing dev-only Known limit. With `bootRun`, a local client can call the gateway port directly with any
`X-Forwarded-For` and get a fresh allowance per value (Known limits, task 3.2).

Properties: `erp.rate-limit.writes.capacity|period` and `erp.rate-limit.sign-in.capacity|period` (a
`@ConfigurationProperties` record, defaults 60 and `1m`). Env names `ERP_RATE_LIMIT_WRITES_CAPACITY` and the other
three come from relaxed binding. Compose passes all four with `:-60` / `:-1m` defaults.

Defaults: about 30 logins a minute per address (two counted requests each). The sign-in-heavy `infra.test.sh --app`
and `test:stack` runs all come from one address and exceed that, so `infra.test.sh` raises
`ERP_RATE_LIMIT_SIGN_IN_CAPACITY` to 600 for its test stack. 60 writes a minute is far above what a person types, and the
calculator debounces `POST /api/quotes`.

Alternatives:

- Spring Cloud Gateway `RequestRateLimiter` with a custom in-memory `RateLimiter` bean. It applies only to routes,
  so it cannot see the sign-in entry, which Spring Security serves before routing. It answers 429 with an empty body
  and `X-RateLimit-*` headers, not problem+json. Using it would mean a second mechanism for sign-in plus a body
  rewrite.
- Bucket4j: a new dependency for about 40 lines of token bucket.
- nginx `limit_req`: does not know the user, and it does not cover `bootRun`.

### D6. Kafka: SASL PLAIN on every listener, one principal per service, ACLs applied by a start wrapper

Mechanism: PLAIN, not SCRAM. PLAIN users live in the broker's JAAS config, which compose builds from `.env`. SCRAM
credentials live in the KRaft metadata log and must be created at storage format (`kafka-storage format --add-scram`)
or by an admin after start. The broker has no volume, so that would be every start, and the image's own format step
takes no SCRAM option. Without TLS, SCRAM would protect only the passwords, never the records. PLAIN passwords cross
only loopback and the compose bridge network. Recorded in ADR 0015, with SCRAM plus TLS as the upgrade path.

Broker settings in compose:

```yaml
x-kafka-jaas: &kafka-jaas >-
  org.apache.kafka.common.security.plain.PlainLoginModule required
  username="admin" password="${KAFKA_ADMIN_PASSWORD:?...}"
  user_admin="${KAFKA_ADMIN_PASSWORD:?...}" user_fleet="${FLEET_KAFKA_PASSWORD:?...}"
  user_contract="${CONTRACT_KAFKA_PASSWORD:?...}" user_billing="${BILLING_KAFKA_PASSWORD:?...}";
KAFKA_LISTENERS: HOST://:${KAFKA_PORT:-9092},INTERNAL://:19092,CONTROLLER://:9093
KAFKA_ADVERTISED_LISTENERS: HOST://localhost:${KAFKA_PORT:-9092},INTERNAL://kafka:19092
KAFKA_LISTENER_SECURITY_PROTOCOL_MAP: HOST:SASL_PLAINTEXT,INTERNAL:SASL_PLAINTEXT,CONTROLLER:SASL_PLAINTEXT
KAFKA_SASL_ENABLED_MECHANISMS: PLAIN
KAFKA_SASL_MECHANISM_INTER_BROKER_PROTOCOL: PLAIN
KAFKA_SASL_MECHANISM_CONTROLLER_PROTOCOL: PLAIN
KAFKA_LISTENER_NAME_HOST_PLAIN_SASL_JAAS_CONFIG: *kafka-jaas        # same for INTERNAL
KAFKA_LISTENER_NAME_CONTROLLER_PLAIN_SASL_JAAS_CONFIG: >-             # admin only: no service can even authenticate here
  org.apache.kafka.common.security.plain.PlainLoginModule required
  username="admin" password="${KAFKA_ADMIN_PASSWORD}" user_admin="${KAFKA_ADMIN_PASSWORD}";
KAFKA_AUTHORIZER_CLASS_NAME: org.apache.kafka.metadata.authorizer.StandardAuthorizer
KAFKA_SUPER_USERS: User:admin
```

`allow.everyone.if.no.acl.found` stays at its default (`false`). Principal names match the Postgres logins (`fleet`,
`contract`, `billing`) and contain no `-`, which JAAS option keys (`user_<name>`) would not parse reliably. The
passwords must not contain `"` or `;` (JAAS syntax). `.env.example` uses plain throwaway words. The listener is
renamed from `PLAINTEXT` to `HOST`.

ACLs: the broker keeps no volume, so ACLs must be created on every start, before any service connects. A compose
one-shot clashes with `up --wait` (the reason `scripts/infra.sh` applies the Keycloak `frontendUrl` itself), and doing
it in `infra.sh` would race the `--app` services. So `infra/kafka/start.sh` (mounted read-only, the container's
`command`) does this:

1. Writes `/tmp/admin.properties` (SASL as `admin`, mode 600).
2. Starts `/etc/kafka/docker/run` in the background and forwards `TERM`/`INT` to it.
3. Waits until the broker answers as `admin`.
4. Applies the ACL table with `kafka-acls.sh`: per principal, `--producer` on its write topics (Write, Describe,
   Create), `--consumer` on its read topics with its group (Read, Describe, group Read), and `--operation Create
   --operation Describe` on the other topics it declares. That is 9 calls, and adding an existing ACL is a no-op.
5. Touches `/tmp/erp-kafka-ready` and waits on the broker.

Compose passes `KAFKA_ADMIN_PASSWORD` into the broker container's environment as well as into the JAAS string, so
`start.sh` can write `admin.properties`.

The healthcheck requires the marker and a successful `kafka-broker-api-versions.sh --command-config
/tmp/admin.properties`. Services `depends_on: kafka: service_healthy`, so they start only once the ACLs exist. Rights
per principal are listed in the `local-environment` spec ("ACL table is the whole truth"). Topic creation stays with
the services (`NewTopic`), which is why they hold Create and Describe.

What the table does not need: there are no dead-letter, retry or transactional topics and no transactional ids
(`DefaultErrorHandler` retries in place, no `transaction-id-prefix`). The idempotent producer needs only Write on the
topic in Kafka 4.x (KIP-679), not `IdempotentWrite` on the cluster; spike 4.0 runs the real `OutboxRelay` as `fleet`
to prove it. Client-side consumer lag metrics need no extra group right, because Read on the group implies Describe.
A future dead-letter topic needs its own ACL row (Write for the service, plus Create).

Clients (fleet-, contract- and billing-service `application.yml`):

```yaml
spring.kafka:
  properties:
    security.protocol: ${KAFKA_SECURITY_PROTOCOL:SASL_PLAINTEXT}
    sasl.mechanism: PLAIN
    sasl.jaas.config: org.apache.kafka.common.security.plain.PlainLoginModule required username="fleet" password="${FLEET_KAFKA_PASSWORD}";
  listener:
    auth-exception-retry-interval: 10s
```

`spring.kafka.properties` applies to producer, consumer and admin clients. The password has no default. Compose fails fast: `:?` names the missing variable. Under `bootRun` a missing variable shows up as a
SASL authentication failure, because Boot's binder keeps an unresolved `${...}` in `spring.kafka.properties.*` as literal
text and the broker refuses it. `bootRun` gets it from the repo `.env` (existing
`spring.config.import`). Compose passes `FLEET_KAFKA_PASSWORD: ${FLEET_KAFKA_PASSWORD:?set FLEET_KAFKA_PASSWORD in
.env}` and likewise for the others. The listener retry keeps a consumer alive through a transient authorization error
instead of stopping the container.

Not in `services/messaging`: this is per-service configuration (own user name, own password variable), not code. A
library cannot ship an `application.yml` without clashing with the service's own, and an `EnvironmentPostProcessor`
would hide settings that belong in the service's config file. Messaging stays code-only (ADR 0013).

Service tests stay on plaintext Testcontainers Kafka. Each `TestcontainersConfiguration` adds a
`DynamicPropertyRegistrar` that sets `spring.kafka.properties.security.protocol=PLAINTEXT` and an empty
`spring.kafka.properties.sasl.jaas.config`, so the yml placeholder is never resolved. Why: those tests check service
behaviour, and a SASL test broker would copy the compose settings into three test configs. Broker authentication and
ACLs are checked once, against the real compose broker, in `infra.test.sh`, and the `--app` saga checks prove the
three client configs. Recorded in ADR 0015.

Spike 4.0 results (`apache/kafka:4.1.0`, one container on a private network, fleet-service on `bootRun` against it, own
Postgres; the D6 settings above exactly, with `HOST` on 19092 as the stand-in for the host listener):

- Controller over SASL PLAIN works, no fallback. `CONTROLLER:SASL_PLAINTEXT` with `SASL_MECHANISM_CONTROLLER_PROTOCOL: PLAIN`
  and the admin-only `KAFKA_LISTENER_NAME_CONTROLLER_PLAIN_SASL_JAAS_CONFIG` boots, the node becomes leader and the broker
  half talks to it as `admin` (the image formats storage itself). `kafka-metadata-quorum.sh --bootstrap-controller
  localhost:9093` as `admin` prints `LeaderId: 1`; as `fleet` and as `admin` with a wrong password it fails with
  `SaslAuthenticationException: Authentication failed: Invalid username or password`; without SASL it times out
  (`Timed out waiting for a node assignment. Call: listNodes`). No `User:ANONYMOUS` super user is needed.
- Anonymous clients on the host and internal listeners get no metadata (`Timed out waiting for a node assignment. Call:
  listTopics`); a wrong password gives `Authentication failed: Invalid username or password`. Tests for these need a short
  `default.api.timeout.ms`, the anonymous call otherwise hangs 60 s.
- Start wrapper: ready marker after 19 s on a fresh container, 28 s on `docker start` of the same container. The container
  filesystem survives `stop`/`start`, so `start.sh` must `rm -f /tmp/erp-kafka-ready` first, or the healthcheck would pass
  before the ACLs are re-applied. After restart `--list` shows the same 27 ACL entries. Healthcheck command with
  `--command-config /tmp/admin.properties` returns 0 only once the marker exists.
- Wrapper pitfall: under `set -e`, `wait $pid` returning 143 (the trap interrupted it) ends the script at once and the
  container dies without waiting for the broker (no shutdown in the log, exit 143). Use `rc=0; wait $pid || rc=$?;
  if [ $rc -gt 128 ]; then rc=0; wait $pid || rc=$?; fi; exit $rc`. Then `docker stop` took under 1 s, the log shows the
  controlled shutdown ("Shutting down" lines) and the wrapper exits with the broker's code 143 (128 + TERM). Map 143 to 0
  if `infra.sh stop` ever checks it.
- ACL table: the 9 `kafka-acls.sh` calls (`--producer`, `--consumer` with group, `--operation Create --operation
  Describe`) give exactly 27 entries: 3 group Read and 24 topic entries, all literal, none prefixed or `*`. The topic
  entries equal the spec table (Write, Read, Create, Describe). The whole run took about 19 s, so the 40 s `start_period`
  holds.
- Real producer and consumer: fleet-service under `bootRun` with `spring.kafka.properties.*` SASL settings (passed as
  `SPRING_APPLICATION_JSON`, no yml edit) as `fleet`: the log shows `acks = -1`, `enable.idempotence = true`,
  `security.protocol = SASL_PLAINTEXT`; the `NewTopic` beans created `fleet.vehicle-commands` and `fleet.vehicle-events`
  (Create and Describe); the listener joined group `fleet-service` (3 partitions assigned). A `ReserveVehicle` for an
  unknown vehicle produced as `contract` was consumed by fleet, the outbox row was written and `OutboxRelay` published it
  to `fleet.vehicle-events` (outbox `sent_at` set, 0 send failures, no `ClusterAuthorization` or `IdempotentWrite` error),
  and `contract` read the `VehicleReservationRejected` reply in group `contract-service`. So Write on the topic is enough for
  the idempotent producer (KIP-679 confirmed), and no cluster-level ACL is needed.
- Refusals, all `TopicAuthorizationException: Not authorized to access topics: [...]` unless noted: `fleet` producing to
  `contract.contract-events`; `billing` producing to `fleet.vehicle-events` and to `fleet.vehicle-commands`; `contract`
  producing to `billing.billing-events`; `billing` consuming `fleet.vehicle-commands` (0 records). `contract` consuming
  `fleet.vehicle-events` with group `billing-service`, and `fleet` consuming with group `contract-service`, fail with
  `GroupAuthorizationException: Not authorized to access group: ...`.
- The local-environment spec and its scenarios hold as written, nothing to change.

Alternatives: OAUTHBEARER with Keycloak (a client per service plus token plumbing, too much for this lab); ACLs with
prefixed resources (one principal could then create new look-alike topics); one shared service principal (forging
would stay possible).

### D7. CSP guard in the tests

`@erp/a11y-testing` exports a Playwright `test` extended with an automatic fixture. An init script records
`securitypolicyviolation` events in `window`. A `console` listener records messages that mention "Content Security
Policy". After each test the fixture fails if either list is non-empty, and the message lists the blocked URL and the
directive. Every `audit.spec.ts` (shell and the four remotes) imports `test` from `@erp/a11y-testing` instead of
`@playwright/test`, and so does `frontend/stack-e2e`. A test that expects a violation (the injected inline script)
opts out with a fixture option. `addInitScript` and Playwright's evaluate calls run over CDP and are not subject to
the page CSP for script, but DOM nodes they create are. So the audit helpers apply their CSS through constructed
stylesheets (`adoptedStyleSheets`) instead of `<style>` elements, and axe runs with `preload: false` (its preload
parses stylesheets through a `<style>` node). The cost is that `css-orientation-lock` cannot evaluate.

## Risks / Trade-offs

- [Missing Kafka password under `bootRun` is not named] → Boot's binder leaves `${FLEET_KAFKA_PASSWORD}` as literal text, so the
  service starts and the broker refuses it (SASL authentication failure in the log). Nothing is exposed. Compose still names
  the variable (`:?`). No fail-fast code is added; `docs/development.md` says to export the variables.
- [Parallel change `add-observability`] → It adds a compose profile (Prometheus, Grafana, Tempo) whose ports must be
  `127.0.0.1:` too. The loopback check renders `--profile '*'`, so whichever change merges second fails until its
  ports are loopback. It also touches the same Kafka blocks in the three `application.yml` (observation settings) and
  probably `SecurityConfig` and actuator exposure on the gateway, so expect textual conflicts, not semantic ones:
  trace headers need no extra ACL, and actuator GETs are not rate limited. Prometheus scraping `bootRun` apps from a
  container must reach a `127.0.0.1` listener. Docker Desktop forwards `host.docker.internal` to host loopback, Linux
  does not; add-observability documents that. Browser-side tracing to a collector would need its origin in
  `connect-src`.
- [Kafka start wrapper is PID 1 bash] → It forwards `TERM`/`INT` and waits twice (see the `set -e` pitfall in D6), so
  `infra.sh stop` stops the broker cleanly. Spike 4.0: stop under 1 s, controlled shutdown logged, exit code 143.
- [KRaft controller over SASL PLAIN in the `apache/kafka` image] → Spike 4.0 confirmed it works with the admin-only JAAS,
  so no fallback and no `User:ANONYMOUS`. Kept only as a note: if a later image breaks it, bind the controller
  `PLAINTEXT` to `127.0.0.1:9093` inside the container.
- [`kafka-acls.sh` starts a JVM per call] → 9 calls add about 15 to 30 s to the Kafka start. `start_period` grows to
  match.
- [Service tests do not exercise SASL] → A typo in a client config shows only in `infra.test.sh --app`, which the
  final checks run.
- [Dev server headers and proxied Keycloak responses] → Spike 2.0 (a): the dev headers are applied and Keycloak's win,
  no hook needed (D3).
- [`script-src 'unsafe-inline'` on the Keycloak pages] → Keycloak's own inline `history.replaceState` script and the
  logout page's `onsubmit` handler need it (spike 2.0 (c), D4). The theme has no script and the pages carry no user
  content, so the exposure is small. Known limit, to drop when Keycloak stops inlining them.
- [`127.0.0.1` dev host and HMR] → The HMR socket needs `client.webSocketURL` on `localhost` (spike 2.0 (a), D3),
  otherwise it reconnects in a loop.
- [CSP breaks something the audits do not visit] → The guard runs on every audited screen and on the stack e2e.
  Anything else surfaces as a console error in dev.
- [Remote origin edits need a shell restart] → Documented in `docs/development.md` (add-a-remote checklist).
- [One shared client address behind Docker Desktop] → All local browsers reach nginx from the Docker host gateway
  address, so they share one sign-in allowance. Defaults are sized for that. Known limit.
- [In-memory limiter] → Resets on restart and is per instance, like the sessions. Known limit.
- [Testcontainers publishes random ports on all interfaces] → Short-lived, removed by Ryuk. Known limit.
- [Existing `.env` lacks the Kafka passwords] → `up` stops with the variable name (`:?`). `docs/development.md` lists
  the four lines to add. **BREAKING** locally, called out in the proposal.

## Migration Plan

1. Pull, add `KAFKA_ADMIN_PASSWORD`, `FLEET_KAFKA_PASSWORD`, `CONTRACT_KAFKA_PASSWORD` and `BILLING_KAFKA_PASSWORD`
   from `.env.example` to `.env`.
2. `scripts/infra.sh stop`, then `scripts/infra.sh up [--app]`. Keycloak and Kafka have no volume, so the realm headers
   and the ACLs apply on that start. No `reset` is needed, and Postgres data stays.
3. Rollback: revert the branch, then `stop` and `up`.

## Open Questions

- The default limits (60 writes a minute per user, 60 sign-in requests a minute per address) are a first guess. The
  owner may tune them in `.env` without changing the specs.
