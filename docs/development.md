# Development

## Toolchain

| Tool    | Version source                                          | Setup                                                 |
|---------|---------------------------------------------------------|-------------------------------------------------------|
| Java 25 | `.sdkmanrc`                                             | `sdk env install` (once), then `sdk env` in the repo  |
| Gradle  | `gradle/wrapper` (Gradle 9.9)                           | `./gradlew`, no local Gradle needed                   |
| Node    | `.nvmrc`                                                | `nvm install`, then `nvm use` in the repo             |
| pnpm    | `packageManager` in `frontend/package.json`             | `npm i -g pnpm@12.21.0` (Node 26 has no corepack)   |
| Docker  | -                                                       | Needed for `scripts/infra.sh` and Testcontainers      |

The Gradle Java toolchain requests Java 25 from `gradle/libs.versions.toml`. If the local JDK differs, the foojay resolver downloads one.

## Running tests

`scripts/test-affected.sh` is the only way to run tests during development. It runs the tests that your change can affect.

```bash
scripts/test-affected.sh            # changes against origin/main
scripts/test-affected.sh HEAD~1     # changes against another base
scripts/test-affected.sh --full     # all tests, for the end of a change and for CI
```

The script compares committed, staged, unstaged and untracked files with the merge base of the base ref. The base defaults to `origin/main` and falls back to `main` when `origin/main` does not exist. Pass another ref as the argument to override it.

| Changed path                                                                 | Runs                                                        |
|------------------------------------------------------------------------------|-------------------------------------------------------------|
| `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradle/`, `build-logic/`, `gradlew*` | `./gradlew test` (all backend tests)        |
| `services/<name>/...` in a Gradle project                                    | `./gradlew :services:<name>:buildDependents` (the service and its dependents) |
| `frontend/pnpm-workspace.yaml`, `frontend/package.json`, `frontend/pnpm-lock.yaml` | `pnpm -C frontend -r test` (all frontend tests)   |
| `frontend/<dir>/...`                                                         | `test` for the changed package and its dependents           |
| `scripts/test-affected*`                                                     | `scripts/test-affected.test.sh`                             |
| `docker-compose.yml`, `infra/`, `scripts/infra*`                             | Nothing. Prints a reminder to run `scripts/infra.test.sh`   |

`--full` runs all backend and frontend unit tests, the frontend e2e tests (`test:e2e`) and the self-check.

The script exits with:

| Exit code | Meaning                                                              |
|-----------|----------------------------------------------------------------------|
| 0         | Everything that ran passed, or nothing was affected                  |
| 1         | A part that ran failed                                               |
| 2         | Unknown base ref, or no merge base with the base (fetch full history) |

The self-check runs the script against throwaway Git repos with stub tools:

```bash
scripts/test-affected.test.sh
```

Testcontainers reuse is off. Ryuk removes the containers when the test JVM exits, so no containers stay running after a test run.

## Frontend

The frontend is a pnpm workspace: the `shell` host and one remote per module.

```bash
pnpm -C frontend install     # once, and after dependency changes
pnpm -C frontend dev         # shell on :3000 and the Fleet, Customers and Contracts and Billing remotes on :3001-:3004, in parallel
pnpm -C frontend lint        # ESLint and Prettier check
pnpm -C frontend format      # Prettier write
pnpm -C frontend typecheck   # TypeScript, all packages
```

The shell dev server proxies `/api`, `/oauth2`, `/login` and `/logout` to the gateway (`ERP_GATEWAY_URL`, default `http://localhost:8080`) and `/auth` to Keycloak (`ERP_KEYCLOAK_URL`, default `http://localhost:8180`). Keycloak builds every login URL on the shell origin, so sign-in needs the shell on :3000 (see [security](security.md)). The proxy strips the `ERP_SESSION` and `XSRF-TOKEN` cookies from requests to `/auth`. A first middleware answers 404 for every `/auth` path outside the allowlist in `infra/auth-allowlist.json` (login, logout, login actions and the theme files); the remotes on :3001-:3004 have no `/auth` proxy.

Tests come in two kinds:

- `pnpm -C frontend test` runs Vitest unit and component tests. Affected runs use only this.
- `pnpm -C frontend test:e2e` runs Playwright. It needs the Chromium browser once:

```bash
pnpm -C frontend --filter shell exec playwright install chromium
```

Every screen is also audited for accessibility (axe, 5:1 contrast, targets, reflow, focus). See [accessibility](accessibility.md) for the rules and for how to run one app's audit.

