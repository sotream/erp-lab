# Spec Delta

## Purpose

Gives the frontend one HTTP entry point to all backend services, with consistent health, error and CORS behavior.

## ADDED Requirements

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
