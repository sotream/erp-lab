# Spec Delta

## ADDED Requirements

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
