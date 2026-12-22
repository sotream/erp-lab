# frontend-shell Specification

## Purpose
The host web app that renders the erp-lab layout and loads module remotes at runtime, so each remote can be
deployed on its own without rebuilding the shell.

## Requirements

### Requirement: Shell renders the layout
The shell SHALL render a header with the product name "erp-lab" linking to `/`, a navigation area, and a content
area on every route. Opening any shell route directly by URL SHALL load the shell.

#### Scenario: Home page
- **WHEN** a user opens `/`
- **THEN** the page shows the header "erp-lab", the navigation area and a home content area

#### Scenario: Direct load of a deep route
- **WHEN** a user opens `/fleet` directly in a new tab
- **THEN** the shell loads and handles the route (remote, fallback or not-found), with no server 404

### Requirement: Remotes come from a runtime manifest
The shell SHALL read the list of remotes at startup from a JSON manifest served next to the shell (not compiled
into the bundle). Each entry SHALL have non-empty strings `name`, `url` (the remote entry URL), `route` and `label`; `route` SHALL
start with `/` and SHALL NOT be `/`. The shell SHALL
show one navigation link per entry. Changing the manifest SHALL change the navigation without rebuilding the shell.

#### Scenario: Manifest with one remote
- **WHEN** the manifest lists one remote with label "Fleet" and route `/fleet`
- **THEN** the navigation shows one link "Fleet" pointing to `/fleet`

#### Scenario: Manifest changed without rebuild
- **WHEN** the manifest file on the server is replaced with one listing a second remote, and the page is reloaded
- **THEN** the navigation shows both links, with no new shell build

#### Scenario: Invalid manifest
- **WHEN** the manifest is missing (404) or is not a valid JSON array
- **THEN** the shell renders the layout with the empty state and logs the problem to the console

#### Scenario: Invalid or duplicate entry
- **WHEN** the manifest has one valid entry, one entry without `url`, one with route `/`, and one repeating the
  valid entry's `name` or `route`
- **THEN** the navigation shows only the first valid entry and each dropped entry is logged to the console

### Requirement: Remote routes include their sub-paths
A remote's route SHALL match its path and every path below it. The remote handles the sub-paths.

#### Scenario: Sub-path of a remote route
- **WHEN** the manifest lists a remote with route `/fleet` and the user opens `/fleet/vehicles/1`
- **THEN** the shell renders that remote (or its fallback), not the not-found page

### Requirement: Empty state when no remotes
When the manifest lists no remotes, the shell SHALL show an empty state with the heading "No modules installed".

#### Scenario: Empty manifest
- **WHEN** the manifest is `[]`
- **THEN** the navigation has no module links and the content area shows the heading "No modules installed"

### Requirement: A failing remote does not break the shell
If a remote cannot be loaded (network error, missing entry, error thrown while rendering), the shell SHALL show an
error fallback in the content area for that route, with the heading "Module unavailable" and the remote's label in an
alert, and SHALL keep the header, navigation and other routes working.

#### Scenario: Remote URL unreachable
- **WHEN** the manifest lists a remote whose `url` does not respond and the user opens its route
- **THEN** the content area shows the heading "Module unavailable" and an alert with the remote's label
- **AND** the header and navigation remain visible and usable

#### Scenario: Navigate away from a failed remote
- **WHEN** a remote route shows the error fallback and the user clicks the "erp-lab" header link
- **THEN** the home content renders normally

### Requirement: Unknown route shows not-found page
The shell SHALL show a not-found page inside the layout for any route that is neither home nor a manifest route, with
the heading "Page not found".

#### Scenario: Unknown route
- **WHEN** a user opens `/no-such-page`
- **THEN** the content area shows the heading "Page not found" and the navigation remains visible

### Requirement: The shell proxies the API on its own origin
The shell's server (dev server and container) SHALL forward every request under `/api/**` to the gateway, so the
shell and its remotes call the API on the shell's own origin. The gateway address SHALL be configurable.

#### Scenario: API through the shell origin
- **WHEN** the full stack runs and a client calls `/api/fleet/vehicles` on the shell origin without an `Origin`
  header, as a same-origin browser GET does
- **THEN** it gets the gateway's JSON page, so no CORS is involved

