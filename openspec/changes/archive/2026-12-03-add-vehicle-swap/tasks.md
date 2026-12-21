# Tasks

Each task is one Conventional Commit on branch `add-vehicle-swap`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit
tester files; a test that looks wrong goes back to the tester. Every implementation task gets a `code-reviewer` pass
before commit. Agents run `nvm use` and Java 25, never read `.env`, stop every server and container they start, and
never run `scripts/infra.sh reset` or `docker compose down -v` on the dev project. Only one agent at a time uses ports
3000-3004, 8080-8084 or Docker. No README or screenshot tasks (owner decision); docs that describe behaviour change in
the same task. Groups 2 to 4 are one backend service each and run in this order (each consumes the previous one's
events). `adopt-form-dialogs` merges first (it owns ADR 0019 and the `@erp/ui` `Dialog`): rebase on `main` before
group 5. `upgrade-postgres-19` also lands first: every migration test uses the Postgres image it pins (the shared
Testcontainers configuration), never a hardcoded tag. Where a tester task changes existing tests, those edits are the tester's, made from the specs; implementers
still never touch them.

## 1. Decision and event catalog

- [x] 1.1 [sonnet] `docs/adr/0020-vehicle-swap.md` per design D1 to D6 (Status Proposed, Context, Decision,
  Consequences). Context notes that ADR 0015 changed the Kafka premise of ADR 0008 and 0012 (SASL and per-topic ACLs
  instead of an open PLAINTEXT broker). Decision: Fleet swaps both cars in one transaction and contract-service
  orchestrates the follow-up; "active" decided in Fleet, compensation for any `CANCELLED` contract, a lease cannot
  reserve a car it swapped out; price band on the current car's `listPrice` in effective cents and the drift of
  chained swaps; a car that leaves a lease after an inspection with at least one damage goes to `IN_SERVICE`, for the
  swap and the return alike (owner decision; supersedes the "back `IN_STOCK`" end state of ADR 0012, which is not
  edited); cumulative excess over the lease with km carried in Fleet (capped at 2,000,000) and billed km deducted, no
  refund; vehicle facts (VIN, make, model, km, dates) may travel in events, amounts, names and free text never, with
  the rejected contract-service account; ADR 0008 and 0012 not edited. Catalog examples
  `docs/events/VehicleSwapped.json` and `docs/events/ContractVehicleSwapped.json`. Verify: every relative link resolves
  (`for l in $(grep -oE '\]\([^)#:]+' docs/adr/0020-*.md | cut -c3-); do test -e "docs/adr/$l" || echo "broken: $l";
  done` prints nothing), `for f in docs/events/*.json; do jq -e . "$f" >/dev/null || echo "bad: $f"; done` prints
  nothing

## 2. Fleet service

- [x] 2.1 [sonnet][tester] fleet-service tests for every `vehicle-swap` scenario and the `fleet-vehicles` and
  `vehicle-return` deltas.
  - `VehicleSwapTests`: test JWTs incl. a 256-char username and a `billing-service` token; the settable clock in
    Berlin; every step of the check order; band edges 21600.00/26400.00/21599.99/26400.01 and the cent band of
    24000.05; replacement unknown, same car and not in stock; the lease-km limit (2,000,000 accepted, 2,000,001 422);
    old car `IN_SERVICE` with a damage and `IN_STOCK` without; both vehicles after the swap; two swaps of one lease and
    the prior km; races from two threads (swap/return, swap/swap same version, two leases one replacement) and the
    swap/reserve race through the command topic; the read and its 404; readers per role; event fields against
    `docs/events/VehicleSwapped.json`; rollback by a failing outbox insert (spy on `OutboxWriter` that throws); logs
    without damage text or amounts.
  - List filters: the scenarios of "List vehicles by price".
  - Reserve and release: 0 carried km at reserve, carried km cleared at release, a return after a swap with `priorKm`
    7500, the swapped-out reserve rejected, the V1 → V2 → V1 holder still answered `VehicleReserved`, another
    contract's reserve accepted, a late release of a swapped-out car; release after a damaged return to `IN_SERVICE`,
    without damages to `IN_STOCK`, then `IN_SERVICE` → `IN_STOCK` by the status API; "Same release twice" for both
    cases; "Contract cancelled or closed" of the return check order (cancel and undamaged close `IN_STOCK`, damaged
    close `IN_SERVICE`).
  - Tests that need a swap before 2.2b exists (swapped-out reserve, V1 → V2 → V1, return after a swap with `priorKm`
    7500, late release of a swapped-out car) seed `vehicle_swap` rows and the vehicle's `lease_prior_km` by SQL, so
    2.2a can turn them green without the swap endpoint.
  - A V5-to-V6 migration test per design D4 (leased car gets prior km 0, existing returns prior km 0, named checks in
    `pg_constraint`, rejected shapes incl. lease km above 2,000,000 and a negative damages total; Postgres image pinned by
    `upgrade-postgres-19`, no hardcoded tag).
  - Existing tests changed for the new column and rule: `WriteFixtureTest` and `HolderCheckLoggingTests` (raw `LEASED`
    inserts set `lease_prior_km`), `VehicleMigrationTests`, and every assertion in `VehicleReturnTests`,
    `VehicleReservationTests` and `VehicleApiTests` that expects `IN_STOCK` after a release that completes a damaged
    return (now `IN_SERVICE`).

  Verify: red
