# Tasks

Each task is one Conventional Commit on branch `harden-platform`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit tester
files; a test that looks wrong goes back to the tester. Every implementation task gets a `code-reviewer` pass before
commit. Agents run `nvm use` and Java 25, never read `.env`, stop every server and container they start, use
`COMPOSE_PROJECT_NAME=erp-lab-test` for experiments (`scripts/infra.test.sh` does), and never run `scripts/infra.sh
reset` or `docker compose down -v` on the dev project. Only one agent at a time uses ports 3000-3004, 8080-8084, 9092
or Docker. No README or screenshot tasks (owner decision). Docs that describe behaviour change in the same task. Run
`openspec validate harden-platform --strict` after every edit of this change. Groups commit in the order 1, 3, 2, 4
(ports, rate limits, headers, Kafka) to limit conflicts in `docker-compose.yml`, `nginx-spa.conf` and
`SecurityConfig`. Group 5 comes last. Playwright base URLs and test URLs stay on `localhost`, even though the dev
servers bind `127.0.0.1`. ADR 0014 belongs to the parallel change `add-observability`; this change writes ADR 0015.

## 1. Ports

- [x] 1.1 [sonnet][tester] Tests for "Every host port on loopback", "Running stack publishes nothing on other
  interfaces", "Services in containers publish no host port", "Spring default listen address", "Containers listen on
  the network" and "Dev servers on loopback". In `scripts/infra.test.sh`: a static check over
  `docker compose --profile '*' config` (every published port has `host_ip: 127.0.0.1`), which replaces
  `kafka_loopback_only`; a static check that the four services publish nothing and get `SERVER_ADDRESS=0.0.0.0` (the
  gateway too); `default_ports` and `billing_port_overrides` updated (services dropped, `BILLING_MFE_PORT` override
  kept); a static check that each of the five `application.yml` sets `server.address` to `127.0.0.1`; under `--app`, a
  `docker ps` check of the project's bindings and refused connections on 8081 to 8084 while
  `/api/fleet/vehicles` through the shell is 200. A shell Vitest `test/dev-server.test.ts` that imports the five
  `rspack.config.ts` and checks `devServer.host` and `preview.host`. Verify: red under `scripts/infra.test.sh --app`
  and `pnpm -C frontend --filter shell test`
- [x] 1.2 [sonnet] Design D1: `127.0.0.1:` on every remaining `ports:` entry, no `ports:` on the four services,
  `SERVER_ADDRESS: 0.0.0.0` on the gateway and the four services, `server.address: 127.0.0.1` in the five
  `application.yml`, `host: '127.0.0.1'` in the five rspack `devServer` and `preview` blocks, the `.env.example`
  comments (`*_SERVICE_PORT` is the `bootRun` port). Docs: `docs/development.md` (ports table with a "Bound to"
  column, "Add a service" step 4 without a published port, the Kafka listener paragraph), `docs/modules/*.md`
  `bootRun` lines if they need it, and `docs/security.md` Known limits (replace the 8081/8083 line: no host port with
  `--app`, loopback with `bootRun`, a local user can still use a billing token against `bootRun` services; add the
  Testcontainers line). Verify: `scripts/infra.test.sh --app`, `scripts/test-affected.sh`, the dev-server test,
  `pnpm -C frontend lint`

## 2. Security headers

- [x] 2.0 [sonnet] Spike (at most 45 minutes, throwaway edits reverted afterwards, only notes committed to design.md
  D3, D4 and Risks), in `COMPOSE_PROJECT_NAME=erp-lab-test`: (a) the shell and Fleet dev servers with the D2 policy in
  `devServer.headers`: does the default dev build need `eval` or inject `<style>`/inline script (Chromium console),
  does the rspack dev overlay's inline style trip the policy, and are dev headers applied to proxied `/auth` responses
  with Keycloak's same-named headers winning; (b) does `nginxinc/nginx-unprivileged:alpine` source
  `/docker-entrypoint.d/*.envsh` before envsubst, and does the script arrive executable with `COPY --chmod=755` (the
  entrypoint skips files without the executable bit); (c) Keycloak 26.4.0 with the D4 `browserSecurityHeaders`: the
  login page, a wrong password and the logout page with the `erp-lab` theme raise no violation, and an empty
  `strictTransportSecurity` removes the header. If the outcome changes the CSP, edit the `security-headers` spec and its
  scenarios before 2.1. Verify: design.md notes answer each spike question
