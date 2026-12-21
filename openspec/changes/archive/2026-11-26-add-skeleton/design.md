# Design

## Context

The repo holds only `BRIEF.md`, `ORCHESTRATOR_PROMPT.md` and an empty `openspec/`. There are no commits and no
remote. The owner chose Java 25 (latest LTS) and Spring Boot 4.x. Developer machine: macOS, Java 25 via SDKMAN,
Docker running, Node 20 via nvm, pnpm installed. See proposal.md for scope.

## Goals / Non-Goals

**Goals:**
- Every later change adds a service or remote by copying an existing pattern, not by touching build plumbing.
- `scripts/test-affected.sh` is the only way anyone runs tests during development.
- The skeleton is the smallest thing that satisfies the specs.

**Non-Goals:**
- No domain services, no Kafka topics, no outbox library, no shared event-contracts package. Each lands with the
  first change that needs it (fleet or contracts).
- No Keycloak realm, roles or token checks (that is `add-auth`).
- No production deployment, no image registry. Dockerfiles serve local full-stack runs only.
- No observability beyond the default actuator health (that is `add-observability-hardening`).

## Decisions

### D1. Versions
- Java 25 via Gradle toolchain plus the foojay resolver, so Gradle can fetch the JDK if the local default differs.
  `.sdkmanrc` pins `java=25.0.5.1+2-tem` for `sdk env`.
- Spring Boot: the latest 4.x GA at implementation time. Spring Cloud: the release train that start.spring.io lists
  as compatible with that Boot version. The implementer records both exact versions in `gradle/libs.versions.toml`
  and in ADR-0001.
- Gradle: latest 9.x wrapper (9.1+ is needed to run on Java 25).
- Node: 26, the latest LTS (since October 2026), pinned in `.nvmrc` as `26`. `nvm install` / `nvm use` read it.
- pnpm: the version installed on the machine, pinned through `packageManager` in the root `package.json`.
- Alternative: stay on Java 21 and Boot 3.5. Rejected by the owner. Boot 4 is the current line and the point of the
  project is to learn it.

### D2. Gradle layout
- Root `settings.gradle.kts` includes every `services/<name>` that has a `build.gradle.kts` (a directory scan, since
  `include` has no wildcard). Kotlin DSL and a version catalog (`gradle/libs.versions.toml`).
- Shared conventions live in a `build-logic` included build with one convention plugin, `erp.java-service`. It sets
  the toolchain and JUnit Platform, applies the Spring Boot and dependency-management plugins, and adds
  `spring-boot-starter-test` to `testImplementation`, so red tests fail on behavior and not on compilation. It sets
  `bootJar` `archiveFileName = "app.jar"` and disables the plain `jar` task, so the Dockerfile has one fixed jar path. One plugin, not a
  hierarchy. A second one is added only when a non-service module (for example, event contracts) appears.
- Alternative: `allprojects {}` in the root script. Rejected: it hides configuration and breaks configuration cache.