- [x] 2.2a [sonnet] Implement the carried-km and release part of design D4: V6 migration (all tables and checks),
  `lease_prior_km` in reserve and release, `prior_km` on the return and `priorKm` on its response, the shared
  `afterInspection` rule used by release after a return, the swapped-out reserve rejection, the list price filters.
  Update `docs/modules/fleet.md`: the Lifecycle state diagram (`LEASED --> IN_SERVICE: ReleaseVehicle after a damaged
  return`), the `ReleaseVehicle` row of the Reserve and release table (`IN_SERVICE` after a damaged return, carried km
  cleared), the Return inspection paragraph (the close may end `IN_SERVICE`, then the manual move back), carried km,
  the list filters with a curl example. Update `docs/domain.md`: the vehicle status diagram (`Leased --> InService`
  and the `ReleaseVehicle` label), the paragraph under it, and scenario 3's steps and sequence diagram end state. Verify: the 2.1 tests for reserve, release, return, list and migration green, `scripts/test-affected.sh`
- [x] 2.2b [sonnet] Implement the swap part of design D4 and the Fleet part of D6: `SwapRequest`, `VehicleSwaps`
  (checks, guarded updates, the lease-km limit), swap and read endpoints, the `GET /api/fleet/swaps/*` matcher before
  `GET /api/fleet/**`, `Outbox` swap fields; a test that writes `frontend/fixtures/vehicle-swap.json` and
  `vehicle-in-stock-list.json` when `ERP_WRITE_FIXTURES=1`, run once, formatted with `pnpm -C frontend format` and
  committed with the task. Update `docs/modules/fleet.md` (swap API with curl examples, rules, check order, errors,
  the band and its drift) and `docs/security.md` (roles rows "Fleet: swap a vehicle" and "Fleet: read a swap",
  `billing-service` on `GET /api/fleet/swaps/{id}`, swap damage text like return damage text). Verify: all
  fleet-service tests green, the fixture files are in the commit, `scripts/test-affected.sh`

## 3. Contract service

- [x] 3.1 [sonnet][tester] contract-service `ContractSwapTests` for "Vehicle swapped", "A swap for a cancelled
  contract releases the replacement", "Swap replies are applied once", "Contract shows its swaps" and the changed
  "Contract events for Billing": test producer on `fleet.vehicle-events`, test consumers on `contract.contract-events`
  and `fleet.vehicle-commands`; unchanged price, payment and schedule; `version` one higher and a stale cancel 409;
  two swaps; swap then return in one burst; duplicate and same-`swapId` events; compensation for a contract cancelled
  by a user and by `system`; the mismatch ERROR line without payload; every malformed field;
  `ContractVehicleSwapped` fields against the catalog; rollback; `swaps` absent from the list and present for a
  `billing-service` token. Update existing tests that call `Outbox.event` or build `ReplyEvent` directly for the new
  signatures. The migration test uses the pinned Postgres image. Verify: red
- [x] 3.2 [sonnet] Implement design D7: V6 migration with its named checks, `VehicleSwapped` parsing,
  `ContractReplies.swapped` with the version bump and the compensation, `ContractVehicleSwapped` in the outbox, `swaps`
  on the detail; a test that writes `frontend/fixtures/contract-swapped.json` when `ERP_WRITE_FIXTURES=1`, run once,
  formatted and committed. Update `docs/modules/contracts.md` (swap step, events, history on the detail, `listPrice` is
  the leased price, a "Stuck swap" subsection: mismatch ERROR line, contract keeps the old car, no automatic fix) and
  `docs/security.md` Known limits (what a `fleet` principal can do with a forged `VehicleSwapped`). Verify: all
  contract-service tests green, the fixture file is in the commit, `scripts/test-affected.sh`

## 4. Billing service

