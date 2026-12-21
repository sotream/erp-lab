## Context

- contract-service keeps the schedule in `contract_schedule_row` (`number`, `due_date`, `payment`, ...) and returns it
  on `GET /api/contracts/{id}` (`ContractResponse.schedule`, amounts as strings). Due date of row i is
  `startDate.plusMonths(i)`, clamped to the month end. An unknown id answers 404 problem+json with the detail
  "Contract not found" (`ContractService.notFound`).
- contract-service already has an outbox with a generic `topic` column (`V2__messaging.sql`), but `Outbox.command`
  only writes vehicle commands to `fleet.vehicle-commands`. `ContractReplies.reserved` makes a contract `SIGNED`;
  `ContractService.cancel` cancels `SIGNED` contracts only while `startDate` is after today (Berlin), so no invoice can
  be issued yet when a signed contract is cancelled (the first issue date is 14 days before start + 1 month).
- contract-service's security matcher allows `GET /api/contracts/**` for the four user roles. It reads roles from
  `realm_access.roles`; the gateway's `ErpRoles` keeps only the five user roles for `/api/me`.
- The `billing` database and login already exist (`infra/postgres/init`, `BILLING_DB_PASSWORD`). Gradle includes
  every `services/*` with a build file, pnpm every `remotes/*`, and `scripts/test-affected.sh` maps paths by
  directory, so none of them needs a registration.
- No service holds a service account today: contract-service and customer-service forward the caller's token. A Kafka
  listener has no caller.
- `spring-boot-starter-oauth2-client` is in `gradle/libs.versions.toml` (used by the gateway).
- Keycloak keeps no data volume, so `scripts/infra.sh stop` then `up` re-imports the realm (`docs/security.md`).

## Goals / Non-Goals

**Goals:** invoices that match the contract schedule to the cent; a job that can run any number of times; late fees
anyone can recompute by hand; payments that never overshoot; the same check order, error shape and privacy rules as
the other services.

**Non-Goals:** waiving or recalculating fees (the first follow-up), the final invoice, invoicing the down payment or
residual value, refunds, reversing payments, customer invoice numbers, events published by billing, a shared
messaging module (see D4), invoices for contracts signed before this change.

## Decisions

### D1. Contract events (contract-service)

New topic `contract.contract-events` (3 partitions, replication 1, `NewTopic` bean in contract-service and in
billing-service), key `contractId`. `Outbox` gets `event(type, contractId)` next to `command(...)`, writing
`{eventId, type, occurredAt, contractId}` to that topic.

| Where | When | Writes |
| --- | --- | --- |
| `ContractReplies.reserved` | `SIGNING` to `SIGNED` | `ContractSigned` |
| `ContractService.cancel` | status was `SIGNED` | `ContractCancelled` and `ReleaseVehicle` |

Cancelling a draft or a `SIGNING` contract, and the system cancel after a rejection, write no contract event: Billing
never saw those contracts. Both rows for one contract share the key, so the cancel is always consumed after the
signed event. No migration is needed. Examples go to `docs/events/ContractSigned.json` and `ContractCancelled.json`.

Alternative rejected: put the schedule in the event. ADR 0008 keeps names and amounts out of payloads, and the owner
fixed "ids only".

### D2. Service-to-service calls with client credentials

- Keycloak realm: role `billing-service`; client `erp-billing` (`publicClient: false`, `serviceAccountsEnabled: true`,
  `standardFlowEnabled: false`, `directAccessGrantsEnabled: false`, secret `${ERP_BILLING_CLIENT_SECRET}`, the same
  realm-roles mapper as `erp-gateway`); user `service-account-erp-billing` with `serviceAccountClientId: erp-billing`
  and realm role `billing-service`. Local value `billing-secret-local` in `.env.example`.
- billing-service: `spring-boot-starter-oauth2-client`, registration `contracts` with grant `client_credentials`,
  token URI `${KEYCLOAK_INTERNAL_URL}/realms/erp-lab/protocol/openid-connect/token`. A `RestClient` for
  `${CONTRACT_SERVICE_URL}` uses `OAuth2ClientHttpRequestInterceptor` with an
  `AuthorizedClientServiceOAuth2AuthorizedClientManager` (no request context on a listener thread), which caches the
  token until it expires. The registration id is fixed with `interceptor.setClientRegistrationIdResolver(request ->
  "contracts")`, so no call needs the `ClientAttributes.clientRegistrationId(...)` request attribute.
