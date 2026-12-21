# security-headers Specification

## Purpose

Defines the browser security headers that the shell origin, the remote origins and the Keycloak pages under `/auth`
send, so injected script, framing and needless browser features are refused on every screen.

## Requirements

### Requirement: The shell origin sends a strict Content Security Policy
Every response the shell server serves itself (the shell HTML, its assets, `/remotes.json`) SHALL carry exactly one
`Content-Security-Policy` header with the policy in the scenarios. `R` is the list of origins of the `url` entries in
`remotes.json`, in file order, without duplicates, read when the shell server starts. This holds for nginx in
containers and the rspack dev server.

#### Scenario: Policy in containers
- **WHEN** the full stack runs with the committed `remotes.json` and `GET /` is requested on the shell port
- **THEN** the `Content-Security-Policy` header is exactly
  `default-src 'self'; script-src 'self' R; style-src 'self' R; font-src 'self'; img-src 'self'; connect-src 'self' R; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'`
  with `R` = `http://localhost:3001 http://localhost:3002 http://localhost:3003 http://localhost:3004`

#### Scenario: Policy in dev
- **WHEN** `pnpm -C frontend dev` runs and `GET /` is requested on port 3000
- **THEN** the policy equals the container policy, except that `connect-src` also lists `ws://localhost:3000` and the
  `ws://` origin of each entry of `R`, and nothing else

#### Scenario: Assets and the manifest carry the same policy
- **WHEN** `/remotes.json` and one of the shell's JavaScript files are requested on the shell origin
- **THEN** each response carries the same `Content-Security-Policy` as `/`

#### Scenario: Policy follows remotes.json at server start
- **WHEN** an entry of `remotes.json` is changed to the origin `http://localhost:3999` and the shell server is
  restarted
- **THEN** `R` in the policy of `/` contains `http://localhost:3999`, and the old origin of that entry only if another
  entry still uses it

#### Scenario: Remote on an origin outside the policy
- **WHEN** `remotes.json` is edited to a new origin on a running shell server and the page is reloaded without
  restarting the server
- **THEN** the browser refuses to load that remote and the shell shows the remote's error state, while the other
  modules still load

### Requirement: The remote origins send a Content Security Policy
Every response a remote's server serves itself (nginx in containers, the rspack dev server in dev) SHALL carry exactly
one `Content-Security-Policy` header: the shell policy with an empty `R`. In dev, `connect-src` SHALL also list the
remote's own `ws://` origin and nothing else.

#### Scenario: Remote policy in containers
- **WHEN** the full stack runs and `GET /` is requested on `FLEET_MFE_PORT`
- **THEN** the `Content-Security-Policy` header is exactly
  `default-src 'self'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'`

#### Scenario: Remote policy in dev
- **WHEN** the Fleet dev server runs on 3001 and `GET /` is requested
- **THEN** the policy equals the container policy with `connect-src 'self' ws://localhost:3001`

#### Scenario: Remote assets still load cross-origin
- **WHEN** the Fleet remote's `mf-manifest.json` is requested with `Origin: http://localhost:3000`
- **THEN** the response still carries `Access-Control-Allow-Origin` as before

### Requirement: The shell and remote origins send the other security headers
Every response the shell and remote servers serve themselves SHALL carry `X-Content-Type-Options: nosniff`,
`Referrer-Policy: same-origin` and `Permissions-Policy: camera=(), microphone=(), geolocation=(), payment=(), usb=()`,
each exactly once, and SHALL NOT carry `Strict-Transport-Security`. Responses proxied to the gateway keep the gateway's
own headers.

#### Scenario: Headers on the shell in containers
- **WHEN** the full stack runs and `/`, `/fleet` and `/remotes.json` are requested on the shell port
- **THEN** each response carries the three headers with exactly these values, once each, and no
  `Strict-Transport-Security`

#### Scenario: Headers on a remote in containers
- **WHEN** `/` and `/mf-manifest.json` are requested on each remote port
- **THEN** each response carries the three headers with exactly these values, once each

#### Scenario: Same-origin sign-out is not blocked
- **WHEN** the shell submits the same-origin form POST to `/logout`
- **THEN** the request carries a real `Origin`, because `Referrer-Policy` is `same-origin` (under `no-referrer`
  Chromium sends `Origin: null` and the gateway's CORS filter answers 403)

#### Scenario: Headers in dev
- **WHEN** the shell and Fleet dev servers run and `/` is requested on 3000 and on 3001
- **THEN** each response carries the three headers with exactly these values

#### Scenario: No HSTS over HTTP
- **WHEN** any page of the shell origin, a remote origin or `/auth` is requested over HTTP
- **THEN** no response carries `Strict-Transport-Security`

### Requirement: Keycloak pages carry their own security headers
Responses proxied to Keycloak under `/auth` SHALL carry Keycloak's headers from the realm file, each exactly once:
`Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'self'; font-src 'self'; img-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'`,
`X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `X-Robots-Tag: none`, and no
`Strict-Transport-Security`.

#### Scenario: Login page headers in containers
- **WHEN** the full stack runs and the login page is opened through `/oauth2/authorization/keycloak` on the shell port
- **THEN** the login page response carries exactly the headers and values above, one `Content-Security-Policy` only,
  and the shell's `Permissions-Policy`

#### Scenario: Login page headers in dev
- **WHEN** the login page is opened through the shell dev server on 3000
- **THEN** it carries the same headers and values as in containers

#### Scenario: Realm headers after reset
- **WHEN** the developer runs `scripts/infra.sh reset` then `scripts/infra.sh up`
- **THEN** the realm `erp-lab` has these browser security headers

### Requirement: The shell adds only Permissions-Policy to Keycloak pages
The shell server, in dev and in containers, SHALL add the shell's `Permissions-Policy` to responses proxied to Keycloak
under `/auth` and no other security header.

#### Scenario: No duplicate security headers on the login page
- **WHEN** the login page is opened through the shell, in dev or in containers
- **THEN** it carries the shell's `Permissions-Policy` once, and every other security header once, with Keycloak's value

### Requirement: No screen raises a CSP violation
No screen or state that the accessibility audits visit, and no step of the full-stack sign-in, SHALL raise a Content
Security Policy violation in the browser.

#### Scenario: Audited screens in dev
- **WHEN** the `@audit` tests of the shell and of every remote run against the dev servers
- **THEN** no test sees a `securitypolicyviolation` event or a console message about a Content Security Policy

#### Scenario: Full stack in containers
- **WHEN** the full-stack browser test signs in through the Keycloak page, opens Fleet, Customers, Contracts and
  Billing as `admin`, and signs out
- **THEN** no page in that run raises a CSP violation, including the Keycloak login page and a wrong-password attempt

#### Scenario: Injected inline script is refused
- **WHEN** a test inserts an inline `<script>` element into the shell page from page script
- **THEN** the script does not run and a `securitypolicyviolation` event with `violatedDirective` starting with
  `script-src` fires

#### Scenario: Framing is refused
- **WHEN** a page on another origin puts the shell in an `iframe`
- **THEN** the browser refuses to render the shell in that frame