- [x] 2.1 [sonnet][tester] CSP guard of design D7 in `@erp/a11y-testing` (extended `test`, automatic fixture,
  opt-out option) with its own e2e in the package (a page with an inline script fails the guard, a clean page passes,
  the opt-out works), and every `audit.spec.ts` (shell and four remotes) and `frontend/stack-e2e` importing `test`
  from it. Scenario: "Audited screens in dev". Verify: the package e2e passes; the audit specs run with the guard and
  are red where a screen violates the dev policy once 2.6 lands (no policy is sent before)
- [x] 2.2 [sonnet][tester] Header e2e specs for the `security-headers` scenarios. Shell e2e `e2e/headers.spec.ts`:
  exact dev policy from the committed `remotes.json`, the three other headers, the same policy on `/remotes.json` and a
  JS asset, injected inline script refused, framing from another origin refused, a stubbed `remotes.json` entry on
  `http://localhost:3999` refused while the other modules load (the last three opted out of the guard). Fleet e2e:
  remote dev policy and headers on 3001. `frontend/stack-e2e`: the guard on sign-in, a wrong password, Fleet,
  Customers, Contracts and Billing as `admin`, and sign-out; login page headers through the shell origin. Verify: red
  under `pnpm -C frontend test:e2e`
- [x] 2.3 [sonnet][tester] `scripts/infra.test.sh` header and realm checks: the exact headers on `/`, `/fleet` and
  `/remotes.json` of the shell and on `/` and `/mf-manifest.json` of each remote, each header once, no
  `Strict-Transport-Security`. The exact shell policy proves `R` is the four remote origins and not empty. Login page
  headers on the shell origin; realm `browserSecurityHeaders` through the admin API in `realm_after_reset`; the policy
  after editing `remotes.json` to `http://localhost:3999` and restarting the shell container (restored in `cleanup`).
  Verify: red under `scripts/infra.test.sh --app`
- [x] 2.4 [sonnet] Design D4: `browserSecurityHeaders` in `infra/keycloak/realm-erp-lab.json`. Verify:
  `scripts/infra.test.sh --app` (realm and login page checks), `pnpm -C frontend --filter stack-e2e run test:stack`
  (login steps clean)
