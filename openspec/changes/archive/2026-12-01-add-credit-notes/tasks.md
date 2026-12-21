# Tasks

Each task is one Conventional Commit on branch `add-credit-notes`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit
tester files; a test that looks wrong goes back to the tester. Every implementation task gets a `code-reviewer` pass
before commit. Agents run `nvm use` and Java 25, never read `.env`, stop every server and container they start, and
never run `scripts/infra.sh reset` or `docker compose down -v` on the dev project. Only one agent at a time uses ports
3000-3004, 8080-8084 or Docker. No README or screenshot tasks (owner decision); docs that describe behaviour change in
the same task. Groups 2 and 3 both touch billing-service and run in this order. No task is mechanical enough for
`[haiku]`: every one has money, concurrency or security in it.

## 1. Decision

- [x] 1.1 [sonnet] `docs/adr/0018-credit-notes-and-contract-balance.md` per design D11 (Status, Context, Decision,
  Consequences). It must match the final specs and design of this change (after spec review), not an earlier draft:
  a credit note is a charge reduction on a settled (`PAID`) invoice, refunded into a stored contract balance, the
  invoice stays `PAID` (owner decision 2026-12-01, not an open question; identity per contract: sum of paid + balance
  = cash + sum of credited;
  creditable = sum of `PAYMENT` entries minus credited, allocations never creditable, the credited invoice stays
  `PAID` and never takes the balance back), the balance row is the lock and never below 0.00, allocations are payment
  rows of source `CREDIT` dated the day applied, to `ISSUED`/`OVERDUE` invoices oldest due first, at credit-note time
  and in the daily job after its other steps (a final invoice waits for the next run), no payout, a leftover balance
  stays, no event; the worked numbers of the design. It supersedes nothing; it notes that the fee waiver's "fees
  already paid cannot be waived (that would need a refund)" is now served by a credit note. Verify: every relative
  link resolves (`for l in $(grep -oE '\]\([^)#:]+' docs/adr/0018-*.md | cut -c3-); do test -e "docs/adr/$l" ||
  echo "broken: $l"; done` prints nothing)

## 2. Billing service: credit notes and allocation at issue time

- [x] 2.1 [sonnet][tester] `CreditNoteTests` for every `credit-notes` scenario except those listed under 3.1: test JWTs
  for each role, without `preferred_username`, blank and 256 characters, and with only `billing-service`; the
  settable clock; the check order (401 and 403 with an invalid body, 400 malformed, 422 before 404, 409 before the
  creditable 422); every worked number (refund 10.32 and `creditable` 316.67, cap 327.00 / 326.99, net 316.68 /
  316.67, not `PAID` 422 for `SCHEDULED`, `VOID`, `ISSUED` and `OVERDUE`, paid only by the balance 422, partly by the
  balance 306.36 / 306.35, final of 0.00 422, overdue invoice paid 200.00 / outstanding 126.83, several open 126.99 /
  173.01 / 143.66, larger balance 50.00, overdue trap, `SCHEDULED` and `VOID` skipped); the fee lines of 0.16 and 0.06
  after the allocation of 200.00 (job runs 2027-03-04 and 03-05); the 422 overpayment and the waiver after an
  allocation; `source` on payments and the order of payments and credit notes with equal timestamps (tiebreak by id);
  after each scenario the invariants balance = sum of credit notes minus `CREDIT` entries per contract and `credited`
  <= sum of `PAYMENT` entries per invoice; `creditable` in the detail; the reason for accountant and admin only; list
  items without `creditNotes`, `creditBalance` or reason; log capture and problem bodies without reason, name or
  amounts for 201, 409 and 422; the races of "Credit notes and concurrent changes" except the job one, from two
  threads, on the named fixture (installments 1 and 3 `PAID` by cash, installment 2 open) with the expected numbers
  and version bumps for each winner; `CreditNoteMigrationTest` V7-to-V8 per design D2, D4 and D5 (the six named checks
  in `pg_constraint`, rejected rows including whitespace-only reasons, existing payments `PAYMENT`, `credited` and
  `allocated` 0.00, waivers unchanged); and the fixture-writer test that writes
  `frontend/fixtures/invoice-credited.json` (installment 1 `PAID` with one credit note, reason included, `creditable`
  and a balance) when `ERP_WRITE_FIXTURES=1`. Verify: red
