# Spec Delta

## ADDED Requirements

### Requirement: Routes relay the user's token
Every route to a service SHALL forward the signed-in user's current access token as `Authorization: Bearer <token>`,
refreshing it with the refresh token when it has expired, and SHALL NOT forward the session cookie.

#### Scenario: Token relayed
- **WHEN** a signed-in user calls `/api/fleet/vehicles`
- **THEN** the fleet service receives a bearer token for that user and no session cookie

#### Scenario: Token refreshed
- **WHEN** the access token has expired but the session and refresh token are valid
- **THEN** the call succeeds and the service receives a new, unexpired token

### Requirement: A failed refresh signs the user out
When the access token cannot be refreshed (the Keycloak session has ended), the gateway SHALL end the session and
answer the API call with 401, not a 5xx.

#### Scenario: Keycloak session ended
- **WHEN** the access token has expired and the refresh token is rejected by Keycloak
- **THEN** the API call gets 401 and `/api/me` then answers 401

### Requirement: Health stays public
`GET /actuator/health` SHALL stay reachable without a session.

#### Scenario: Health without a session
- **WHEN** a client without a session calls `/actuator/health`
- **THEN** the response is 200 `UP`