- [x] 2.5 [sonnet] Design D2 and D3 in containers: `$erp_csp` map, `infra/docker/security-headers.conf` included in
  the three own-file locations, `Permissions-Policy` on the `/auth` proxy location,
  `infra/docker/15-erp-remote-origins.envsh`, `ERP_REMOTE_ORIGINS=""` and the two copies in
  `frontend-app.Dockerfile` (the `.envsh` with `COPY --chmod=755`). Docs: a "Security headers" section in `docs/security.md` (policy, where each header comes
  from, Keycloak's own, no HSTS on HTTP) and its Known limits (remote origins read at server start, no CSP reporting).
  Verify: `scripts/infra.test.sh --app` header checks green
- [x] 2.6 [sonnet] Design D2 and D3 in dev: the workspace package `@erp/security-headers`
  (`frontend/packages/security-headers`, plain `index.js` plus `index.d.ts`, a Vitest for the builder) as a
  devDependency of the shell and the four remotes, so `scripts/test-affected.sh` runs every app's tests when it
  changes; the five `rspack.config.ts` (headers in `devServer` and `preview`, the shell reads `public/remotes.json`,
  `client.webSocketURL: ws://localhost:<port>/ws` in every `devServer` so HMR works with the `127.0.0.1` host and the `ws://localhost` policy (spike 2.0); no `devtool` change and no `on.proxyRes` hook are needed). Docs: `docs/development.md` (dev headers; "Add a remote" checklist:
  a new remote origin needs a shell server restart in dev and in containers). Verify: `scripts/test-affected.sh` with
  only the package changed runs the shell's and all four remotes' tests, `pnpm -C frontend test:e2e`
  (headers spec and every audit with the guard), `pnpm -C frontend lint`, `pnpm -C frontend typecheck`

## 3. Rate limits

- [x] 3.1 [sonnet][tester] Gateway `RateLimitTest` for every `rate-limits` scenario: capacities set through test
  properties, a settable `Clock` bean, the `HttpServer` stub pattern of `FleetRouteTest` (the stub counts requests, to
  prove a limited request never reaches it), `TestAuth` users (two sessions of one user share an allowance, the key is the token subject), CSRF,
  `X-Forwarded-For` addresses, a request without a remote address, the exact body,
  `Retry-After` 30 and 1, CORS on the 429, and defaults with no properties. `scripts/infra.test.sh`: a static check
  that compose passes the four `ERP_RATE_LIMIT_*` variables to the gateway, and a check like
  `nginx_strips_app_cookies` with an echo stub as `ERP_GATEWAY_URL` that sends `X-Forwarded-For: 203.0.113.7` and
  expects only the connection address upstream. Verify: red under `./gradlew :services:gateway:test` and
  `scripts/infra.test.sh`
- [x] 3.2 [sonnet] Design D5: `RateLimitFilter` and its properties record, the `Clock` bean, the two instances in
  `SecurityConfig` with the `problem(...)` overload, compose gateway env with defaults, `.env.example`, nginx
  `X-Forwarded-For $remote_addr`. Docs: a "Rate limits" section in `docs/security.md` (what counts, keys, 429
  contract, settings) and Known limits (in memory per instance, shared address behind Docker Desktop, dev proxy
  appends `X-Forwarded-For`; with `bootRun` a local client can call the gateway port directly and spoof
  `X-Forwarded-For` to get a fresh sign-in allowance). Verify: `scripts/test-affected.sh` (gateway tests green), `scripts/infra.test.sh`

## 4. Kafka authentication

- [x] 4.0 [sonnet] Spike (at most 45 minutes, in `COMPOSE_PROJECT_NAME=erp-lab-test`, throwaway edits reverted, notes
  into design.md D6 and Risks): the D6 broker settings on `apache/kafka:4.1.0` with SASL PLAIN on the controller
  listener (or the fallback), the start wrapper (`TERM` handling, stop time, exit code), the 9 `kafka-acls.sh` calls
  and the resulting `--list`, the healthcheck with `--command-config`, a console producer as `fleet` refused on
  `contract.contract-events`, and the real `OutboxRelay` idempotent producer (fleet-service on `bootRun` with the SASL
  client settings, `acks=all`, idempotence on) publishing as `fleet` to `fleet.vehicle-events` with only the table's
  ACLs. If the controller fallback applies, edit the `local-environment` spec and its scenarios (including
  "Controller listener not open") before 4.1. Verify: design.md notes answer each spike question
- [x] 4.1 [sonnet][tester] Tests for the Kafka scenarios of `local-environment`. `scripts/infra.test.sh` (clients
  run inside the Kafka container or a `--rm` container on the compose network, with client properties written from
  the loaded `.env` values): anonymous client on `kafka:19092` and on the host port refused, wrong password, no
  anonymous access to `kafka:9093`, the forge checks (`fleet` to `contract.contract-events`, `billing` to both fleet
  topics, `contract` to `billing.billing-events`), `billing` reading `fleet.vehicle-commands`, `contract` in group
  `billing-service`, the exact ACL list as `admin` right after `up` and again after `stop` and `up`, the four
  missing-password static checks (like `billing_secret_missing`), and "Every topic flows with its own principal" by
  reusing `vehicle_return_through_the_shell`. In fleet-, contract- and billing-service: the plaintext
  `DynamicPropertyRegistrar` of design D6 in `TestcontainersConfiguration`. Verify: red under `scripts/infra.test.sh
  --app`; `scripts/test-affected.sh` still green (the registrar alone changes nothing yet)
- [x] 4.2 [sonnet] Design D6 broker side: compose Kafka env (anchor, listeners, SASL, authorizer, super user),
  `infra/kafka/start.sh` with the ACL table, `command`, healthcheck, `start_period`, `KAFKA_ADMIN_PASSWORD` in the
  broker's environment, `.env.example` (four throwaway passwords with the JAAS character rule, and a top comment that
  lists the keys new since `harden-platform`). Before Verify, the orchestrator or the owner appends the four new keys
  from `.env.example` to `.env`. Verify: `scripts/infra.test.sh` (static, authentication and ACL checks green without
  `--app`)
