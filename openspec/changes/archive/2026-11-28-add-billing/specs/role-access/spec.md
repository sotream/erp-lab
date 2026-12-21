## ADDED Requirements

### Requirement: Service account for Billing

The realm SHALL have a confidential client `erp-billing` that can only get tokens by client credentials, and a realm
role `billing-service` held only by that client's service account. No user SHALL hold it, and `/api/me` SHALL never
list it. Its secret comes from `.env` with a throwaway local default.

#### Scenario: Client-credentials token

- **WHEN** billing-service asks Keycloak's token endpoint for a client-credentials token with the `erp-billing` secret
- **THEN** the token carries the realm role `billing-service` and none of the five user roles

#### Scenario: No user holds the service role

- **WHEN** each dev user signs in
- **THEN** no access token carries `billing-service` and `/api/me` shows only the user's own role

#### Scenario: No browser login with the billing client

- **WHEN** a browser starts an authorization request with `client_id=erp-billing`
- **THEN** Keycloak refuses it and no session is created
