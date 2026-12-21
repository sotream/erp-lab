## MODIFIED Requirements

### Requirement: Glass surfaces

The header, the navigation and the content panels of every remote (tables, empty and error panels) SHALL be
frosted glass, blurred 24px behind, with a light top edge and a thin outline. Content panels are translucent (fill
alpha at most 0.5); the sticky header and navigation are denser bar glass (fill alpha at most 0.9) so their text
keeps 5:1 over anything that scrolls under them. Form controls stay opaque enough to read. Cards use a 12px radius
and inner elements 6px.

#### Scenario: Header and navigation are glass

- **WHEN** the shell is open with at least one module
- **THEN** the header and the navigation have a 24px backdrop blur, a background alpha at most 0.9 and a 12px
  radius

#### Scenario: Remote panels follow

- **WHEN** the Fleet vehicle list, its empty state and the Customers list are open in the shell
- **THEN** each panel has a 24px backdrop blur, a background alpha at most 0.5 and a 12px radius

#### Scenario: Controls stay readable

- **WHEN** the Fleet status filter or the Customers search field is shown
- **THEN** its background alpha is at least 0.8 and its radius 6px

### Requirement: Readable text on glass

All text on glass SHALL have a contrast of at least 5:1 against the brightest colour a glass panel can show (the
brightest field under the glass, with the edge sheen). The full 5:1 rule for every surface is in the
`accessibility` capability.

#### Scenario: Worst-case contrast from the tokens

- **WHEN** the worst-case composite is computed from the field, glass and sheen tokens
- **THEN** every text colour token used on glass reaches at least 5:1 against it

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

### Requirement: Empty state when no remotes
When the manifest lists no remotes, the shell SHALL show an empty state with the heading "No modules installed".

#### Scenario: Empty manifest
- **WHEN** the manifest is `[]`
- **THEN** the navigation has no module links and the content area shows the heading "No modules installed"
