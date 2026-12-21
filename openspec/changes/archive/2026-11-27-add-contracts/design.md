# Design

## Context

`customer-service` is the closest template (Spring Boot 4.2 MVC, JPA, Flyway, problem+json with
`errors:[{field,message}]`, realm-role resource server, `RestClient` with an interceptor that forwards the caller's
`Authorization` header, Hibernate JDBC error loggers off, catch-all 500 without details, Testcontainers tests with a
test `JwtDecoder` and a JDK `HttpServer` stub for the called service). The `contract` database already exists. The
customers remote is the frontend template (MF remote, `@erp/auth`, Dusk tokens, Hallmark stamp, Vitest + Playwright
with stubbed APIs). `ApplicationResponse` gives `customerId`, `termMonths`, `downPayment`, `vehicle{id,vin,make,
model,listPrice}` and `status`, but not the customer's name, which comes from `GET /api/customers/{id}`.

## Goals / Non-Goals

**Goals:** exact, testable lease maths; draft contracts tied to approved applications; a schedule billing can use
later; the same security and PII rules as the customer service.

**Non-Goals:** signing, activation, vehicle reservation, events, billing, early termination, editing drafts.

## Decisions

### D1. Service layout

- `services/contract-service`, port 8083, package `lab.erp.contract` with `quote`, `contract`, `customers` (client)
  and `security`. Build and `application.yml` copied from customer-service (env `CONTRACT_DB_URL`,
  `CONTRACT_DB_PASSWORD`, `CUSTOMER_SERVICE_URL`, `KEYCLOAK_*`, logging off for Hibernate JDBC errors), plus
  `erp.contracts.annual-rate: ${CONTRACT_ANNUAL_RATE:0.0590}` bound to a `@Validated` properties record: 0 ≤ rate
  < 1, `stripTrailingZeros().scale()` ≤ 4, else the context fails to start (stored as `numeric(6,4)`).
- Flyway `V1__contract.sql`: `contract` (id, application_id, customer_id, customer_name, vehicle_id, vin, make,
  model, list_price numeric(19,2), term_months, down_payment, residual_percent, residual_value, km_per_year,
  annual_rate numeric(6,4), monthly_payment, total_payments, total_interest, start_date, status, cancel_reason,
  cancelled_by, cancelled_at, created_by, created_at, version), a partial unique index on `application_id` where
  status <> 'CANCELLED', and `contract_schedule_row` (contract_id FK, number, due_date, payment, interest,
  principal, balance; primary key (contract_id, number)). Money columns `numeric(19,2)`.

### D2. Calculator

- `Calculator.quote(listPrice, downPayment, termMonths, residualPercent, annualRate, startDate)` is a pure function
  with `BigDecimal` at `MathContext.DECIMAL128` for intermediate values: residual = price × pct / 100 (scale 2
  HALF_UP); r = rate / 12; f = (1+r).pow(n); payment = (pv − fv / f) × r / (1 − 1 / f) at scale 2 HALF_UP, or
  (pv − fv) / n when r = 0. No `double` anywhere. Due date of row i = `startDate.plusMonths(i)` (never iterated). Rows: interest = balance × r (scale 2 HALF_UP), principal = payment − interest; the last row's
  principal = balance − fv and its payment = principal + interest. Totals are sums of rows.
- `kmPerYear` is stored for the vehicle-return change (excess mileage); it does not change the price here.
  ponytail: no km-based pricing; add a per-km surcharge table when the business wants it.
- `POST /api/quotes` validates, calls the calculator, returns the quote; nothing touches the DB.

### D3. Contracts

- Prepare: validate fields (422; unknown fields such as `termMonths` are 422 like in customer-service) → read the
  application from `${CUSTOMER_SERVICE_URL}/api/applications/{id}` (404 → 422 `applicationId`) and the customer from
  `/api/customers/{customerId}` (404 → 503: inconsistent data) with the forwarded token; any other failure, 401/403
  or a timeout (2 s connect and read) → 503 → 409 unless `APPROVED` → 422 `residualPercent` if down + residual ≥
  price → quote → `saveAndFlush` contract and rows in one transaction; a `DataIntegrityViolationException` on the
  partial unique index maps to 409. The snapshot copies customer id and display name only.
