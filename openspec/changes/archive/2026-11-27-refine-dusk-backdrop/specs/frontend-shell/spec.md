## ADDED Requirements

### Requirement: Calm background

The shell background SHALL be nine soft, muted colour fields, one centred in each third of the viewport's width and
height, blurred and static, over the base gradient, with no repeating line pattern at any width.

#### Scenario: No ruled lines

- **WHEN** the shell is open at 1440×900 and at 375×800
- **THEN** neither the page background nor its background layer uses a repeating gradient

#### Scenario: Nine evenly placed fields

- **WHEN** the shell is open
- **THEN** the background layer has nine colour fields, and each third-by-third cell of the viewport contains
  exactly one field centre

#### Scenario: Static

- **WHEN** the shell is open
- **THEN** neither the page nor its background layer has an animation

### Requirement: Glass surfaces

The header, the navigation and the content panels of every remote (tables, empty and error panels) SHALL be
frosted glass: translucent (fill alpha at most 0.5), blurred 24px behind, with a light top edge and a thin outline.
Form controls stay opaque enough to read. Cards use a 12px radius and inner elements 6px.

#### Scenario: Header and navigation are glass

- **WHEN** the shell is open with at least one module
- **THEN** the header and the navigation have a 24px backdrop blur, a background alpha at most 0.5 and a 12px
  radius

#### Scenario: Remote panels follow

- **WHEN** the Fleet vehicle list, its empty state and the Customers list are open in the shell
- **THEN** each panel has the same blur, alpha limit and 12px radius

#### Scenario: Controls stay readable

- **WHEN** the Fleet status filter or the Customers search field is shown
- **THEN** its background alpha is at least 0.8 and its radius 6px

### Requirement: Readable text on glass

Body and muted text on glass SHALL have a contrast of at least 4.5:1 against the brightest colour a glass panel can
show (the brightest field under the glass, with the edge sheen).

#### Scenario: Worst-case contrast from the tokens

- **WHEN** the worst-case composite is computed from the field, glass and sheen tokens
- **THEN** the ink and muted text tokens used on glass reach at least 4.5:1 against it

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
