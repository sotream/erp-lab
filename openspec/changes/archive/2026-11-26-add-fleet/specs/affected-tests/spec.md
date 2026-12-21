# Spec Delta

## ADDED Requirements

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
