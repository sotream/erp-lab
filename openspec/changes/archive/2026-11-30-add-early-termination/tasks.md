# Tasks

Each task is one Conventional Commit on branch `add-early-termination`, committed by the orchestrator with explicit
paths only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit
tester files; a test that looks wrong goes back to the tester. Every implementation task gets a `code-reviewer` pass
before commit. Agents run `nvm use` and Java 25, never read `.env`, stop every server and container they start, and
never run `scripts/infra.sh reset` or `docker compose down -v` on the dev project. Only one agent at a time uses ports
3000-3004, 8080-8084 or Docker. No README or screenshot tasks (owner decision); docs that describe behaviour change in
the same task. Rebase on `main` after `tidy-billing` merges (it owns billing-service V6). Group 2 lands before group 3 (the billing remote reads the regenerated fixture).

## 1. Decision

- [x] 1.1 [sonnet] `docs/adr/0017-early-termination-payoff.md` per design D1 to D4 and D11 (Status, Context, Decision,
  Consequences): a return that voids installments is the early termination, no request in Contracts; remaining
  principal = stored `principal` of the voided rows, interest and residual not charged, issued installments stay
  debt; penalty 3 % rounded once half-even; the worked numbers (10420.98, 312.63, 11691.66); no backfill. ADR 0017
  supersedes the "no early-return penalty" part of ADR 0012's sentence "An early return voids later installments
  ..."; ADR 0012 is not edited, as ADR 0016 did. Verify: every relative link
  resolves (`for l in $(grep -oE '\]\([^)#:]+' docs/adr/0017-*.md | cut -c3-); do test -e "docs/adr/$l" || echo
  "broken: $l"; done` prints nothing)

## 2. Billing service: payoff on the final invoice

Precondition: `tidy-billing` is merged and this branch is rebased on `main` before 2.1 (V6 and `PLAIN_DECIMAL` exist).

- [x] 2.1 [sonnet][tester] Tests from `early-termination` and the `final-invoice`, `billing` and `fee-waiver` deltas,
  per design D10.
  - `ContractStub`: `Row` gains `principal` (default "1.00"); every builder (`contract`, `contractAfterReturn`,
    `workedExampleRows`, `simpleRows`) sends it; `workedExampleRows` carries the real interest, principal and balance
    read from `frontend/fixtures/quote-worked-example.json`; helpers for a row without `principal`, a raw principal
    literal, and the 0 % 12-row contract.
  - Pure payoff test with every number of design D3 (12000.00 → 360.00, 10420.98 → 312.63, 10190.95 → 305.73,
    279.97 → 8.40, 1000.50 → 30.02, 1001.50 → 30.04, 0.00 → 0.00).
  - New `FinalInvoiceTests`: worked example with 41 voided and `final.earlyTermination` (41, "10420.98", "0.03",
    "312.63"); return 2027-01-01 (all 48, 12000.00); 2027-08-20 with 8 issued (10190.95); 2030-12-10 (288.37 alone);
    2030-12-20 with 48 issued (no part); on the contract end and late (no part); 0 % contract (700.00); the principal
    skip for each value of "Bad principal" with one ERROR line without the value; "5" and "0.00" accepted;
    `ContractSigned` without principal still creates installments; two `ContractReturned` in parallel; a payment on a
    voided installment (409); all voided rows with principal "0.00" (the part is present with `installments_voided`
    set and 0.00 principal and penalty, the amount is the other charges only).
  - `scripts/infra.test.sh` `vehicle_return_through_the_shell`: the `FINAL` amount becomes 13026.79 instead of 365.00
    (`local-environment` delta; checked in 5.2, not run here).
  - Races with a latch and a row lock as in `FinalInvoiceStoredTests.voidRacesTheJob`, clock as in the specs: return
    2027-08-15, `ContractReturned` handled on 2027-08-18, job run for 2027-08-18; job first (10190.95) and final
    invoice first (10420.98).
  - Existing tests changed: `workedExampleBecomesAFinalInvoice` and `earlyReturn` (11691.66 and the three columns);
    `damagesOnly` and `nothingToCharge` moved to a return on 2031-01-01 with the 48-row contract and re-derived
    odometers (allowance 40000 km; `nothingToCharge` drives exactly 40000); the `doesNotContain("958.05")` assertions
    in `whatASkipLogs` and `replyFields` become 11691.66, 10420.98 and 312.63; `FinalInvoiceStoredTests
    .finalInvoiceOverdue` reseeded as 11691.66 with the three columns, cap 1169.17; `WriteFinalFixtureTest`'s SQL seed
    becomes 11691.66 with `installments_voided` 41, `remaining_principal` 10420.98, `termination_penalty` 312.63.
  - Not edited: the seeded 958.05 rows in `FinalInvoiceStoredTests` (detail, list), `FeeWaiverTests` and the
    migration tests.
  - A V6-to-V7 migration test per design D7 (`invoice_early_termination_shape_check` in `pg_constraint`, rejected
    shapes, existing final invoices keep null columns and have no `earlyTermination`).

  Verify: red
