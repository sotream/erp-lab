# Spec Delta

## ADDED Requirements

### Requirement: Signed-out users are sent to login
On start the shell SHALL ask `/api/me`; on 401 it SHALL send the browser to the login with the current path as the
return target, and after login SHALL open that path. While it asks, the shell SHALL show its loading state, not a
module.

#### Scenario: Sign-in does not loop
- **WHEN** the browser returns from Keycloak and `/api/me` still answers 401
- **THEN** the shell shows that sign-in failed with a retry action, instead of redirecting again

#### Scenario: Unsafe return path ignored
- **WHEN** the return target is `//evil.example`, `/\evil.example` or an absolute URL
- **THEN** after login the shell opens `/`

#### Scenario: Deep link while signed out
- **WHEN** a signed-out user opens `/fleet/<id>`
- **THEN** the browser goes to the Keycloak login and, after signing in, shows `/fleet/<id>`

### Requirement: User menu and logout
The shell header SHALL show the signed-in user's name and a "Sign out" action that signs out through the gateway.

#### Scenario: Header shows the user
- **WHEN** user `fleet` is signed in
- **THEN** the header shows the user's name and a "Sign out" button

#### Scenario: Sign out
- **WHEN** the user clicks "Sign out"
- **THEN** the session ends and the next visit asks for the login again

### Requirement: Modules follow the user's roles
A `remotes.json` entry MAY list `roles`; the shell SHALL show the entry's link and route only to users holding one of
them (or `admin`). An entry without `roles` SHALL be shown to every signed-in user. A hidden module's route SHALL show
"Page not found".

#### Scenario: Module hidden by role
- **WHEN** an entry lists `roles: ["accountant"]` and a `sales` user is signed in
- **THEN** its link is absent and its route shows "Page not found"

#### Scenario: Admin sees everything
- **WHEN** the same entry is checked for an `admin` user
- **THEN** its link and route are available

### Requirement: Auth paths stay on the shell origin
The shell server (dev and container) SHALL forward `/oauth2/**`, `/login/**` and `/logout` to the gateway as it does
`/api/**`, with the original host and scheme, so the login redirect and callback use the shell origin.

#### Scenario: Login starts on the shell origin
- **WHEN** a browser opens `/oauth2/authorization/keycloak` on the shell origin
- **THEN** it is redirected to Keycloak with `redirect_uri` on the shell origin
