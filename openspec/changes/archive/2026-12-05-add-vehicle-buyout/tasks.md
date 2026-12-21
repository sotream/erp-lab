# Tasks

Each task is one Conventional Commit on branch `add-vehicle-buyout`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit
tester files; a test that looks wrong goes back to the tester. Every implementation task gets a `code-reviewer` pass
before commit. Agents run `nvm use` and Java 25, never read `.env`, stop every server and container they start, and
never run `scripts/infra.sh reset` or `docker compose down -v` on the dev project. Only one agent at a time uses ports
3000-3004, 8080-8084 or Docker. No README or screenshot tasks (owner decision: refreshed once after development); docs that describe behaviour change in the same
task. `tidy-followups` merges first (ADR 0021, Fleet V7): rebase on `main` before group 2 and renumber contract V7 or
billing V10 if it took them. Migration tests use the Postgres image pinned by the shared Testcontainers configuration.

## 1. Decision and event catalog

- [x] 1.1 [sonnet] `docs/adr/0022-vehicle-buyout.md` per design D1 to D5 and D9 (Status Proposed, Context, Decision,
  Consequences): sale before billing, Fleet as arbiter, `FinalInvoiceIssued` reused as the closing-invoice reply, the
  window and "until returned", the price (residual + voided principal without penalty + rent after the end, open
  invoices stay separate), `BUYING_OUT` and `CLOSED` with a `buyout` block, ids and dates only in events; ADR 0009,
  0012, 0016 and 0017 not edited. Catalog examples `docs/events/SellVehicle.json`, `VehicleSold.json`,
  `VehicleSaleRejected.json`, `ContractBoughtOut.json`. Verify: every relative link in the ADR resolves (`for l in
  $(grep -oE '\]\([^)#:]+' docs/adr/0022-*.md | cut -c3-); do test -e "docs/adr/$l" || echo "broken: $l"; done`
  prints nothing), `for f in docs/events/*.json; do jq -e . "$f" >/dev/null || echo "bad: $f"; done` prints nothing

## 2. Fleet service

- [x] 2.1 [sonnet][tester] fleet-service tests for the `fleet-vehicles` delta: `VehicleSaleTests` (every outcome of
  "Sell a vehicle for a buyout" incl. a swapped-out car seeded by SQL, the repeat for the same contract, the
  return/sale and swap/sale races from two threads, `soldOn` on detail and list, nothing moves a sold car, event
  fields against the catalog, rollback by a failing outbox insert (spy on `OutboxWriter`), malformed `SellVehicle`
  without `buyoutDate`, the same `SellVehicle` twice, logs without payload); a V7-to-V8 migration test per design D7
  (named `vehicle_sale_shape_check` in `pg_constraint`, rejected shapes). Verify: red
- [x] 2.2 [sonnet] Implement design D7: V8 migration, `SellVehicle` in the listener and `VehicleCommand`,
  `VehicleReservations.sell`, the replies, `soldOn` on `VehicleResponse`; a test that writes
  `frontend/fixtures/vehicle-sold.json` when `ERP_WRITE_FIXTURES=1`, run once, formatted with `pnpm -C frontend
  format` and committed. Update `docs/modules/fleet.md` (lifecycle diagram `LEASED --> SOLD: SellVehicle (buyout)`,
  the command table, `soldOn`, the races) and `docs/domain.md` vehicle status diagram and the paragraph under it.
  Verify: all fleet-service tests green, the fixture is in the commit, `scripts/test-affected.sh`

## 3. Contract service

- [x] 3.1 [sonnet][tester] contract-service `ContractBuyoutTests` for `vehicle-buyout` and the `contracts` and
  `observability` deltas: settable clock in Berlin (window edges 2030-11-30 / 2030-12-01, 2030-11-30T23:30Z, the
  clamped 2028-02-29 window, after the end), check order and roles, stale and parallel requests, cancel of
  `BUYING_OUT`, `VehicleSold` / `VehicleSaleRejected` / late answers / duplicates / malformed replies (test producer
  on `fleet.vehicle-events`), return during `BUYING_OUT`, swap during `BUYING_OUT` (back to `SIGNED`, block cleared),
  swap then an immediate second buyout of the new car then the late `NOT_HELD` for the old car (changes nothing), close on `FinalInvoiceIssued` without
  `ReleaseVehicle` (test producer on `billing.billing-events`), `buyout` and `buyoutFrom` on the detail and for a
  `billing-service` token, the `BUYING_OUT` filter, `SellVehicle` and `ContractBoughtOut` fields against the catalog,
  rollback, the gauge; a V6-to-V7 migration test (named checks, rejected shapes incl. a buyout block with a
  `return_id`). Update existing tests that build `ReplyEvent` or the gauge expectation for the new shapes. Verify: red