- Cancel: `{version, reason}`; load, compare version and status (409), save; JPA `@Version` covers parallel saves.
  `cancelledBy` and `createdBy` come from `preferred_username` (403 when missing).
- The fixed rate per environment, the rounding policy and "last row absorbs rounding" are recorded in
  `docs/adr/0006-lease-pricing.md`.
- Responses: `ContractResponse` with terms, snapshot, totals, status, cancel info, `version`, and `schedule[]` on
  the detail only; the list returns summaries without schedule. Amounts as JSON strings with two decimals.

### D4. Security

- Same `SecurityConfig` shape. `GET /api/contracts/**` and `POST /api/quotes` need sales, credit-officer,
  accountant or admin; `POST /api/contracts` and `POST /api/contracts/*/cancel` need sales or admin.
- No customer names or amounts in logs or error bodies.

### D5. Gateway

- Route `contracts`, uri `${CONTRACT_SERVICE_URL:http://localhost:8083}`, `Path=/api/contracts/**,/api/quotes`.

### D6. Contracts remote and the customers link

- `frontend/remotes/contracts`, MF name `contracts`, port `${CONTRACTS_MFE_PORT:-3003}`, routes under `/contracts/*`:
  list, `calculator`, `new` (query `applicationId`), `:id`. The prepare page reads the application and customer
  through `/api/applications/{id}` and `/api/customers/{id}`, quotes live via `/api/quotes` (debounced 300 ms, stale
  answers dropped), and submits.
- Customers remote: `ApplicationDetail` adds the "Prepare contract" link for `hasRole(user, 'sales')` when
  `APPROVED`. It is a plain link to `/contracts/new?applicationId=…`, so the remotes stay independent.
- Shell `remotes.json` adds Contracts with roles `[sales, credit-officer, accountant]`.

### D7. Environment

- Compose `app` profile: `contract-service` (8083, `CONTRACT_DB_URL`, `CUSTOMER_SERVICE_URL=http://customer-service:
  8082`, Keycloak URLs, depends on customer-service) and `contract-mfe` (3003); gateway `CONTRACT_SERVICE_URL`;
  Keycloak gets `CONTRACTS_MFE_PORT`; realm adds the 3003 URIs; `.env.example` adds `CONTRACT_SERVICE_PORT`,
  `CONTRACTS_MFE_PORT` (and `CONTRACT_DB_PASSWORD` if missing).

### D8. Tests

- Service tests use a fixed `Clock` at 2026-12-15 (UTC). Calculator behaviour through `POST /api/quotes` (so tests compile before the implementation) with the
  spec's numbers, and `ContractApiTests` with a JDK `HttpServer` customer-service stub (approved, in review, 404,
  down), fixed `Clock`, test `JwtDecoder`. The zero-rate scenario runs with `erp.contracts.annual-rate=0` in its own
  test class.
- Gateway: `ContractRouteTest`. Remote: Vitest + Playwright like customers. Full stack: `infra.test.sh --app`
  scenarios and a `stack-e2e` flow from approved application to cancelled draft.
- One shared fixture: task 1.3 saves the real `POST /api/quotes` answer for the worked example with explicit
  `startDate` 2027-01-01, captured from a test run under the fixed clock (a test writes it when `ERP_WRITE_FIXTURES=1`),
  as `frontend/fixtures/quote-worked-example.json` (plain JSON imported by relative path, inside the lint scope); Vitest, Playwright and `capture.mjs` build their contract stubs
  from it, so no schedule is typed by hand.
- Frontend unit tests written before a screen exists may be red because the module is missing; that counts as red.
- Every frontend task runs the whole `pnpm -C frontend lint`, including test files.

## Risks / Trade-offs

- [Customer service down blocks drafts] Explicit 503.
- [Rate change] Each contract stores its rate; quotes use the current one.
- [Long schedules in the list] The list omits schedules.