- [x] 2.2 [sonnet] Implement design D2 to D7 and D9: V7 migration, nullable `principal` in `ContractClient` (reusing
  `PLAIN_DECIMAL`, design D6) and `ContractData.Row`, the principal check in the `ContractReturned` terms check, the
  payoff in `FinalCharge` (or a sibling pure function) with `PENALTY_RATE`, the handler order with `for update` (D5),
  the three columns, `final.earlyTermination` in `InvoiceResponse`. Regenerate `frontend/fixtures/invoice-final.json`
  by running the tester's `WriteFinalFixtureTest` with `ERP_WRITE_FIXTURES=1` (no edit to it), format with
  `pnpm -C frontend format`, commit the fixture with the task. Update `docs/modules/billing.md` (formula block with
  remaining principal and penalty, the worked example 11691.66 and the fee cap 1169.17, replace "An early return costs
  nothing else" in "Voiding", the principal check, the API row with `earlyTermination`), `docs/domain.md` (scenario 3
  step 3, glossary "Early termination" and "Final invoice") and `docs/security.md` (the principal is checked before
  use, like `monthlyPayment`). Verify: all billing-service tests green, the fixture file is in the commit,
  `scripts/test-affected.sh`

## 3. Billing remote

- [x] 3.1 [sonnet][tester] Vitest for `billing-ui` "Early-termination rows on a final invoice" (both scenarios) and
  the changed amounts of "Final invoices in the list and detail" (11691.66 in the row, the detail and the prefilled
  form), stubs from the regenerated `invoice-final.json` and `invoice-final-late.json`; update the existing tests that
  expect 958.05; an `@audit` entry in `e2e/audit.spec.ts` for the early-termination final invoice (`accessibility`
  delta). Verify: red
- [x] 3.2 [sonnet] Implement design D8 in the remote: `earlyTermination` type in `api.ts`, the three rows in the Return
  section of `Detail.tsx`; update the Screens section of `docs/modules/billing.md`. Verify: billing unit and e2e tests
  green (audit included), `pnpm -C frontend lint`, `pnpm -C frontend typecheck`

## 4. Fleet remote

- [x] 4.1 [sonnet][tester] Vitest for the changed `fleet-ui` "Confirmation text" scenario (the dialog's full text by
  role and name). Verify: red
