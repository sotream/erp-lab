# Tasks

Each task is one Conventional Commit on branch `add-billing-adjustments`, committed by the orchestrator with explicit
paths only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit
tester files; a test that looks wrong goes back to the tester. Every implementation task gets a `code-reviewer` pass
before commit. Agents run `nvm use` and Java 25, never read `.env`, stop every server and container they start, and
never run `scripts/infra.sh reset` or `docker compose down -v` on the dev project. Only one agent at a time uses ports
3000-3004, 8080-8084 or Docker. No README or screenshot tasks (owner decision); docs that describe behaviour change in
the same task. Groups 2 and 3 both touch billing-service and run in this order (V4, then V5).

## 1. Decision

- [x] 1.1 [sonnet] `docs/adr/0016-rent-for-a-late-return.md` per design D10 (Status, Context, Decision, Consequences):
  contract end = last schedule row's due date, monthly payment × days late / 30 rounded once half-even, no
  multiplier, nothing for an on-time or early return, counted to Fleet's return date, the larger km allowance stays;
  it supersedes the "no extra rent" sentence of ADR 0012, which is not edited. Verify: every relative link resolves
  (`for l in $(grep -oE '\]\([^)#:]+' docs/adr/0016-*.md | cut -c3-); do test -e "docs/adr/$l" || echo "broken: $l";
  done` prints nothing)

## 2. Billing service: rent for a late return

- [x] 2.1 [sonnet][tester] `FinalChargeTest` additions with every number of "Rent for a late return" (on the end,
  early, 1, 10 and 68 days, leap day, clamped month end, half-even 300.15 and 300.45); `FinalInvoiceTests` additions:
  `ContractStub` with `monthlyPayment`, the late worked example (amount 105.56, `final.lateReturn`), late with excess
  and damage (643.06), issued later than the return, the skip for a missing or bad `monthlyPayment` (each value of
  "Bad monthly payment" including "1000000.01" and "1e400", one ERROR line without the value), the 0.00 rent for a
  0.01 monthly payment one day late (`lateReturn.charge` "0.00"), no `lateReturn` for an on-time return, the fee cap of 10.56
  through the job; and a V3-to-V4 migration test per design D8 (an existing final invoice keeps null columns and has
  no `lateReturn`, `invoice_late_return_shape_check` in `pg_constraint`, rejected shapes). Verify: red