### Add a remote to the shell

The shell reads its remotes from `frontend/shell/public/remotes.json` at runtime. Do not add a remote to the Rspack config. Each entry has four string fields:

```json
[
  {
    "name": "fleet",
    "url": "http://localhost:3001/mf-manifest.json",
    "route": "/fleet",
    "label": "Fleet"
  }
]
```

- `name`: the remote's Module Federation name, a valid JS identifier (for example `fleet`). Unique.
- `url`: the URL of the remote's `mf-manifest.json`.
- `route`: the shell path where the module appears. Starts with `/` and is not `/`. Unique.
- `label`: the navigation text.

Every remote exposes its root component as `./App` (default export). The shell loads `<name>/App`.

A remote owns every path below its `route`: `/fleet` also serves `/fleet/...`, and the remote does its own routing there. Each remote needs its own dev port (Fleet uses 3001, from `FLEET_MFE_PORT`) and, in containers, its own compose service. `remotes.json` is bind-mounted only into the shell container.

Checklist, with Fleet (`frontend/remotes/fleet`) as the example:

1. Create `frontend/remotes/<name>`. `pnpm-workspace.yaml` already matches `remotes/*`. Copy `rspack.config.ts` from Fleet and change the MF `name` and the port variable.
2. Set `lazyCompilation: false` in the Rspack config, as the shell does. `@rspack/cli` enables lazy compilation in dev, which defers the async bootstrap chunk and can leave a cold load with an empty root.
3. In `devServer`, send `Access-Control-Allow-Origin: *` (the shell loads the manifest and chunks cross-origin) and proxy `/api` to `ERP_GATEWAY_URL`, so the remote also works standalone. Set the same header under `preview`. Spread `securityHeaders({ wsOrigins: ['ws://localhost:<port>'] })` from `@erp/security-headers` (a devDependency) into both `headers` (no `wsOrigins` under `preview`), and set `client.webSocketURL: 'ws://localhost:<port>/ws'` in `devServer` (see "Security headers in dev").
4. Split the entry: `src/index.ts` is `import('./bootstrap')`. Import `@erp/tokens` (fonts, tokens, base CSS) and create the router only in `bootstrap.tsx`, the standalone entry. Inside the shell, tokens and the router come from the shell. `App.tsx` must not import them.
5. Call the API as `/api/<name>/...` on the origin the remote runs in. The shell proxy forwards it to the gateway ([ADR 0004](adr/0004-same-origin-api-proxy.md)). Never hard-code a gateway address.
6. Add the entry to `frontend/shell/public/remotes.json`.
7. Add the remote to the root `dev` script in `frontend/package.json`: `--filter <name>`.
8. In the remote's `playwright.config.ts`, make `webServer` an array: the shell dev server (`pnpm -C ../../shell dev`, port 3000) and the remote's own (`pnpm dev`, `url` set to `http://localhost:<port>/mf-manifest.json`). Both use `reuseExistingServer: !process.env.CI`.
9. Add a compose service under `profiles: [app]`: build from `infra/docker/frontend-app.Dockerfile` with `APP: <name>` and `APP_DIR: remotes/<name>`. `APP` is the pnpm package name, `APP_DIR` is its folder under `frontend/` (it defaults to `APP`, so only the shell can omit it). Add a host port variable such as `<NAME>_MFE_PORT` to `.env.example`.

Editing `remotes.json` changes the navigation after a reload. No shell rebuild is needed. A new or changed remote origin also needs a shell server restart, in dev and in containers: the Content Security Policy lists the remote origins and reads them only at server start. A remote on an origin outside the policy fails to load. Invalid entries are dropped and logged to the browser console. See [ADR 0003](adr/0003-runtime-remote-manifest.md).

### Security headers in dev

The dev and preview servers of the shell and the remotes send the same headers as nginx in containers: a strict `Content-Security-Policy`, `X-Content-Type-Options`, `Referrer-Policy` and `Permissions-Policy`, built by `securityHeaders()` in `frontend/packages/security-headers`. The shell `rspack.config.ts` reads the remote origins from `public/remotes.json` when it starts (restart it after changing an origin). In dev, `connect-src` also lists the `ws://localhost` origins of the dev servers for HMR, and every `devServer` sets `client.webSocketURL` to `ws://localhost:<port>/ws` because the servers listen on `127.0.0.1`. The e2e guard in `@erp/a11y-testing` fails a test on any CSP violation.

## Screenshots

