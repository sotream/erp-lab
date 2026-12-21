## ADDED Requirements

### Requirement: Vehicle buyout screens are captured

The screenshot command SHALL also write `docs/screenshots/contract-buyout-dialog.png` (the open "Buy out vehicle"
dialog, seen by `sales`) and `docs/screenshots/invoice-buyout.png` (a buyout invoice's "Buyout" section, seen by
`accountant`), at 1440x900, from fixtures, with no backend and the fixed date 2031-01-12.

#### Scenario: Buyout screenshots

- **WHEN** a developer runs `pnpm -C frontend screenshots` with no backend running
- **THEN** `contract-buyout-dialog.png` and `invoice-buyout.png` are written at 1440x900, the first shows the open
  "Buy out vehicle" dialog and the second the invoice's "Buyout" section

#### Scenario: Buyout screenshots are repeatable

- **WHEN** the command runs twice with no UI change in between
- **THEN** each of the two buyout images is identical in both runs

#### Scenario: Buyout dialog fits the viewport

- **WHEN** the command captures `contract-buyout-dialog.png` (checked by the capture itself, not by an automated test)
- **THEN** the whole open dialog lies inside the 1440x900 viewport; otherwise the command exits non-zero and leaves
  the previous `contract-buyout-dialog.png` unchanged

#### Scenario: Buyout screens show the signed-in user

- **WHEN** the screenshot command runs
- **THEN** both buyout screenshots show their fixture user's name in the header, `contract-buyout-dialog.png`
  included behind its dialog backdrop, as `swap-dialog.png` does
