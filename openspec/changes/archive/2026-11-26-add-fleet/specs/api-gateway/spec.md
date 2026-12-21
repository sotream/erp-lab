# Spec Delta

## ADDED Requirements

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
