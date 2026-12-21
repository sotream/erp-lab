## ADDED Requirements

### Requirement: Contract screens are captured

The screenshot command SHALL also write `docs/screenshots/contract-detail.png` (a draft with its terms and schedule,
seen by `sales`) and `docs/screenshots/calculator.png` (the calculator with the worked example quoted), from fixture
data, with no backend running.

#### Scenario: Contract screenshots

- **WHEN** a developer runs `pnpm -C frontend screenshots` with no backend running
- **THEN** `contract-detail.png` and `calculator.png` are written and show the fixture data

## MODIFIED Requirements

### Requirement: Screenshots show a signed-in user
Screenshots SHALL be taken as a fixture user served in place of `/api/me`, chosen per screen so each shows the
controls of the role that uses it: "Fleet Manager" (`fleet-manager`) for the shell home and Fleet screens, "Sales
Representative" (`sales`) for the customer list and the contract screens, and "Credit Officer" (`credit-officer`)
for the application detail.

#### Scenario: Signed-in header
- **WHEN** the screenshot command runs
- **THEN** every screenshot shows its fixture user's name in the header