- [x] 4.1 [sonnet][tester] Billing tests for `swap-invoice` and the `billing` and `final-invoice` deltas.
  - `FinalChargeTest` additions with every number of those scenarios (prior and billed km).
  - `SwapInvoiceTests`: the JDK `HttpServer` stub extended with `/api/fleet/swaps/{id}` (worked-example swap, 503,
    404 "Swap not found", another contract, a contract without the `swapId`, bad prior km, bad body); worked example
    607.50 with dates and `kmExcessBilled` 0; zero amount stores nothing; damages only; contract already `RETURNING`
    or `CLOSED`; two swaps in a burst; driving less after a billed swap; installments unchanged; late fees through the
    job; a waiver and a credit note leave `km_excess` and `km_excess_billed` unchanged and still count as billed; the
    return waiting on a swap held open in its transaction (latch); duplicates and malformed events; the skip ERROR
    line; `kind` `SWAP` and `swap` in the find API.
  - Final invoice: `priorKm` on the return (present, absent, -1, 2000001, "abc"); after a billed swap (37.50,
    `kmExcessBilled` 1250) and after a zero swap (no `kmExcessBilled`). These seed the earlier `SWAP` invoice rows by
    SQL (with `km_excess`, `km_excess_billed` and `swap_id`), so 4.2a can turn them green before the swap handler of
    4.2b exists.
  - A V8-to-V9 migration test per design D8 (renamed shape check, named checks in `pg_constraint`, rejected shapes:
    `swap_id` or `swap_date` on a non-SWAP row, a SWAP row without `months_of_use`, `km_allowance` or
    `km_excess_billed`; existing rows unchanged; Postgres image pinned by `upgrade-postgres-19`, no hardcoded tag).
  - Existing tests changed for the new `FinalCharge.compute` signature and the stub's return body
    (`FinalInvoiceTests`, `FinalInvoiceStoredTests`, `EarlyTermination*`, `Write*FixtureTest`).

  Verify: red
- [x] 4.2a [sonnet] Implement the final-invoice part of design D5 and D8: V9 migration, `FinalCharge` with prior and
  billed km, `priorKm` in the return read and check, `CreditBalance` and `lock` made `public`, `CreditBalance.lock` at the start of the
  `ContractReturned` transaction, `km_excess_billed` on FINAL rows and `final.kmExcessBilled` in the API; a test that writes
  `frontend/fixtures/invoice-final-after-swap.json` when `ERP_WRITE_FIXTURES=1`, run once, formatted and committed.
  Update `docs/modules/billing.md` (cumulative formula, final invoice with swaps, no refund). Verify: the 4.1
  final-invoice, `FinalChargeTest` and migration tests green, `scripts/test-affected.sh`
- [x] 4.2b [sonnet] Implement the swap-invoice part of design D8: `FleetClient.swap`, the `ContractVehicleSwapped`
  listener branch and handler with `CreditBalance.lock`, the `swap` block in `InvoiceResponse`; a test that writes
  `frontend/fixtures/invoice-swap.json` when `ERP_WRITE_FIXTURES=1`, run once, formatted and committed. Update
  `docs/modules/billing.md` (swap invoice, worked example, zero case, the swap read and its answer table, the lock),
  `docs/architecture.md` (event list, Billing reads swaps) and `docs/domain.md` (scenario 4 "Vehicle swap" with a
  sequence diagram, glossary "Vehicle swap" and "Excess mileage"). Verify: all billing-service tests green, the
  fixture file is in the commit, `scripts/test-affected.sh`

## 5. Remotes

Precondition: `adopt-form-dialogs` is merged and this branch is rebased on `main`.

- [x] 5.1 [sonnet][tester] Vitest and Playwright for `fleet-ui` "Swap a vehicle from the detail" (all scenarios, the
  dialog by role and name, Continue / Back / Confirm, errors inside the dialog, the cent band, paging through the
  filtered list, fake clock for the Berlin date) and the changed "Follow a return to 'back in stock'" (damaged return
  → "Vehicle sent to service"; update `test/return-follow.test.tsx`, `test/helpers.tsx` and the fleet e2e specs that
  expect "Vehicle back in stock" after the damaged worked-example return); `contracts-ui` "Swap history on the
  contract detail"; `billing-ui` "Swap invoices in the list and detail"; `@audit` entries for every state of the
  `accessibility` delta. Stubs from `vehicle-swap.json`, `vehicle-in-stock-list.json`, `contract-swapped.json`,
  `invoice-swap.json` and `invoice-final-after-swap.json`. Verify: red
- [x] 5.2 [sonnet] Implement the fleet part of design D10: `SwapForm` in the `@erp/ui` `Dialog` per ADR 0019, the
  damage rows shared with the return form, the cent band in `vehicle-rules.ts` (integer cents), `api.ts`
  (`swapVehicle`, `getSwap`, the filtered in-stock pages), the result on the detail, the "Vehicle sent to service"
  message in the return follow-up. Update `docs/modules/fleet.md` (the Return panel paragraph under Screens: "Vehicle
  sent to service" for `IN_SERVICE` beside "Vehicle back in stock"; the status-message list under Accessibility; the
  swap dialog and result) and `docs/accessibility.md` (the swap dialog, its confirmation step, the new status message). Verify: fleet unit and e2e
  tests green (audit included), `pnpm -C frontend lint`, `pnpm -C frontend typecheck`
