# Tasks

Each task is one Conventional Commit on branch `tidy-billing`, committed by the orchestrator with explicit paths only.
`[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit tester
files; a test that looks wrong goes back to the tester. The implementation task gets a `code-reviewer` pass before
commit. Agents run `nvm use` and Java 25, never read `.env`, stop every server and container they start, and never run
`scripts/infra.sh reset` or `docker compose down -v` on the dev project. No README or screenshot tasks.

## 1. Billing service

- [x] 1.1 [sonnet][tester] `test(billing): pin blank-reason check and plain-decimal amounts`. A V5-to-V6 migration
  test per design D2 (a waived row survives, check named `invoice_waiver_shape_check`, reasons `''` and `'   '`
  rejected on the waived branch; extend `FeeWaiverMigrationTest` or add a class, tester's choice), reusing
  `FinalInvoiceMigrationTest.flyway(ds, target)` and `FinalInvoiceMigrationTest.insert` as `FeeWaiverMigrationTest`
  does, plus its `insert`/`reject` helpers; `FinalInvoiceTests` bad monthly payment adds "1E+3", "+316.67" and "100.000", and the
  bad return read adds damage amounts "1E+3" and "+100.00"; `ContractReadCheckTests` adds row payments "1E+2" and
  "100.000" (both accepted today, rejected after this change). Verify: red on the blank-reason rejections and the new
  amount cases; the survives-V6 case is expected green already (V6 does not exist yet, so it may also fail on the
  missing target; say which in the report)
- [x] 1.2 [sonnet] `fix(billing): refuse blank waiver reasons and exponent amounts`. `V6__waiver_reason_not_blank.sql`
  per design D1; one plain-decimal `Pattern` in `ContractClient`, checked with `matches()` before `new BigDecimal(...)`
  in all three places: row `payment` and `monthlyPayment` in `ContractClient`, damage `amount` in `FleetClient` (D3).
  Update `docs/modules/billing.md`: the checks paragraph (schedule rows, `monthlyPayment` and damage amounts are plain
  decimal strings) and the waiver (a stored reason is never blank, enforced by the database). Verify:
  `./gradlew :services:billing-service:test` green, `scripts/test-affected.sh`

## 2. Checks

- [x] 2.1 [orchestrator] Run `./gradlew :services:billing-service:test --rerun-tasks` and
  `npx -y @fission-ai/openspec validate tidy-billing --strict`; no commit, the results go into the PR description.
  Verify: both pass and nothing is left running
