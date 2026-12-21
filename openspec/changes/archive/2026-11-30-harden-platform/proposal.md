## Why

`docs/security.md` lists open doors that a training stack can close cheaply. Every service, Postgres, the gateway and
the remotes are published on all host interfaces, so anyone on the network can reach fleet-service (8081) and
contract-service (8083) with a billing-service token. Kafka has no authentication, so any container on the compose
network can forge `ContractCancelled`, `VehicleReturned` or `FinalInvoiceIssued` and void invoices or close contracts.
The shell sends no security headers (no CSP), and nothing limits how fast one user writes or one address starts logins.
The owner put all four fixes in one change.

## What Changes

- **Ports.** Every host port in `docker-compose.yml` binds to `127.0.0.1`. With `--app` the four services publish no
  host port at all (the gateway reaches them on the compose network). The gateway, the shell and the four remotes keep
  loopback ports: the browser loads remotes from their own origins and a frontend dev server may use the containerised
  gateway. `bootRun` services and the gateway listen on `127.0.0.1` by default; containers override it. The rspack dev
  servers listen on `127.0.0.1`.
- **Security headers.** The shell and remote servers (nginx in containers, the rspack dev servers in dev) send a strict
  Content Security Policy built from the remote origins in `remotes.json`, plus `X-Content-Type-Options`,
  `Referrer-Policy`, `Permissions-Policy` and `frame-ancestors 'none'`. Keycloak's pages under `/auth` carry the
  realm's own headers, set in the realm file, plus `Permissions-Policy` from the shell server. No HSTS while dev runs
  on HTTP. Playwright fails any audited screen that logs a CSP violation.
- **Rate limits.** The gateway limits `POST`, `PUT`, `PATCH` and `DELETE` under `/api` per signed-in user, and the
  sign-in entry (`/oauth2/authorization/**`, `/login/oauth2/code/**`) per client address. Over the limit it answers
  429 `application/problem+json` with `Retry-After`. The limits live in memory and are configurable. nginx overwrites
  `X-Forwarded-For`, so a client cannot pick its own address.
- **Kafka authentication and ACLs.** Every Kafka listener requires SASL PLAIN. Each service that uses Kafka has its own
  principal (`fleet`, `contract`, `billing`) with ACLs that match what it produces and consumes, plus its own consumer
  group. The broker principal `admin` is the only super user. Credentials come from `.env` with no compose default
  (`:?`), and `.env.example` holds throwaway values. Service tests keep plaintext Testcontainers Kafka.
  **BREAKING** (local): an existing `.env` needs the four new Kafka passwords before `scripts/infra.sh up` works.
- ADR 0015 (Kafka authentication). Updates to `docs/security.md` (headers, rate limits, Kafka trust, Known limits),
  `docs/development.md` (ports, Kafka credentials, CSP and `remotes.json`) and `docs/architecture.md`.

Out of scope: TLS anywhere (so no HSTS, no `Secure` cookies, Kafka stays `SASL_PLAINTEXT`), SCRAM or OAuth for Kafka,
a distributed rate limiter, CSP reporting endpoints, nginx-level rate limiting, binding Testcontainers ports to
loopback, a trusted-proxy filter in the gateway, README and screenshots (deferred by the owner).

Runs in parallel with `add-observability` (tracing through Kafka headers, a Prometheus, Grafana and Tempo compose
profile). The overlap is listed in design Risks.

## Capabilities

### New Capabilities

- `security-headers`: the security headers the shell origin, the remote origins and the Keycloak pages send, and the
  rule that no screen raises a CSP violation.
- `rate-limits`: per-user limits on API writes and per-address limits on the sign-in entry at the gateway, with the 429
  contract.

### Modified Capabilities

- `local-environment`: all host ports on loopback, no host ports for the services in containers, Kafka listeners that
  require authentication with one principal per service and per-topic ACLs, new required `.env` keys.

## Impact

- `docker-compose.yml` (ports, `SERVER_ADDRESS`, Kafka listeners, SASL settings, credentials, start wrapper,
  healthcheck, rate-limit variables), new `infra/kafka/` (start wrapper and ACL list), `infra/docker/nginx-spa.conf`,
  new nginx header snippet and remote-origin `.envsh` script, `infra/docker/frontend-app.Dockerfile`,
  `infra/keycloak/realm-erp-lab.json` (`browserSecurityHeaders`), `.env.example`.
- Gateway: rate-limit filter and properties, `SecurityConfig`, `application.yml` (`server.address`), tests.
- fleet-, contract- and billing-service `application.yml` (SASL client settings, auth retry), their
  `TestcontainersConfiguration` (plaintext test broker); `server.address` in all five Spring apps.
- Frontend: the five `rspack.config.ts` (host, headers), a shared header builder, an `@erp/a11y-testing` CSP guard
  used by every audit spec, shell e2e header assertions, `frontend/stack-e2e`.
- `scripts/infra.test.sh`: loopback, header, Kafka authentication and ACL checks.
- Docs: `docs/adr/0015-kafka-authentication.md`, `docs/security.md`, `docs/development.md`, `docs/architecture.md`.
