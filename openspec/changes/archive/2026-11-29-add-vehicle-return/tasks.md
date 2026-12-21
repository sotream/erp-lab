# Tasks

Each task is one Conventional Commit on branch `add-vehicle-return`, committed by the orchestrator with explicit
paths only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit
tester files; a test that looks wrong goes back to the tester. Every implementation task gets a `code-reviewer` pass
before commit. Agents run `nvm use` and Java 25, never read `.env`, stop every server and container they start, and
never run `scripts/infra.sh reset` or `docker compose down -v` on the dev project. Only one agent at a time uses ports
3000-3004, 8080-8084 or Docker. No README or screenshot tasks (owner decision); docs that describe behaviour change in
the same task. Groups 2 to 4 are one backend service each and run in this order (each consumes the previous one's
events).

## 1. Decision and event catalog

- [x] 1.1 [sonnet] `docs/adr/0012-vehicle-return-saga.md` per design D12 (orchestrator and steps, inspection in Fleet
  with `startDate` on `ReserveVehicle` and the rejected Fleet service account, vehicle stays `LEASED`, Billing computes
  and reads the return over REST, no amounts or free text in events, started months and whole km, no compensation
  after the inspection, the stuck-saga limit (accepted by the owner), the early return that voids later installments
  while the started month counts for the allowance, and under "Related decisions" the reached ADR 0011 trigger for
  the shared messaging module with the owner's approval to defer the extraction to its own change); catalog examples `docs/events/VehicleReturned.json`, `ContractReturned.json`,
  `FinalInvoiceIssued.json`, and `startDate` added to `docs/events/ReserveVehicle.json`. Verify: every relative link
  resolves (`for l in $(grep -oE '\]\([^)#:]+' docs/adr/0012-*.md | cut -c3-); do test -e "docs/adr/$l" || echo
  "broken: $l"; done` prints nothing), `for f in docs/events/*.json; do jq -e . "$f" >/dev/null || echo "bad: $f";
  done` prints nothing, `pnpm -C frontend lint`

## 2. Fleet service

- [x] 2.1 [sonnet][tester] fleet-service tests for every `vehicle-return` scenario and the changed `fleet-vehicles`
  requirements: `VehicleReturnTests` (test JWTs with and without `preferred_username`, a `billing-service` token, the
  settable clock in Europe/Berlin, the check order, the parallel 201/409 race from two threads, string and number
  amounts, the malformed bodies and the `odometerKm` 2000000/2000001 boundary of "Return input is validated" (no
  echoed value), the return readers per role, the event field set against `docs/events/VehicleReturned.json`,
  rollback, log capture without damage texts or amounts), a V3-to-V4 migration test per design D5 (a lease from
  before this change: `leaseStartDate` null, handover km = mileage at migration, return accepted before the contract
  start), and additions to `VehicleReservationTests` (lease start and handover km, command without
  `startDate`, repeated reserve, km between reserve and start counted as driven, release completing the return, the duplicate release, malformed `startDate`, leased
  again after a return). Verify: red
- [x] 2.2 [sonnet] Implement design D5: V4 migration, reserve and release changes, listener `startDate`, return API
  and read API, the `billing-service` matcher, `returnId` on the outbox reply, `leaseStartDate` and `returnId` on the
  vehicle response; a test that writes `frontend/fixtures/vehicle-return.json` and `vehicle-returning.json` when
  `ERP_WRITE_FIXTURES=1`, run once, formatted with `pnpm -C frontend format` and committed with the task. Update
  `docs/modules/fleet.md` (return API with curl examples, rules, check order, errors, the lifecycle note that a
  returned car stays `LEASED` until the close, handover km taken at reserve so km before the start count as driven,
  leases signed before this change) and `docs/security.md` (roles rows "Fleet: record a return" and "Fleet: read a
  return" for fleet-manager, accountant and admin, `billing-service` on `GET /api/fleet/returns/{id}` only; damage
  text may hold personal data, is stored in Fleet and copied into Billing, with no retention rule; a Known limits line
  for a forged `VehicleReturned`). Verify: all fleet-service tests
  green, the fixture files are in the commit, `scripts/test-affected.sh`

## 3. Contract service

- [x] 3.1 [sonnet][tester] contract-service `ContractReturnTests` for "Vehicle returned", "Contract closed after the
  final invoice", "Billing replies are applied once", "Contract shows its return" and the changed `contracts`
  requirements (cancel 409 for `RETURNING` and `CLOSED`, list filter, settled and late replies, malformed
  `VehicleReturned`, `startDate` on `ReserveVehicle`, `ContractReturned` fields against the catalog, rollback, the
  reserved-then-returned burst): test producer on `fleet.vehicle-events` and `billing.billing-events`, test consumers
  on `fleet.vehicle-commands` and `contract.contract-events`, a `billing-service` JWT for the detail. Verify: red
- [x] 3.2 [sonnet] Implement design D6: V4 migration, statuses, `startDate` in `ReserveVehicle`, `ContractReturned`,
  the `VehicleReturned` branch, the `billing.billing-events` topic bean and listener, the close with `ReleaseVehicle`,
  response fields. Update `docs/modules/contracts.md` (statuses, return saga table, events, and a "Stuck return"
  subsection: a skipped `ContractReturned` leaves the contract `RETURNING` and the vehicle `LEASED` with an open
  return, Billing logs one ERROR with topic, partition, offset and contract id, there is no automatic fix) and a Known
  limits line in `docs/security.md` for a forged `FinalInvoiceIssued` (closes a `RETURNING` contract and frees its
  car). Verify: all contract-service tests green,
  `scripts/test-affected.sh`

## 4. Billing service

- [x] 4.1 [sonnet][tester] `FinalChargeTest` (pure function with every number of the "Months of use", "Km allowance
  and excess mileage" and "Excess-mileage charge" scenarios) and `FinalInvoiceTests` for the rest of `final-invoice`
  and the changed `billing` requirements: the JDK `HttpServer` stub extended with `/api/fleet/returns/{id}` (canned
  worked-example return, 503, 401, 404 "Return not found", another contract or vehicle, a bad body) and a `RETURNING`
  or `CLOSED` contract, the settable clock (issued later than the return), voiding incl. the issued-before-return and
  due-on-return cases, the void-versus-job race with latch and row lock, the zero-amount `PAID` invoice and its 409
  payment, late fees on a final invoice through the job (958.05 and 4.95), the outbox reply with a test consumer on
  `billing.billing-events` and its field set against `docs/events/FinalInvoiceIssued.json`, duplicates and malformed
  events, a second `ContractReturned` answered without any read, the skip logged at ERROR, `ContractSigned` for a
  `CLOSED` contract, `kind` and `final` in the find API; and a V1-to-V2 migration test per design D7 (row kind,
  named constraints in `pg_constraint`, rejected shapes). Verify: red
- [x] 4.2 [sonnet] Implement design D4, D7 and D8: V2 migration, `FinalCharge`, outbox and relay copy, `FleetClient`
  with the shared answer handling, the `ContractReturned` handler, widened contract statuses, `FLEET_SERVICE_URL` in
  `application.yml`, API fields; a test that writes `frontend/fixtures/invoice-final.json` when
  `ERP_WRITE_FIXTURES=1`, run once, formatted and committed. Update `docs/modules/billing.md` (final invoice, the
  formula with the worked example, voiding, dates, zero amount, late fees, the return read and its answer table, the
  reply event, a late return after the term end earns a larger allowance and no extra rent), `docs/architecture.md`
  (topics `billing.billing-events` and the new types, Billing reads Fleet with its service token), `docs/domain.md`
  (contract and vehicle state diagrams, scenario 3 rewritten to the real steps with a sequence diagram, glossary
  "Final invoice" and "Excess mileage" match the rule) and the `docs/security.md` Known limits for the return events
  (Billing reads a forged return id and skips, leaving the saga stuck). Verify: all billing-service tests green, the fixture file is in the commit,
  `scripts/test-affected.sh`

## 5. Remotes

- [x] 5.1 [sonnet][tester] Vitest and Playwright for `fleet-ui` ("Record a return from the detail", "Follow a return
  to 'back in stock'" with fake timers and `page.clock` for the Berlin date), `contracts-ui` ("Returning and closed
  contracts", the changed list filter) and `billing-ui` ("Final invoices in the list and detail"), plus `@audit`
  entries for every state in the `accessibility` delta; stubs built from `frontend/fixtures/vehicle-return.json`,
  `vehicle-returning.json` and `invoice-final.json`. Verify: red
- [x] 5.2 [sonnet] Implement the fleet part of design D10 (`ReturnForm`, rules in `vehicle-rules.ts`, return panel,
  poll, `api.ts`); add the return form and panel to the Screens and Accessibility sections of
  `docs/modules/fleet.md`. Verify: fleet unit and e2e tests green (audit included), `pnpm -C frontend lint`,
  `pnpm -C frontend typecheck`
- [x] 5.3 [sonnet] Implement the contracts and billing parts of design D10; update the Screens sections of
  `docs/modules/contracts.md` and `docs/modules/billing.md`. Verify: contracts and billing unit and e2e tests green
  (audit included), `pnpm -C frontend lint`, `pnpm -C frontend typecheck`

## 6. Full stack

- [x] 6.1 [sonnet][tester] Run `scripts/infra.test.sh --app` once as a baseline, then add
  `vehicle_return_through_the_shell` (sign a contract starting today in Berlin, `fleet` records a return with one
  damage, wait up to 60 s for `CLOSED`, check vehicle, return and `FINAL` invoice amount), the 409 for a contract
  starting tomorrow, the 403s for `sales` and `fleet`, and a `docker compose config` check that billing-service has
  `FLEET_SERVICE_URL` and depends on fleet-service; add the browser flow to `frontend/stack-e2e` (fleet records the
  return, "Vehicle back in stock", accountant sees a "Final" invoice, then opens the closed contract in Contracts and
  follows "Final invoice" to Billing). Verify: only the new tests fail
- [x] 6.2 [haiku] Compose per design D11 (`FLEET_SERVICE_URL` and `depends_on: fleet-service` for billing-service,
  nothing for fleet-service). Verify: `docker compose config` shows both settings for billing-service and exits 0,
  then `scripts/infra.test.sh --app` exits 0 and no `erp-lab-test` containers remain (a
  wrong test goes back to the tester)

## 7. Checks

- [x] 7.1 [sonnet] Security review of the branch: roles on the return endpoints and their order before validation,
  `billing-service` reaches only `GET /api/fleet/returns/{id}` in Fleet and the contract detail, `fleet-manager` still
  has no Contracts or Billing access, event payloads carry ids and `startDate` only, no damage texts, km, amounts,
  names or tokens in logs, problem details or events, damage descriptions rendered as text (no HTML) in all three
  remotes, the new fixtures hold no real data, and what a forged `VehicleReturned` or `FinalInvoiceIssued` can do
  matches the Known limits in `docs/security.md`. Findings are recorded in this file under 7.1 and committed as
  `docs(return): record security review findings`, as in billing's 8.1; each fix becomes its own `[sonnet][tester] then [sonnet]` `fix:` task with a test, and the list
  goes into the PR description. Verify: findings listed here
  Code-review notes to weigh here: fleet `preferred_username` over 255 chars hits the generic 409 (cap it in the RECORDER rule; narrow the DataIntegrityViolation catch); the unqualified `id` in the `Vehicle.returnId` @Formula; billing `returnable()` has no year bound on the contract `startDate` (a pathological date retries forever)
  Backend and infra findings: boxed `Long` version compared by reference, so a vehicle at version ≥ 128 can never be
  returned (7.2); a fleet `ReserveVehicle` with a pathological `startDate` stalls the partition (7.3); billing
  `returnable()` has no year bound on the contract `startDate` (7.4); a `preferred_username` over 255 chars gives a
  misleading 409 and the integrity catch is too wide (7.5); the `Vehicle.returnId` @Formula is unpinned (7.6); docs miss
  host port 8081 with the dev secret and the accepted km numbers in the 422 detail (7.7). UI findings: none (no damage text in URLs or logs, rendered as text, fixed error strings)
- [x] 7.2 [sonnet][tester] then [sonnet] `fix:` fleet compares the return version by value. Test: a LEASED vehicle at
  version 200 is returned with version 200 (201) and refused with 199 (409). Verify: fleet-service tests
- [x] 7.3 [sonnet][tester] then [sonnet] `fix:` fleet skips a `ReserveVehicle` whose `startDate` year is outside
  1970..2200 before the transaction. Test: `+999999999-12-31`, `-999999999-01-01`, `+6000000-01-01` are skipped, the
  vehicle stays IN_STOCK and the next valid command is processed. Verify: fleet-service tests
- [x] 7.4 [sonnet][tester] then [sonnet] `fix:` billing `returnable()` requires the contract `startDate` year in
  1970..2200 and not after the return date. Test: `+999999999-01-01` and `-999999999-01-01` are skipped once (dedupe
  row, one ERROR line, no FINAL invoice) and the next event is processed. Verify: billing-service tests
- [x] 7.5 [sonnet][tester] then [sonnet] `fix:` the RECORDER rule also requires `preferred_username` ≤ 255 chars
  (403), and only a unique violation maps to 409 "already recorded". Test: a 256-char username gives 403 with no
  version bump and no outbox row; a non-unique integrity error is not reported as "already recorded". Verify:
  fleet-service tests
- [x] 7.6 [sonnet][tester] `test:` pin `returnId`: with two vehicles and an open return on one, list, detail and the
  filtered/sorted page give `returnId` for that one only. Verify: fleet-service tests
- [x] 7.7 [haiku] `docs/security.md`: extend the published-port limit to fleet-service 8081 (a host user with the
  default `erp-billing` secret can read damage text), and record that the 422 detail names the km reading (accepted:
  the caller sent it and the vehicle GET shows the current value). Verify: links resolve
- [x] 7.8 [orchestrator] Run `./gradlew test --rerun-tasks`, `scripts/test-affected.sh --full`,
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck` and `scripts/infra.test.sh --app`; no commit, the results go
  into the PR description. Verify: all pass and nothing is left running

## Workflow follow-up

- Push `add-vehicle-return` and open a PR into `main`. The owner merges. Then archive.
- Follow-up changes: extract the shared messaging module (ADR 0012), waiving late fees.
