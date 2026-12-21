# Tasks

Each task is one Conventional Commit on branch `add-fleet`. `[tester]` tasks are written from the specs only and
must fail (red) when written; implementers never edit them and escalate if one looks wrong. Every implementation task
gets a `code-reviewer` pass on its diff before it is committed. Tests run only through `scripts/test-affected.sh`.

## 1. Tooling for nested packages

- [x] 1.1 [sonnet][tester] Extend `scripts/test-affected.test.sh` with the `affected-tests` scenarios "Change in a nested remote" and "Change in a shared package"; verify the two new scenarios fail and every existing scenario still passes
- [x] 1.2 [sonnet] Map changed `frontend/...` paths to the nearest package directory in `scripts/test-affected.sh` per design D11; verify `scripts/test-affected.test.sh` passes all scenarios and shellcheck is clean

## 2. Fleet service

- [x] 2.1 [sonnet] Create `services/fleet-service` per design D1 (build file, `FleetServiceApplication`, `application.yml` with datasource env and actuator health, Flyway `V1__vehicle.sql` per D2, Testcontainers test dependencies with catalog aliases); verify `./gradlew :services:fleet-service:compileTestJava` succeeds and `bootRun` starts against `scripts/infra.sh up` and migrates
- [x] 2.2 [sonnet][tester] Write integration tests for every `fleet-vehicles` scenario per design D5 (Postgres Testcontainer via `@ServiceConnection`, fixed `Clock`, concurrent duplicate and stale-write cases); verify they run via `scripts/test-affected.sh` and fail on assertions
- [x] 2.3 [sonnet] Implement registration, validation and lookup per design D2 to D4 (entity, repository, `VehicleStatus`, DTOs, controller, problem-detail advice); verify the registration, validation, duplicate and lookup tests pass
- [x] 2.4 [sonnet] Implement listing, status changes, mileage and stale-write checks per design D3 and D4; verify all fleet-service tests pass via `scripts/test-affected.sh`

## 3. Gateway route

- [x] 3.1 [sonnet][tester] Write gateway tests for the `api-gateway` scenarios "Request forwarded", "Fleet service down" and "Other paths unaffected" with a JDK `HttpServer` stub per design D6; verify they fail
- [x] 3.2 [sonnet] Add the `fleet` route and the 503 mapping for connect errors per design D6; verify all gateway tests pass via `scripts/test-affected.sh`

## 4. Shared tokens and same-origin API

- [x] 4.1 [sonnet] Move `tokens.css`, `base.css`, the font imports and the `@fontsource` dependencies into `frontend/packages/tokens` (`@erp/tokens`) per design D8 and import them from the shell; verify shell unit and e2e tests pass, `pnpm -C frontend lint` and `typecheck` pass, and `pnpm -C frontend screenshots` produces an unchanged `shell-home.png` (pixelmatch 0)
- [x] 4.2 [sonnet] Proxy `/api` to the gateway in the shell dev server and make `nginx-spa.conf` a template with the `/api/` proxy per design D7; verify `curl localhost:3000/api/unknown/x` returns the gateway's 404 problem+json with the dev server and gateway running, and the shell e2e still passes

## 5. Fleet remote

- [x] 5.1 [sonnet] Scaffold `frontend/remotes/fleet` per design D9 (MF remote exposing `./App` with empty relative routes, shared singletons, Vitest, `fleet.css` with the Hallmark stamp); verify `pnpm -C frontend --filter fleet build` emits `mf-manifest.json` and lint and typecheck pass
- [x] 5.2 [sonnet] Add the Fleet dev server (3001, CORS header, `/api` proxy, history fallback), the standalone bootstrap and the Playwright config with both web servers per design D9; verify the standalone dev server serves `/fleet` and the shell loads the remote at `/fleet` with a local manifest entry
- [x] 5.3 [sonnet][tester] Write Vitest component tests (fetch mocked) for every `fleet-ui` scenario on the list, form and detail, and Playwright e2e tests that open Fleet through the shell (`/fleet`, `/fleet/new`, `/fleet/<id>` loaded directly) with `/api/fleet/**` intercepted; verify unit tests fail via `scripts/test-affected.sh` and e2e fail via `pnpm -C frontend --filter fleet test:e2e`
- [x] 5.4 [sonnet] Implement `api.ts`, `vehicle-rules.ts` and the vehicle list with filter in the URL, paging and its four states; verify the list tests pass
- [x] 5.5 [sonnet] Implement the register form (client rules, server field errors, duplicate VIN, no double submit, redirect on success); verify the form tests pass
- [x] 5.6 [sonnet] Implement the vehicle detail (allowed moves only, sell confirmation `<dialog>`, mileage reading, stale-version reload, not found); verify Fleet unit tests pass via `scripts/test-affected.sh`, e2e pass via `pnpm -C frontend --filter fleet test:e2e`, and `sloplint --scope app` on `fleet.css` reports 0 FAIL
- [x] 5.7 [haiku] Add the Fleet entry to `frontend/shell/public/remotes.json` per design D9; verify `pnpm -C frontend dev` plus the Fleet dev server show the Fleet link and open the list

## 6. Full stack

- [x] 6.1 [sonnet][tester] Extend `scripts/infra.test.sh --app` with the `local-environment` scenarios "Fleet through the shell" and "Fleet data survives a restart" and the `local-environment` scenario "Remote assets load cross-origin" and the `frontend-shell` scenario "API through the shell origin"; verify the new scenarios fail and every existing scenario still passes
- [x] 6.2 [sonnet] Add `fleet-service` and `fleet-mfe` to the compose `app` profile, `APP_DIR` to `frontend-app.Dockerfile`, and the gateway and shell env wiring per design D10; verify `scripts/infra.test.sh --app` passes all scenarios and leaves no containers

## 7. Screenshots and docs

- [x] 7.1 [sonnet][tester] Extend the screenshot tests for the `ui-screenshots` scenario "Fleet screenshots" (both files written, 1440x900, deterministic across two runs, no backend running); verify they fail
- [x] 7.2 [sonnet] Add the Fleet screens and fixtures to `frontend/screenshots` per design D12 and commit `fleet-list.png` and `fleet-detail.png`; verify the screenshot tests pass and both images show the fixture vehicles
- [x] 7.3 [sonnet] Write `docs/modules/fleet.md` and `docs/adr/0004-same-origin-api-proxy.md` per design D13; verify every command and API example in them runs against the full stack
- [x] 7.4 [sonnet] Update `README.md` status and screenshots, `docs/architecture.md` (fleet built) and the `docs/development.md` port table and "Add a service" recipe with anything fleet taught; verify every changed command runs as written

## 8. Integration checks

- [x] 8.1 [orchestrator] Run `scripts/test-affected.sh --full` and `scripts/infra.test.sh --app`; verify all pass and nothing is left running
- [x] 8.2 [sonnet] Code review of the full branch against all add-fleet specs and design; verify every finding is fixed or answered

## Workflow follow-up

- Push `add-fleet` and open a PR into `main`. The owner merges.
- When the GitHub billing issue is fixed, run CI once in `full` mode.
- After merge, archive the change with `/openspec-archive-change`.
