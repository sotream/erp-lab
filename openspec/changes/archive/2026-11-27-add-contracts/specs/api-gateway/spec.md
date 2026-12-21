## ADDED Requirements

### Requirement: Contract APIs are routed to the contract service

The gateway SHALL route `/api/contracts/**` and `/api/quotes` to the contract service with the user's token relayed
and browser cookies removed, and SHALL answer 503 problem+json when the contract service cannot be reached.

#### Scenario: Contracts through the gateway

- **WHEN** a signed-in `sales` user calls `GET /api/contracts` and `POST /api/quotes` through the gateway
- **THEN** the contract service receives both with the user's bearer token and no cookie

#### Scenario: Contract service down

- **WHEN** the contract service is not running
- **THEN** `GET /api/contracts` through the gateway answers 503 problem+json
