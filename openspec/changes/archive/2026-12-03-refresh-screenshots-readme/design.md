## Context

`frontend/screenshots/capture.mjs` starts the shell and four remotes (ports 3000 to 3004) and answers `/api/**` from
fixtures through Playwright routes. It captures each entry of `screens` (name, user, optional fixed clock, path,
ready function) at 1440x900 in one browser context. Billing screens run with the clock fixed at
`2031-01-12T09:00:00Z`. The shared fixtures for the new features already exist and the remotes' tests use them:

| Fixture (`frontend/fixtures/`) | What it is |
| --- | --- |
| `vehicle-returning.json` | Olena Koval's leased car `c3a1f9d4…` (lease start 2027-01-01, has a `returnId`) |
| `vehicle-in-stock-list.json` | four in-stock cars, list prices 21600.00 to 26400.00 |
| `vehicle-swap.json` | the swap of `c3a1f9d4…` to `4f6b2d80…` (odometer 7512, "Dented door" 420.00) |
| `contract-swapped.json` | the signed contract `0f8e6a4c…` with one row in `swaps` |
| `invoice-swap.json` | the swap invoice `a82f4d17…` (ISSUED, 607.50) |

Fleet e2e (`remotes/fleet/e2e/swap.spec.ts`) builds its leased car from `vehicle-returning.json` with `listPrice`
24000.00, `mileageKm` 12 and no `returnId`. The swap capture uses the same override, so the story matches the
fixtures: 24000.00 gives a band of 21600.00 to 26400.00, and all four in-stock cars fit.

The shell header at 40rem and narrower stacks header, nav and main. The `@erp/ui` dialog becomes a bottom sheet at
640 px and narrower (ADR 0019).

## Goals / Non-Goals

Goals: every screenshot current; one picture for each user-visible feature since `refresh-docs` that has a screen
of its own; a README that is true and short.

Non-goals: screenshots of early termination, credit notes or a waived invoice (their screens are a small section
on an existing page; the gallery would grow without showing much more); screenshots in dark mode; a screenshot
diff in CI; changing any shared fixture or any remote.

## Decisions

### D1. Four new screens, from the shared fixtures

| File | User | Viewport | Path | Ready |
| --- | --- | --- | --- | --- |
| `swap-dialog.png` | fleet | 1440x900 | `/fleet/c3a1f9d4…` | D2 |
| `contract-swaps.png` | sales | 1440x900 | `/contracts/0f8e6a4c…` | heading "Vehicle swaps", `scrollUnderHeader`, `settleScroll` |
| `invoice-swap.png` | accountant | 1440x900 | `/billing/invoices/a82f4d17…` | heading "Swap", scrolled the same way |
| `payment-sheet-phone.png` | accountant | 390x844 | `/billing/invoices/{invoice-overdue.id}` | D3 |

All four use the fixed clock (2031-01-12), like Billing. One clock for every clock screen keeps one code path. The
swap needs a date after the lease start (2027-01-01), and the contract detail compares its start date with today.
2031-01-12 satisfies both. The existing ten screens keep their current paths, users and ready functions. Only their
pixels change.

API routes, all read-only:

- Fleet: the detail of `c3a1f9d4…` answers the D1 override of `vehicle-returning.json`. Only the swap screen asks
  for that id; no other screen links to it. A list request with
  `minListPrice` and `maxListPrice` answers the cars of `vehicle-in-stock-list.json` inside the band (inclusive,
  compared as decimals in cents). Every other Fleet request keeps the `fleet.json` behaviour, so `fleet-list.png`
  does not gain rows.
- Contracts: the detail of `contract-swapped.json`'s id answers that fixture. The draft keeps its route.
- Billing: the detail lookup also finds `invoice-swap.json`. `frontend/screenshots/fixtures/billing.json` gains one
  summary row for it (`kind: 'SWAP'`, its id, customer, dates, amount and status, no `swap` block). The list then
  shows the "Swap" kind, and the overdue and final rows stay.

Shared fixtures are read through one helper whose folder is `frontend/fixtures/`, or `SCREENSHOT_SHARED_FIXTURES`
when set. The tests use the variable to run the capture against a broken copy (design D2) without touching the real
files. `quote-worked-example.json` goes through the same helper.

Alternative considered: add a leased car and in-band stock to `fleet.json`. Rejected, because it changes
`fleet-list.png` and duplicates data that the shared fixtures already hold.

### D2. Swap dialog ready function

1. Wait for `getByRole('button', { name: 'Swap vehicle', exact: true })` and click it.
2. Wait for `getByRole('dialog', { name: 'Swap vehicle' })`.
3. In `getByLabel('Replacement vehicle')`, wait until the option whose value is `vehicle-swap.json`'s
   `newVehicleId` exists (the options load after the dialog opens), with a timeout. If it never appears, throw, so
   the run fails instead of showing an empty picker.
