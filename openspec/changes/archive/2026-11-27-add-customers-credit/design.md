# Design

## Context

`fleet-service` is the template: Spring Boot 4.2 MVC, JPA with UUID v7 ids and a nullable `Long @Version`, Flyway,
problem+json errors from an `ApiExceptionHandler`, a JWT resource server with a realm-roles converter and the order
401, then 403, then 400/422. Its tests use Testcontainers Postgres and a test `JwtDecoder` (`TestJwt`). The Postgres
init already creates the `customer` database and login. The gateway relays the user's token and strips cookies on
default filters; routes are in `application.yml`. The Fleet remote is the frontend template: Module Federation 2 +
Rspack, `@erp/auth` and `react-router` as shared singletons, Dusk tokens from `@erp/tokens`, a Hallmark stamp on its
CSS, Vitest + Playwright with stubbed APIs. The shell manifest supports `roles`. No Kafka yet; the contract change
adds the first events.

## Goals / Non-Goals

**Goals:** a customer service and remote that follow the Fleet patterns, a deterministic mock scoring, a review step
for credit officers, and a vehicle check against Fleet without coupling the databases.

**Non-Goals:** editing customers, vehicle reservation, events, real scoring, document storage.

## Decisions

### D1. Service layout

- `services/customer-service`, port 8082, package `lab.erp.customer` with `customer`, `application`, `scoring`,
  `fleet` and `security`. Same build conventions and catalog aliases as fleet-service.
- Flyway `V1__customer.sql`: `customer` (id uuid, kind, first_name, last_name, date_of_birth, company_name,
  registration_number, registration_key, email, email_key, registered_at, version) with unique indexes on `email_key`
  (lower-cased email) and `registration_key` (upper-cased, spaces removed, null for persons), and a check that the
  fields match the kind, plus a stored `sort_name` (company name, or "last first", lower-cased) for ordering by name
  then id. `q` compares `lower(col) LIKE lower(:q)` on first name, last name, company name, email and registration
  number, with `!`, `%` and `_` escaped in `q` (`ESCAPE '!'`).
- Unique index violations map to 409 (also under concurrency). Problem bodies name fields only, never values; no
  logging of request bodies or customer fields.
- Jackson `FAIL_ON_UNKNOWN_PROPERTIES` on, mapped to 422 naming the unknown field, like other binding errors.
- `V2__application.sql`: `lease_application` (id, customer_id FK, vehicle_id, vin, make, model, list_price
  numeric(12,2), term_months, down_payment, monthly_income, monthly_obligations numeric(12,2), payment_estimate,
  burden numeric(6,4), score, status, reasons text[], decided_by, decision_reason, decided_at, submitted_at,
  version), index on (status, submitted_at desc) and (customer_id, submitted_at desc).
- Age check uses an injected `Clock` so tests can fix "today".
- Env: `CUSTOMER_DB_URL`, `CUSTOMER_DB_PASSWORD` (`.env.example` already lists it), `FLEET_SERVICE_URL`,
  `KEYCLOAK_*` like fleet-service, all with local defaults and comments.

### D2. Security

- Same `SecurityConfig` shape as fleet-service: stateless, CSRF off, realm roles to `ROLE_*`, problem+json 401/403,
  `DispatcherType.ERROR` permitted. Rules: `GET /api/customers/**` and `GET /api/applications/**` need sales,
  credit-officer, accountant or admin; `POST /api/customers` and `POST /api/applications` need sales or admin;
  `POST /api/applications/*/decision` needs credit-officer or admin; everything else denied.
- `decidedBy` is the token's `preferred_username`.

### D3. Fleet check

