# Tasks

Each task is one Conventional Commit on branch `add-skeleton`. The model tag says who does it.

- `[tester]` tasks are written from the specs only, without reading the implementation, and must fail (red) when
  written. Implementers must not edit tester files. If a tester file looks wrong, escalate to the orchestrator.
- Every implementation task gets a Sonnet code review of its diff against the specs before it is committed.
  Findings go back to the same implementer.

## 1. Repository bootstrap

- [x] 1.1 [orchestrator] Add `.gitignore` (Gradle, Node, IDE, `.env`, Playwright output, `.claude/settings.local.json`, `BRIEF.md`, `ORCHESTRATOR_PROMPT.md`), `.editorconfig`, `.sdkmanrc` (`java=25.0.5.1+2-tem`), `.nvmrc` (`26`); verify `nvm use` picks Node 26 and `git status` does not list `BRIEF.md`
- [x] 1.2 [orchestrator] Add `CLAUDE.md` and `.claude/` (rules, agents, settings) per design D11; verify `claude` loads the project memory and lists the five agents
- [x] 1.3 [orchestrator] Commit 1.1-1.2 and `openspec/` to `main` (owner-approved bootstrap), create private repo `sotream/erp-lab` (remote `git@github.com:sotream/erp-lab.git`), push `main`, create branch `add-skeleton`; verify `git ls-remote origin main` returns a hash and `gh repo view sotream/erp-lab --json visibility` says `PRIVATE`

## 2. Affected tests

- [x] 2.1 [sonnet][tester] Write `scripts/test-affected.test.sh` covering every `affected-tests` scenario with a temp git repo and stub `gradlew`/`pnpm` that log their arguments; verify it runs and fails because `scripts/test-affected.sh` does not exist
- [x] 2.2 [sonnet] Implement `scripts/test-affected.sh` per design D6; verify `scripts/test-affected.test.sh` passes
- [x] 2.3 [haiku] Write `docs/development.md` sections "Toolchain" and "Running tests" (usage, base ref, full mode, what triggers what, Testcontainers without reuse, how `scripts/infra.sh stop` and Ryuk clean up); verify every command in it runs as written

## 3. Gradle build

- [x] 3.1 [sonnet] Add Gradle 9.x wrapper, `settings.gradle.kts` (scans `services/*/build.gradle.kts`, foojay resolver), `gradle/libs.versions.toml` (latest Boot 4.x GA + compatible Spring Cloud train), `build-logic` with convention plugin `erp.java-service` (toolchain 25, JUnit Platform, Boot + dependency-management, `spring-boot-starter-test`, `bootJar` named `app.jar`, plain `jar` disabled); verify `./gradlew help --configuration-cache` succeeds
- [x] 3.2 [haiku] Write `docs/adr/0001-java-25-spring-boot-4.md` with the exact versions from the catalog; verify the versions match `gradle/libs.versions.toml`

## 4. Local infrastructure

- [x] 4.1 [sonnet][tester] Write `scripts/infra.test.sh` covering every `local-environment` scenario, isolated per design D4; full-stack scenarios run only with `scripts/infra.test.sh --app` (`COMPOSE_PROJECT_NAME=erp-lab-test`, refuses to run while the dev stack is up, resets its own project at the end); verify it fails because `scripts/infra.sh` does not exist
- [x] 4.2 [sonnet] Add `docker-compose.yml` (Postgres 17, Kafka KRaft, Keycloak start-dev on 8180, healthchecks per D4), `infra/postgres/init/` script (logins, databases, `REVOKE CONNECT ... FROM PUBLIC`), `.env.example`, `scripts/infra.sh up [--app]|stop|reset`, `infra/docker/` Dockerfiles + `nginx-spa.conf` + `.dockerignore` per D4 (empty `app` profile); verify `scripts/infra.test.sh` passes (without `--app`)
- [x] 4.3 [haiku] Add "Local infrastructure" section to `docs/development.md` and `docs/adr/0002-one-postgres-database-per-service.md`; verify the documented commands run as written

## 5. Gateway

- [x] 5.1 [sonnet] Create `services/gateway` module (applies `erp.java-service`, gateway WebFlux starter, actuator; `GatewayApplication`; port 8080); verify `./gradlew :services:gateway:compileTestJava` succeeds and `bootRun` starts
- [x] 5.2 [sonnet][tester] Write gateway integration tests with `WebTestClient` for every `api-gateway` scenario; verify `scripts/test-affected.sh` runs them and they fail on assertions, not compilation
- [x] 5.3 [sonnet] Configure the gateway per design D3 (actuator exposure, `WebExceptionHandler` with problem+json, `CorsWebFilter` from `erp.shell-origin`); verify gateway tests pass via `scripts/test-affected.sh`
- [x] 5.4 [sonnet] Add `gateway` to the compose `app` profile using `spring-service.Dockerfile`; verify `scripts/infra.sh up --app` and `curl localhost:8080/actuator/health` returns `UP`

## 6. Frontend shell