- [x] 5.3 [sonnet] Implement the contracts and billing parts of design D10; update the Screens sections of
  `docs/modules/contracts.md` and `docs/modules/billing.md`. Verify: contracts and billing unit and e2e tests green
  (audit included), `pnpm -C frontend lint`, `pnpm -C frontend typecheck`

## 6. Full stack

- [x] 6.1 [sonnet][tester] Run `scripts/infra.test.sh --app` once as a baseline, then add
  `vehicle_swap_through_the_shell` (register an in-stock car within the band, sign a contract starting today, `fleet`
  swaps with +500 km and one damage of 420.00, check both vehicles, wait up to 60 s for the contract's new vehicle and
  history, `accountant` reads one `SWAP` invoice of 420.00), the 403 for `sales` and the 422 for a car 20 % more
  expensive; change the existing return flow to expect `IN_SERVICE` after its damaged return (`scripts/infra.test.sh`
  `vehicle_return_through_the_shell`, `frontend/stack-e2e/e2e/stack.spec.ts` "Vehicle sent to service"); add the
  browser swap to `frontend/stack-e2e`. Verify: the new and changed tests pass against the stack built from groups 2
  to 5 (no implementation task follows: there is no Compose change), and no `erp-lab-test` containers remain

## 7. Checks

- [x] 7.1 [sonnet] Security review of the branch: roles on the swap endpoints and their order before validation,
  `billing-service` reaches only the return and swap reads in Fleet, `fleet-manager` still has no Contracts or Billing
  access, the list price filters reject malformed input without echoing it, `VehicleSwapped` carries only the catalog
  fields and `ContractVehicleSwapped` ids only, no damage text, amounts, names or tokens in logs, problem details or
  events, the 422 band detail shows only list prices, damage text rendered as text in all three remotes, the new
  fixtures hold no real data, `docs/security.md` matches. Findings are recorded in this file under 7.1 and committed as
  `docs(swap): record security review findings`; each fix becomes its own `[sonnet][tester] then [sonnet]` `fix:`
  task with a test. Verify: findings listed here
  Findings 2026-12-02 (no blockers): one should-fix — Fleet `ApiExceptionHandler` answers a query parameter that does
  not convert with `invalid value '<raw>'`, so `minListPrice=abc` is echoed in the 400 body (tasks 7.1a/7.1b). Minor:
  `docs/security.md` omits `GET /api/fleet/swaps/{id}` from the billing-service reach and the forged `VehicleSwapped`
  for a `CANCELLED` contract (a harmless `ReleaseVehicle`, Fleet releases only the holder); the swap 404 echoes the raw
  path id like the return (fixed with 7.1b). "Olena Koval" in the swap fixtures is the project's existing synthetic
  demo customer, not real data: kept. Verified without findings: 401/403 before 400/404/409/422 on both swap
  endpoints; billing-service limited to the return and swap reads; fleet-manager still without Contracts or Billing
  access; parameterized price filters; `VehicleSwapped`/`ContractVehicleSwapped` carry only the catalog fields; no
  damage text, amounts or names in logs, problem details or events; the 422 band shows list prices only; damage text
  rendered as text in all three remotes; `OutboxWriter` serializes with Jackson; idempotency via `processed_event`,
  the swap primary key and `invoice_swap_idx`. Known limit: a compromised `fleet` principal can forge `VehicleSwapped`.
- [x] 7.1a [sonnet][tester] Fleet tests: a list request with `minListPrice` (and `status`) set to a marker value that
  does not convert answers 400 and the body does not contain the marker; `POST /api/fleet/vehicles/{unknown}/swap`
  and the return equivalent answer 404 without the path id in the body. Verify: red
- [x] 7.1b [sonnet] `fix(fleet): do not echo rejected input`: `ApiExceptionHandler` answers a generic "invalid
  value" naming the parameter only; the swap and return 404s say "Vehicle not found"; `docs/security.md` adds
  `GET /api/fleet/swaps/{id}` to the billing-service reach and the forged `VehicleSwapped` on a `CANCELLED`
  contract. Verify: 7.1a green, fleet suite green
- [x] 7.2 [orchestrator] Run `./gradlew test --rerun-tasks`, `scripts/test-affected.sh --full`,
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck` and `scripts/infra.test.sh --app`; no commit, the results go
  into the PR description. Verify: all pass and nothing is left running

## Workflow follow-up

- Push `add-vehicle-swap` and open a PR into `main`. The owner merges. Then archive; ADR 0020 becomes Accepted at
  merge.
- Possible follow-up: price band against the leased price (stored on the vehicle).
