# rate-limits Specification

## Purpose

Limits how fast one signed-in user can change data and how fast one client address can start sign-ins at the gateway,
and defines the 429 answer clients get when they go over.

## Requirements

### Requirement: API writes are limited per user
The gateway SHALL let each signed-in user send at most `capacity` `POST`, `PUT`, `PATCH` and `DELETE` requests under
`/api` in a burst, refilled evenly at `capacity` per `period` (defaults 60 per 1 minute). All four methods share one
allowance per user account, whatever session or user name spelling it uses. A request over the limit SHALL NOT reach a service. `GET`, `HEAD` and `OPTIONS` SHALL never
be limited.

#### Scenario: Within the limit
- **GIVEN** capacity 2 and period 60 s
- **WHEN** `fleet` sends two `POST /api/fleet/vehicles` with a valid CSRF token at the same instant
- **THEN** both reach fleet-service

#### Scenario: Over the limit
- **GIVEN** capacity 2 and period 60 s, and `fleet` has sent two writes at instant T
- **WHEN** `fleet` sends a third write at T
- **THEN** the gateway answers 429 and fleet-service receives nothing

#### Scenario: Allowance refills over time
- **GIVEN** capacity 2 and period 60 s, and `fleet` has used both writes at T
- **WHEN** `fleet` sends one write at T + 30 s and another at T + 30 s
- **THEN** the first reaches fleet-service and the second gets 429

#### Scenario: Methods share one allowance
- **GIVEN** capacity 2 and period 60 s
- **WHEN** `admin` sends a `PUT`, then a `DELETE`, then a `PATCH` under `/api` at the same instant
- **THEN** the first two are forwarded and the `PATCH` gets 429

#### Scenario: Reads are never limited
- **GIVEN** `fleet` is over its write limit
- **WHEN** `fleet` sends `GET /api/fleet/vehicles`
- **THEN** the request reaches fleet-service

#### Scenario: Users are limited separately
- **GIVEN** `fleet` is over its write limit
- **WHEN** `admin` sends a write at the same instant
- **THEN** the write reaches the service

#### Scenario: Sessions of one user share the allowance
- **GIVEN** capacity 2 and period 60 s
- **WHEN** `fleet` signs in twice (two sessions) and sends one write from each session and a third from either at the
  same instant
- **THEN** the third write gets 429

#### Scenario: Refused requests use no allowance
- **GIVEN** capacity 2 and period 60 s
- **WHEN** `fleet` sends one write without a CSRF token (403) and then two writes with a token at the same instant
- **THEN** both writes with a token reach fleet-service

#### Scenario: Unauthenticated writes are not counted
- **WHEN** a write without a session reaches the gateway
- **THEN** it gets 401 `application/problem+json` as before, not 429

### Requirement: The sign-in entry is limited per client address
The gateway SHALL let each client address start at most `capacity` requests to `/oauth2/authorization/**` and
`/login/oauth2/code/**` together in a burst, refilled evenly at `capacity` per `period` (defaults 60 per 1 minute).
A request over the limit SHALL NOT start a login or exchange a code. Other paths SHALL NOT count.

#### Scenario: Over the sign-in limit
- **GIVEN** capacity 2 and period 60 s
- **WHEN** one address requests `/oauth2/authorization/keycloak` three times at the same instant
- **THEN** the first two redirect to Keycloak and the third gets 429 with no redirect

#### Scenario: Callback counts too
- **GIVEN** capacity 2 and period 60 s, and one address has requested `/oauth2/authorization/keycloak` twice
- **WHEN** the same address requests `/login/oauth2/code/keycloak?code=x&state=y`
- **THEN** it gets 429

#### Scenario: Addresses are limited separately
- **GIVEN** address A is over the sign-in limit
- **WHEN** address B requests `/oauth2/authorization/keycloak`
- **THEN** B is redirected to Keycloak

