# Spec Delta

## Purpose

Defines who may do what: the five erp-lab roles, the local identities that carry them, and the rule that every
module enforces its permissions in its service, not only in the UI.

## ADDED Requirements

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