- [x] 2.2 [sonnet] Implement design D6 to D8: V4 migration, `monthlyPayment` in `ContractClient`/`ContractData` and
  the return check, `FinalCharge.compute` with rent, the handler's amount and columns, `final.lateReturn` in the
  response; a test that writes `frontend/fixtures/invoice-final-late.json` when `ERP_WRITE_FIXTURES=1`, run once,
  formatted with `pnpm -C frontend format` and committed with the task. Update `docs/modules/billing.md` (formula
  block with contract end, days late and rent, a late-return worked example, replace "no extra rent" in "Late
  return", the `monthlyPayment` check, `final.lateReturn` in the API table) and `docs/domain.md` (glossary "Final
  invoice", scenario 3 mentions the rent). Verify: all billing-service tests green, the fixture file is in the commit,
  `scripts/test-affected.sh`

## 3. Billing service: fee waiver

- [x] 3.1 [sonnet][tester] `FeeWaiverTests` for every `fee-waiver` scenario and the changed `billing` and `late-fees`
  scenarios: test JWTs for each role, without `preferred_username`, blank and 256 characters, and with only
  `billing-service`; the settable clock; the check order (401 and 403 with an invalid body, 422 before 404); the
  amounts of the three waiver examples; payment after a waiver (201 and the 422 overpayment); the job adding nothing
  after a waiver, also for missed days; the waiver-versus-job race with a latch and a row lock as in the existing
  payment race; two waivers and a waiver plus a payment from two threads; `waiver` in detail and not in list items;
  the reason in the detail for accountant and admin only (sales and credit get no `reason` field); 400 for a
  malformed body and 422 for absent, null, blank, too long and array reasons (a number is coerced to text by Jackson and accepted); log capture and problem bodies
  without the reason, name or amounts; and a V4-to-V5 migration test per design D1 (`invoice_paid_check`,
  `invoice_waiver_shape_check`, `invoice_fees_waived_check` in `pg_constraint`, `invoice_check` gone, rejected
  shapes, existing rows valid). Verify: red
- [x] 3.2 [sonnet] Implement design D1 to D5: V5 migration, the `WAIVER` rule in `SecurityConfig`, `WaiverRequest`,
  `InvoiceService.waive` and the endpoint, outstanding with `fees_waived` in the row mapper and the job, the job's
  waived check, `waiver` in the detail response with the reason only for accountant and admin (design D5a). Only
  `BillingJob` and `InvoiceService` compute outstanding or touch `late_fees` (`OverdueGauge` only counts `OVERDUE` rows
  and the job's selection query needs no change), so no other place changes; a test that writes `frontend/fixtures/invoice-waived.json` when
  `ERP_WRITE_FIXTURES=1`, run once, formatted and committed. Update `docs/modules/billing.md` (state diagram
  `OVERDUE --> PAID: waiver leaves nothing outstanding`, the outstanding formula, a "Waiving late fees" section with
  the rules, the 409 cases and the check order, the API row with a curl example, the OVERDUE trap note that a waiver
  ends it, remove "Waiving fees is not part of this") and `docs/security.md` (roles row "Billing: waive late fees" for
  accountant and admin, the username rule, the reason shown only to accountant and admin as with damage text, and a
  Known limits line: the reason is free text that may name a person, never logged, no retention rule). Verify: all billing-service tests green, the
  fixture file is in the commit, `scripts/test-affected.sh`

## 4. Billing remote

- [x] 4.1 [sonnet][tester] Vitest for `billing-ui` "Waive late fees from the detail" (every scenario, the dialog by
  role and name, one request with reason and version, focus after confirm and after cancel), "Waived fees on the
  detail" (reason only when sent, "10.32, waived 6.99") and "Late return in the
  detail" and the unchanged final-invoice detail without late-return rows; Playwright in `e2e/billing.spec.ts` for
  the waive flow and `@audit` entries in `e2e/audit.spec.ts` for every state in the `accessibility` delta; stubs built
  from `frontend/fixtures/invoice-overdue.json`, `invoice-waived.json` and `invoice-final-late.json`. Verify: red
- [x] 4.2 [sonnet] Implement design D9: `WaiverForm.tsx`, `api.ts` (`waiveFees`, `waiver` and `final.lateReturn`
  types), the waived section and the offer rule in `Detail.tsx`, the late-return rows in the Return section; update
  the Screens section of `docs/modules/billing.md` and the dialog note in `docs/accessibility.md` (the waiver dialog
  follows the "Mark as sold" pattern). Verify: billing unit and e2e tests green (audit included),
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck`

## 5. Checks

- [x] 5.1 [sonnet] Security review of the branch: the waiver path is reachable only by `accountant` and `admin` with a
  usable username and 401/403 come before the body, `billing-service` and `fleet-manager` get 403, the version guard
  holds against the job and payments, the reason never reaches logs, problem bodies, metrics or spans and is rendered
  as text in the remote, `monthlyPayment` is checked before use, no amounts or names in new log lines, the fixtures
  hold no real data, and `docs/security.md` matches. Findings are recorded in this file under 5.1 and committed as
  `docs(billing): record security review findings`; each fix becomes its own `[sonnet][tester] then [sonnet]` `fix:`
  task with a test, and the list goes into the PR description. Verify: findings listed here

  Findings (no blockers, no should-fix):
  - Holds: `WAIVER` in `SecurityConfig` (role accountant/admin plus non-blank `preferred_username` of at most 255)
    runs in the filter chain, so 401/403 come before the body; `billing-service` and `fleet-manager` get 403. The
    update is guarded by `version = ? and waived_at is null`; the job and payments bump and check `version`, and the
    job skips fees once `waived_at` is set. The reason is in no log line, event, problem body (messages name fields
    only, the last-resort handler logs the class name, `SqlExceptionHelper` is off), metric tag or span (no JDBC
    tracing). The list carries no waiver; the detail drops the reason for other roles; the remote renders it as React
    text, no inline styles or `innerHTML`, the form shows only for accountant/admin. `monthlyPayment` is string-only,
    above 0, at most 1,000,000.00, 2 decimals, else null and the event is skipped with ids only in the log. Late-return
    math stays in range (dates bound to 1970-2200 by both clients). Fixtures and tests use made-up names.
    `docs/security.md` matches the code.
  - minor: `FinalCharge.java:32` narrows `long` days with an unchecked `(int)` cast; safe only because the callers bound
    the dates. Fix: `Math.toIntExact(...)`, as for `months`.
  - minor: `V5__fee_waiver.sql:7` lets a stored reason be blank; the app's `@NotBlank` is the only guard. Fix: add
    `and length(btrim(waiver_reason)) > 0` to the waived branch.
  - minor: no test pins that the reason stays out of the log. Fix: a `CapturedOutput` assertion in `FeeWaiverTests`
    over a 200, a 422 and a 409 waiver.
  - minor: `docs/security.md:84` says "no log, event or error body"; the task also promises metrics and spans and the
    list. Fix: "appears in no log, event, error body, metric, span or list answer".
  - Decisions: the cast and the docs line are fixed in place. The blank-reason DB check is left out (the API is the only
    writer and strips before `@NotBlank`). The log check is already covered for 409 and 422 by
    `nothingPrivateInErrorsAndLogs`; the 200 case is left as is.
- [ ] 5.2 [orchestrator] Run `./gradlew test --rerun-tasks`, `scripts/test-affected.sh --full`,
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck` and `scripts/infra.test.sh --app`; no commit, the results go
  into the PR description. Verify: all pass and nothing is left running

## Workflow follow-up

- Push `add-billing-adjustments` and open a PR into `main`. The owner merges. Then archive.