- [x] 6.1 [sonnet] Create the `frontend/` pnpm workspace (`pnpm-workspace.yaml`, root `package.json` with `packageManager` and scripts `dev`, `test`, `test:e2e`, `screenshots`, `lint`, `format`, `typecheck`; `eslint.config.mjs`, `.prettierrc.json`, `.prettierignore`, `tsconfig.base.json` per design D5, taken from mfe-lab); verify `pnpm -C frontend install` succeeds and `pnpm -C frontend lint` passes on the empty workspace
- [x] 6.2 [sonnet] Scaffold `frontend/shell` (React 19, TypeScript, Rspack, `@module-federation/enhanced` pinned exactly, dev server on 3000 with `historyApiFallback`, Vitest `test`, Playwright `test:e2e`, empty `App`, stubbed `src/manifest.ts` and `src/remotes.ts` with the D5 signatures); verify `pnpm -C frontend --filter shell build` succeeds and `pnpm -C frontend dev` serves `http://localhost:3000`
- [x] 6.3 [sonnet][tester] Write Vitest component tests and Playwright e2e tests (fixture manifest via route interception of `/remotes.json`) for every `frontend-shell` scenario; verify `pnpm -C frontend --filter shell test` and `test:e2e` run and fail
- [x] 6.4 [sonnet] Implement manifest loading per design D5 (fetch, validation, dedupe, `url` to `entry`, `registerRemotes`, empty state); verify the manifest tests pass
- [x] 6.5 [sonnet] Implement layout, routing and fallbacks per design D5 (header link, nav, routes from manifest, lazy wrapper treating null as error, error boundary + Suspense, not-found page); verify all shell unit and e2e tests pass and `pnpm -C frontend lint` and `typecheck` are clean
- [x] 6.7 [sonnet] Add `shell` to the compose `app` profile using `frontend-app.Dockerfile` with `remotes.json` bind-mounted; verify `scripts/infra.test.sh --app` passes
- [x] 6.8 [sonnet] Add the minimal shell stylesheet per design D5 (header bar, side nav, content, `--erp-*` custom properties) and regenerate `docs/screenshots/shell-home.png`; verify shell unit + e2e tests, lint, typecheck pass and the screenshot shows the styled layout
- [x] 6.9 [orchestrator] Restyle the shell as glass with Hallmark (theme Dusk, app scope: ledger ground, smoked-glass panes, self-hosted fonts) and regenerate `docs/screenshots/shell-home.png`; verify sloplint 0 FAIL, finish review resolved, shell unit + e2e, lint, typecheck pass
- [x] 6.6 [haiku] Write `docs/adr/0003-runtime-remote-manifest.md` and the "Frontend" section of `docs/development.md` (how to add a remote to `remotes.json`); verify the documented commands run as written

## 7. Screenshots

- [x] 7.1 [sonnet][tester] Write tests for the screenshot command covering every `ui-screenshots` scenario (`pngjs` + `pixelmatch` for the two-run comparison, `SCREENSHOT_BASE_URL` for the failure case, under the package's `test:e2e`); verify they fail
- [x] 7.2 [sonnet] Implement `frontend/screenshots` per design D8 and commit the generated `docs/screenshots/shell-home.png`; verify the 7.1 tests pass and the PNG shows the shell home

## 8. CI

- [x] 8.1 [sonnet] Add `.github/workflows/ci.yml` per design D7 (`workflow_dispatch` only, input `mode`, Playwright install only in `full`); verify `actionlint` passes (`npx -y actionlint` if not installed) and the `on:` block contains only `workflow_dispatch`
- [x] 8.2 [haiku] Add a "CI" section to `docs/development.md` (`gh workflow run ci.yml -f mode=affected --ref <branch>`, and the note that the workflow becomes dispatchable once it is on `main`); verify the syntax with `gh workflow run --help`

## 9. Project docs

- [x] 9.1 [haiku] Write `docs/domain.md`: English version of the domain part of `BRIEF.md` (modules, scenarios, out of scope); verify every module and scenario from the brief is present
- [x] 9.2 [sonnet] Write `docs/architecture.md` (Mermaid container diagram and request flow shell → gateway → services, Kafka between services, database per service) and `docs/images/architecture.svg`; verify the Mermaid renders (`npx -y @mermaid-js/mermaid-cli` on the file) and the SVG opens
- [x] 9.3 [sonnet] Write `README.md` (what and why, architecture SVG, screenshot, run in 3 commands, links to `docs/`); verify the 3 commands bring up infra, gateway health UP and the shell on `http://localhost:3000` from a clean clone

## 10. Integration checks

- [x] 10.1 [orchestrator] Run `scripts/test-affected.sh --full` and `scripts/infra.test.sh --app` (dev stack stopped); verify all pass
- [x] 10.2 [sonnet] Code review of the full branch diff against all six specs; verify every finding is fixed or answered

## Workflow follow-up

- Push `add-skeleton` and open a PR into `main`. The owner merges.
- After merge, with the owner's OK, trigger CI once on `main` in `full` mode.
- Archive the change with `/openspec-archive-change`.