`pnpm -C frontend screenshots` regenerates `docs/screenshots/*.png` (seventeen screens: shell home in the light and in the dark theme, Fleet list and detail, the swap dialog, customer list, application detail, contract detail, contract with its swaps, the buyout dialog, lease calculator, Billing list, overdue invoice, final invoice, swap invoice, buyout invoice and the payment sheet on a phone) with fixture data (fixed viewport, light theme except `shell-home-dark.png`). All are 1440x900 except `payment-sheet-phone.png`, which is 390x844 (viewport only, scale factor 1, no device emulation). It starts the shell and the four remotes itself (ports 3000 to 3004) and mocks `/api`, so it needs no backend. The Billing, swap, phone and buyout screens run with a fixed clock (2031-01-12), so the prefilled payment date never changes. The shared fixtures come from `frontend/fixtures/`; `SCREENSHOT_SHARED_FIXTURES` points the command at another folder (the tests use it to run against a broken copy). If a ready check fails (replacement car missing, dialog outside the viewport, wrong payment date), the command exits non-zero and the previous PNG stays (screens captured before a failure are already updated). It needs the Playwright chromium install (see above) and fails if one of those ports is busy. Regenerate after every UI change. Never add hand-made screenshots.

## Shared backend code

Code that more than one service needs lives in a library project under `services/`. `services/messaging` (package `lab.erp.messaging`) holds the transactional outbox (`OutboxWriter`, which accepts only `String`, `Number` and `Boolean` field values and throws `IllegalArgumentException` naming the field and the type otherwise; `OutboxRelay`), `ProcessedEvents` for idempotent consumers and the Kafka error handler (`MessagingConfiguration`). `OutboxWriter` stores the current trace context in the nullable `outbox.traceparent` column and the relay continues it in an `outbox send` span; `MessagingConfiguration` also drops the relay's `@Scheduled` observations and registers the gauge `erp.outbox.unsent` (rows with `sent_at` null, read at scrape time), so a service needs a `Tracer`, `Propagator` and `MeterRegistry` (the Boot tracing and actuator starters). A library applies `erp.java-library` (toolchain, Spring BOMs, JUnit; no Spring Boot plugin, so it builds a plain jar). A service applies `erp.java-service`, which builds on it. A service adds `implementation(project(":services:messaging"))` and `@Import(MessagingConfiguration.class)`, and keeps the `outbox` and `processed_event` tables in its own migrations (columns are in the Javadoc of `OutboxWriter` and `ProcessedEvents`). A change under a library runs its dependents' tests via `scripts/test-affected.sh`.

## Add a service

1. Create `services/<name>-service/build.gradle.kts` that applies `erp.java-service`. `settings.gradle.kts` scans `services/*/build.gradle.kts`, so you do not edit it. Use the package `lab.erp.<name>`.
2. The database and login `<name>` already exist, with the password from `<NAME>_DB_PASSWORD` in `.env`. `bootRun` reads the repo `.env` (via `spring.config.import` in the service's `application.yml`; OS env vars still win), so nothing needs exporting.
3. Add a gateway route in `services/gateway/src/main/resources/application.yml`. This is the real Fleet route. The URL comes from a variable, so a container can point at the service host:

```yaml
spring:
  cloud:
    gateway:
      server:
        webflux:
          routes:
            - id: fleet
              uri: ${FLEET_SERVICE_URL:http://localhost:8081}
              predicates:
                - Path=/api/fleet/**
```

   Browsers reach the route through the shell's `/api` proxy, not the gateway directly. Set `<NAME>_SERVICE_URL` on the gateway in `docker-compose.yml` (`http://fleet-service:8081`).
4. Add a compose service under `profiles: [app]` in `docker-compose.yml`. Build it from `infra/docker/spring-service.Dockerfile` with `SERVICE: <name>-service` (the Gradle project name, the same as the folder), publish no host port (the gateway reaches it by service name), set `SERVER_ADDRESS: 0.0.0.0` (the `application.yml` binds `127.0.0.1` for `bootRun`) and copy the gateway's `/dev/tcp` bash healthcheck. Pass `<NAME>_DB_URL` and `<NAME>_DB_PASSWORD`, and make it depend on a healthy `postgres`.
5. Extend the `--app` checks in `scripts/infra.test.sh`.
6. Run `scripts/test-affected.sh`.

## Logs and traces

Every app (the four services and the gateway) creates traces with Micrometer Tracing and the OpenTelemetry bridge.
The W3C `traceparent` header goes gateway to service, service to service and through Kafka headers.

- `bootRun` and tests: plain text logs. When a request is in a trace, the line shows the trace and span id after the
  level.
- Containers (`up --app`): one JSON object per line, ECS format (`LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs`), with
  `service.name`, `log.level`, `message` and, inside a trace, `trace.id` and `span.id`. Boot 4.2 writes the MDC keys as
  `traceId` and `spanId`; `logging.structured.json.rename` in each `application.yml` gives them the ECS names.
- One request's lines from every container, by trace id (the id is in the gateway's access line):

  ```
  docker compose logs --no-log-prefix | grep 4bf92f3577b34da6a3ce929d0e0e4736
  ```

