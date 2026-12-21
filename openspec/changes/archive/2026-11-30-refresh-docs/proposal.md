## Why

Development is finished, and the owner deferred the README and screenshots until now. The README still describes the
project as half built ("Next: contract signing, billing, ..."), lists only three modules in its run instructions and
claims the dev password defaults to `erp-dev-local`, which has been false since `polish-platform` made
`scripts/init-env.sh` generate random secrets. Billing has no screenshots at all, and the existing seven were taken
before the last UI changes (`TableRegion` and `Facts` from `@erp/ui`).

## What Changes

- `pnpm -C frontend screenshots` also captures Billing: the invoice list, an overdue invoice with the "Waive late
  fees" form (seen by an accountant), and a final invoice with late-return rent. Data comes from the existing
  `frontend/fixtures/invoice-*.json` plus one list fixture, with no backend.
- All screenshots in `docs/screenshots/` are regenerated with the current UI.
- `README.md` is rewritten short: what the project is, the four modules, quick start with `scripts/infra.sh up --app`
  (which creates `.env` with generated secrets when it is missing), how to read and how to generate a password, the
  `scripts/init-env.sh --missing` upgrade path, dev users and roles, the observability profile, a subset of the
  screenshots and links into `docs/`. Details stay in `docs/development.md` and `docs/security.md`.
- `docs/modules/billing.md` shows the Billing screenshots, like the other module guides; the Screenshots section of
  `docs/development.md` lists every captured screen and port.
- Stale defaults: `git grep` for `erp-dev-local`, `admin-local`, `billing-secret-local` and `gateway-secret-local`
  finds one doc that claims a current default, `README.md`. The mentions in `docs/development.md` (spec fallbacks no
  longer match) and `docs/security.md` (known default only in `.env.example`) are correct and stay, as do
  `.env.example`, the Compose and `application.yml` fallbacks, and the test fallbacks.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `ui-screenshots`: Billing screens are captured; the accountant becomes a screenshot user.

## Impact

- Code: `frontend/screenshots/capture.mjs`, new fixtures `frontend/screenshots/fixtures/accountant.json` and
  `billing.json`, tests in `frontend/screenshots/test/screenshots.test.mjs`.
- Docs: `README.md`, `docs/development.md`, `docs/modules/billing.md`, `docs/screenshots/*.png` (three new, seven
  refreshed).
- No service, API, schema or runtime change. The capture now also starts the Billing remote, so it needs port 3004
  free besides 3000 to 3003.
