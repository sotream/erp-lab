# Spec Delta

## ADDED Requirements

### Requirement: Keycloak starts with the erp-lab realm
`scripts/infra.sh up` SHALL start Keycloak with the `erp-lab` realm imported from the repository (roles, gateway
client, dev users), so no manual setup is needed after a reset.

#### Scenario: Realm after reset
- **WHEN** the developer runs `scripts/infra.sh reset` then `scripts/infra.sh up`
- **THEN** the realm `erp-lab` exists with its five roles and five dev users

### Requirement: End-to-end sign-in in the full stack
With `scripts/infra.sh up --app`, a real browser SHALL be able to sign in on the shell origin as a dev user, use
Fleet according to the user's role, and sign out.

#### Scenario: Fleet manager round trip
- **WHEN** a browser signs in as `fleet`, registers a vehicle in Fleet, and signs out
- **THEN** the vehicle is listed for the next signed-in user and `/api/me` is 401 after sign-out

#### Scenario: Sales is read-only end to end
- **WHEN** a browser signs in as `sales` and opens Fleet
- **THEN** vehicles are listed and no write control is shown
