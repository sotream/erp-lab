## Why

Development is complete. The owner deferred the README and the screenshots to this point, so neither shows the
vehicle buyout (ADR 0022) or ADRs 0021 and 0022, and the README still says "three sagas". Some loose ends remain from
the last changes:

- `frontend/fixtures/vehicle-return.json` predates `priorKm` (added by `add-vehicle-swap`). Its writer test was not
  rerun when `tidy-followups` regenerated `vehicle-returning.json` from the same test.
- Twelve main specs still carry the archive placeholder Purpose ("TBD - created by archiving change …"). `openspec
  validate --specs` warns on each and says to edit the main spec directly: a delta's `## Purpose` is read only when a
  capability is created.
- Two checks failed once in the buyout change's final run and passed on rerun:
  - `scripts/infra.test.sh --app` `clean_start`: "scripts/infra.sh up exited non-zero". The harness sends the
    command's output to `/dev/null`, so nothing showed why.
  - `frontend/stack-e2e` "Full stack in containers": `shellCsp.length` was 0. The only response at exactly
    `${shell}/` comes from the post-logout redirect. The signed-out shell leaves it for Keycloak at once, and the test
    reads its headers in a fire-and-forget async `response` listener. The final assertion can run before that read
    has pushed anything, or after the read failed silently because the page had already navigated away.

## What Changes

- **Buyout screenshots.** `pnpm -C frontend screenshots` also captures `contract-buyout-dialog.png` (the "Buy out
  vehicle" dialog open on a signed contract, sales) and `invoice-buyout.png` (a buyout invoice with its "Buyout"
  section, accountant). Both are 1440x900, from the shared fixtures, with the fixed clock 2031-01-12 (after the
  contract end, so the buyout is offered). All sixteen PNGs are regenerated once. The determinism, failure and
  signed-in header checks cover the new files.
- **README** describes the current system: four sagas (signing, return, swap, buyout), buyout in the module table
  and the feature list, a gallery of eight screenshots (the six current ones and the two buyout shots), the ADR list
  up to 0022, and `scripts/infra.sh seed`. Every claim is checked against the code and the guides.
  `docs/development.md` (Screenshots section) and the Contracts and Billing module guides list the new screens.
- **Fixture.** `vehicle-return.json` is regenerated from the fleet `WriteFixtureTest` (`ERP_WRITE_FIXTURES=1`) and
  gains `priorKm: 0`. `vehicle-returning.json` comes from the same test and gains `soldOn: null`. The fleet remote's
  tests that read them stay green.
- **Spec purposes** (owner approved in chat 2026-12-05). The twelve placeholder Purposes in `openspec/specs/` are replaced by one or two real sentences
  each, written from the spec's requirements. This is the only direct edit of `openspec/specs/` in this change. OpenSpec
  gives no other way to set a Purpose, and archive commits have already written Purposes this way.
- **Flaky checks, diagnostics and root cause only, no retries.**
  - `scripts/infra.test.sh`: when `scripts/infra.sh` fails, the shared `infra` helper prints the failing command and
    the tail of its output, with secret-looking lines dropped, before failing. This covers `clean_start` and every
    other caller.
  - `frontend/stack-e2e/e2e/headers.spec.ts`: the shell policy is read from the shell document loaded after sign-in
    (`/?login=ok`, the page then stays), awaited with `waitForResponse` before the next step. The fire-and-forget
    listener goes. The document after sign-out is no longer checked; `GET /` is still checked by the harness.

**Dropped from the owner's list, with reasons:**

- *Buyout date format in Contracts.* `buyout.date` and `buyoutFrom` are calendar dates that the server already
  computes in Europe/Berlin (`YYYY-MM-DD`). `berlinDate` converts an instant to a Berlin calendar date and prints the
  same `YYYY-MM-DD`. Passing a date through it changes no visible character, and the cancel panel shows a time, so the
  panels already look alike. A test written first could not fail, so no task.
- *Contracts `@audit` flake ("detail signed before the buyout window as sales").* Every audit helper already throws
  with the failing rule, help text and node HTML, and Playwright keeps a trace on failure. Nothing is missing to
  capture. The final checks task keeps the run's log and `test-results/` if it fails again.

Out of scope: new screenshots for the closed-by-buyout contract and the sold vehicle (each is a single line on an
existing page), a BUYOUT row in the Billing list screenshot, any UI, service, API or schema change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `ui-screenshots`: the buyout dialog and the buyout invoice are captured.

## Impact

- `frontend/screenshots/capture.mjs`, `frontend/screenshots/test/screenshots.test.mjs`, `docs/screenshots/*.png`.
- `README.md`, `docs/development.md`, `docs/modules/{contracts,billing}.md`.
- `frontend/fixtures/vehicle-return.json`, `frontend/fixtures/vehicle-returning.json` (generated, no hand edits).
- `openspec/specs/*/spec.md` Purpose sections of `contracts`, `contracts-ui`, `credit-applications`, `credit-notes`,
  `customers`, `customers-ui`, `early-termination`, `fee-waiver`, `lease-calculator`, `swap-invoice`, `ui-icons`,
  `vehicle-swap`. No requirement or scenario changes.
- `scripts/infra.test.sh` (`infra` helper), `frontend/stack-e2e/e2e/headers.spec.ts`. Test code only.
- No service, API, event, schema, Compose or Keycloak change. Screenshot capture needs ports 3000 to 3004 free.
