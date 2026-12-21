# Tasks

Each task is one Conventional Commit on branch `tidy-followups`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written, except 4.1 (it tightens a
green test). Implementers never edit tester files; a test that looks wrong goes back to the tester. Every
implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use` and Java 25, never read `.env`,
stop every server and container they start, and never run `scripts/infra.sh reset` or `docker compose down -v` on the
dev project. No README or screenshot tasks. No Flyway task: no release newer than 13.13.0 exists (proposal).

## 1. Lease list price

- [x] 1.1 [sonnet][tester] `test(fleet): pin the lease list price and the band on it`. From the `fleet-vehicles`
  requirement "A leased vehicle keeps its lease list price" and the `vehicle-swap` requirements "The
  replacement is like for like" (modified) and "The replacement inherits the lease list price": `VehicleReservationTests` (reserve sets it, the holder's repeated reserve keeps it,
  release with and without an open return clears it, non-leased reads null), `VehicleSwapTests` (replacement takes
  over, old car null, band after an earlier swap incl. 29000.00 rejected, existing band edges still hold), a new
  V6-to-V7 migration test modelled on `VehicleSwapMigrationTests` (`PreV7Data` at target 6: a never-swapped lease, a
  lease swapped once, one swapped twice, one swapped V1 → V2 → V1, a never-swapped lease with an open return, in-stock
  rows, each swap with a distinct explicit `recorded_at`; then the backfill of every spec scenario, the check named
  `vehicle_lease_list_price_check` and its three rejected shapes). Every test that writes a `LEASED` row by SQL into
  the latest schema sets `lease_list_price`: `VehicleReservationTests.swapBySql` (old car `lease_list_price = null`,
  replacement set to the old car's value), the SQL in `VehicleReturnTests`, `VehicleSwapTests`, `VehicleApiTests`,
  `HolderCheckLoggingTests`, `VehicleSwapMigrationTests`, `WriteFixtureTest`, `WriteSwapFixtureTest`, and any other
  the tester finds. Verify: red on the new cases (missing
  column or field), the rest compiles
- [x] 1.2 [sonnet] `feat(fleet): price the swap band on the lease list price`. `V7__lease_list_price.sql` per design
  D2; `Vehicle.leaseListPrice`, reserve, release and both swap updates per D1; the band uses the old car's
  `leaseListPrice`; `VehicleResponse.leaseListPrice`, null-safe, per D3. Regenerate `frontend/fixtures` with
  `ERP_WRITE_FIXTURES=1` and prettier (`vehicle-returning.json` gains `leaseListPrice`). Docs: ADR 0021 per D5 (also the
  library unit-test note), `docs/domain.md` (link ADR 0021 in the vehicle swap section), `docs/modules/fleet.md` (price band paragraph rewritten on the lease list price, the drift sentence removed; vehicle
  fields; reserve and release clear/set it). Verify: `./gradlew :services:fleet-service:test` green,
  `scripts/test-affected.sh`
- [x] 1.3 [sonnet][tester] `test(fleet-ui): band from the lease list price`. From the modified `fleet-ui` requirement "Swap
  a vehicle from the detail": update the existing swap tests in `test/swap.test.tsx` and `e2e/swap.spec.ts` (every
  leased vehicle has `leaseListPrice`, band line now "Price band: … EUR, from the leased price …"), add the cases
  for list price 26400.00 with `leaseListPrice` 24000.00 (text and request bounds) and the missing case, and give
  every `LEASED` vehicle in `test/helpers.tsx` a `leaseListPrice`. Verify: red on the band text
  and the 26400.00 request bounds
- [x] 1.4 [haiku] `feat(fleet-ui): state the band from the leased price`. Per design D4: `Vehicle.leaseListPrice`
  in `api.ts`, `SwapForm` prop renamed `leaseListPrice`, `Detail.tsx` passes `v.leaseListPrice ?? ''`, the band line
  text. Update the swap dialog paragraph of `docs/modules/fleet.md` (the band line and where the band comes from).
  Verify: `pnpm -C frontend --filter fleet test` and `pnpm -C frontend --filter fleet test:e2e` green,
  `scripts/test-affected.sh`

## 2. Fleet 404s without the id

- [x] 2.1 [sonnet][tester] `test(fleet): 404 bodies do not echo the id`. From the `fleet-vehicles` requirement
  "Not-found answers do not echo the id": for `00000000-0000-0000-0000-00000000abcd` and `not-a-uuid-4711`, GET
  vehicle, status change, mileage, return and swap (valid bodies, an allowed role) answer 404 "Vehicle not found";
  GET return and GET swap answer "Return not found" / "Swap not found"; the whole response text contains neither
  `abcd` nor `4711` (extend `VehicleApiTests.unknownId`, `VehicleReturnTests`, `VehicleSwapTests`). Verify: red on
  the lookup detail and on the id in `instance`
- [x] 2.2 [sonnet] `fix(fleet): answer 404 without the id`. One `VehicleService.notFound(detail, collection)` per
  design D6, used by `VehicleService.get`, `VehicleReturns` (record, get) and `VehicleSwaps` (record, get); the old
  `notFound(id)` is removed. Update the 404 row of `docs/modules/fleet.md` (one detail per resource, no id in the
  body). Verify: `./gradlew :services:fleet-service:test` green, `scripts/test-affected.sh`

## 3. Event field values

- [x] 3.1 [sonnet][tester] `test(messaging): pin the allowed event field values`. From the `messaging` requirement
  "Event field values are text, numbers or booleans": `services/messaging/src/test/java/lab/erp/messaging/
  OutboxWriterTest.java` per design D7 (accepted String, Integer, Long, BigDecimal, Boolean with the JSON types in
  the payload; refused UUID, LocalDate, List, Map with `IllegalArgumentException` naming the field and the type,
  not the value; null refused naming the field; every refused case
  `verifyNoInteractions(jdbc)`). Verify: `./gradlew :services:messaging:test` red on the refused cases
- [x] 3.2 [sonnet] `fix(messaging): accept only text, number and boolean field values`. The check and Javadoc per
  design D7; confirm with a grep that every `OutboxWriter.append` caller passes only `String` and `int` values (the
  three `Outbox` facades). Add one sentence to the `services/messaging` paragraph of `docs/development.md`. Verify:
  `./gradlew :services:messaging:test` green, `scripts/test-affected.sh` (runs the dependents of `messaging`)

## 4. Contract log position test

- [x] 4.1 [sonnet][tester] `test(contract): match the literal log position in signing tests`. Per design D8:
  `ContractSigningTests.assertLogsPosition` uses the body of `ContractSwapTests.assertLogsPosition`. Verify:
  `./gradlew :services:contract-service:test --tests '*ContractSigningTests'` green, and a temporary local edit of
  the expected offset to a prefix of the real one (not committed) makes it fail

## 5. Checks

- [x] 5.1 [orchestrator] Run `scripts/test-affected.sh --full` and
  `npx -y @fission-ai/openspec validate tidy-followups --strict`; no commit, the results go into the PR description.
  Verify: both pass and nothing is left running

## Workflow follow-up

- Archive the change after the owner merges the PR.
