# ci-workflow Specification

## Purpose
Runs builds and tests on GitHub only when the owner asks for it, so the private repository does not spend Actions
minutes on every push.

## Requirements

### Requirement: CI runs only on manual trigger
The CI workflow SHALL run only when triggered manually. Pushes, pull requests and schedules SHALL NOT start it.

#### Scenario: Push does not trigger CI
- **WHEN** a commit is pushed to any branch or a pull request is opened
- **THEN** no CI run starts

#### Scenario: Manual run
- **WHEN** the owner triggers the workflow manually on a branch
- **THEN** a CI run starts for that branch

### Requirement: CI mode is selectable
A manual run SHALL offer a mode input with values `affected` (default) and `full`. `affected` SHALL run
`scripts/test-affected.sh` against `origin/main`; `full` SHALL run `scripts/test-affected.sh --full`. Both modes SHALL also run
frontend lint, format check and typecheck. The run SHALL fail when any of these or any selected test fails.

#### Scenario: Affected mode
- **WHEN** the owner starts a run with mode `affected` on a branch that changed only the shell
- **THEN** only the frontend tests selected by `scripts/test-affected.sh` run

#### Scenario: Full mode
- **WHEN** the owner starts a run with mode `full`
- **THEN** everything `scripts/test-affected.sh --full` selects runs, including frontend e2e

#### Scenario: Lint failure fails the run
- **WHEN** frontend lint, format check or typecheck reports an error, in either mode
- **THEN** the run is marked failed

#### Scenario: Test failure fails the run
- **WHEN** any selected test fails
- **THEN** the run is marked failed