- On a 401 the cached token must go: `interceptor.setAuthorizationFailureHandler(
  OAuth2ClientHttpRequestInterceptor.authorizationFailureHandler(authorizedClientService))`, which calls
  `removeAuthorizedClient`. The "stale token" test proves the retry fetches a new token; if the handler does not fire
  for a plain 401, the client calls `authorizedClientService.removeAuthorizedClient("contracts", principal)` itself.
- Timeouts 2 s connect and read, like contract-service's customer client. Redirects are not followed
  (`HttpClient.Redirect.NEVER`), so a 3xx is an error (D4).
- The token fetched on the back channel carries the public issuer (ADR 0010), so contract-service validates it
  unchanged. billing-service defines its own `SecurityFilterChain`, so Boot adds no `oauth2Login`.
- contract-service: `GET /api/contracts/*` (detail only) allows `sales`, `credit-officer`, `accountant`, `admin` and
  `billing-service`; the existing `GET /api/contracts/**` matcher stays for the list. Nothing else allows
  `billing-service`, and billing-service does not accept it.
- `ErpRoles.KNOWN` stays the five user roles, so `/api/me` never shows `billing-service`.
- The call goes straight to `contract-service:8083`, not through the gateway: the gateway's routes need a user
  session (`TokenRelay`), and contract-service already calls customer-service directly.
- Limits written into `docs/security.md`: contract-service checks the role, not the token's `azp`, so any client that
  is given the role is trusted; in dev, contract-service's port 8083 is published on the host and the local secret is
  a known default, so anyone on the machine can mint a billing token and read contracts. Dev only.
- Recorded in `docs/adr/0011-service-to-service-calls-with-client-credentials.md`: the vehicle-return saga will need
  the same pattern.