- [x] 2.2 [sonnet] Implement design D1, D2, D3 (a), D4 to D8: V8 migration (`allocated` and
  `invoice_allocated_check` before `invoice_credited_check`, in this order), `CreditNoteRequest`, the path on the
  `WAIVER` rule in `SecurityConfig`, `InvoiceService.credit` and the endpoint, `CreditBalance.apply` (lock order
  balance then invoices), `credited`, `creditable`, `creditNotes`, `creditBalance`, payment `source` and the id
  tiebreaks in the response. Run the fixture-writer test of 2.1 once with `ERP_WRITE_FIXTURES=1`, format with
  `pnpm -C frontend format` and commit `frontend/fixtures/invoice-credited.json` with the task. Update
  `docs/modules/billing.md` (state diagram `ISSUED/OVERDUE --> PAID: credit balance covers the outstanding amount`, a
  "Credit notes and the credit balance" section with the rules, the D1 formulas, the worked numbers and the check
  order, the API rows and a curl example, `source`, `creditable` and the new detail fields, the waiver note that paid
  fees are now refunded by a credit note), `docs/domain.md` (scenario 2 step on credit notes, glossary "Credit note"
  as a charge reduction on a paid invoice refunded into the contract's credit balance, the invoice stays paid, and
  "Credit balance") and `docs/security.md` (roles row "Billing: issue a credit note" for accountant and admin, the
  username rule, the reason shown only to accountant and admin, a Known limits line for the reason). Verify: all
  billing-service tests of 2.1 green, the fixture file is in the commit, `scripts/test-affected.sh`

## 3. Billing service: the job applies the balance

- [x] 3.1 [sonnet][tester] `BillingJobTests` additions for "The daily job applies the balance" (run twice; the
  early-termination final invoice of 11691.66 gets 50.00 on the run of 2027-08-16 with outstanding 11641.66,
  `FinalInvoiceIssued` published as before, voided installments untouched; an invoice issued by a normal run with a
  future due date `PAID` and never charged a fee; a catch-up run charges the one-off fee first and then applies the
  balance), "Balance waits for the next invoice" (306.35 on 2027-02-15, entry dated 2027-02-15), "Balance left on a
  closed contract" (stays 10.32 over several runs), "Cancelled contract keeps its balance" (`ContractCancelled` voids
  the `SCHEDULED` invoices, none gets an allocation, the balance stays 10.32) and "Job and credit note on the same
  invoice" (a latch and a row lock as in the existing payment race; allocations never exceed credit notes). Verify:
  red
- [x] 3.2 [sonnet] Implement design D3 (b): the balance pass at the end of `BillingJob.run`, after the per-invoice
  loop, one `REQUIRES_NEW` transaction per contract with a balance above 0.00, errors logged with the contract id only
  and left for the next run, a `ponytail:` note on the scan. Update the daily-job section of
  `docs/modules/billing.md` (the fourth step; a final invoice waits for the next 00:05 or start-up run; a catch-up run
  charges the one-off fee before the balance pays). Verify: all billing-service tests green, `scripts/test-affected.sh`

## 4. Billing remote

- [x] 4.1 [sonnet][tester] Vitest for `billing-ui` "Issue a credit note from the detail" (every scenario, the dialog
  by role and name, one request with amount, trimmed reason and version, focus after confirm and after cancel, field
  errors and the first invalid field focused, the offer rule by role and by the server's `creditable` only, the hint
  "Up to {creditable}") and "Credit notes and the balance on the detail" (reason column only when sent, literal
  `<b>Goodwill</b>`, "Credit balance" in the payments table, no section without credit notes); Playwright in
  `e2e/billing.spec.ts` for the credit-note flow and `@audit` entries in `e2e/audit.spec.ts` for every state of the
  "Credit note" scenario in the `accessibility` delta; stubs built from `frontend/fixtures/invoice-credited.json` and
  `frontend/fixtures/invoice-overdue.json`. Verify: red
