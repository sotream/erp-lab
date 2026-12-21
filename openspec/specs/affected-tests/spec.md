# affected-tests Specification

## Purpose
Gives developers, agents and CI one command that runs only the tests a change can affect, so feedback stays fast
as the monorepo grows.

## Requirements

### Requirement: Affected set is computed against a base
`scripts/test-affected.sh [--full] [base-ref]` SHALL compare the working tree (committed, staged, unstaged and untracked files) against a base ref.
The base SHALL default to `origin/main`, fall back to `main` when `origin/main` does not exist, and be overridable
by an argument.

#### Scenario: Default base
- **WHEN** `origin/main` exists and the command runs without arguments
- **THEN** changed files are computed against the merge base with `origin/main`

#### Scenario: Explicit base
- **WHEN** the command runs with base `HEAD~1`
- **THEN** changed files are computed against `HEAD~1`

#### Scenario: Unknown base
- **WHEN** the base ref does not exist
- **THEN** the command exits non-zero with a message naming the missing ref and runs no tests

#### Scenario: No common history with the base
- **WHEN** the base exists but has no merge base with `HEAD` (for example a shallow clone)
- **THEN** the command exits non-zero with a message that says so and suggests a full fetch, and runs no tests

### Requirement: Backend selection follows the Gradle project graph
For changed files under a Gradle project, the command SHALL run that project's tests and the tests of every project
that depends on it. Changes to shared build files (`build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`,
`gradle/`, `build-logic/`, `gradlew*`) SHALL run all backend tests. Paths under `services/` that are not inside an
existing Gradle project (a top-level file, a deleted project) SHALL be ignored.

#### Scenario: Change in one service
- **WHEN** only a file under `services/gateway/` changed
- **THEN** the gateway tests run and no other backend project's tests run

#### Scenario: Change in a shared library
- **WHEN** a file changed in a project that another project depends on
- **THEN** tests run for that project and for each dependent project

#### Scenario: File moved between services
- **WHEN** a file was moved from `services/gateway/` to `services/lib/`
- **THEN** tests run for both projects

#### Scenario: Path under services that is not a project
- **WHEN** only `services/README.md` changed, or a service directory was deleted
- **THEN** no backend tests run and the command does not fail because of that path

#### Scenario: Shared build file changed
- **WHEN** `gradle/libs.versions.toml` changed
- **THEN** all backend tests run

### Requirement: Frontend selection follows the pnpm workspace graph
For changed files under a pnpm workspace package, the command SHALL run that package's tests and the tests of every
package that depends on it. The selected frontend tests are the unit and component tests (`test` script); browser
e2e tests run only in full mode. Changes to the workspace root files (`pnpm-workspace.yaml`, root `package.json`,
lockfile) SHALL run all frontend tests.

#### Scenario: Change in the shell
- **WHEN** only a file under `frontend/shell/` changed
- **THEN** the shell tests run and no other package's tests run

#### Scenario: New untracked file in a package
- **WHEN** the only change is a new, untracked file under `frontend/shell/`
- **THEN** the shell tests run

#### Scenario: Lockfile changed
- **WHEN** `frontend/pnpm-lock.yaml` changed
- **THEN** all frontend tests run

### Requirement: Tooling changes run the tooling self-check
A change to `scripts/test-affected*` SHALL run `scripts/test-affected.test.sh`. A change to `docker-compose.yml`,
`infra/` or `scripts/infra*` SHALL NOT start containers; it SHALL print a reminder to run `scripts/infra.test.sh`.

#### Scenario: Script changed
- **WHEN** only `scripts/test-affected.sh` changed
- **THEN** `scripts/test-affected.test.sh` runs

#### Scenario: Infra changed
- **WHEN** only `docker-compose.yml` changed
- **THEN** no containers start and the output names `scripts/infra.test.sh`

### Requirement: Nothing affected means nothing runs
When no changed file matches any rule above, the command SHALL run no
tests, print that nothing is affected, and exit 0.

#### Scenario: Docs-only change
- **WHEN** only files under `docs/` and `openspec/` changed
- **THEN** the command prints "nothing affected" and exits 0

### Requirement: Full mode and exit status
`--full` SHALL run every backend test, every frontend `test` script, the frontend e2e suite and the tooling
self-check, regardless of changes. When both backend and frontend are selected, both SHALL run even if the first
fails. In every mode the command SHALL exit non-zero if any selected test fails.

#### Scenario: Full mode
- **WHEN** the command runs in full mode
- **THEN** all backend tests, frontend unit tests, frontend e2e tests and the tooling self-check run

#### Scenario: Failing test
- **WHEN** a selected backend test fails and frontend tests are also selected
- **THEN** the frontend tests still run and the command exits non-zero

#### Scenario: Frontend test fails
- **WHEN** only frontend tests are selected and one fails
- **THEN** the command exits non-zero

### Requirement: Nested workspace packages are selected by their own directory
A changed file under `frontend/` SHALL select the workspace package whose directory is the nearest ancestor holding a
`package.json` (for example `frontend/remotes/fleet` or `frontend/packages/tokens`), and run that package's tests and
its dependents'. A path under `frontend/` in no package SHALL be ignored.

#### Scenario: Change in a nested remote
- **WHEN** only a file under `frontend/remotes/fleet/src/` changed
- **THEN** the command runs `pnpm -C frontend --filter "...{./remotes/fleet}" test`

#### Scenario: Change in a shared package
- **WHEN** only a file under `frontend/packages/tokens/` changed
- **THEN** the command runs `pnpm -C frontend --filter "...{./packages/tokens}" test`, which includes every package
  that depends on it
