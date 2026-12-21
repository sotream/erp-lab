# Spec Delta

## ADDED Requirements

### Requirement: Fleet screens are captured
The screenshot command SHALL also write `docs/screenshots/fleet-list.png` (the vehicle list with several vehicles in
different statuses) and `docs/screenshots/fleet-detail.png` (one vehicle's detail), from fixed fixture data served
in place of the API, so no backend has to run.

#### Scenario: Fleet screenshots
- **WHEN** a developer runs `pnpm -C frontend screenshots` with no backend running
- **THEN** `fleet-list.png` and `fleet-detail.png` are written and show the fixture vehicles