- [x] 4.2 [sonnet] Implement design D10: `CreditNoteForm.tsx`, `api.ts` (`issueCreditNote`, `credited`, `creditable`,
  `creditNotes`, `creditBalance`, payment `source`), the offer rule, facts, table and "Credit balance" label in
  `Detail.tsx`; update the Screens section of `docs/modules/billing.md` and the dialog note in
  `docs/accessibility.md` (the credit-note dialog follows the "Mark as sold" pattern like the waiver dialog). Verify:
  billing unit and e2e tests green (audit included), `pnpm -C frontend lint`, `pnpm -C frontend typecheck`

## 5. Checks

- [x] 5.1 [sonnet] Security review of the branch: the credit-note path is reachable only by `accountant` and `admin`
  with a usable username and 401/403 come before the body; `billing-service` and `fleet-manager` get 403; only a
  `PAID` invoice is creditable and only up to its cash, in the service and by `invoice_credited_check`,
  `invoice_allocated_check` and `credit_balance_not_negative_check` in the database, so no request or race can create,
  re-credit or overspend credit; the lock order (balance, then invoices) holds everywhere; the reason never reaches
  logs, problem bodies, metrics, spans or list answers and is rendered as text in the remote; no amounts or names in
  new log lines; `frontend/fixtures/invoice-credited.json` holds no real data; `docs/security.md` matches. Findings
  are recorded in this file under 5.1 and committed as `docs(billing): record security review findings`; each fix
  becomes its own `[sonnet][tester]` then `[sonnet]` `fix:` task with a test, and the list goes into the PR
  description. Verify: findings listed here
## 6. Review fixes

Minors from code and security review (design D12), fixed before the PR like in `add-early-termination`. Tests first,
one commit per task.

- [x] 6.1 [sonnet][tester] Backend tests: in `CreditNoteMigrationTest` a rejected row for `invoice_credited_paid_check`
  (an `ISSUED` invoice with cash 100.00 and `credited` 10.00) and the check present in `pg_constraint`; in
  `CreditNoteTests` the scenarios "Reason of invisible characters only" (U+00A0, U+200B, U+FEFF, U+2003 and a mix
  with spaces, each 422 naming `reason`, nothing stored) and "Visible text with invisible characters" (201); in
  `FeeWaiverTests` the same invisible reasons on an overdue invoice with fees (422, no waiver stored). Verify: red
- [x] 6.2 [sonnet] Backend fix per design D12: edit `V8__credit_notes.sql` in place to add
  `invoice_credited_paid_check` after `invoice_credited_check`; the visible-character `@Pattern` in
  `CreditNoteRequest` and `WaiverRequest` (with the NUL pattern in `@Pattern.List`); remove the redundant
  `balances.lock(contractId)` from the balance pass in `BillingJob`. Update `docs/modules/billing.md` (the reason
  rules of credit notes and waivers: at least one visible character; the database checks list). A local dev
  database that already applied this branch's V8 fails Flyway validation; say so in the commit body, do not reset
  it. Verify: all billing-service tests green, `scripts/test-affected.sh`
- [x] 6.3 [sonnet][tester] Vitest: in `credit-note.test.tsx` "Submitted again while sending" (a pending request,
  Enter in "Reason" and a click on "Issue credit note": no dialog by role, one request, no open dialog after the
  answer, "Issue" disabled while pending); in `final.test.tsx` "Paid final invoice" (a `FINAL` invoice of 958.05,
  `PAID`, outstanding 0.00: no "Nothing to pay", no payment form) next to the existing 0.00 case. Verify: red
- [x] 6.4 [sonnet] Frontend fix per design D12: `CreditNoteForm.tsx` ignores submit while busy and disables "Issue"
  while busy; `Detail.tsx` shows "Nothing to pay" only for a final invoice whose amount is 0.00. Update the detail
  row of the Screens table in `docs/modules/billing.md` ("A final invoice of 0.00 says "Nothing to pay"; an invoice
  with nothing outstanding has no payment form"). Verify: billing unit and e2e tests green (audit included),
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck`

## 7. Final checks

- [x] 7.1 [orchestrator] Run `./gradlew test --rerun-tasks`, `scripts/test-affected.sh --full`,
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck` and `scripts/infra.test.sh --app`; no commit, the results go
  into the PR description. Verify: all pass and nothing is left running

## Workflow follow-up

- Push `add-credit-notes` and open a PR into `main`. The owner merges. Then archive.