- [x] 4.3 [sonnet] Design D6 client side: SASL properties and `auth-exception-retry-interval` in the three service
  `application.yml`, the per-service password variables with `:?` in compose. Verify: `scripts/test-affected.sh`
  (three services green on plaintext test brokers), `scripts/infra.test.sh --app` (saga, billing and return flows
  green), and by hand: `./gradlew :services:fleet-service:bootRun` with `FLEET_KAFKA_PASSWORD` unset logs a SASL
  authentication failure (not against the owner's broker on 9092)
- [x] 4.4 [sonnet] (the ADR records decisions, so not haiku) `docs/adr/0015-kafka-authentication.md` (PLAIN over
  SCRAM and why, principals and ACL table, ACLs applied by the start wrapper on every start, super user, plaintext
  test brokers, not in `services/messaging`, upgrade path SCRAM plus TLS; ADR 0014 is reserved for
  `add-observability`); `docs/security.md`: a "Kafka" section and Known limits (replace the four forged-event lines: a
  forged event now needs that topic's producer credentials; what remains is a leaked `.env` or a compromised service
  forging on its own topics, and PLAIN passwords in clear on loopback and the compose network);
  `docs/development.md` (the four new `.env` keys for an older `.env`: add them first, then `scripts/infra.sh stop`
  and `up`, because with `:?` even `stop` fails while a key is missing; `bootRun` uses them); `docs/architecture.md`
  (one line on authenticated Kafka). Verify: every relative link resolves (`for l in $(grep -oE '\]\([^)#:]+'
  docs/adr/0015-*.md | cut -c3-); do test -e "docs/adr/$l" || echo "broken: $l"; done` prints nothing), every
  command added to the docs runs as written, `pnpm -C frontend lint`

## 5. Checks

- [x] 5.1 [sonnet] Security review of the whole branch diff against `main` (the `security-review` skill or a
  `code-reviewer` run with a security brief): CSP strictness and bypasses, header duplication, the rate-limit keys and
  their bypasses (`X-Forwarded-For`, user name case), memory growth of the buckets, Kafka JAAS quoting, ACL scope (no
  wildcard or prefix), secrets only in `.env.example`, nothing published on `0.0.0.0`. Fix findings in their group's
  files, or record them in `docs/security.md` Known limits with the owner's agreement. Verify: the review notes go into
  the PR description, and any fix commit passes its group's Verify line
  Review notes: no finding at confidence 7 or higher. Checked loopback ports in every profile, CSP in nginx, dev and
  the realm (remote-origin filter in the `.envsh`, `unsafe-inline` only on Keycloak pages), rate-limit keys and filter
  order, nginx `X-Forwarded-For` overwrite, the 429 body, Kafka listeners, controller JAAS, super user, literal ACLs,
  `admin.properties` mode, secrets. Below the threshold and already in Known limits: the dev proxy and a bootRun
  gateway let a local client pick its sign-in key; spoofed keys grow the bucket map until the next sweep.
- [ ] 5.2 [orchestrator] Run `scripts/test-affected.sh --full`, `scripts/infra.test.sh --app`, `pnpm -C frontend lint`,
  `pnpm -C frontend typecheck`, `openspec validate harden-platform --strict`. By hand: with `scripts/infra.sh up` and
  the three Kafka services on `bootRun` (repo `.env`), sign a contract and see it reach `SIGNED` ("Host processes
  authenticate"); `lsof -nP -iTCP -sTCP:LISTEN` shows the project's ports on `127.0.0.1` only; browser devtools show no
  CSP error across the modules in `pnpm -C frontend dev` and in `--app`. Stop everything afterwards
  Done: `test-affected.sh --full`, `infra.test.sh` (32 PASS) and `--app` (61 PASS), lint, typecheck, validate; the CSP
  guard covers every audit in dev and the stack e2e in `--app`. Open: the bootRun contract signing over SASL and the
  `lsof` check, by hand after merge (needs the owner's `.env` with the four Kafka keys).

## Workflow follow-up

- PR notes: "Before pulling into a running checkout, append `KAFKA_ADMIN_PASSWORD`, `FLEET_KAFKA_PASSWORD`,
  `CONTRACT_KAFKA_PASSWORD` and `BILLING_KAFKA_PASSWORD` from `.env.example` to `.env`; without them every
  `scripts/infra.sh` command, `stop` included, fails."
- Push `harden-platform` and open a PR into `main`. The owner merges. Coordinate with `add-observability`: whichever
  merges second rebases and keeps its compose ports loopback (the `--profile '*'` check) and merges the Kafka blocks of
  the three `application.yml`.
- Archive the change after merge.
