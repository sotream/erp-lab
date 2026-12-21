# Spec Delta

## Purpose

The host web app that renders the erp-lab layout and loads module remotes at runtime, so each remote can be
deployed on its own without rebuilding the shell.

## ADDED Requirements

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
When the manifest lists no remotes, the shell SHALL show an empty state that says no modules are installed.

#### Scenario: Empty manifest
- **WHEN** the manifest is `[]`
- **THEN** the navigation has no module links and the content area shows "No modules installed"

### Requirement: A failing remote does not break the shell
If a remote cannot be loaded (network error, missing entry, error thrown while rendering), the shell SHALL show an
error fallback in the content area for that route and SHALL keep the header, navigation and other routes working.

#### Scenario: Remote URL unreachable
- **WHEN** the manifest lists a remote whose `url` does not respond and the user opens its route
- **THEN** the content area shows "Module unavailable" with the remote's label
- **AND** the header and navigation remain visible and usable

#### Scenario: Navigate away from a failed remote
- **WHEN** a remote route shows the error fallback and the user clicks the "erp-lab" header link
- **THEN** the home content renders normally

### Requirement: Unknown route shows not-found page
The shell SHALL show a not-found page inside the layout for any route that is neither home nor a manifest route.

#### Scenario: Unknown route
- **WHEN** a user opens `/no-such-page`
- **THEN** the content area shows "Page not found" and the navigation remains visible
