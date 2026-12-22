# api-gateway Specification

## Purpose
Gives the frontend one HTTP entry point to all backend services, with consistent health, error and CORS behavior.

## Requirements

### Requirement: Gateway reports health
The gateway SHALL expose a health endpoint at `GET /actuator/health` that returns HTTP 200 and `{"status":"UP"}`
when it is running. Other actuator endpoints SHALL NOT be exposed over HTTP.

#### Scenario: Health is up
- **WHEN** a client calls `GET /actuator/health`
- **THEN** the response is 200 with body field `status` equal to `UP`

#### Scenario: Other actuator endpoints are hidden
- **WHEN** a client calls `GET /actuator/env`
- **THEN** the response is 404

### Requirement: Unknown routes return a JSON 404
A request to a path that matches no route SHALL get HTTP 404 with an `application/problem+json` body (RFC 9457)
that contains `status` and `title`, and SHALL NOT contain a stack trace.

#### Scenario: Unknown API path
- **WHEN** a client calls `GET /api/unknown/things`
- **THEN** the response is 404 with content type `application/problem+json`
- **AND** the body has `status` 404 and a non-empty `title`
- **AND** the body has no `trace` field

### Requirement: Shell origin is allowed by CORS
The gateway SHALL answer CORS requests from the configured shell origin (default `http://localhost:3000`) and SHALL
NOT add CORS allow headers for any other origin.

#### Scenario: Preflight from the shell
- **WHEN** a browser sends `OPTIONS /api/anything` with `Origin: http://localhost:3000` and
  `Access-Control-Request-Method: GET`
- **THEN** the response includes `Access-Control-Allow-Origin: http://localhost:3000`

#### Scenario: Preflight from a foreign origin
- **WHEN** a browser sends the same preflight with `Origin: http://evil.example`
- **THEN** the response has no `Access-Control-Allow-Origin` header

### Requirement: Fleet API is routed to the fleet service
The gateway SHALL forward every request under `/api/fleet/**` to the fleet service keeping the method, path, query, body
and request headers (the gateway may add forwarding headers) and return its response. The fleet service address SHALL be configurable. When the fleet service
refuses the connection the gateway SHALL answer HTTP 503 with an `application/problem+json` body.

#### Scenario: Request forwarded
- **WHEN** a client calls `GET /api/fleet/vehicles?status=IN_STOCK` on the gateway
- **THEN** the fleet service receives `GET /api/fleet/vehicles?status=IN_STOCK` and the client gets its status and body

#### Scenario: Fleet service down
- **WHEN** the fleet service is not running and a client calls `/api/fleet/vehicles`
- **THEN** the response is 503 with `application/problem+json`

#### Scenario: Other paths unaffected
- **WHEN** a client calls `/api/unknown/x`
- **THEN** the response is still 404 problem+json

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

### Requirement: Customer APIs are routed to the customer service

The gateway SHALL route `/api/customers/**` and `/api/applications/**` to the customer service with the user's
token relayed and browser cookies removed, as for Fleet, and SHALL answer 503 problem+json when the customer
service cannot be reached.

#### Scenario: Customer list through the gateway

- **WHEN** a signed-in `sales` user calls `GET /api/customers` through the gateway
- **THEN** the customer service receives the request with the user's bearer token and no cookie

#### Scenario: Customer service down

- **WHEN** the customer service is not running
- **THEN** `GET /api/customers` through the gateway answers 503 problem+json

### Requirement: Contract APIs are routed to the contract service

The gateway SHALL route `/api/contracts/**` and `/api/quotes` to the contract service with the user's token relayed
and browser cookies removed, and SHALL answer 503 problem+json when the contract service cannot be reached.

#### Scenario: Contracts through the gateway

- **WHEN** a signed-in `sales` user calls `GET /api/contracts` and `POST /api/quotes` through the gateway
- **THEN** the contract service receives both with the user's bearer token and no cookie

#### Scenario: Contract service down

- **WHEN** the contract service is not running
- **THEN** `GET /api/contracts` through the gateway answers 503 problem+json

### Requirement: Billing APIs are routed to the billing service

The gateway SHALL route `/api/billing/**` to the billing service with the user's token relayed and browser cookies
removed, and SHALL answer 503 problem+json when the billing service cannot be reached.

#### Scenario: Billing through the gateway

- **WHEN** a signed-in `accountant` calls `GET /api/billing/invoices` through the gateway
- **THEN** the billing service receives it with the user's bearer token and no cookie

#### Scenario: Billing service down

- **WHEN** the billing service is not running
- **THEN** `GET /api/billing/invoices` through the gateway answers 503 problem+json

### Requirement: Any gateway instance serves any request

When several gateway instances run, a user's session SHALL be valid on all of them, a sign-in started on one SHALL be
able to finish on another, and a sign-out on one SHALL apply to all.

#### Scenario: Sign-in across instances

- **WHEN** a sign-in starts on one instance and Keycloak's callback reaches a second
- **THEN** the user is signed in on both and calls relayed by either reach the services

#### Scenario: Sign-out across instances

- **WHEN** the user signs out on one instance
- **THEN** the other answers 401