#### Scenario: Gateway down
- **WHEN** the gateway is not running and the browser calls `/api/fleet/vehicles` on the shell origin
- **THEN** the response is a 502 or 503 error, not the shell's `index.html`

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
`/api/**`, with the original host and scheme, so the login redirect and callback use the shell origin. It SHALL
forward an allowlist of Keycloak login paths under `/auth` straight to Keycloak.

#### Scenario: Login starts on the shell origin
- **WHEN** a browser opens `/oauth2/authorization/keycloak` on the shell origin
- **THEN** it is redirected to `/auth/realms/erp-lab/protocol/openid-connect/auth` on the shell origin, with
  `redirect_uri` on the shell origin

### Requirement: Module icons in the navigation

A manifest entry MAY name an `icon` from the shared icon set. The navigation SHALL show that icon before the
module's label; an unknown, missing or non-text icon shows the label alone and does not make the entry invalid. The
link's accessible name stays the label.

#### Scenario: Icon from the manifest

- **WHEN** the manifest entry for Fleet has `icon: "car"`
- **THEN** the "Fleet" navigation link contains an SVG and its accessible name is "Fleet"

#### Scenario: Unknown or bad icon

- **WHEN** one entry names `icon: "rocket"` and another `icon: 5`
- **THEN** both are listed with their labels and no icon

#### Scenario: Sign out has an icon

- **WHEN** a signed-in user looks at the header
- **THEN** the "Sign out" button contains an SVG and its accessible name is "Sign out"

### Requirement: Favicon

The shell SHALL serve the mark as an SVG favicon at `/favicon.svg`, linked from its HTML page, drawn in a dark
colour by default and in a light one when the browser prefers a dark scheme. The README copy of the mark has the
same path and colours. Neither copy drifts from `Logo`.

#### Scenario: Favicon is linked and served

- **WHEN** the shell on port 3000 loads
- **THEN** the page links an `image/svg+xml` icon at `/favicon.svg`, and `GET /favicon.svg` returns `image/svg+xml`
  with the mark's path and a `prefers-color-scheme: dark` rule

#### Scenario: Copies stay in sync

- **WHEN** the path in `Logo` differs from the path in `shell/public/favicon.svg` or `docs/images/logo.svg`
- **THEN** a unit test fails naming that file

#### Scenario: README copy works on any theme

- **WHEN** `docs/images/logo.svg` is read
- **THEN** it contains no `currentColor` and has a `prefers-color-scheme: dark` rule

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

### Requirement: Header fits narrow screens
At every width from 320 px up, the header SHALL keep the "Sign out" label on one line, without horizontal page
scroll. At 640 px and below, the user's name SHALL be shown in full on a row of its own below the brand link and
"Sign out", wrapping rather than being cut off, and the header SHALL scroll with the page. Above 640 px the header
SHALL stay one row and sticky, and a name too long for it keeps the existing ellipsis.

#### Scenario: Header on a 390 px phone
- **WHEN** "Accountant" is signed in and opens `/` at 390×844
- **THEN** the header shows "Accountant" in full with no ellipsis, the "Sign out" label is on one line, the brand
  link and "Sign out" are on one row with the name below them, and the page has no horizontal scroll

#### Scenario: Header at 320 px
- **WHEN** "Sales Representative" is signed in and opens `/` at 320×800
- **THEN** the header shows "Sales Representative" in full with no ellipsis on its own row, the "Sign out" label is
  on one line on the brand link's row, and the page has no horizontal scroll

#### Scenario: Long name at 320 px
- **WHEN** a user named "Maximiliane Theodora Hohenzollern-Sigmaringen" is signed in and opens `/` at 320×800
- **THEN** the whole name is visible, wrapped onto more than one line inside the header, the "Sign out" label is on
  one line, and the page has no horizontal scroll

#### Scenario: Header scrolls with the page on a phone
- **WHEN** the vehicle list with 20 rows is scrolled down by at least 150 px at 390×844, and again at 1280×800
- **THEN** at 390 the header's top edge is higher in the viewport than before the scroll, and at 1280 it stays at
  16 px from the top of the viewport, the same as before the scroll

#### Scenario: Desktop header unchanged
- **WHEN** "Sales Representative" is signed in and opens `/` at 1280×800
- **THEN** the brand link, the name and "Sign out" are on one row and the header is 60 px high, as before this change

