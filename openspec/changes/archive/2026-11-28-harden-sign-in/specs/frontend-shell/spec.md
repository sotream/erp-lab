## MODIFIED Requirements

### Requirement: Signed-out users are sent to login
On start the shell SHALL ask `/api/me`; on 401 it SHALL send the browser to the login with the current path as the
return target, and after login SHALL open that path. While it asks, the shell SHALL show its loading state, not a
module. It SHALL show "Sign-in failed" only when it is signed out and the address carries the gateway's marker
`login=failed` or `login=ok`; it reads the marker once and removes it from the address. Without a marker it always
sends the browser to login.

#### Scenario: Sign-in does not loop
- **WHEN** the shell opens with `?login=ok` and `/api/me` still answers 401
- **THEN** it shows that sign-in failed with a retry action, does not redirect, and the address no longer has `login`

#### Scenario: Failed sign-in reported
- **WHEN** the shell opens with `?login=failed` and `/api/me` answers 401
- **THEN** it shows "Sign-in failed" with a retry action, does not redirect, and the address no longer has `login`

#### Scenario: Abandoned login
- **WHEN** a signed-out user opens the shell, lands on the login page, goes Back, lands on the login page again and
  goes Back a second time
- **THEN** each time the browser is on the login page and the shell never shows "Sign-in failed"

#### Scenario: Restored from the back-forward cache

- **WHEN** the shell page is shown again from the back-forward cache (`pageshow` with `persisted`) while signed out
- **THEN** the shell calls login, and the shell HTML is served with `Cache-Control: no-store`

#### Scenario: Marker while signed in
- **WHEN** a signed-in user opens `/?login=failed` or `/?login=ok`
- **THEN** the shell shows home and the address no longer has `login`

#### Scenario: Unsafe return path ignored
- **WHEN** the return target is `//evil.example`, `/\evil.example` or an absolute URL
- **THEN** after login the shell opens `/`

#### Scenario: Deep link while signed out
- **WHEN** a signed-out user opens `/fleet/<id>`
- **THEN** the browser goes to the Keycloak login and, after signing in, shows `/fleet/<id>`

### Requirement: Auth paths stay on the shell origin
The shell server (dev and container) SHALL forward `/oauth2/**`, `/login/**` and `/logout` to the gateway as it does
`/api/**`, with the original host and scheme, so the login redirect and callback use the shell origin. It SHALL
forward an allowlist of Keycloak login paths under `/auth` straight to Keycloak.

#### Scenario: Login starts on the shell origin
- **WHEN** a browser opens `/oauth2/authorization/keycloak` on the shell origin
- **THEN** it is redirected to `/auth/realms/erp-lab/protocol/openid-connect/auth` on the shell origin, with
  `redirect_uri` on the shell origin

## ADDED Requirements

### Requirement: Keycloak internals stay off the app origin
Under `/auth` the shell server SHALL forward only the realm's authorization, logout and login-action paths and the
exact erp-lab theme files; every other `/auth` path, and any path with dot-segments, `;`, `//` or encoded `/`, `\`
or `.`, SHALL answer 404. It SHALL strip the app's own cookies from requests to Keycloak. The admin console stays on
the loopback-only Keycloak port. No response SHALL reveal the server version.

#### Scenario: Admin console not on the app origin
- **WHEN** `/auth/admin/` and `/auth/admin/master/console/` are requested on the shell origin
- **THEN** both answer 404

#### Scenario: Other realms and endpoints
- **WHEN** `/auth/`, `/auth/realms/master/`, `/auth/realms/erp-lab`, `/auth/realms/erp-lab/.well-known/openid-configuration`,
  `/auth/realms/erp-lab/account/`, `/auth/realms/erp-lab/protocol/openid-connect/token`, `.../certs`, `.../userinfo`,
  `/auth/health/ready` and `/auth/metrics` are requested on the shell origin
- **THEN** each answers 404
- **AND** `/admin`, `/health`, `/metrics` and `/AUTH/admin/`, requested with `Accept: text/html`, answer the shell page,
  never Keycloak

#### Scenario: Path tricks
- **WHEN** `/auth/resources/x/..;/admin/`, `/auth//realms/erp-lab/account/` or a login-actions path with `%2e%2e`
  segments is requested
- **THEN** it answers 404

#### Scenario: Login actions are reachable
- **WHEN** the login form posts to `login-actions/authenticate`, and the restart and required-action paths under
  `/auth/realms/erp-lab/login-actions/` are requested
- **THEN** they reach Keycloak on the shell origin

#### Scenario: App cookies stay in the app
- **WHEN** a `/auth` path is requested on the shell origin with `ERP_SESSION` and `XSRF-TOKEN` at the start, middle and
  end of the `Cookie` header, and the target is an echo stub that answers with the `Cookie` header it received
- **THEN** the echoed header carries neither `ERP_SESSION` nor `XSRF-TOKEN`, and the other cookies are kept

#### Scenario: No server version
- **WHEN** any page or `/auth` path is requested on the shell origin
- **THEN** the `Server` header, if present, carries no version

#### Scenario: Admin console on the Keycloak port
- **WHEN** an admin token is obtained from `http://localhost:<KEYCLOAK_PORT>/auth/realms/master` and the console page
  `http://localhost:<KEYCLOAK_PORT>/auth/admin/master/console/` is opened
- **THEN** the token reads `/auth/admin/realms/erp-lab`, and the console's login form loads its master-realm
  authorization endpoint on the Keycloak port

#### Scenario: Shared allowlist
- **WHEN** the dev server and the container shell server are checked against `infra/auth-allowlist.json`
- **THEN** every row answers as the table says on both

### Requirement: Login page in the app's look
Keycloak's login pages SHALL use the `erp-lab` theme: the erp-lab mark and wordmark, a heading "Sign in", the title
"Sign in · erp-lab", the app's font, colours and background, all taken from `@erp/tokens`. The mark in the theme SHALL
be the same path as the shared `Logo`.

#### Scenario: Branded login
- **WHEN** the login page is shown
- **THEN** it shows the mark and the wordmark "erp-lab", the heading "Sign in" and the title "Sign in · erp-lab", the
  body renders in Inter and the page background is the app's paper colour with its fields
- **AND** no request the page makes answers 404

#### Scenario: Mark stays in sync
- **WHEN** the path in `Logo` differs from the path in the theme's `template.ftl`
- **THEN** the icons copies test fails naming that file
