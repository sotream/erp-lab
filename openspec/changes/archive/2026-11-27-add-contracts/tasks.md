# Tasks

Each task is one Conventional Commit on branch `add-contracts`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written; implementers never edit them.
Every implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use` and Java 25 first, never
read `.env`, never `reset` the dev project, and stop every server they start. Only one agent at a time uses ports
3000-3003 or Docker for the full stack. Frontend tasks run the whole `pnpm -C frontend lint`.

## 1. Contract service: calculator

- [x] 1.1 [sonnet] Scaffold `services/contract-service` per design D1 and D4 (build, application class with `Clock`, `application.yml` with commented env and the annual rate, empty Flyway dir, `SecurityConfig`, logging rules, catch-all handler); verify `./gradlew :services:contract-service:compileJava :services:contract-service:bootJar`
- [x] 1.2 [sonnet][tester] Write test helpers and `QuoteApiTests` (and a zero-rate test class) for every `lease-calculator` scenario through `POST /api/quotes`, under a fixed `Clock` at 2026-12-15; verify they fail
- [x] 1.3 [sonnet] Implement the calculator, the rate properties and `POST /api/quotes` per design D1 and D2; save the worked-example answer as `frontend/fixtures/quote-worked-example.json`; write `docs/modules/contracts.md` (calculator, formula, worked example) and `docs/adr/0006-lease-pricing.md`; verify via `scripts/test-affected.sh`

## 2. Contract service: contracts

- [x] 2.1 [sonnet][tester] Write `ContractApiTests` for every `contracts` scenario with a JDK `HttpServer` customer-service stub; verify they fail
- [x] 2.2 [sonnet] Implement preparing per design D1 and D3 (Flyway V1, entity, customer-service client with token forwarding and timeouts, prepare with the fixed check order); verify the prepare tests via `./gradlew :services:contract-service:test --tests '*ContractApiTests*'` (cancel and find tests stay red until 2.3)
- [x] 2.3 [sonnet] Implement cancel and find per design D3; add the API and permissions to `docs/modules/contracts.md`, the Contracts rows to `docs/security.md` and a contract section to `docs/domain.md`; verify via `scripts/test-affected.sh`
- [x] 2.4 [sonnet] Security review of `contract-service` (role rules, token forwarding, no names or amounts in errors or logs, numeric limits); verify every finding is fixed or answered

## 3. Gateway

- [x] 3.1 [sonnet][tester] Write `ContractRouteTest` for the `api-gateway` scenarios; verify it fails
- [x] 3.2 [haiku] Add the `contracts` route per design D5 and its row in `docs/modules/contracts.md`; verify gateway tests via `scripts/test-affected.sh`

## 4. Contracts remote

- [x] 4.1 [haiku] Scaffold `frontend/remotes/contracts` per design D6 (copy of the customers scaffold on 3003); verify it builds, serves standalone and lint passes
- [x] 4.2 [sonnet][tester] Write Vitest and Playwright tests for the `contracts-ui` requirements "Calculator" and "Contract list and detail"; verify they fail
- [x] 4.3 [sonnet] Implement the calculator, list and detail screens; verify unit, e2e, lint, typecheck and sloplint `--scope app` 0 FAIL
- [x] 4.4 [sonnet][tester] Write Vitest and Playwright tests for "Prepare a contract" and the `customers-ui` "Prepare contract from an approved application"; verify they fail
- [x] 4.5 [sonnet] Implement the prepare page and the customers link; add the screens to `docs/modules/contracts.md`; verify unit, e2e, lint, typecheck and sloplint 0 FAIL

## 5. Full stack

- [x] 5.1 [sonnet][tester] Run `scripts/infra.test.sh --app` once as a baseline, then in `scripts/infra.test.sh`: port defaults and `default_ports` for 8083/3003, `realm_after_reset` for the 3003 URIs, `--app` scenarios for the contract route through the shell and contract data surviving a restart; verify only new and rewritten scenarios fail
- [x] 5.2 [sonnet][tester] Extend `frontend/stack-e2e` with the contract flow (approved application to draft to cancelled) and "Contracts" visibility per role, and the shell e2e with the contracts manifest entry; verify the new tests fail
- [x] 5.3 [sonnet] Wire compose, `.env.example`, realm URIs and shell `remotes.json` per design D7 and document it in `docs/development.md`; verify `scripts/infra.test.sh --app` exits 0 and `docker ps` shows no `erp-lab-test` containers (fix wiring until it does; a wrong test goes back to the tester)

## 6. Screenshots and docs

- [x] 6.1 [sonnet][tester] Extend the screenshot tests for "Contract screens are captured"; verify they fail
- [x] 6.2 [sonnet] Build the contract stubs from `frontend/fixtures/quote-worked-example.json` and add the two shots to `capture.mjs`; regenerate; verify the screenshot tests pass and each image shows its user and correct numbers
- [x] 6.3 [sonnet] Finish the docs: README and the screenshots in `docs/modules/contracts.md`; verify every command against the full stack

## 7. Integration checks

- [x] 7.1 [orchestrator] Run `./gradlew test --rerun-tasks`, `scripts/test-affected.sh --full`, `pnpm -C frontend lint` and `scripts/infra.test.sh --app`; verify all pass and nothing is left running
- [x] 7.2 [sonnet] Security review of the whole branch; verify every finding is fixed or answered

## Workflow follow-up

- Push `add-contracts` and open a PR into `main`. The owner merges.
- After merge, archive with `/openspec-archive-change`. Then propose `add-contract-signing-saga`.