- [x] 3.2 [sonnet] Implement design D6: V7 migration, `BuyoutRequest`, `ContractService.buyout`, the security
  matcher, `Outbox.sell`, the reply branches in `VehicleEventListener` / `ReplyEventHandler` / `ContractReplies`,
  `buyout` and `buyoutFrom` on `ContractResponse`, the gauge; a test that writes
  `frontend/fixtures/contract-buying-out.json` and `contract-bought-out.json` when `ERP_WRITE_FIXTURES=1`, run once,
  formatted and committed. Update `docs/modules/contracts.md` (endpoint, statuses, a "Vehicle buyout" section with
  the reply table and a "Stuck buyout" subsection with the runbook of design D12: wait for Billing's ERROR line,
  Fleet check, fix, outbox insert; verified by running it once with `COMPOSE_PROJECT_NAME=erp-lab-test` exported,
  never against the dev project `erp-lab`), `docs/domain.md` contract state diagram, and `docs/security.md`
  (roles row "Contracts: buy out", event fields, Known limits). Verify: all contract-service tests green, the
  fixtures are in the commit, `scripts/test-affected.sh`

## 4. Billing service

- [x] 4.1 [sonnet][tester] Billing tests for `buyout-invoice` and the `billing` and `swap-invoice` deltas:
  `BuyoutInvoiceTests` through Kafka with the contract stub extended by `buyout`, `residualValue` and `BUYING_OUT`
  (every row of design D3's table, 47 still `SCHEDULED` on the window start (not voided), 48 `SCHEDULED` on a buyout
  dated 2031-01-01 (not voided, no rent), a buyout dated 2030-12-10 handled 2030-12-19 after 48 was issued (7200.00),
  rent from `monthlyPayment` not the last row, 47 overdue with a fee, zero residual, the 300.15 half-even rent, handled two days
  late, the job race with a latch, two events in parallel, 503 then 200, 404 and every failed check with the ERROR
  line, duplicates and malformed events, the row-count mismatch skipped and a 503 retried, a `ContractReturned` for a
  contract with a `BUYOUT` invoice (no reply, ERROR), a lost insert against the other closing kind, late fees capped
  at 748.00, kind `BUYOUT` and `buyout` in the find API);
  `FinalChargeTest` for `rent`; a late `ContractSigned` read as `BUYING_OUT`; a swap invoice for a `BUYING_OUT`
  contract; a V9-to-V10 migration test (renamed checks keep their names, `invoice_buyout_shape_check` and
  `invoice_closing_idx` in the catalog, rejected shapes incl. a second closing invoice and a penalty on a `BUYOUT`
  row, existing rows unchanged). Verify: red
- [x] 4.2 [sonnet] Implement design D8: V10 migration, `ContractClient` and `ContractData`, `FinalCharge.rent`, `returnedKnown`
  and both lost-insert lookups over `FINAL` and `BUYOUT`, the retry/skip split of design D8, the
  `ContractBoughtOut` listener branch and handler with `CreditBalance.lock`, `buyout` in `InvoiceResponse`; a test
  that writes `frontend/fixtures/invoice-buyout.json` and `invoice-buyout-late.json` when `ERP_WRITE_FIXTURES=1`, run
  once, formatted and committed. Update `docs/modules/billing.md` (state diagram `SCHEDULED --> VOID:
  ContractBoughtOut`, a "Buyout invoice" section with the formula, the D3 table and the races),
  `docs/architecture.md` (event list) and `docs/domain.md` (scenario 5 "Vehicle buyout" with the sequence diagram,
  glossary "Buyout", out-of-scope "Resale to third parties"). Verify: all billing-service tests green, the fixtures
  are in the commit, `scripts/test-affected.sh`

## 5. Remotes

- [x] 5.1 [sonnet][tester] Vitest and Playwright for `contracts-ui` "Buy out from the detail", "Follow a buyout on
  the detail" and the changed list and closed view (fake clock for the Berlin date, dialog by role and name, poll),
  `billing-ui` "Buyout invoices in the list and detail", `fleet-ui` "A sold vehicle shows its sale"; `@audit` entries
  for every state of the `accessibility` delta. Stubs from `contract-buying-out.json`, `contract-bought-out.json`,
  `invoice-buyout.json`, `invoice-buyout-late.json` and `vehicle-sold.json`. Verify: red
- [x] 5.2 [sonnet] Implement the contracts part of design D10 (dialog per ADR 0019, poll, messages, filter and status
  label, closed view). Update the Screens and Accessibility sections of `docs/modules/contracts.md` and
  `docs/accessibility.md` (the buyout dialog and its messages). Verify: contracts unit and e2e tests green (audit
  included), `pnpm -C frontend lint`, `pnpm -C frontend typecheck`