### Requirement: Tenant in the header

The shell SHALL show the signed-in user's tenant name in the user menu. When `/api/me` answers 403 the shell SHALL
show a "No access" message with a Sign out action and SHALL NOT start another login.

#### Scenario: Tenant name

- **WHEN** a user of tenant "Beta Fleet" is signed in
- **THEN** the user menu shows "Beta Fleet"

#### Scenario: No tenant

- **WHEN** `/api/me` answers 403
- **THEN** the shell shows "No access" and a "Sign out" button, and no login starts

### Requirement: Tenant branding

The shell SHALL apply the accent of the user's tenant through the `data-accent` attribute of `<html>` (a preset slug, or
`custom` for a hex) and SHALL show
the tenant's logo initials in the sidebar brand mark. It SHALL inject no inline style or style element for it.

#### Scenario: Accent and initials from the tenant

- **WHEN** `/api/me` answers a tenant with accent `ocean` and initials "AC"
- **THEN** `<html>` has `data-accent="ocean"` and the brand mark shows "AC"

#### Scenario: Missing branding falls back

- **WHEN** the tenant has no accent or an unknown one
- **THEN** no `data-accent` is set and the default logo glyph stays

#### Scenario: Every accent is readable in both themes

- **WHEN** the contrast matrix runs for every accent in the light and the dark theme
- **THEN** every text token passes 5:1 and accent-ink on accent passes 5:1

#### Scenario: Custom colour in both themes

- **WHEN** the tenant's accent is `#ffff00`
- **THEN** `data-accent` is `custom`, the light theme uses a darker shade and the dark theme a lighter or equal one,
  text stays at 5:1 in both, and no element or style tag carries the accent

#### Scenario: Any colour is readable

- **WHEN** the contrast matrix runs for colours across the whole colour cube
- **THEN** every derived text token passes 5:1 and every derived graphic 3:1 in the light and the dark theme

### Requirement: Tenant settings screen

The shell SHALL offer "Settings" at `/settings` to admins only, to edit the tenant name, accent (shared Select) and
logo initials.

#### Scenario: Admin sees the link and the form

- **WHEN** an admin opens the shell
- **THEN** the nav has "Settings" and `/settings` shows the heading "Tenant settings" and the fields "Name",
  "Accent" and "Logo initials", filled with the current values

#### Scenario: Other roles do not

- **WHEN** a non-admin opens the shell, or goes to `/settings`
- **THEN** there is no "Settings" link and the page is "Page not found"

#### Scenario: Save applies the look

- **WHEN** an admin changes the accent and initials and saves
- **THEN** the status says "Settings saved", `data-accent` and the brand mark change at once, and the tenant name
  chip shows the new name

#### Scenario: Server rejection is shown

- **WHEN** the gateway answers 400 or 403 on save
- **THEN** an alert says the settings were not saved and the form keeps the typed values

#### Scenario: Field errors

- **WHEN** an admin saves with an empty name or invalid initials
- **THEN** the field is `aria-invalid` with `aria-describedby` to its message, nothing is sent

#### Scenario: Custom colour shows the adjusted result

- **WHEN** an admin chooses "Custom colour" and picks a hex
- **THEN** the screen shows the picked value and the light and dark shades that will be used

### Requirement: Brand mark on its tile

The shared icon set SHALL export the erp-lab mark as `Logo`: one solid SVG path on a 64 grid drawn in `currentColor`,
decorative unless given a title. The shell header's home link SHALL show the mark before the text "erp-lab", white on
an accent-coloured tile (the tile shows the tenant's initials instead when it has them); the link's accessible name
stays "erp-lab", and the header keeps its label.

#### Scenario: Mark in the header

- **WHEN** a signed-in user opens the shell
- **THEN** the header's home link contains the mark, its accessible name is exactly "erp-lab", the mark is hidden
  from assistive technology, and the link is at least 24px high

#### Scenario: Mark is white on the brand tile

- **WHEN** the mark in the header is rendered for a tenant without initials
- **THEN** its fill is white and its tile has the accent gradient

#### Scenario: Mark with a title

- **WHEN** `Logo` is rendered with the title "erp-lab"
- **THEN** it is an image named "erp-lab"
