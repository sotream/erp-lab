# Tasks

Each task is one Conventional Commit on branch `add-billing`, committed by the orchestrator with explicit paths only.
`[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit tester
files. Every implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use` and Java 25, never
read `.env`, stop every server and container they start, and never run `scripts/infra.sh reset` or
`docker compose down -v` on the dev project. Only one agent at a time uses ports 3000-3004, 8080-8084 or Docker. No
README or screenshot tasks (owner decision); docs that describe behaviour change in the same task.

## 1. Contract events

- [x] 1.1 [sonnet] `docs/adr/0011-service-to-service-calls-with-client-credentials.md` (design D2: client credentials,
  a realm role per calling service, detail-only matcher, direct call instead of the gateway, role not tied to `azp`,
  rejected alternatives) with a "Related decisions" section on the deferred shared messaging module (design D4: what
  is copied, why it waits, the new trigger), because accepted ADR 0008 is not edited. Verify: every relative link
  resolves (`for l in $(grep -oE '\]\([^)#:]+' docs/adr/0011-*.md | cut -c3-); do test -e "docs/adr/$l" || echo
  "broken: $l"; done` prints nothing), `pnpm -C frontend lint`
- [x] 1.2 [sonnet][tester] contract-service `ContractEventsTests` for "Contract events for Billing" and "Billing
  service reads a contract": a test consumer on `contract.contract-events`, the field-set check against
  `docs/events/ContractSigned.json` and `ContractCancelled.json`, the duplicate reply, the rollback, no event for draft,
  `SIGNING` and system cancels, and a test JWT with only `billing-service`. Verify: red
- [x] 1.3 [sonnet] Implement design D1 and the contract-service matcher of D2; add `docs/events/ContractSigned.json`
  and `ContractCancelled.json`; update `docs/modules/contracts.md` (contract events, billing read access). Verify: all
  contract-service tests green, `scripts/test-affected.sh`

## 2. Billing service: invoices from events

- [x] 2.1 [sonnet] Scaffold `services/billing-service` per design D3 and D5 (build, application class with `Clock`,
  `application.yml` with commented env and the job cron, `V1__billing.sql`, a `TestcontainersConfiguration` with
  Postgres and Kafka). No security, messaging or web code yet. Verify: `./gradlew :services:billing-service:bootJar
  :services:billing-service:test` green with a context-loads test only
- [x] 2.2 [sonnet][tester] Billing tests for "Invoices from a signed contract", "Schedule read with a service token",
  "The contract read is checked", "Duplicate and malformed contract events" and "A cancelled contract voids its
  unissued invoices" (the cancel-versus-job race stays for 3.1): test `JwtDecoder`, settable clock, the JDK
  `HttpServer` stub for the token endpoint and contract-service with every answer of design D13, a test producer,
  Awaitility, log capture (skip line contents, one ERROR per minute). Verify: red
- [x] 2.3 [sonnet] Implement design D2 (billing side) and D4: `MessagingConfig` (topic bean, error handler), client
  registration, `RestClient` with the client-credentials interceptor, registration-id resolver and failure handler,
  the answer table, the body check, listener, handler, invoice creation and voiding. Verify: the 2.2 tests green,
  `scripts/test-affected.sh`

## 3. Billing service: daily job and late fees

- [x] 3.1 [sonnet][tester] `LateFeesTest` (pure function, every number of the `late-fees` spec) and `BillingJobTests`
  for "The daily job issues invoices", "Unpaid invoices become overdue" (issued and overdue in one run included), the
  job-only scenarios of "The job can run twice", the cancel-versus-job race (latch and row lock from a second thread,
  design D13) and every `late-fees` scenario through the database (invoices and payments seeded with SQL, the job run
  directly with the settable clock: Berlin versus UTC, catch-up, month end, leap day, cap, zero cap, clock moved
  back). Verify: red