- Gateway access line: one INFO line per proxied request under logger `lab.erp.gateway.access` with route id, method,
  status, duration and trace id. It has no path and no query. A 401, 403 or 429 answered before routing matches no
  route and writes no line.
- Export to Tempo is off by default. `ERP_TRACING_EXPORT=true` switches the OTLP export on (Boot property
  `management.tracing.export.otlp.enabled`) and `ERP_OTLP_TRACES_URL` sets the endpoint (default
  `http://localhost:4318/v1/traces`). Spans are created and propagated either way.
- Actuator exposes only `health` and `prometheus`. `/actuator/prometheus` is open without a token on each app's own
  port; the shell and the gateway's `/api` routes never serve it. Health and metric scrapes create no spans.
- No personal data in spans, metrics or logs: ids only, and query strings are stripped from every span by an
  observation filter in each app.

## Local infrastructure

`scripts/infra.sh` runs the local infrastructure with Docker Compose. Run all commands from the repo root.

### Set up `.env`

`.env` (git-ignored, mode 600) holds the ports and passwords. `scripts/init-env.sh` creates it from `.env.example` with a new random 32-character value (letters and digits) for every key that ends in `_PASSWORD` or `_SECRET`; the first `scripts/infra.sh up` runs it for you when `.env` is missing. It prints key names only. To read a value, run for example:

```bash
grep '^ERP_DEV_PASSWORD=' .env
```

The script never overwrites an existing `.env`. To add the keys a newer `.env.example` has and your older `.env` lacks, run `scripts/init-env.sh --missing`, then `scripts/infra.sh stop` and `scripts/infra.sh up`. It appends only the missing keys (generated or copied), keeps every line you have, and sets mode 600.

To make one password by hand, in an interactive shell:

```bash
openssl rand -base64 48 | tr -dc A-Za-z0-9 | head -c 32
```

Postgres keeps the passwords it was first started with in the `pgdata` volume. If you delete `.env` while the volume exists, a new `.env` no longer matches it: restore the old values, or run `scripts/infra.sh reset` (deletes all data). `scripts/init-env.sh --missing` warns on stderr when it adds `POSTGRES_PASSWORD` or a `*_DB_PASSWORD` key, for the same reason: an existing volume keeps its old passwords until `scripts/infra.sh reset` or an `ALTER ROLE`.

| Service  | Image                                      | Host port variable | Default port | Bound to |
|----------|--------------------------------------------|--------------------|--------------|----------|
| postgres | `postgres:19`                              | `POSTGRES_PORT`    | 5432         | `127.0.0.1` |
| kafka    | `apache/kafka:4.1.0`                       | `KAFKA_PORT`       | 9092         | `127.0.0.1` |
| keycloak | `quay.io/keycloak/keycloak:26.4.0`         | `KEYCLOAK_PORT`    | 8180 (loopback, `/auth`) | `127.0.0.1` |
| redis    | `redis:8.4-alpine`                         | `REDIS_PORT`       | 6379         | `127.0.0.1` |
| gateway  | built from `infra/docker/` (with `--app`)  | `GATEWAY_PORT`     | 8080         | `127.0.0.1` |
| shell    | built from `infra/docker/` (with `--app`)  | `SHELL_PORT`       | 3000         | `127.0.0.1` |
| fleet-service | built from `infra/docker/` (with `--app`) | `FLEET_SERVICE_PORT` | 8081      | none in containers; `127.0.0.1` with `bootRun` |
| fleet-mfe | built from `infra/docker/` (with `--app`) | `FLEET_MFE_PORT`   | 3001         | `127.0.0.1` |
| customer-service | built from `infra/docker/` (with `--app`) | `CUSTOMER_SERVICE_PORT` | 8082 | none in containers; `127.0.0.1` with `bootRun` |
| customer-mfe | built from `infra/docker/` (with `--app`) | `CUSTOMERS_MFE_PORT` | 3002       | `127.0.0.1` |
| contract-service | built from `infra/docker/` (with `--app`) | `CONTRACT_SERVICE_PORT` | 8083 | none in containers; `127.0.0.1` with `bootRun` |
| contract-mfe | built from `infra/docker/` (with `--app`) | `CONTRACTS_MFE_PORT` | 3003       | `127.0.0.1` |
| billing-service | built from `infra/docker/` (with `--app`) | `BILLING_SERVICE_PORT` | 8084 | none in containers; `127.0.0.1` with `bootRun` |
| billing-mfe | built from `infra/docker/` (with `--app`) | `BILLING_MFE_PORT` | 3004       | `127.0.0.1` |
| prometheus | `prom/prometheus:v3.5.0` (with `--observability`) | `PROMETHEUS_PORT` | 9090 (loopback) | `127.0.0.1` |
| tempo    | `grafana/tempo:2.8.2` (with `--observability`) | `TEMPO_PORT`    | 3200 (loopback, query API; OTLP 4318 internal) | `127.0.0.1` |
| grafana  | `grafana/grafana:12.3.0` (with `--observability`) | `GRAFANA_PORT` | 3300 (loopback) | `127.0.0.1` |