4. Select it, fill `getByLabel('Odometer (km)')` with `odometerKm`, click
   `getByRole('button', { name: 'Add damage' })`, and fill "Damage 1 description" and "Damage 1 amount (EUR)" from
   the first damage.
5. Check that the dialog's bounding box lies inside the 1440x900 viewport. Throw otherwise.
6. Return the dialog.

The shot stays on the form step and does not press "Continue". The form step shows the inputs, and the confirmation
step is text that the module guide already quotes. The focus ring on the last filled input (damage amount) is
deliberate and identical on every run.

### D3. Phone sheet

A screen can set `viewport: { width: 390, height: 844 }`. The capture calls `page.setViewportSize` before `goto`.
The context keeps 1440x900, `deviceScaleFactor` 1 and no `isMobile` or touch emulation, so only the width drives
the CSS breakpoints and the PNG is exactly 390x844. The ready function waits for "Record payment", opens it, checks
that "Payment date" is `2031-01-12` (throw otherwise, as in `invoice-overdue`) and returns the open dialog. The page
behind stays at the top, with no scroll. The sheet is the shot. The payment-date check lives only in the ready
function, because the fixed clock cannot be changed from outside the capture.

390x844 is a common phone size and well under the 640 px sheet breakpoint. Alternative considered: Playwright's
`devices['iPhone 13']`. Rejected, because it brings a device scale factor of 3 (a 1170 px wide PNG) and a mobile
user agent, which the UI does not use.

### D4. Signed-in header check is for desktop shots

The header test counts text pixels in a band at x 310 to 1400 of a 1440 px image, and a 390 px image has no such
band. The phone shot is exempt for that reason and is checked by its size, by repeatability and by eye.
`swap-dialog.png` stays in the check: the dialog's backdrop dims the header, but the name should still differ from
the dimmed background. Task 1.2's green run proves it. Fallback: if it fails there only because of the backdrop,
the tester exempts `swap-dialog.png` in a follow-up commit, with that reason in a comment, and the spec scenario is
narrowed before archive.

### D5. README

About 150 lines, in this order:

1. Logo, two-sentence intro.
2. Modules table, as now.
3. "What it does": one short bullet per feature that a user sees. Fleet: register, status, mileage, return with
   inspection, swap a car mid-lease. Customers: applications, mock scoring, decision. Contracts: calculator, signing
   saga, cancel, early termination with payoff, swap history. Billing: monthly invoices, payments, overdue and late
   fees, fee waiver, final invoice with excess km, damages and late-return rent, swap invoice, credit notes and
   contract credit balance. UI: action forms in dialogs, bottom sheet on a phone.
4. Architecture SVG and a gallery. A two-column Markdown table with six images: `fleet-list`, `swap-dialog`,
   `application-detail`, `contract-swaps`, `invoice-overdue`, `payment-sheet-phone`. The caption of the last one says
   it is a 390 px phone viewport. Every image also appears in its module guide.
5. Stack (Postgres 19).
6. Quick start: `scripts/infra.sh up --app`, password read and generate as now, the `.env` upgrade path
   (`scripts/init-env.sh --missing`, then `stop` and `up`), `scripts/infra.sh seed` (opt-in
   demo vehicles and customers, after the services have started once), and "Coming from Postgres 17: run
   `scripts/infra.sh reset` once (deletes local data), then `up`", linking `docs/development.md`. This replaces the
   `pgdata` password note: an old volume is reset anyway, and the password caveat lives in `docs/development.md`.
7. Dev users, observability, stop and reset, tests: as now.
8. Docs: guides, module guides, event catalog (`docs/events/`), and the ADR list 0001 to 0020 as one linked line
   each.

Every command must exist in `scripts/infra.sh` (`up`, `up --app`, `up --observability`, `stop`, `reset`, `seed`) or
`scripts/init-env.sh` (`--missing`). Nothing is copied from `docs/development.md` beyond these commands.

## Risks / Trade-offs

- [The swap invoice is ISSUED with a due date in 2027, but the clock says 2031] → the status comes from the fixture
  and the UI does not derive overdue on its own. The final check looks at the image. If the UI shows a derived
  overdue state, that is acceptable and true to the fixture.
- [The leased-car override (24000.00, no return) is not the shared fixture as stored] → it is requested only on the
  swap screen and lives in the capture, like the Fleet e2e override, so no other screen or test sees it.
- [Shared fixtures change for remote tests] → the screenshots change on the next run. The ready functions throw on
  a missing replacement or heading, so a fixture that no longer fits fails loudly.
- [A phone PNG among desktop PNGs] → the tests assert each file's own size. The module guide labels it as a phone.
- [Capture time grows by four pages] → a few seconds. The test timeouts (120 s per run) stay.