#### Scenario: Port does not split an address
- **GIVEN** capacity 2 and period 60 s
- **WHEN** one address sends three sign-in requests over three connections with different source ports
- **THEN** the third gets 429

#### Scenario: Request without a known address
- **GIVEN** capacity 2 and period 60 s
- **WHEN** three sign-in requests arrive for which neither `X-Forwarded-For` nor the connection gives an address
- **THEN** they share one allowance and the third gets 429

#### Scenario: Other paths do not count
- **GIVEN** capacity 2 and period 60 s
- **WHEN** one address requests `/api/me`, `/actuator/health` and `/logout` ten times each, then
  `/oauth2/authorization/keycloak`
- **THEN** the last request redirects to Keycloak

### Requirement: Over the limit the gateway answers 429 problem+json
A limited request SHALL get status 429 with `Content-Type: application/problem+json`, the body
`{"type":"about:blank","title":"Too Many Requests","status":429}`, and a `Retry-After` header with the whole number of
seconds, rounded up and at least 1, until the next request would be allowed.

#### Scenario: Body and Retry-After
- **GIVEN** capacity 2 and period 60 s, and a user has used both writes at T
- **WHEN** the user sends a write at T
- **THEN** the answer is 429, `application/problem+json`, with exactly that body and `Retry-After: 30`

#### Scenario: Retry-After rounds up
- **GIVEN** capacity 2 and period 60 s, and a user has used both writes at T
- **WHEN** the user sends a write at T + 29.5 s
- **THEN** `Retry-After` is `1`

#### Scenario: Shell origin can read the 429
- **WHEN** a limited request carries `Origin: http://localhost:3000`
- **THEN** the 429 carries `Access-Control-Allow-Origin: http://localhost:3000`

### Requirement: Limits are configurable
The capacity and period of each limit SHALL come from configuration, with the defaults above when unset, and the full
stack SHALL pass `ERP_RATE_LIMIT_WRITES_CAPACITY`, `ERP_RATE_LIMIT_WRITES_PERIOD`, `ERP_RATE_LIMIT_SIGN_IN_CAPACITY`
and `ERP_RATE_LIMIT_SIGN_IN_PERIOD` from `.env` to the gateway.

#### Scenario: Defaults
- **WHEN** none of the four values is set
- **THEN** each limit allows 60 requests in a burst, refilled at 60 per minute

#### Scenario: Override
- **WHEN** the writes capacity is set to 5
- **THEN** the sixth write of a user at one instant gets 429

#### Scenario: Compose passes the values
- **WHEN** `docker compose --profile app config` is rendered with the four variables set in the environment
- **THEN** the gateway service receives each of them with that value

### Requirement: The client address comes from the shell server
The gateway SHALL take the client address from the first `X-Forwarded-For` value, or from the connection when the
header is missing. nginx in front of the gateway SHALL replace any client-supplied `X-Forwarded-For` with the address
of the connection it received.

#### Scenario: Forged forwarding header through nginx
- **WHEN** a client sends `/oauth2/authorization/keycloak` and `/api/me` to the shell image with
  `X-Forwarded-For: 203.0.113.7`
- **THEN** the request that reaches the gateway carries exactly one `X-Forwarded-For` value, the client's connection
  address, and `203.0.113.7` appears nowhere in it

#### Scenario: Address from the forwarding header
- **GIVEN** capacity 2 and period 60 s
- **WHEN** the gateway receives three sign-in requests with `X-Forwarded-For: 10.0.0.1` and one with
  `X-Forwarded-For: 10.0.0.2`
- **THEN** the third `10.0.0.1` request gets 429 and the `10.0.0.2` request is redirected to Keycloak

### Requirement: Instances share one allowance

The rate limits SHALL count per user or address across all gateway instances, not per instance.

#### Scenario: Two instances

- **WHEN** a limit of 2 is used once on each of two instances and then tried again
- **THEN** the third request is answered 429