A mixed setup (gateway on `bootRun` against containerised services) no longer works, because 8081 to 8084 are not published: run the service with `bootRun` too, or run the gateway in Compose.

`*_SERVICE_PORT` is the `bootRun` port: with `--app` the four services publish no host port, and a `bootRun` service and the rspack dev servers listen on `127.0.0.1` only. Every published port is bound to `127.0.0.1`.

Kafka needs a login (SASL PLAIN, [ADR 0015](adr/0015-kafka-authentication.md)). An older `.env` lacks the four Kafka passwords (`KAFKA_ADMIN_PASSWORD`, `FLEET_KAFKA_PASSWORD`, `CONTRACT_KAFKA_PASSWORD`, `BILLING_KAFKA_PASSWORD`): run `scripts/init-env.sh --missing` to add them (values are letters and digits only, as a JAAS string needs). Then run `scripts/infra.sh stop` and `scripts/infra.sh up`. With a key missing, Compose refuses every command, even `stop`, and names the variable. `bootRun` needs the three service passwords (from `.env`, which it reads, or exported). If one is missing, `bootRun` does not name it: Spring keeps `${FLEET_KAFKA_PASSWORD}` as literal text and Kafka refuses the service with a SASL authentication error in the log.

Kafka has two listeners. The host port is published on `127.0.0.1` only. Processes on the host (`bootRun`, tests) use `localhost:${KAFKA_PORT}`. Containers in the Compose network (fleet-service, contract-service, billing-service with `--app`) use `kafka:19092` through `KAFKA_BOOTSTRAP_SERVERS`.

### Start

```bash
scripts/infra.sh up
```