- [x] 4.2 [haiku] Change the confirmation text in the fleet remote's return form to the sentence of design D8 and the
  same text in the Return form paragraph of `docs/modules/fleet.md`. Verify: fleet unit tests green,
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck`

## 5. Checks

- [x] 5.1 [sonnet] Security review of the branch: `principal` is a string checked for sign, scale and the
  9,999,999,999.99 limit before any arithmetic, and a bad one skips without retry and without logging the value; sums
  stay inside `numeric(19,2)`; no amount, name or principal in new log lines, spans, metric tags or events
  (`FinalInvoiceIssued` unchanged); the `for update` lock cannot deadlock with the job (same row order, one row per
  job transaction); `billing-service` still gets 403 outside the contract read; the remote renders the new values as
  text; fixtures hold no real data; `docs/security.md` matches. Findings are recorded in this file under 5.1 and
  committed as `docs(billing): record security review findings`; each fix becomes its own
  `[sonnet][tester] then [sonnet]` `fix:` task with a test. Verify: findings listed here

  Findings (no blockers, no should-fix):
  - Holds: `optPrincipal` (`ContractClient.java:100`) takes only a JSON string matching `PLAIN_DECIMAL` (ASCII digits,
    no sign or exponent, at most 2 decimals) before `new BigDecimal`, caps it at 9,999,999,999.99 and sets scale 2;
    anything else is null. `returnable` (`ContractEventListener.java:84`) needs a principal on every row, so a bad one
    skips `ContractReturned` with the existing ERROR line (ids, topic, partition, offset; no value), writes the dedupe
    row and is not retried. `ContractSigned` ignores the principal. `badPrincipal` pins the skip and the absent value.
    Range: at most 120 rows x 9,999,999,999.99 = 1,199,999,999,998.80, plus 3 % = 35,999,999,999.96, plus the other
    charges stays near 1.24e12, 13 integer digits against 17 for `numeric(19,2)`; the remote keeps money as strings
    and compares in `BigInt` cents. No new log line, span, metric tag or event field; `FinalInvoiceIssued` is
    unchanged. Locking: the handler locks the contract's `SCHEDULED` rows in installment order; the job locks one row
    per transaction with a versioned update and waits on nothing else, payments and waivers touch only `ISSUED` or
    `OVERDUE` rows, so there is no lock cycle. Under READ COMMITTED a blocked `for update` re-checks the row and drops
    one the job issued; a blocked job update finds the bumped version and retries. Two `ContractReturned` for one
    contract serialize on the row locks or the partial unique index; the loser voids nothing and replies with the
    winner's id. Cancel and return arrive on one partition (key contract id), so they never run together. Exposure:
    `earlyTermination` is amounts and a count, served on the same detail and to the same roles as `amount`; no
    personal data. contract-service still lets `billing-service` only `GET /api/contracts/*`. The remote renders the
    three values as React text through `Facts`, no inline styles or `innerHTML`; the fleet sentence is static text.
    Fixtures use the made-up names already in use. `docs/security.md`, `docs/modules/billing.md`, `docs/domain.md`
    and ADR 0017 match the code; the worked numbers (312.6294, 11691.66, cap 1169.17, shell 13026.79) add up.
  - minor: `ContractClient.java:67` accepts a principal above its row's `payment`, which ADR 0006 never produces (the
    residual is the last row's balance, not its payment). A faulty or compromised contract-service can then inflate a
    final invoice up to about 1.2e12. Fix: null the principal when it is above `payment`, as a sanity bound (needs an
    `early-termination` spec line and a `badPrincipal` case).
  - minor: `ContractEventHandler.java:108` sums only the voided installments that have a schedule row; a schedule
    that lost rows since signing undercounts silently. Unreachable today (rows are 1..n and never change). Fix: skip
    the event like a failed check when the matched count differs from `voided.size()`.
  - minor: `V7__early_termination.sql:6` does not tie the part to the amount. Fix (optional): add
    `and amount >= remaining_principal + termination_penalty` to the set branch.
  - minor: the fleet confirmation (`ReturnForm.tsx:29`, `docs/modules/fleet.md:159`) says every return before the
    contract end adds the payoff; a return whose later installments are all issued (2030-12-20) adds none. Not a
    security issue. Fix: "can add" in the `fleet-ui` spec, the form and the guide.
  - minor: the label "Early termination penalty (3 %)" (`Detail.tsx:83`) is fixed while the API sends `penaltyRate`;
    it goes stale if `PENALTY_RATE` changes. Per the `billing-ui` spec; note only.
## 6. Security review fixes

Owner decision after 5.1: fix three minors (design D5, D6, D7, D8). V7 is edited in place, not followed by a V8: it
is not on `main` yet.

- [x] 6.1 [sonnet][tester] Billing tests: a `badPrincipal` case for a principal above its row's payment (payment
  "316.67", principal "316.68": skipped, one ERROR line without the value) and a handled case for principal equal to
  payment ("100.00"); "Schedule shorter than the stored installments" in `FinalInvoiceTests` (48 stored, contract read
  with rows 1 to 47 at the return: no final invoice, 8 to 48 stay `SCHEDULED`, no reply, one ERROR line with ids and
  no amount); in the V7 migration test a rejected shape with `amount` below `remaining_principal +
  termination_penalty` and an accepted one with it equal. Verify: red
- [x] 6.2 [sonnet] Implement: `ContractClient` nulls a principal above its row's `payment` (D6); the
  `ContractReturned` handler skips when the matched schedule rows differ in number from the locked installments (D5),
  writing only the dedupe row, and the listener logs the existing skip ERROR; edit `V7__early_termination.sql` to add
  `amount >= remaining_principal + termination_penalty` to the set branch (D7). Update `docs/modules/billing.md` (the
  principal check names the payment bound; the new skip) and `docs/security.md` (the principal bound as a defence
  against a faulty contract answer). Verify: all billing-service tests green, `scripts/test-affected.sh`
- [x] 6.3 [sonnet][tester] Fleet Vitest in `remotes/fleet/test/return.test.tsx`: the confirmation's full text per the
  changed `fleet-ui` scenario ("can be an early termination ... of the installments not yet issued ..."). Check that
  `remotes/fleet/e2e/fleet.spec.ts` and `stack-e2e/e2e/stack.spec.ts` still match only the unchanged first sentence;
  leave them as they are. Verify: red
- [x] 6.4 [haiku] Change the sentence in `remotes/fleet/src/ReturnForm.tsx` and in the Return form paragraph of
  `docs/modules/fleet.md` to the wording of design D8. Verify: fleet unit tests green, `pnpm -C frontend lint`,
  `pnpm -C frontend typecheck`

## 7. Final checks

- [x] 7.1 [orchestrator] Run `./gradlew test --rerun-tasks`, `scripts/test-affected.sh --full`,
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck` and `scripts/infra.test.sh --app`; no commit, the results go
  into the PR description. `scripts/infra.test.sh --app` covers the cross-service return saga in containers
  (`vehicle_return_through_the_shell`: a contract starting today is returned the same day, so it is an early
  termination; contract `CLOSED`, vehicle `IN_STOCK`, return `COMPLETED`, `FINAL` invoice 13026.79). Verify: all pass and nothing is left running

## Workflow follow-up

- Push `add-early-termination` and open a PR into `main`. The owner merges. Then archive.
- Before archiving, re-base the MODIFIED requirement texts on the specs as archived by `tidy-billing` (design D12).
