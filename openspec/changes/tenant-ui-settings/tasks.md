# Tasks

Branch `tenant-ui-settings`. One Conventional Commit per task. Tests are written first from the specs.

## 1. Backend

- [ ] 1.1 [sonnet][tester] `test(gateway): tenant table and admin API` (Testcontainers Postgres; isolation tests).
- [ ] 1.2 [sonnet] `feat(gateway): tenants from a table, admin API` (Flyway, repository, filter, `/api/me`, admin
  controller, compose, init scripts, `.env.example`). Verify: gateway tests green.

## 2. Frontend

- [ ] 2.1 [sonnet][tester] `test(shell): tenant branding and settings screen`; contrast test for accents.
- [ ] 2.2 [sonnet] `feat(shell): tenant accent, initials and settings screen` (tokens, auth, shell).

## 3. Onboarding and docs

- [ ] 3.1 [sonnet] `feat(scripts): tenant-add.sh` with self-test.
- [ ] 3.2 [sonnet] `docs: ADR 0027, tenancy docs, Kafka dev reset, README`.

## 4. Verify

- [ ] 4.1 lint, typecheck, unit, `scripts/test-affected.sh`, `scripts/infra.test.sh --app`; archive the change.
