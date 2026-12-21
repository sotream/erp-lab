# user-sessions Specification

## Purpose
Signs people in and out through the gateway, keeps their session in an httpOnly cookie so the browser never holds a
token, and tells the frontend who is signed in.

## Requirements

### Requirement: Sign in through the gateway
`GET /oauth2/authorization/keycloak` on the shell origin SHALL start the OIDC Authorization Code flow with Keycloak,
whose login page SHALL be served on the shell origin under `/auth`; no browser request SHALL go to Keycloak's own port.
After a successful login the gateway SHALL create a session and set an httpOnly, `SameSite=Lax` session cookie, and
the browser SHALL land on the shell's home page. No access, ID or refresh token SHALL ever be sent to the browser.

#### Scenario: Successful login
- **WHEN** a signed-out user opens `/oauth2/authorization/keycloak` and logs in as `fleet` with the right password
- **THEN** the gateway redirects to `/?login=ok`, and after the shell removes the marker the browser ends at `/` on the
  shell origin with a session cookie flagged httpOnly and SameSite=Lax
- **AND** no response the browser received contains an access, ID or refresh token
- **AND** the login page was served from the shell origin under `/auth` and no request went to the Keycloak port

#### Scenario: Wrong password
- **WHEN** the user enters a wrong password on the login page
- **THEN** the login page shows its error on the shell origin and no session is created

#### Scenario: Logout through the shell origin
- **WHEN** a signed-in user signs out
- **THEN** the Keycloak logout runs under `/auth` on the shell origin, no request goes to the Keycloak port, and
  `/api/me` answers 401 afterwards

#### Scenario: Issuer on the app origin
- **WHEN** the gateway or a service obtains a token from Keycloak's internal URL
- **THEN** its `iss` is `http://localhost:<SHELL_PORT>/auth/realms/erp-lab`

### Requirement: Current user
`GET /api/me` SHALL return `{"username", "name", "roles"}` for the signed-in user, `roles` holding only the five
erp-lab roles the user has.

#### Scenario: Signed in
- **WHEN** user `fleet` calls `/api/me`
- **THEN** the response is 200 with `username` `fleet` and `roles` `["fleet-manager"]`

#### Scenario: Signed out
- **WHEN** a request without a session calls `/api/me`
- **THEN** the response is 401

### Requirement: API calls without a session get 401
Every request under `/api/**` without a valid session SHALL get HTTP 401 with an `application/problem+json` body and
SHALL NOT be redirected to the login page.

#### Scenario: No session
- **WHEN** a client without a session calls `GET /api/fleet/vehicles`
- **THEN** the response is 401 problem+json and has no `Location` header

#### Scenario: Expired session
- **WHEN** the session has expired (30 minutes without activity) and the client calls `/api/fleet/vehicles`
- **THEN** the response is 401

### Requirement: Unsafe requests need a CSRF token
`POST`, `PUT`, `PATCH` and `DELETE` requests through the gateway SHALL carry the CSRF token the gateway issued (cookie
`XSRF-TOKEN`, readable by scripts, echoed in header `X-XSRF-TOKEN`); otherwise they SHALL get 403 and reach no
service.

#### Scenario: Missing CSRF header
- **WHEN** a signed-in client posts to `/api/fleet/vehicles` without `X-XSRF-TOKEN`
- **THEN** the response is 403 `application/problem+json` and no vehicle is created

#### Scenario: Valid CSRF header
- **WHEN** the same request carries the token from the `XSRF-TOKEN` cookie in `X-XSRF-TOKEN`
- **THEN** it reaches the fleet service

### Requirement: Sign out
`POST /logout` (with the CSRF token) SHALL end the gateway session, end the user's Keycloak session, and return the
browser to the shell, signed out.

#### Scenario: Logout
- **WHEN** a signed-in user posts `/logout`
- **THEN** the browser returns to the shell origin, `/api/me` answers 401, and opening the login again asks for the
  password
- **AND** the redirect to Keycloak carries `id_token_hint` and a `post_logout_redirect_uri` on the shell origin

### Requirement: A failed sign-in returns to the shell
When the OIDC callback fails (unknown or expired state, an error from Keycloak such as `access_denied`, a failed token
exchange or an issuer mismatch), the gateway SHALL redirect the browser to `/?login=failed` on the shell origin without
creating a session. After a successful callback it SHALL redirect to `/?login=ok`; the shell then opens its saved
return path.

#### Scenario: Unknown state on the callback
- **WHEN** the browser opens `/login/oauth2/code/keycloak?code=x&state=unknown` on the shell origin
- **THEN** the response is a redirect to `/?login=failed` and no `ERP_SESSION` cookie is set

#### Scenario: Keycloak denies access
- **WHEN** the callback arrives with `error=access_denied` and a valid state
- **THEN** the response is a redirect to `/?login=failed` and no `ERP_SESSION` cookie is set

#### Scenario: Success carries the marker
- **WHEN** a login completes
- **THEN** the gateway redirects to `/?login=ok` with a new `ERP_SESSION` cookie

### Requirement: Repeated wrong passwords lock the account for a while
The realm SHALL lock a user temporarily (not permanently) after 5 failed logins, showing the same generic error as for
a wrong password, so the lockout is not revealed.

#### Scenario: Lockout
- **WHEN** the test user `lockout` enters a wrong password 5 times and then the right one
- **THEN** the login page shows the generic error, no session is created and `/api/me` answers 401
- **AND** after the test unlocks the user through the admin API, the right password signs in