- [x] 3.2 [sonnet] Implement design D6 and D7; write `docs/modules/billing.md` (invoice states as a Mermaid state
  diagram, the job, the fee rule with the worked example and "charged the next morning", the OVERDUE-with-fees-open
  case, events consumed, the service-token read and its answer table, no invoices for contracts signed before this
  change). Verify: the 3.1 tests green, `scripts/test-affected.sh`

## 4. Billing service: payments and finding

- [x] 4.1 [sonnet][tester] `InvoiceApiTests` for "Record a payment", "Payment checks run in a fixed order" (Berlin
  date, missing username, string and number amounts), "Find invoices", "Billing access by role" and the payment races
  of "The job can run twice" (two parallel payments; a payment committed while the job waits, via latch and row lock;
  the job committing first, then 409). Verify: red
- [x] 4.2 [sonnet] Implement design D8 and D9 (`SecurityConfig`, `ApiExceptionHandler`, `FieldErrorsException`, the
  payment and find API); a test that writes `frontend/fixtures/invoice-overdue.json` when `ERP_WRITE_FIXTURES=1`, run
  once, formatted with `pnpm -C frontend format` and committed with the task; the API and permissions in
  `docs/modules/billing.md` and the Billing rows in the roles table of `docs/security.md`. Verify: all billing-service
  tests green, the fixture file is in the commit, `scripts/test-affected.sh`

## 5. Gateway

- [x] 5.1 [sonnet][tester] `BillingRouteTest` for "Billing APIs are routed to the billing service". Verify: red
- [x] 5.2 [haiku] Add the `billing` route per design D10 and its line in `docs/modules/billing.md`. Verify: gateway
  tests via `scripts/test-affected.sh`

## 6. Billing remote

- [x] 6.1 [sonnet][tester] Add `receipt` to the required names in `frontend/packages/icons/test/icons.test.tsx`
  (`Required icon %s renders an svg`) for the added "Receipt icon for Billing". Verify: red
- [x] 6.2 [sonnet] `receipt` icon in `@erp/icons` (24 grid, 1.75 stroke, no fill). Verify: icons package tests green,
  `pnpm -C frontend lint`
- [x] 6.3 [haiku] Scaffold `frontend/remotes/billing` per design D11 (copy of the contracts scaffold on 3004, empty
  list and detail routes) and `--filter billing` in the root `dev` script; no `remotes.json` entry yet. Verify: it
  builds, serves `mf-manifest.json` standalone on 3004, `pnpm -C frontend lint`, `pnpm -C frontend typecheck`
- [x] 6.4 [sonnet][tester] Vitest and Playwright for "Invoice list", "Invoice detail" and "Record a payment from the
  detail" (fixed browser clock for the date `max`), the shell e2e check of the real Billing `remotes.json` entry for
  "Billing in the navigation" (like the Contracts entry test), and `@audit` entries for every state of the
  `accessibility` delta; stubs built from `frontend/fixtures/invoice-overdue.json`. Verify: red
- [x] 6.5 [sonnet] Implement the invoice list and detail, and add the Billing entry to
  `frontend/shell/public/remotes.json`. Verify: the list, detail and navigation tests green (payment tests stay red
  until 6.6), lint, typecheck
- [x] 6.6 [sonnet] Implement the record-payment form; add the screens table to `docs/modules/billing.md`. Verify:
  billing and shell unit and e2e (audit included), `pnpm -C frontend lint`, `pnpm -C frontend typecheck`

## 7. Full stack

- [x] 7.1 [sonnet][tester] Run `scripts/infra.test.sh --app` once as a baseline, then extend it: port defaults and
  `default_ports` for 8084 and 3004, `realm_after_reset` for the 3004 URIs, the "Service account for Billing"
  scenarios (client-credentials token from the loopback Keycloak port, dev users without `billing-service`, browser
  authorization with `client_id=erp-billing` refused), billing through the shell (401, 200, 403 for `fleet`), sign to
  `SCHEDULED` invoices, cancel to `VOID`, invoices after a restart, and `up` stopping with a message when
  `ERP_BILLING_CLIENT_SECRET` is unset. Verify: only the new scenarios fail