Alternatives rejected: forwarding a user token (a listener has none); a client role in `resource_access` (cleaner
scoping, but every service's role converter would have to read a second claim); a shared static header secret or
mTLS (a second auth mechanism next to OIDC).

### D3. Billing service layout

`services/billing-service`, port 8084, package `lab.erp.billing` with `invoice` (entity, repository, API, payments,
job, late fees), `contracts` (client, event listener and handler), `messaging` (topic bean, error handler),
`security`, `web` (`ApiExceptionHandler`, `FieldErrorsException` copied from contract-service). Build and
`application.yml` copied from contract-service: env `BILLING_DB_URL`, `BILLING_DB_USER`, `BILLING_DB_PASSWORD`,
`KAFKA_BOOTSTRAP_SERVERS`, `CONTRACT_SERVICE_URL` (default `http://localhost:8083`), `ERP_BILLING_CLIENT_SECRET`,
`KEYCLOAK_INTERNAL_URL`, `KEYCLOAK_PUBLIC_URL`, `BILLING_SERVICE_PORT`; Hibernate JDBC error loggers off;
`fail-on-unknown-properties: true`; a UTC `Clock` bean, converted to Europe/Berlin where a business date is needed.
Consumer group `billing-service`, `earliest`.

### D4. Consuming contract events

```mermaid
sequenceDiagram
    participant K as Kafka contract.contract-events
    participant L as billing listener
    participant KC as Keycloak (internal)
    participant C as contract-service
    participant DB as billing DB
    K->>L: ContractSigned {contractId}
    L->>DB: eventId processed, or invoices exist? then skip the read
    L->>KC: client-credentials token (cached)
    L->>C: GET /api/contracts/{id} (Bearer, role billing-service)
    alt 200 and the body passes the check
        L->>DB: one transaction: processed_event, invoices if SIGNED
    else 404 "Contract not found", or a 200 that fails the check
        L->>DB: processed_event only, log ids and offset
    else anything else
        L-->>K: throw, the error handler retries the same record every second
    end
```

- The listener parses and validates (`eventId`, `type` in {`ContractSigned`, `ContractCancelled`}, `contractId`);
  malformed records are skipped and logged with topic, partition and offset only (copy of `VehicleEventListener`).
- Answers of the read:

  | Answer | Result |
  | --- | --- |
  | 200, body passes the check | store invoices if `SIGNED`, none otherwise |
  | 200, body fails the check (no status, no customer id, name empty or over 250, 0 or over 120 rows, duplicate numbers, a row without due date or with payment ≤ 0 or more than 2 decimals) | skip like a malformed event |
  | 404 with `application/problem+json` and detail "Contract not found" | skip |
  | any other 404 | ERROR log, retry |
  | 401 | drop the cached token (D2), retry |
  | 403 | retry |
  | 400, 429, other 4xx, 3xx, 5xx, timeout, no connection | retry |

- Skips are logged at WARN with topic, partition, offset and contract id only: no `eventId`, no body, no customer
  data, no amount. 401 and 403 log one ERROR "billing-service role or secret rejected" at most once a minute (a
  timestamp in the client), so a misconfiguration is visible without one line per second.
- The read happens outside the transaction, so no connection is held during HTTP. The handler then runs
  `insert into processed_event ... on conflict do nothing` (0 rows: duplicate, return) and inserts invoices with
  `on conflict (contract_id, installment) do nothing`, so a second `ContractSigned` with a new `eventId` adds nothing.
- `ContractCancelled`: in one transaction, the dedupe insert and
  `update invoice set status = 'VOID', version = version + 1 where contract_id = ? and status = 'SCHEDULED'`. The
  version bump makes a job that read the invoice before the cancel fail its optimistic write and retry on fresh state.
- Errors: `DefaultErrorHandler` with `FixedBackOff(1000, UNLIMITED_ATTEMPTS)` as in ADR 0008. A failed read throws,
  the record is retried, and the whole partition waits, so other contracts keyed to it are delayed too. This keeps the
  order per contract; the cost is a stalled partition while contract-service is unreachable.
- Shared messaging module. ADR 0008 said the copied messaging code moves to a shared module when Billing becomes its
  third user. Billing has no outbox and no relay. What it copies from contract-service: the listener's parse and
  skip, the dedupe insert, the error handler and topic bean, `ApiExceptionHandler` and `FieldErrorsException`, the
  `SecurityConfig` shape, the `Clock` bean, and the test helpers (`TestJwt`, `SettableClockConfig`,
  `TestcontainersConfiguration`). Extraction stays deferred: the copies are small and differ in their details. New
  trigger: a third service that needs the outbox relay, or a fourth copy of the consumer. Accepted ADRs are not edited
  (`.claude/rules/docs.md`), so ADR 0011 records this under "Related decisions" instead of a note in ADR 0008; a
  `ponytail:` note in `messaging` points to it.

### D5. Billing data

`V1__billing.sql`:

```sql
create table invoice (
  id uuid primary key, contract_id uuid not null, customer_id uuid not null, customer_name varchar(250) not null,
  installment integer not null, installments integer not null, issue_date date not null, due_date date not null,
  amount numeric(19,2) not null check (amount > 0),
  late_fees numeric(19,2) not null default 0, paid numeric(19,2) not null default 0,
  status varchar(10) not null check (status in ('SCHEDULED','ISSUED','OVERDUE','PAID','VOID')),
  issued_on date, created_at timestamptz not null, version bigint not null,
  unique (contract_id, installment), check (paid >= 0 and paid <= amount + late_fees)
);
create index invoice_due_idx on invoice (due_date, id);
create index invoice_open_idx on invoice (status, issue_date) where status in ('SCHEDULED','ISSUED','OVERDUE');
create table invoice_payment (
  id uuid primary key, invoice_id uuid not null references invoice (id), amount numeric(19,2) not null check (amount > 0),
  paid_on date not null, recorded_by varchar(255) not null, recorded_at timestamptz not null
);
create table late_fee (
  invoice_id uuid not null references invoice (id), fee_date date not null,
  kind varchar(8) not null check (kind in ('ONE_OFF','DAILY')), amount numeric(19,2) not null check (amount > 0),
  primary key (invoice_id, fee_date, kind)
);
create table processed_event (event_id uuid primary key, processed_at timestamptz not null);
```

- One row per schedule row. Customer id and display name are a snapshot for the list (the contract keeps them fixed).
- `late_fees` and `paid` are the sums of the lines, kept in the invoice row, so every payment and every fee bumps the
  JPA `@Version`: a payment form opened before the job ran gets 409 and shows the new fees. Outstanding =
  `amount + late_fees - paid`, computed, not stored.
- Statuses: `SCHEDULED → ISSUED → OVERDUE → PAID`, `ISSUED → PAID`, `SCHEDULED → VOID`. `PAID` and `VOID` are final.
  An `OVERDUE` invoice whose amount is paid but whose fees are open stays `OVERDUE`: `docs/modules/billing.md` calls
  this out and the detail screen says so in words (D11).
- The 14-day issue lead time is a constant. It is part of the specs, so changing it is a spec change.

### D6. The daily job

- `BillingJob.run(LocalDate businessDate)`. Triggers: `@Scheduled(cron = "${erp.billing.job.cron:0 5 0 * * *}",
  zone = "Europe/Berlin")` with `LocalDate.now(clock.withZone(BERLIN))`, and once on `ApplicationReadyEvent`, so a
  service that was down at 00:05 catches up when it starts. Tests set the cron to `-` (disabled) and call `run`
  directly with a settable clock.
- It selects the ids of invoices that may need work (`SCHEDULED` with `issue_date <= D`, `ISSUED` with
  `due_date < D`, all `OVERDUE`) and handles each in its own `REQUIRES_NEW` transaction, in this order:
  1. `SCHEDULED` and `issue_date <= D`: `ISSUED`, `issued_on = D`.
  2. `ISSUED`, `due_date < D` and outstanding above 0: `OVERDUE`, plus the `ONE_OFF` line (D7).
  3. `OVERDUE`: add the missing `DAILY` lines for the days up to `D - 1` (D7).
  A late `ContractSigned` can make one invoice pass all three steps in one run.
- Idempotent by state: a step only fires from its source status, daily lines start after the last stored line, and
  the `late_fee` primary key rejects a duplicate. A run for the same or an earlier date finds nothing to do.
- An `OptimisticLockingFailureException` (a payment or a cancel committed meanwhile) retries that invoice on fresh
  state up to three times; any other failure is logged with the invoice id only and the loop goes on. The next run
  catches up.
- `@Scheduled` does not overlap itself; a startup run and a cron run that overlap meet the same version and primary
  key guards. `ponytail:` one instance only; several instances would need a lock such as ShedLock.
- `ponytail:` every `OVERDUE` invoice is reloaded each day, also when its cap is reached; add a
  `where late_fees < cap` filter when that gets slow.

### D7. Late fee maths

A pure function `LateFees.newLines(amount, dueDate, payments, existingLines, businessDate)`:

- `cap = (amount × 0.10).setScale(2, HALF_EVEN)`; `room = cap - sum(existing)`.
- `ONE_OFF`: if none exists, `min(10.00, room)` dated `dueDate + 1`; not stored when it is 0.00.
- `DAILY`: for each day `d` from the day after the last `DAILY` line (or `dueDate + 1`) to `businessDate - 1`:
  `base = max(0, amount - sum(payments with paidOn < d))`; stop when `base` is 0 (payments only grow, so it stays 0);
  `fee = min((base × 0.0005).setScale(2, HALF_EVEN), room)`; skip a 0.00 fee; stop when `room` is 0.
- Why through yesterday: a day is charged only once it has ended, on the morning of the next day, so a payment dated
  that day and recorded that day can never be missed. A payment dated yesterday and recorded today after the run is
  still exact, because yesterday's line used only payments dated before yesterday.
- Constants live in code (10.00, 0.0005, 0.10, 14 days), not in configuration: no environment needs another value.
  They are documented in `docs/modules/billing.md` with the worked example from the `late-fees` spec.
- Lines already stored never change (see Risks).

### D8. Payments API

`POST /api/billing/invoices/{id}/payments` with `{amount, paidOn, version}`, in one `@Transactional` method:

0. Malformed JSON, unknown fields and wrong types are rejected with 422 by deserialization before the username check. The controller then reads `preferred_username` (403 when missing), before bean validation and the business checks, as in contract-service.
1. Bean Validation (`@NotNull`, `@DecimalMin(value = "0", inclusive = false)`, `@Digits(integer = 10, fraction = 2)`),
   `paidOn` not after today in Berlin, `version` required; unknown fields are 422 (Jackson). `amount` is a
   `BigDecimal`, so Jackson accepts a JSON string (`"100.00"`) and a JSON number (`100.00`).
2. Load the invoice (404), then 409 if the version is stale or the status is not `ISSUED` or `OVERDUE`.
3. 422 on `paidOn` if before `issue_date`; 422 on `amount` if above outstanding ("must not exceed the outstanding
   amount", no number in the message).
4. Insert the payment, `paid += amount`, `PAID` when outstanding is 0.00, `saveAndFlush`; an optimistic-lock failure
   (parallel payment or the job) is 409.

`recordedBy` is `preferred_username`. Answer 201 with `Location: /api/billing/invoices/{id}` and the invoice detail.

### D9. Find API and security

- `GET /api/billing/invoices` (`status`, `contractId`, `customerId`, `page`, `size` 1 to 100, default 20), ordered by
  `due_date, id`, returns `{items, page, size, total}` without lines. `GET /api/billing/invoices/{id}` returns the
  detail with `payments[]` (by `paidOn`, then `recordedAt`) and `fees[]` (by `feeDate`, `ONE_OFF` first). Amounts are
  strings with two decimals (`@JsonFormat(shape = STRING)`), as in contract-service.
- `SecurityConfig` copied from contract-service: `GET /api/billing/**` for `sales`, `credit-officer`, `accountant`,
  `admin`; `POST /api/billing/invoices/*/payments` for `accountant`, `admin`; everything else `denyAll`. So 401 and 403
  come before validation.
- Roles: reading follows Contracts (sales and credit officers answer customers' questions about payments; credit
  officers see payment behaviour), writing is the accountant's job, as `docs/security.md` named Billing for it.

### D10. Gateway

Route `billing`, uri `${BILLING_SERVICE_URL:http://localhost:8084}`, `Path=/api/billing/**`; compose sets
`BILLING_SERVICE_URL=http://billing-service:8084`.

### D11. Billing remote

- `frontend/remotes/billing`, MF name `billing`, port `${BILLING_MFE_PORT:-3004}`, a copy of the contracts scaffold
  (rspack config with the same singletons, `lazyCompilation: false`, CORS header, `/api` proxy, split entry,
  Playwright `webServer` array). No new shared dependency.
- Routes: index (list), `invoices/:id` (detail). `api.ts` with `listInvoices`, `getInvoice`, `recordPayment` through
  `apiFetch`. The pager and table region are copied from contracts (remotes do not import each other). Changing the
  filter resets the page to 0.
- Detail: an `OVERDUE` invoice with `paid >= amount` shows "Invoice amount paid, late fees of {fees open} still open"
  next to the status.
- Form: "Amount" is a text field with `inputmode="decimal"`, "Payment date" an `<input type="date" max={today}>`;
  `todayBerlin()` as in contracts. The form shows for `hasRole(user, 'accountant')` (admin included) on `ISSUED` and
  `OVERDUE` invoices. After 201 the detail is replaced by the response, the status region says "Payment recorded",
  and the amount is reset to the new outstanding amount. After 409 the detail reloads (new fees and version) and the
  typed amount and date stay, so the accountant checks the new outstanding amount and saves again.
- Titles: "Invoices · Billing", "Invoice · Billing", "Invoice not found · Billing", with the `Loading: ` and `Error: `
  prefixes. Every state in the `accessibility` delta gets an `@audit` entry in `e2e/audit.spec.ts`.
- Status labels: Scheduled, Issued, Overdue, Paid, Void; kinds: One-off, Daily.
- Stubs come from one real response: a billing-service test writes `frontend/fixtures/invoice-overdue.json` (an overdue
  installment with one payment and three fee lines) when `ERP_WRITE_FIXTURES=1`, like the quote fixture; task 4.2 runs
  it once and commits the file.
- `remotes.json`: `{name: billing, url: http://localhost:3004/mf-manifest.json, route: /billing, label: Billing,
  icon: receipt, roles: [sales, credit-officer, accountant]}`. `@erp/icons` gets a `receipt` icon (24 grid, 1.75
  stroke, no fill). The root `dev` script adds `--filter billing`.

### D12. Environment

- Compose `app` profile: `billing-service` (8084; `BILLING_DB_URL=jdbc:postgresql://postgres:5432/billing`,
  `BILLING_DB_PASSWORD`, `KAFKA_BOOTSTRAP_SERVERS=kafka:19092`, `CONTRACT_SERVICE_URL=http://contract-service:8083`,
  `ERP_BILLING_CLIENT_SECRET`, Keycloak URLs; `depends_on` postgres, keycloak, kafka and contract-service healthy;
  the same healthcheck shape) and `billing-mfe` (3004, `APP: billing`, `APP_DIR: remotes/billing`). The gateway gets
  `BILLING_SERVICE_URL` and depends on billing-service. Keycloak gets `ERP_BILLING_CLIENT_SECRET` and
  `BILLING_MFE_PORT`.
- The secret has no compose default: both uses are `${ERP_BILLING_CLIENT_SECRET:?set ERP_BILLING_CLIENT_SECRET in
  .env}`, so an old `.env` fails loudly at `up` instead of importing a realm with an empty secret. Compose checks
  this for the whole file, so plain `up` (without `--app`) needs the variable too, as Keycloak imports the client.
- Realm: the role, client and service account of D2, and the 3004 redirect and post-logout URIs on `erp-gateway`.
  `docs/development.md` says how to pick it up: add the line to `.env`, then `scripts/infra.sh stop` and `up`
  (Keycloak has no volume, so it re-imports; no `reset`, which would also delete Postgres data).
- `.env.example`: `BILLING_SERVICE_PORT=8084`, `BILLING_MFE_PORT=3004`, `ERP_BILLING_CLIENT_SECRET=billing-secret-local`.
- `docs/development.md` and `docs/modules/billing.md` note that contracts signed before this change have no invoices.

### D13. Testing

- billing-service: Testcontainers Postgres and Kafka, test `JwtDecoder` (copy of `TestJwt`), a settable clock (copy of
  `SettableClockConfig`), cron disabled. One JDK `HttpServer` stub plays both the Keycloak token endpoint (returns a
  new token per call, counts calls) and contract-service (`/api/contracts/{id}` with a canned contract, switchable to
  503, 400, 429, 302, 401, 403, the real "Contract not found" problem, a plain 404, a cancelled contract or a bad
  body; records the `Authorization` header). Events are published with a test producer; the dedupe, retry, partition
  and ordering scenarios use Awaitility (one partition for the "other contracts wait" case: same key hash or a
  single-partition test topic). The ERROR rate limit is tested by moving the settable clock.
- `LateFeesTest` checks the pure function with every number of the `late-fees` spec; the job tests check the same
  cases through the database.
- Races without test hooks in production code: two payments in parallel threads (one 201, one 409). For "commits
  while the job works", a second test thread opens a transaction, takes the invoice row with `select ... for update`,
  counts down a latch, and the test starts the job; the job's read succeeds, its versioned update blocks on the row
  lock; the thread then writes a payment (or the cancel's update), bumps the version and commits; the job's update
  now matches 0 rows, fails optimistically and retries on fresh state. "Job commits first" is sequential: run the job,
  then send the payment with the old version.
- contract-service: `ContractEventsTests` reads `contract.contract-events` with a test consumer and compares the field
  set with `docs/events/<Type>.json`; a test JWT with `billing-service` checks the read matcher.
- Gateway `BillingRouteTest`. Remote: Vitest and Playwright like contracts (the `max` of "Payment date" with a fixed
  browser clock via `page.clock`). The shell e2e checks the real `remotes.json` entry for Billing like the Contracts
  one. Full stack: `scripts/infra.test.sh --app` (ports, realm URIs, client-credentials token from the loopback
  Keycloak port, browser authorization with `client_id=erp-billing` refused, billing through the shell, sign to
  `SCHEDULED` invoices, cancel to `VOID`, data after restart, missing secret) and `frontend/stack-e2e` (Billing
  visibility per role, the accountant opens the invoices of a signed contract).

## Risks / Trade-offs

- [contract-service down blocks billing's partition] By design: invoices arrive late but in order and none is lost.
  Other contracts on the same partition wait too. The error handler logs one warning per retry without the payload.
- [A 401 or 403 retries forever] It means a wrong secret or role; one ERROR a minute says so and the stream resumes
  once the configuration is fixed.
- [A payment recorded more than a day after its `paidOn`] Lines charged before it was recorded stay (owner accepted
  this rule). With fees charged only for ended days, only payments dated two or more days back can leave too much
  fee. Waiving fees is the first follow-up change.
- [OVERDUE with only fees open] The amount is paid but the status stays `OVERDUE` until the fees are paid; the detail
  and `docs/modules/billing.md` say it in words.
- [Contract signed after its start date] Its first invoices may be issued and overdue in the same run and get fees at
  once. Rare (Fleet down for weeks); accepted.
- [Daily job on one instance] A second instance could run it twice; the guards keep the data right, the work doubles.
- [Service token is not audience-restricted or tied to `azp`] Any client given `billing-service` would be trusted.
  Only contract-service's detail endpoint accepts the role. Dev publishes 8083 with a default secret (dev only).
- [Every billing test starts Postgres and Kafka] Slower tests, real behaviour.
- `docs/images/architecture.svg` (README diagram) still draws Billing dashed until the owner's README refresh.

## Migration Plan

New database tables only; contract-service needs no migration (the outbox has a `topic` column). Contracts signed
before this change produce no `ContractSigned`, so they get no invoices (documented). Existing `.env` files need
`ERP_BILLING_CLIENT_SECRET`, then `scripts/infra.sh stop` and `up`. Rollback: stop billing-service; contract events
stay in the topic unread.