- `FleetClient` with Spring's `RestClient` to `${FLEET_SERVICE_URL:http://localhost:8081}`, `GET
  /api/fleet/vehicles/{id}`. A `ClientHttpRequestInterceptor` copies the current request's `Authorization` header
  from `RequestContextHolder` (the call runs on the request thread, never async; every reading role may read
  Fleet). Connect and read timeouts 2 s. `vehicleId` is a UUID by binding, so Fleet's 400 cannot happen; if it
  does, it maps to 503 like other unexpected answers.
- Mapping: 200 with status `IN_STOCK` gives the snapshot; 200 with another status gives 409; 404 gives 422 on
  `vehicleId`; connection error, timeout or 5xx gives 503. 401/403 from Fleet are passed on as 503 with a log line,
  because they mean a misconfiguration, not a user error.
- The check runs before the insert, outside the DB transaction. Race: two applications for the same car can both
  pass; acceptable, the contract saga reserves the car later.
  ponytail: no retry or circuit breaker; add one when Fleet calls get frequent.

### D4. Scoring

- `Scoring.score(kind, listPrice, downPayment, termMonths, income, obligations)` is a pure function with
  `BigDecimal`: estimate = (price − down) / term at scale 2 HALF_UP; burden = (obligations + estimate) / income at
  scale 4 HALF_UP; limits compare the rounded burden, inclusive; score = 100 × (1 − burden) at scale 0 HALF_UP,
  clamped. Income > 0 is guaranteed by validation, so there is no division by zero.
- Reasons are fixed English sentences such as "Monthly burden 17.50% is within the 35% limit" and "Down payment is
  below 10% of the list price"; tests assert the key words ("burden", "down payment") only.
- Order of checks on submit: security, field validation, customer exists, Fleet lookup, down payment ≤ list price,
  insert.

### D5. Decisions and API shapes

- Responses mirror fleet: `CustomerResponse`, `ApplicationResponse` (with nested `vehicle` snapshot and `decision`
  or null), pages `{items, page, size, total}`. Amounts as JSON strings with two decimals, like `listPrice` in Fleet.
- Decision: `{decision, reason, version}`, `version` required. The service loads the application, compares the
  version (409 when different) and status (409 unless `IN_REVIEW`), then saves; JPA `@Version` turns a parallel
  save into 409 too. Order: auth, 422, 404, 409.

### D6. Gateway

- New route `customers`, uri `${CUSTOMER_SERVICE_URL:http://localhost:8082}`, predicates
  `Path=/api/customers/**,/api/applications/**`. The default filters already relay the token and remove cookies.
  503 comes from the existing `ProblemDetailErrorHandler`.

### D7. Customers remote

- `frontend/remotes/customers`, MF name `customers`, port `${CUSTOMERS_MFE_PORT:3002}`, exposes `./App`, routes
  relative under `/customers/*`: list (`/customers`), register (`/customers/new`), detail (`/customers/:id`), new
  application (`/customers/:id/apply`), applications (`/customers/applications`), application detail
  (`/customers/applications/:id`). Layout, tokens and states copy Fleet; CSS carries its own Hallmark stamp.
- `api.ts` uses `apiFetch`; the vehicle picker lists `/api/fleet/vehicles?status=IN_STOCK&size=100`.
  ponytail: picker shows the first 100 in-stock cars; add VIN search when the fleet grows past that. The payment
  estimate shown while typing uses the same formula as D4 (display only; the service's value wins).
- Role gates with `hasRole`: register and apply for `sales`; decide for `credit-officer`; the applications page
  opens filtered to `IN_REVIEW` when the user has `credit-officer`.
- Standalone bootstrap like Fleet (data router, `AuthProvider`, dev proxy for `/api`, `/oauth2`, `/login`,
  `/logout`).

### D8. Shell and environment

- `remotes.json` gets `{name: customers, url: http://localhost:3002/mf-manifest.json, route: /customers, label:
  Customers, roles: [sales, credit-officer, accountant]}`; the compose shell mounts the same file.
- Compose `app` profile: `customer-service` (8082, `CUSTOMER_DB_URL`, `FLEET_SERVICE_URL=http://fleet-service:8081`,
  Keycloak URLs) and `customer-mfe` (`APP=customers`, `APP_DIR=remotes/customers`, port 3002); gateway gets
  `CUSTOMER_SERVICE_URL`.
- Realm: the `erp-gateway` client adds the 3002 redirect and post-logout URIs (`${CUSTOMERS_MFE_PORT:3002}`);
  compose passes `CUSTOMERS_MFE_PORT` to Keycloak; `.env.example` gets `CUSTOMER_SERVICE_PORT=8082` and
  `CUSTOMERS_MFE_PORT=3002`; `infra.test.sh` `load_env` defaults, `default_ports` and `realm_after_reset` follow.
  An existing dev Keycloak re-imports the realm on its next start (no data volume, and `scripts/infra.sh stop` removes the containers), so `stop` then `up` is enough.
- `decidedBy` comes from `preferred_username`; Keycloak's default `profile` scope puts it in the access token. The
  full-stack flow asserts the decision shows `credit`.

### D9. Tests

- Service: `CustomerApiTests` and `ApplicationApiTests` (Testcontainers, test `JwtDecoder` copied as a test helper,
  a JDK `HttpServer` stub for Fleet), `ScoringTest` with the spec's examples, a fixed `Clock` bean.
- Gateway: `CustomerRouteTest` like `FleetRouteTest` (relay, no cookie, 503 when down).
- Remote: Vitest with mocked API and `MemoryRouter`; Playwright standalone and inside the shell with stubbed APIs,
  `reducedMotion: 'reduce'` default as in Fleet.
- Full stack: `infra.test.sh --app` scenarios for the customer route and restart; `frontend/stack-e2e` adds the
  sales-to-credit flow and the navigation visibility per role.
- Screenshots: fixtures `customers.json` (customers, applications) and a per-shot fixture user (`credit` for the
  application detail).

## Risks / Trade-offs

- [Fleet down blocks submissions] Accepted and explicit (503).
- [Double application for one car] Accepted until the contract saga reserves cars.
- [PII in a training project] Only fake data in fixtures and tests; no export.