- [x] 7.2 [sonnet][tester] `frontend/stack-e2e`: "Billing" visible per role and the accountant opens the invoices of
  a signed contract. Verify: only the new tests fail
- [x] 7.3 [sonnet] Compose (with `${ERP_BILLING_CLIENT_SECRET:?...}`), `.env.example` and realm (role, client, service
  account, 3004 URIs) per design D2 and D12; document them in `docs/development.md` (ports, remotes in `dev`, adding
  `ERP_BILLING_CLIENT_SECRET` to an existing `.env`, `scripts/infra.sh stop` and `up` to re-import the realm, no
  invoices for contracts signed before this change) and `docs/security.md` (the billing service account, the role not
  tied to `azp`, 8083 on the host with a default secret in dev); update `docs/architecture.md` (Billing built, topic
  `contract.contract-events`, the service-token call) and `docs/domain.md` (monthly billing with the invoice states
  and the fee rule). Verify: `scripts/infra.test.sh --app` exits 0 and no `erp-lab-test` containers remain (a wrong
  test goes back to the tester)

## 8. Checks

- [x] 8.1 [sonnet] Security review of the branch (roles on every billing endpoint, the `billing-service` role reaches
  only the contract detail, the client secret only from `.env`, no names, amounts or tokens in logs, errors or event
  payloads). No commit of its own: findings are recorded in this file under 8.1, as in the saga's 6.1, each fix
  becomes its own `[sonnet][tester] then [sonnet]` `fix:` task with a test, and the list goes into the PR
  description. Verify: findings listed here.
  Backend and infra findings: the scheduled job run can log SQL text and row values (8.2); schedule rows are not
  checked for numbers 1..n and due-date order (8.3); docs miss the Kafka trust model (a forged `ContractCancelled`
  voids invoices), the partition wedge on a persistent non-404 answer, and one "everywhere" wording (8.4). Accepted:
  a token without `preferred_username` sending an unreadable body gets 422 from deserialization before the 403, as
  design D8 records; `client-secret` defaults to empty for `bootRun` (compose enforces `:?`, a bad secret logs the
  rate-limited ERROR). UI findings: none (no sensitive data in URLs, POST carries the XSRF header, server texts are not shown except the escaped 422 field message)
- [x] 8.2 [sonnet][tester] then [sonnet] `fix:` `BillingJob.scheduled()` catches a failing run and logs the exception
  class only, like `onStart()`. Test: `BillingJobTests` makes the id query fail and asserts no SQL text or cause
  message in the logs. Verify: billing-service tests
- [x] 8.3 [sonnet][tester] then [sonnet] `fix:` the contract read check requires schedule numbers 1..n and due dates
  in order. Test: `ContractReadCheckTests` cases `[0,1,2]`, `[1,3]` and an out-of-order due date are skipped with no
  invoices. Verify: billing-service tests
- [x] 8.4 [haiku] `docs/security.md` Known limits: the Kafka trust model (PLAINTEXT, no ACLs, the internal listener
  open to the compose network; a forged `ContractCancelled` voids `SCHEDULED` invoices; upgrade path SASL/ACLs or a
  re-read on cancel) and the partition wedge on a persistent non-404 answer; "on every API path" at the service
  account section. Verify: links resolve
- [x] 8.5 [orchestrator] Run `./gradlew test --rerun-tasks`, `scripts/test-affected.sh --full`,
  `pnpm -C frontend lint` and `scripts/infra.test.sh --app`; no commit, the results go into the PR description.
  Verify: all pass and nothing is left running

## Workflow follow-up

- Push `add-billing` and open a PR into `main` after `add-contract-signing-saga` is merged. The owner merges. Then
  archive.
- First follow-up change: waiving late fees (and correcting fees after a payment recorded late).
