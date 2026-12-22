## MODIFIED Requirements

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
