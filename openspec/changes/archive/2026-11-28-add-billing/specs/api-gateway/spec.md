## ADDED Requirements

### Requirement: Billing APIs are routed to the billing service

The gateway SHALL route `/api/billing/**` to the billing service with the user's token relayed and browser cookies
removed, and SHALL answer 503 problem+json when the billing service cannot be reached.

#### Scenario: Billing through the gateway

- **WHEN** a signed-in `accountant` calls `GET /api/billing/invoices` through the gateway
- **THEN** the billing service receives it with the user's bearer token and no cookie

#### Scenario: Billing service down

- **WHEN** the billing service is not running
- **THEN** `GET /api/billing/invoices` through the gateway answers 503 problem+json
