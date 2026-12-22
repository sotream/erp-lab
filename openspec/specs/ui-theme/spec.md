# ui-theme Specification

## Purpose

The sand and terracotta palette and the light and dark themes of the shell and all remotes.

## Requirements

### Requirement: Sand and terracotta palette

The UI SHALL use the A6a palette from `@erp/tokens`: warm sand page and surfaces, warm near-black ink text, one
terracotta accent for primary actions, links, the active navigation marker and chart data, semantic status tones,
and a warm near-black sidebar. There SHALL be no blur, translucent glass, animated background or gradient fill on
controls, and no serif typeface anywhere.

#### Scenario: Light by default

- **WHEN** the shell opens with no saved choice and the system prefers a light scheme
- **THEN** the page background is the sand token, primary buttons are terracotta with white text, and the sidebar is
  warm near-black

#### Scenario: No glass left

- **WHEN** the shell and each remote screen are rendered
- **THEN** no element has a backdrop filter and the page has no animated background layer

#### Scenario: Sans-serif only

- **WHEN** the computed font family of headings, body, table cells and figures is read
- **THEN** each starts with Inter and every family listed is a sans-serif or monospace stack

### Requirement: Theme toggle

The shell bar SHALL have a button named "Toggle dark mode" with `aria-pressed` reflecting the dark theme. Activating it
SHALL switch the whole UI, shell and remotes, between the light and dark themes and save the choice. Without a saved
choice the system `prefers-color-scheme` SHALL decide.

#### Scenario: System preference

- **WHEN** the shell opens with no saved choice and the system prefers dark
- **THEN** the page is in the dark theme and the toggle is pressed

#### Scenario: Toggle persists

- **WHEN** the user activates the toggle and reloads
- **THEN** the chosen theme is applied again, whatever the system prefers

#### Scenario: Remotes follow

- **WHEN** the dark theme is on and the Fleet list is open in the shell
- **THEN** the Fleet table uses the dark surface and text tokens

### Requirement: Readable in both themes

Text SHALL reach 5:1 against the surface it sits on in both themes, graphics (focus ring, chart line, control
borders, sidebar marker) 3:1. Every interactive element SHALL show a visible keyboard focus ring. Motion SHALL be off
under `prefers-reduced-motion`.

#### Scenario: Token matrix

- **WHEN** the tokens tests run
- **THEN** every text token on every surface token, every status tone over its tint on every surface, the accent fills
  with their ink, and the sidebar text tiers on the sidebar reach 5:1 in the light and the dark theme, and the focus
  ring, chart colour, control border and sidebar marker reach 3:1

#### Scenario: Reduced motion

- **WHEN** the user prefers reduced motion
- **THEN** table rows, KPI cards, module tiles and skeletons do not animate and the count-up shows its final value

#### Scenario: Header search has its own ring

- **WHEN** the keyboard moves focus to the search field in the header
- **THEN** that field itself shows an outline or ring, not only a changed border of its frame