On the first run, the script creates `.env` with generated secrets (see [Set up `.env`](#set-up-env)). The command returns when every container is healthy.

To start fleet-service, the gateway, the shell and the Fleet remote in containers too, run `scripts/infra.sh up --app`.

### Observability

```bash
scripts/infra.sh up --observability
```

Starts the `--app` stack plus Prometheus, Tempo and Grafana, with trace export switched on (`ERP_TRACING_EXPORT=true`). `up --app --observability` is rejected: the flag already includes the app.

- Prometheus: http://localhost:9090 (targets under Status, Targets: the gateway and the four services, scraped every 15 s).
- Grafana: http://localhost:3300. Sign in as `admin` with `GRAFANA_ADMIN_PASSWORD` from `.env` (`.env.example` has a throwaway value). The dashboard "erp-lab" and the Prometheus and Tempo data sources are provisioned.
- Find a trace by id (the id is in the gateway's access line, see Logs and traces): in Grafana open Explore, pick Tempo, search by trace id. Or from the shell:

  ```bash
  curl -s http://localhost:3200/api/traces/4bf92f3577b34da6a3ce929d0e0e4736
  ```

- `scripts/infra.sh stop` and `reset` remove the three containers too. They have no volume, so all metrics and traces are gone after `stop`.

### Customers

With `--app`, `customer-service` (8082, database `customer`) and `customer-mfe` (3002) run too. `customer-service` calls `fleet-service` (`FLEET_SERVICE_URL=http://fleet-service:8081`) to check a vehicle, so it starts after Fleet is healthy. The shell lists Customers for `sales`, `credit` and `accountant`. Sign in as `sales` to enter customers and applications, and as `credit` to decide them. The `erp-gateway` client allows the 3002 redirect URI (`CUSTOMERS_MFE_PORT`). An existing dev Keycloak picks this up on the next start: `scripts/infra.sh stop`, then `up` re-imports the realm.

### Contracts

With `--app`, `contract-service` (8083, database `contract`) and `contract-mfe` (3003) run too. `contract-service` calls `customer-service` (`CUSTOMER_SERVICE_URL=http://customer-service:8082`) to check an application, so it starts after Customers is healthy, and the gateway starts after it (`CONTRACT_SERVICE_URL=http://contract-service:8083`). The shell lists Contracts for `sales`, `credit` and `accountant`. The `erp-gateway` client allows the 3003 redirect URI (`CONTRACTS_MFE_PORT`). Add `CONTRACT_SERVICE_PORT=8083` and `CONTRACTS_MFE_PORT=3003` to an older `.env` if you override ports. A running dev Keycloak picks up the new URI on the next `scripts/infra.sh stop`, then `up`.

### Billing

With `--app`, `billing-service` (8084, database `billing`) and `billing-mfe` (3004) run too. `billing-service` reads `contract.contract-events` from Kafka and fetches the contract detail from `contract-service` (`CONTRACT_SERVICE_URL=http://contract-service:8083`) with a client-credentials token of the Keycloak client `erp-billing`, so it starts after Contracts is healthy and the gateway starts after it (`BILLING_SERVICE_URL=http://billing-service:8084`). `pnpm -C frontend dev` also starts the Billing remote on :3004. The `erp-gateway` client allows the 3004 redirect URI (`BILLING_MFE_PORT`).

`ERP_BILLING_CLIENT_SECRET` has no default in Compose: `up` stops with a message if it is missing, with or without `--app`, because Keycloak imports the client. On an older `.env`, run `scripts/init-env.sh --missing` to add it (and the Billing ports), then run `scripts/infra.sh stop` and `up`: Keycloak has no volume, so it re-imports the realm with the new client and role. Do not use `reset`; it also deletes the Postgres data.

Contracts signed before this change have no invoices: Billing starts from the events it sees, with no backfill.

### Database logins and tenants

All four services use two logins each ([ADR 0024](adr/0024-tenant-data-isolation.md)): `fleet` (`FLEET_DB_PASSWORD`) owns the schema and runs Flyway, `fleet_app` (`FLEET_APP_DB_PASSWORD`) is what the service queries as (same for `customer` and `customer_app`; `<SVC>_APP_DB_PASSWORD` exists for all four services), so row-level security applies. `scripts/infra.sh up` creates `fleet_app` and its grants, also on an existing data volume (run `scripts/init-env.sh --missing` first to get the new password). `scripts/infra.sh seed` fills tenant `acme`. Fleet, contract and billing also get a `<svc>_sys` login (`FLEET_SYS_DB_PASSWORD`, `CONTRACT_SYS_DB_PASSWORD`, `BILLING_SYS_DB_PASSWORD`) for the outbox relay, gauges and the billing job's tenant list ([ADR 0025](adr/0025-system-login.md)). Postgres tests use two roles too: see `TestcontainersConfiguration` in fleet-service, and set `erp.test.strict-rls=true` in a test that must see what a tenant-less session sees. The gateway follows the same rule ([ADR 0027](adr/0027-tenant-registry.md)): `gateway` (`GATEWAY_DB_PASSWORD`) runs Flyway, `gateway_app` (`GATEWAY_APP_DB_PASSWORD`) serves; its tests use both (`TestDb`).

### Sign in locally

Keycloak imports the `erp-lab` realm on start, with one dev user per role: `sales`, `credit`, `fleet`, `accountant`, `admin` (tenant Acme Leasing), plus `beta-sales`, `beta-credit`, `beta-fleet`, `beta-accountant`, `beta-admin` (tenant Beta Fleet) and `no-tenant` (no tenant: the shell shows "No access"). All share the password `ERP_DEV_PASSWORD` from `.env`. Start the stack, open http://localhost:3000 and the shell sends you to Keycloak. Sign in as `fleet` to write in Fleet, or as `sales` for read-only. See [security](security.md) for the flow and the roles.

An `.env` that predates this change lacks `ERP_GATEWAY_CLIENT_SECRET` and `ERP_DEV_PASSWORD`: run `scripts/init-env.sh --missing` to add them. Without them, Compose and `bootRun` fall back to the same defaults, but the full-stack tests read them from `.env`.

| Variable                    | Used by                  | Meaning                                                                   |
|-----------------------------|--------------------------|---------------------------------------------------------------------------|
| `ERP_GATEWAY_CLIENT_SECRET` | Keycloak import, gateway | Secret of the `erp-gateway` client                                        |
| `ERP_DEV_PASSWORD`          | Keycloak import          | Password of the five dev users                                            |
| `KEYCLOAK_PUBLIC_URL`       | gateway, all services    | Browser-facing URL and token issuer (default `http://localhost:3000/auth`) |
| `KEYCLOAK_INTERNAL_URL`     | gateway, all services    | URL for the token endpoint and keys (default `http://localhost:8180/auth`; compose sets `http://keycloak:8080/auth`) |

The public URL defaults to the shell origin (`http://localhost:${SHELL_PORT}/auth`, 3000) and the internal one to Keycloak's own port (`http://localhost:${KEYCLOAK_PORT}/auth`, 8180), so `bootRun` needs no extra setup. The issuer contains `SHELL_PORT`: a shell on another port than the one Keycloak and the gateway were started with makes every login fail with `?login=failed`. The admin console is at http://localhost:8180/auth (loopback only); the shell origin serves only the sign-in paths under `/auth`. A realm edit needs `scripts/infra.sh reset` (see [security](security.md#realm-import)).

### Full-stack browser test

`test:stack` signs in through the real Keycloak page. It needs the running full stack, so `test-affected` and `--full` never run it. `scripts/infra.test.sh --app` runs it for you. To run it by hand, start the stack with `scripts/infra.sh up --app`, install the browser once, then run it with the `.env` values exported (the spec fallbacks `erp-dev-local` and `admin-local` no longer match a generated `.env`):

```bash
pnpm -C frontend --filter stack-e2e exec playwright install chromium
set -a; source .env; set +a
pnpm -C frontend --filter stack-e2e run test:stack
```

### Change a port

If a port is taken, set its variable in `.env` and restart the stack:

```bash
# .env
POSTGRES_PORT=5433
```

```bash
scripts/infra.sh stop
scripts/infra.sh up
```

`pnpm dev` does not read `.env`; `bootRun` does, but only for keys not already set in the environment. The shell dev server port is fixed at 3000 in `frontend/shell/rspack.config.ts`. The Fleet dev server reads `FLEET_MFE_PORT` (default 3001) from the environment. If you change `GATEWAY_PORT` or `SHELL_PORT`, export these before you start the gateway with `bootRun`, so CORS still allows the shell:

```bash
export GATEWAY_PORT=8081
export ERP_SHELL_ORIGIN=http://localhost:3000   # the shell port you use
```

### Connect to a service database

Postgres has one database and one login per service: `fleet`, `customer`, `contract`, `billing`. The login name equals the database name. This command opens a `psql` session as `fleet` in the `fleet` database and runs one query:

```bash
docker compose exec postgres psql -U fleet -d fleet -c "SELECT current_user, current_database();"
```

The command runs inside the container, so the host port does not matter. To open an interactive session, drop the `-c` part: `docker compose exec postgres psql -U fleet -d fleet`.

### Add a tenant

The gateway reads tenants from its own `tenant` table ([ADR 0027](adr/0027-tenant-registry.md)); `acme` and `beta` come with the first start. With the stack running:

```bash
scripts/tenant-add.sh gamma "Gamma Cars" gamma-admin GC
```

It creates the Keycloak user `gamma-admin` (attribute `tenant_id=gamma`, role `admin`, a one-time password printed once) and the tenant row. The admin signs in, changes the password, and sets the name, accent and logo initials under Settings. Other users of the tenant need the `tenant_id` attribute in Keycloak (Admin console, Users). `scripts/tenant-add.test.sh` checks the script against a stub `docker`.

### Old Kafka messages without a tenant

Before multi-tenancy phase 3, events had no `tenantId` ([ADR 0026](adr/0026-tenant-in-events.md)). Consumers refuse such a message, so a dev stack that still holds old topic data or unsent outbox rows logs refusals and the sagas stall. There is no migration for dev data: reset the stack once after upgrading, `scripts/infra.sh reset` then `scripts/infra.sh up --app` (this deletes the local Postgres data, and Kafka restarts empty anyway), and load demo data again with `scripts/infra.sh seed`. A stack started fresh needs nothing. Add `GATEWAY_DB_PASSWORD`, `GATEWAY_APP_DB_PASSWORD` and `REDIS_PASSWORD` to an older `.env` with `scripts/init-env.sh --missing`.

### Stop and reset

| Command                    | Containers and networks | Data volumes |
|----------------------------|-------------------------|--------------|
| `scripts/infra.sh stop`    | removed                 | kept         |
| `scripts/infra.sh reset`   | removed                 | deleted      |

`stop` keeps the Postgres data for the next `up`. Kafka and Keycloak have no data volume, so they start empty after any `stop`. `reset` deletes the Postgres data too, so the service databases start empty.

### Postgres 19

The `pgdata` volume is mounted at `/var/lib/postgresql` (the `postgres:19` image keeps its data in a versioned subfolder). A volume created by the old `postgres:17` setup is refused: `scripts/infra.sh up` exits non-zero because the `postgres` container exits without touching the old data, while Kafka and Keycloak may already run. `docker compose logs postgres` shows the image's message ("Error: in 18+, these Docker images are configured to store database data ..."). The old data is not migrated: run `scripts/infra.sh reset` once (deletes the local data; it also removes the Kafka and Keycloak containers the refused `up` started), then `scripts/infra.sh up`. `scripts/infra.sh seed` refills the demo data afterwards (see "Demo data").

On start, each service logs one Flyway warning, "Flyway upgrade recommended: PostgreSQL 19 is newer than this version of Flyway and support has not been tested". It is expected: migrations run normally.

### Demo data

```bash
scripts/infra.sh seed
```

Inserts 10 demo vehicles (VIN `SEED0000000000001` to `...0010`: 7 in stock, 2 in service, 1 sold) into `fleet` and 6 demo customers (4 persons, 2 companies, emails `...@seed.example.com`) into `customer`. It needs the stack running and the services started once, so Flyway has created the tables; otherwise it exits non-zero and inserts nothing. It runs only when you call it, never from `up`, and can run again: existing demo rows are skipped and other rows are kept. Contracts and invoices are not seeded; create them in the app. It connects as the `postgres` superuser over the container's local socket, so it reads no password.

For a richer data set, run `scripts/seed-demo.sh` (needs `curl`, `jq` and a full stack, `scripts/infra.sh up --app`). It
generates fleet, customers, applications, contracts and invoices for `acme` and `beta` through the API, then moves
some contracts into the past with SQL and restarts `billing-service`, so there are paid and overdue invoices, late
fees, returns and a buyout. It refuses a tenant that already has customers, so use it instead of `infra.sh seed`, not
after it. `--seed N` repeats the same choices. It reads `ERP_DEV_PASSWORD` from `.env` to sign in.

### Self-check

```bash
scripts/infra.test.sh
```

The self-check runs `scripts/infra.sh` against its own Compose project, `erp-lab-test`, so it uses separate volumes. It refuses to run while the dev stack (`erp-lab`) is up, because both stacks use the same host ports from `.env`. Run `scripts/infra.sh stop` first. Add `--app` to include the full-stack checks, including the browser sign-in tests (`test:stack`). The script removes its containers and volumes on exit.

### Cleanup

Nothing stays running. When you finish working, run:

```bash
scripts/infra.sh stop
```

## CI

The CI workflow (`.github/workflows/ci.yml`) runs `affected` on pull requests and pushes to `main`, and `full` only on manual trigger (`full` is slow on the hosted runner and its Linux e2e run is not yet green, so it is not automatic). It uses a read-only token and no secrets, so fork pull requests are safe. Actions are pinned to commit SHAs; Dependabot (`.github/dependabot.yml`) keeps them and the other dependencies current.

Every run installs the toolchain, then runs:

1. `pnpm -C frontend install --frozen-lockfile`
2. `pnpm -C frontend lint`
3. `pnpm -C frontend typecheck`
4. The tests for the mode you pick:

| Mode       | Tests                                                                                  |
|------------|----------------------------------------------------------------------------------------|
| `affected` | `scripts/test-affected.sh`, the same tests as local runs (default)                     |
| `full`     | Playwright chromium install, then `scripts/test-affected.sh --full`                    |

Start a run from the terminal:

```bash
gh workflow run ci.yml -f mode=affected --ref <branch>
gh run watch
```

`gh run watch` follows the run until it finishes. Without a run ID it asks you to pick one.

- On `main`, use `mode=full`. `affected` compares against `origin/main`, so it selects nothing on `main`.
- The workflow can be dispatched manually only after `ci.yml` is on `main`. Until then, `gh workflow run` cannot find it.