### D3. Gateway
- Spring Cloud Gateway, WebFlux server variant (`spring-cloud-starter-gateway-server-webflux`). Port 8080.
- No routes in the skeleton. Each service change adds its route as `/api/<module>/**` in `application.yml`.
- Unknown routes: `spring.webflux.problemdetails.enabled` does not cover them, because an unmatched path fails in
  `DispatcherHandler`, outside controller advice. A small `WebExceptionHandler` (`@Order(-2)`, before Boot's default)
  renders every error as `ProblemDetail` with `application/problem+json`. It never includes a stack trace. Task 5.3
  starts by confirming this with the red test.
- Actuator exposure: `health` only.
- CORS: a `CorsWebFilter` bean with the allowed origin from the `erp.shell-origin` property (default
  `http://localhost:3000`). Not `spring.cloud.gateway.globalcors`: that applies only to matched routes, so with zero
  routes a preflight would get a bare 404.
- Tests: `@SpringBootTest(webEnvironment = RANDOM_PORT)` with `WebTestClient`. No containers needed.
- Alternative: the servlet (MVC) gateway variant. Rejected: the reactive variant is the gateway's original and most
  documented mode, and it keeps blocking code out of the edge.

### D4. Local infrastructure (`docker-compose.yml` at the repo root)
- `postgres:17`, one instance. An init script in `infra/postgres/init/` creates logins and databases `fleet`,
  `customer`, `contract`, `billing`. It revokes `CONNECT` from `PUBLIC` on each database so only the owner login can
  connect. Named volume `pgdata`.
  - Alternative: one container per service. Rejected: four Postgres containers cost RAM for no extra learning. The
    database-per-service boundary is the same. Recorded as ADR-0002.
- Host ports are `${POSTGRES_PORT:-5432}` style substitutions in compose; `.env.example` lists them with defaults.
  Kafka's advertised `EXTERNAL` listener uses `localhost:${KAFKA_PORT}`, so clients outside Docker connect on the
  configured port. Services inside compose use container names and internal ports.
- `apache/kafka` image in KRaft mode, single broker. No ZooKeeper.
- `quay.io/keycloak/keycloak` in `start-dev` mode on `localhost:8180`, admin from env vars. No realm yet.
  `KC_HEALTH_ENABLED=true`. The image has no curl, so the healthcheck is a bash `/dev/tcp` probe of
  `/health/ready` on management port 9000.
- Every service has a healthcheck. `scripts/infra.sh up|stop|reset` wraps `docker compose up -d --wait`,
  `docker compose down --remove-orphans` and `docker compose down -v --remove-orphans`. `stop` removes the
  containers (Compose's equivalent of `--rm`), so nothing is left running or lying around. Only the volumes hold
  state between runs.
- `scripts/infra.test.sh` runs under `COMPOSE_PROJECT_NAME=erp-lab-test`, so it has its own volumes. It refuses to
  start while the dev stack (`erp-lab`) is up, because the ports are fixed. It resets its own project at the end.
  It is slow, so `test-affected` only prints a reminder for it, and task 10.1 runs it.
- Dockerfiles in `infra/docker/`, shared by all apps of a kind, selected by build arg:
  - `spring-service.Dockerfile` (`ARG SERVICE`): build stage on `eclipse-temurin:25-jdk` runs
    `./gradlew :services:${SERVICE}:bootJar` (Gradle cache mount), copies `build/libs/app.jar`, extracts the layers; runtime `eclipse-temurin:25-jre`, non-root
    user. Build context is the repo root, with a `.dockerignore` for `node_modules`, `build/`, `.git`.
  - `frontend-app.Dockerfile` (`ARG APP`): build stage `node:26-alpine` + pnpm installed with `npm i -g pnpm@<pinned>` (Node 25+ no longer bundles
    corepack), `pnpm --filter ${APP} build`;
    runtime `nginxinc/nginx-unprivileged:alpine` (non-root, listens on 8080) with `infra/docker/nginx-spa.conf` (SPA fallback to `index.html`, `remotes.json` served
    with `Cache-Control: no-cache`).
  - Compose profile `app` adds `gateway` and `shell` services. The shell container bind-mounts
    `frontend/shell/public/remotes.json` so it can change without a rebuild. `scripts/infra.sh up --app` enables the
    profile. Each app is wired into the profile by the task that creates it (5.4, 6.7).
- Dev credentials sit in a committed `.env.example`. `infra.sh` copies it to `.env` if `.env` is missing. They are
  local-only throwaway passwords.

### D5. Frontend workspace
- `frontend/` is the pnpm workspace root (`pnpm-workspace.yaml` lists `shell` and `remotes/*`).
- Shell: React 19, TypeScript, Rspack, `@module-federation/enhanced` (Module Federation 2). Dev server on port 3000.
- Runtime manifest: `frontend/shell/public/remotes.json`, served as a static file. At startup the shell fetches it,
  validates the entries (rules in the spec), maps `url` (the remote's `mf-manifest.json` URL) to MF's `entry`, calls `registerRemotes([{name, entry}])`
  from the MF runtime, and builds routes and nav from it. This is
  what makes each remote deployable on its own: deploying a remote means publishing its `mf-manifest.json` and
  updating the URL in `remotes.json`.
- Each remote route renders inside an error boundary plus `Suspense`. `loadRemote` can reject or resolve to `null`.
  The lazy wrapper turns both into a thrown error. A load failure or render error shows
  "Module unavailable: <label>".
- Dev server uses `historyApiFallback: true`, so a direct load of `/fleet` serves the shell.
- Module contract (fixed so the tester can write tests before the code exists): `src/App.tsx` default-exports `App`;
  `src/manifest.ts` exports `loadManifest(url?: string): Promise<RemoteEntry[]>` and type
  `RemoteEntry = {name, url, route, label}`; `src/remotes.ts` exports `registerManifestRemotes(entries)` and
  `loadRemoteComponent(entry)`. Task 6.2 stubs these files with the signatures.
- Routing: `react-router` with the data router.
- Styling (owner decision): the Hallmark Dusk theme, restyled as glass. Smoked-glass panes (header, module
  sidebar, content cards) with a lit top edge over a dark slate ground ruled like a ledger, one periwinkle signal
  (brand, current module, focus) and apricot for an open item (a module that failed to load). Wix Madefor Display
  and Text, self-hosted through `@fontsource` so screenshots stay deterministic and nothing loads from a CDN.
  Tokens live in `frontend/shell/src/tokens.css` (`--color-*`, `--space-*`, `--glass*`), which remotes can reuse.
  No UI library; a shared UI package can come with the first remote.
- Lint and format, taken from mfe-lab (same stack), configured once at `frontend/`:
  - `eslint.config.mjs`: one root flat config with `@eslint/js` recommended, `typescript-eslint` recommended,
    `no-explicit-any` and `no-unused-vars` (`^_` ignored) as errors, `sonarjs/cognitive-complexity` 10,
    `react-hooks` and `jsx-a11y` for browser code, node globals for configs, scripts and e2e, and
    `eslint-config-prettier` last.
  - `.prettierrc.json`: `{ "singleQuote": true, "trailingComma": "all", "printWidth": 100 }` plus `.prettierignore`.
  - `tsconfig.base.json`: mfe-lab's base (ES2023, Bundler resolution, `strict`, `noUncheckedIndexedAccess`,
    `verbatimModuleSyntax`, `noImplicitOverride`). Packages extend it.
  - Root scripts: `lint` (`eslint . && prettier --check .`), `format`, `typecheck` (`pnpm -r --if-present typecheck`).
  - Java gets no linter in the skeleton. Neither reference project has one. Add Spotless later if wanted.
- Shared singletons via MF `shared`: `react`, `react-dom`, `react-router`.
- Tests: the package `test` script runs Vitest + Testing Library only. A separate `test:e2e` script runs
  Playwright. The manifest-without-rebuild and unreachable-remote scenarios are e2e tests that inject a fixture
  manifest with Playwright route interception of `/remotes.json`.
- Alternative: hard-code remotes in `rspack.config` (`remotes: {...}`). Rejected: every remote URL change would need
  a shell rebuild, which breaks independent deployment.

### D6. Affected tests (`scripts/test-affected.sh`)
- Bash. Usage: `scripts/test-affected.sh [--full] [base-ref]`.
- Changed files: `git diff --name-only $(git merge-base <base> HEAD)` plus `git diff --name-only HEAD` plus
  `git ls-files --others --exclude-standard`.
- Backend: map each changed path under `services/<name>/` to `:services:<name>` and run
  `./gradlew :services:<name>:buildDependents`. This Gradle built-in task runs the project's `build`, including
  tests, and the build of every project that depends on it. No graph code of our own. Paths in `build-logic/`,
  `gradle/`, `settings.gradle.kts`, `build.gradle.kts` and `gradlew*` trigger `./gradlew test`.
- Frontend: the script maps changed paths `frontend/<pkg>/...` to packages itself (so untracked files count) and runs
  `pnpm -C frontend --filter "...{./<pkg>}" test` per package, `...` adding dependents (Vitest only; e2e runs in
  `--full`). pnpm's own changed-since filter, with `...` adding
  dependents. Root workspace files trigger `pnpm -C frontend -r test`.
- Unknown paths under `services/` are skipped: the script keeps only `services/<name>` dirs that still have a
  `build.gradle.kts`.
- `scripts/test-affected*` triggers `scripts/test-affected.test.sh`. `docker-compose.yml`, `infra/` and
  `scripts/infra*` print a reminder to run `scripts/infra.test.sh`.
- Backend and frontend both run even if the first fails. The exit code is non-zero if any part failed.
- `--full`: `./gradlew test`, `pnpm -C frontend -r test`, `pnpm -C frontend test:e2e` (root script, `--workspace-concurrency=1`: every e2e suite binds port 3000),
  `scripts/test-affected.test.sh`.
- Testcontainers without reuse (owner decision: everything cleans up after itself). Ryuk removes the containers
  when the test JVM exits, including after a failure or crash. Cost: a few seconds per run for container start.
  This overrides the reuse note in the orchestrator prompt. Nothing in the skeleton uses containers yet.
- Self-check: `scripts/test-affected.test.sh` builds a temp git repo with fake `gradlew` and `pnpm` stubs that log
  their arguments. It asserts the selection for each spec scenario. For "dependents" the assertion is that
  `:x:buildDependents` was invoked. The dependency walk itself is Gradle's. Plain bash with `set -e` and `diff`, no
  framework.

### D7. CI (`.github/workflows/ci.yml`)
- `on: workflow_dispatch` only, input `mode` (`affected` | `full`, default `affected`).
- One job on `ubuntu-latest`: checkout with `fetch-depth: 0`, setup Java 25 (Temurin) + Gradle cache, setup Node
  from `.nvmrc` + pnpm, `pnpm install --frozen-lockfile`, `pnpm -C frontend lint` and `pnpm -C frontend typecheck` (cheap, so both modes),
  then `scripts/test-affected.sh` or
  `scripts/test-affected.sh --full`. Playwright browsers are installed only in `full` mode, the only mode that runs
  e2e.
- On `main`, `origin/main` equals `HEAD`, so `affected` selects nothing. A run on `main` uses `full`.
- A `workflow_dispatch` workflow can be dispatched only once its file is on the default branch. The first manual run
  happens after the skeleton PR is merged.
- Enabling PR triggers is a later one-line change, made when the owner says the project goes public.

### D8. Screenshots
- `frontend/screenshots/` package with a Playwright script (`pnpm -C frontend screenshots`). It uses Playwright's
  `webServer` to start the shell dev server with a fixture manifest, then visits each screen in a list
  (`name`, `path`, `readySelector`).
- `SCREENSHOT_BASE_URL`, when set, skips `webServer` and targets that URL (used by the failure test).
- Tests compare two runs with `pngjs` + `pixelmatch` (threshold 0). They live in `frontend/screenshots` under its `test:e2e` script, so
  they run in `--full` and not in the affected `test` run.
- Determinism: viewport 1440x900, `colorScheme: 'light'`, `reducedMotion: 'reduce'`, Playwright's
  `animations: 'disabled'` in `screenshot()`. Seed data comes from fixtures until services exist.
- Each screen is written to a temp file and renamed over `docs/screenshots/<name>.png` only on success.

### D9. Docs
- `README.md`: what and why, one architecture diagram (hand-made SVG in `docs/images/architecture.svg`), screenshot,
  "run in 3 commands" (`scripts/infra.sh up`, `./gradlew :services:gateway:bootRun`, `pnpm -C frontend dev`).
- `docs/domain.md` (from BRIEF, in English), `docs/architecture.md` (Mermaid: containers and request flow),
  `docs/development.md` (toolchain, test-affected, infra, screenshots).
- ADRs in `docs/adr/` using a short Nygard template: 0001 stack versions (Java 25, Boot 4), 0002 one Postgres with a
  database per service, 0003 runtime remote manifest.

### D10. Repository and branches
- Create the private repo `sotream/erp-lab` with `gh repo create --private`. Remote URL
  `git@github.com:sotream/erp-lab.git`.
- `main` has no commits yet, so a PR needs a base. The owner approved a bootstrap commit straight to `main` with
  repo config only: root dotfiles, `CLAUDE.md`, `.claude/`, `openspec/`. `BRIEF.md` and `ORCHESTRATOR_PROMPT.md`
  stay local and are listed in `.gitignore`. All skeleton
  code goes on branch `add-skeleton`, one commit per task, then a PR into `main`. The owner merges.

### D11. Claude Code project config
- `CLAUDE.md` (root): what the project is, layout, the one way to run tests, commit and docs rules, the OpenSpec
  loop. Short. It must stand alone, since the brief and orchestrator prompt are not in the repo.
- `.claude/rules/*.md`, scoped with `paths:` frontmatter so each loads only when relevant: `backend.md`
  (`services/**`), `frontend.md` (`frontend/**`), `infra.md` (`docker-compose.yml`, `infra/**`, `scripts/**`),
  `docs.md` (`docs/**`, `README.md`), `openspec.md` (`openspec/**`).
- `.claude/agents/`: one file per process role with its model: `spec-reviewer` (sonnet, read-only), `tester`
  (sonnet), `implementer` (sonnet), `implementer-simple` (haiku), `code-reviewer` (sonnet, read-only). The
  orchestrator dispatches them by name, so the model choice lives in one place.
- `.claude/settings.json`: allow the routine commands (`./gradlew`, `pnpm`, `scripts/*.sh`, `docker compose`,
  `openspec`, read-only git), deny reading `.env`. Personal overrides go in the git-ignored `settings.local.json`.

## Risks / Trade-offs

- [Boot 4 / Spring Cloud train mismatch or thin docs] → Pin versions from start.spring.io's compatibility table.
  Record them in ADR-0001. If a library lags, note the workaround in the ADR.
- [Node 26 not installed locally] → Owner runs `nvm install` (reads `.nvmrc`) before the frontend tasks. The
  orchestrator checks `node -v` first.
- [`buildDependents` runs the full `build`, not only `test`] → Acceptable: build adds compile and jar steps that are
  cheap for small services. Switch to a computed `:x:test` list if it gets slow.
- [MF runtime `registerRemotes` API changes between minor versions] → Pin `@module-federation/enhanced` exactly.
  The shell isolates the call in one module.
- [Keycloak start is slow (30-60 s)] → `--wait` with a generous healthcheck `start_period`.
- [Pushing a planning-only commit straight to `main`] → One-time bootstrap because `main` has no commits. After it,
  all work goes through PRs.
