# Spec Delta

## ADDED Requirements

### Requirement: Screenshots show a signed-in user
Screenshots SHALL be taken as a fixed fixture user with the `fleet-manager` role, served in place of `/api/me`, so
the header shows a user and Fleet shows its write controls.

#### Scenario: Signed-in header
- **WHEN** the screenshot command runs
- **THEN** every screenshot shows the fixture user's name in the header