- [x] 5.3 [sonnet] Implement the billing part of design D10 (list label, "Buyout invoice", the Buyout section).
  Update the Screens section of `docs/modules/billing.md`. Verify: billing unit and e2e tests green (audit included),
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck`
- [x] 5.4 [sonnet] Implement the fleet part of design D10 ("Sold on {date} (buyout)", no actions on a sold car).
  Update the Screens section of `docs/modules/fleet.md`. Verify: fleet unit and e2e tests green (audit included),
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck`

## 6. Full stack

- [x] 6.1 [sonnet][tester] Run `scripts/infra.test.sh --app` once as a baseline, then add
  `vehicle_buyout_through_the_shell` per design D11 (backdating only in the `erp-lab-test` project) with the 409
  outside the window, the 403 for `fleet` and the 409 for a return of the sold car; add the pre-window browser check
  to `frontend/stack-e2e/e2e/stack.spec.ts`. Verify: the tester writes the tests and runs them; they
  must pass, since groups 2 to 5 already implement the behaviour and no implementation task follows. A failure goes
  back to the owning implementer task, then the orchestrator reruns `scripts/infra.test.sh --app` and the stack-e2e
  test until green; no `erp-lab-test` containers remain

## 7. Checks

- [x] 7.1 [sonnet] Security review of the branch: role checks on the buyout before validation, `fleet-manager` still
  without Contracts or Billing access, `SellVehicle`/`VehicleSold`/`VehicleSaleRejected`/`ContractBoughtOut` carry
  only their catalog fields (no amount, residual, name or VIN), no amounts or names in logs and problem details, the
  residual bound in Billing's read check, the new fixtures hold no real data, `docs/security.md` matches. Findings are
  recorded here and committed as `docs(buyout): record security review findings`; each fix becomes its own
  `[sonnet][tester]` then `[sonnet]` `fix:` task with a test. Verify: findings listed here
  Findings (security review, 2026-12-04, backend only):
  - none at medium severity or above. Checked and clean: `/api/contracts/*/buyout` sits in the sales/admin matcher
    before `denyAll` (`contract/security/SecurityConfig.java:44`) and the 422/404/409 order lives in the service after
    authorization (`ContractService.java:162-187`); `fleet-manager` appears in no Contracts or Billing matcher and
    Billing/gateway security is untouched; the four event docs and their producers (`contract/messaging/Outbox.java`,
    `fleet/messaging/Outbox.java:reply`) carry ids, `buyoutDate` and a whitelisted `reason` only; new log lines carry
    ids, offsets and the whitelisted reason only (`ContractReplies.java` saleRejected, `ContractEventHandler.java`,
    `ContractEventListener.java:boughtOut`); Billing residual read check is a plain-decimal string, 0..list price
    (`ContractClient.java:residual`); buyout and sale dates are bounded to 1970..2200; new SQL is parameterized; dedupe
    is by `eventId` in the same transaction; new fixtures use fictional names and non-real VINs; `docs/security.md`
    matches the code.
  - low (info): `ContractResponse.buyout.requestedBy` exposes the sales username to every Contracts reader
    (accountant, credit-officer); same exposure as `signedBy`, so no change proposed.
  - UI pass: no findings above Info. The buy-out opener and dialog show only for sales and admin on `SIGNED` with
    `buyoutFrom` reached, matching the API matrix; the POST goes through `apiFetch` (CSRF header) with `{version}`
    only; dialog errors are fixed strings; the "Buyout invoice" link is `encodeURIComponent(finalInvoiceId)` on a
    same-origin path, and `ContractReplies.finalInvoiced` stores the `BUYOUT` invoice id there; no
    `dangerouslySetInnerHTML`, `console.*`, storage or data in URLs; the `BUYING_OUT` poll reuses the bounded 1 s / 30 s
    timer; fixtures hold stub data only. Info: `buyout.date` is shown as an ISO date, not through `berlinDate`.
- [x] 7.2 [orchestrator] Edit the `CLAUDE.md` "Sagas" line per design D12 (owner approved in chat 2026-12-04) and
  commit as `docs: add the buyout saga to CLAUDE.md`. Verify: the approval is noted in the PR description,
  `git diff CLAUDE.md` shows only that line
- [x] 7.3 [orchestrator] Run `./gradlew test --rerun-tasks`, `scripts/test-affected.sh --full`,
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck` and `scripts/infra.test.sh --app`; no commit, the results go
  into the PR description. Verify: all pass and nothing is left running

## Workflow follow-up

- Push `add-vehicle-buyout` and open a PR into `main`. The owner merges. Then archive; ADR 0022 becomes Accepted at
  merge.
