# role-access Specification

## Purpose
Defines who may do what: the five erp-lab roles, the local identities that carry them, and the rule that every
module enforces its permissions in its service, not only in the UI.

## Requirements

### Requirement: Five roles
The `erp-lab` realm SHALL define the realm roles `sales`, `credit-officer`, `fleet-manager`, `accountant` and
`admin`. Services SHALL read them from the access token's realm roles. `admin` SHALL be allowed everything any other
role is allowed.

#### Scenario: Roles in the token
- **WHEN** user `fleet` signs in
- **THEN** the access token the gateway relays carries the realm role `fleet-manager` and no other erp-lab role

### Requirement: Local identities
The local realm SHALL contain one user per role with a throwaway password, documented and never used outside local
development: `sales`, `credit`, `fleet`, `accountant`, `admin` (role `admin` only).

#### Scenario: Each dev user can sign in
- **WHEN** each dev user signs in with its documented password
- **THEN** `/api/me` returns that user's single role

### Requirement: Services enforce permissions
Every service SHALL reject a request whose token lacks the role an operation needs with HTTP 403 and an
`application/problem+json` body, and SHALL reject a request with no or an invalid token with 401, even when the
request bypasses the gateway.

#### Scenario: Direct call without a token
- **WHEN** a client calls the fleet service port directly without a token
- **THEN** the response is 401

#### Scenario: Token from another issuer
- **WHEN** a request carries a token signed by a key the realm does not publish
- **THEN** the response is 401

#### Scenario: Wrong issuer or expired token
- **WHEN** a token is signed with the realm's key but has a different `iss`, or its `exp` has passed
- **THEN** the response is 401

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
