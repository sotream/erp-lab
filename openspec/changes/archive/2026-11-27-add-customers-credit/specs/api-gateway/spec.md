## ADDED Requirements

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
