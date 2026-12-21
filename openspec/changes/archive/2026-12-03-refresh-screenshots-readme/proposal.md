## Why

The owner deferred the README and the screenshots while the last features landed. All ten PNGs in
`docs/screenshots/` predate `adopt-form-dialogs`, so they show inline forms that are now buttons opening dialogs.
Nothing shows a dialog, the phone layout, the vehicle swap or a swap invoice. The README predates Postgres 19,
`scripts/infra.sh seed`, credit notes, early termination, the swap and ADRs 0016 to 0020. Its `pgdata` password note
is also stale for anyone coming from Postgres 17, who has to run `reset` anyway.

## What Changes

- `pnpm -C frontend screenshots` captures four more screens, all from existing shared fixtures, with no backend:
  - `swap-dialog.png`: the Fleet "Swap vehicle" dialog on a desktop, filled with a replacement, an odometer reading
    and one damage line (fleet manager).
  - `payment-sheet-phone.png`: the Billing "Record payment" dialog as a bottom sheet at 390x844 (accountant). This
    is the first screenshot that is not 1440x900.
  - `invoice-swap.png`: a swap invoice with its "Swap" section (accountant).
  - `contract-swaps.png`: a signed contract with its "Vehicle swaps" table (sales).
- The Billing list fixture gains one swap invoice, so `billing-list.png` shows the "Swap" kind.
- `SCREENSHOT_SHARED_FIXTURES` lets a test point the capture at a copy of `frontend/fixtures/`, so a broken fixture
  can be shown to fail the run without touching the real files.
- All screenshots are regenerated (ten refreshed, four new).
- `README.md` is updated and kept short: a features list per module (swap, early termination, late-return rent, fee
  waiver, credit notes, action dialogs), quick start with Postgres 19, the one-time `scripts/infra.sh reset` for an
  old Postgres 17 volume and the opt-in `scripts/infra.sh seed`, a screenshot gallery, the ADR list up to 0020, and
  links to the module guides. The stale `pgdata` password line goes; `docs/development.md` keeps the details.
- The module guides show the new screenshots: Fleet (swap dialog), Contracts (swap history), Billing (swap invoice,
  phone sheet). The Screenshots section of `docs/development.md` lists all fourteen screens and the phone viewport.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `ui-screenshots`: swap, swap-invoice, contract-swap-history and phone dialog screens are captured. One screenshot
  uses a 390x844 viewport. The Billing list shows a swap invoice. The shared fixtures folder can be overridden. The
  signed-in header check covers 1440x900 screenshots only.

## Impact

- Code: `frontend/screenshots/capture.mjs`, `frontend/screenshots/fixtures/billing.json` (one row), tests in
  `frontend/screenshots/test/screenshots.test.mjs`. Shared fixtures in `frontend/fixtures/` are read, never changed.
- Docs: `README.md`, `docs/development.md` (Screenshots section), `docs/modules/{fleet,contracts,billing}.md`,
  `docs/screenshots/*.png`.
- No service, API, schema, UI or runtime change. Ports stay 3000 to 3004.
