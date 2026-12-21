# Tasks

Each task is one Conventional Commit on branch `add-customers-credit`, committed by the orchestrator with explicit
paths only. `[tester]` tasks are written from the specs only and must fail (red) when written; implementers never
edit them. Every implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use` and Java 25
first, never read `.env`, never `reset` the dev project, and stop every server they start. Only one agent at a time
uses ports 3000-3002 or Docker for the full stack; tasks that run e2e start and stop their own dev servers.

## 1. Customer service: customers

- [x] 1.1 [sonnet] Scaffold `services/customer-service` (build file with catalog aliases, application class, `application.yml` with commented env and local defaults, Flyway setup without tables, `SecurityConfig` copied from fleet-service with the D2 rules) so the module builds; verify `./gradlew :services:customer-service:compileJava :services:customer-service:bootJar`
- [x] 1.2 [sonnet][tester] Write test helpers (test `JwtDecoder`, fixed `Clock`, Testcontainers base) and `CustomerApiTests` for every `customers` scenario, incl. access by role, literal wildcards, paging bounds, parallel duplicates and no data in error bodies; verify they fail
- [x] 1.3 [sonnet] Implement customers per design D1 and D5 (Flyway V1, entity, service, controller, problem+json, unknown-field handling); verify via `scripts/test-affected.sh`

## 2. Customer service: applications

- [x] 2.1 [sonnet][tester] Write `ScoringTest` with every numeric and limit scenario and `ApplicationApiTests` for every `credit-applications` scenario, with a JDK `HttpServer` Fleet stub (in stock, leased, 404, down) used also for the down-payment-above-price case; verify they fail
- [x] 2.2 [sonnet] Implement applications per design D1 to D5 (Flyway V2, `Scoring`, `FleetClient` with the forwarding interceptor, check order, decision with version check); start `docs/modules/customers.md` with the API, the scoring rule and a worked example; verify via `scripts/test-affected.sh`
- [x] 2.3 [sonnet] Security review of `customer-service` (role rules, token forwarding to Fleet, no values in errors or logs, SQL escaping of `q`); verify every finding is fixed or answered

## 3. Gateway

- [x] 3.1 [sonnet][tester] Write `CustomerRouteTest` for the `api-gateway` scenarios (relay, no cookie, 503 when down); verify it fails
- [x] 3.2 [haiku] Add the `customers` route per design D6 with commented env; verify gateway tests via `scripts/test-affected.sh`

## 4. Customers remote

- [x] 4.1 [sonnet] Scaffold `frontend/remotes/customers` per design D7 (package, tsconfig, Vitest and Playwright configs with `reducedMotion: 'reduce'`, rspack MF config on 3002 with the auth proxy paths, standalone bootstrap, empty `App`, CSS with the Hallmark stamp); verify it builds, serves standalone and lint passes
- [x] 4.2 [sonnet][tester] Write Vitest and Playwright tests for the `customers-ui` requirements "Customer list and registration" and "Customer detail"; verify they fail
- [x] 4.3 [sonnet] Implement the list, registration and detail screens; verify unit, e2e, lint, typecheck and sloplint `--scope app` 0 FAIL
- [x] 4.4 [sonnet][tester] Write Vitest and Playwright tests for "New application" and "Review queue and decision"; verify they fail
- [x] 4.5 [sonnet] Implement the new application form (vehicle picker, estimate), the applications list and the application detail with the decision; add the screens to `docs/modules/customers.md`; verify unit, e2e, lint, typecheck and sloplint 0 FAIL

## 5. Full stack

- [x] 5.1 [sonnet][tester] In `scripts/infra.test.sh`: port defaults and `default_ports` for 8082/3002, `realm_after_reset` for the 3002 URIs, `--app` scenarios for the customer route through the shell and data surviving a restart; verify only new and rewritten scenarios fail
- [x] 5.2 [sonnet][tester] Extend `frontend/stack-e2e` with the sales-to-credit flow (decision shows `credit`, vehicle still in stock) and "Customers" visibility per role, and the shell e2e with the customers manifest entry; verify the new tests fail
- [x] 5.3 [sonnet] Wire compose, `.env.example`, realm URIs and shell `remotes.json` per design D8, document running the module in `docs/development.md`, and fix what the full-stack test exposes; verify `scripts/infra.test.sh --app` passes every scenario and leaves no containers

## 6. Screenshots and docs

- [x] 6.1 [sonnet][tester] Extend the screenshot tests for "Customer screens are captured" and the per-screen users of "Screenshots show a signed-in user"; verify they fail
- [x] 6.2 [sonnet] Add the customer fixtures and per-screen fixture users to `capture.mjs` and regenerate; verify the screenshot tests pass and each image shows its fixture user and data
- [x] 6.3 [sonnet] Finish the docs: `docs/security.md` role matrix, `docs/domain.md`, README, screenshots in `docs/modules/customers.md`; verify every command against the full stack

## 7. Integration checks

- [x] 7.1 [orchestrator] Run `./gradlew test --rerun-tasks`, `scripts/test-affected.sh --full` and `scripts/infra.test.sh --app`; verify all pass and nothing is left running
- [x] 7.2 [sonnet] Security review of the whole branch (PII only fake, CSRF on all writes through `apiFetch`, role gates in UI match the service, realm changes); verify every finding is fixed or answered

## Workflow follow-up

- Push `add-customers-credit` and open a PR into `main`. The owner merges.
- After merge, archive with `/openspec-archive-change`.
