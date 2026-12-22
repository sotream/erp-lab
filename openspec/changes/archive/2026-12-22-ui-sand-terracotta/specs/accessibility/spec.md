## REMOVED Requirements

### Requirement: Text contrast tokens reach 5:1

**Reason**: Its scenarios describe glass and background fields, which no longer exist.
**Migration**: Replaced by "Text contrast tokens reach 5:1 in both themes".

## ADDED Requirements

### Requirement: Text contrast tokens reach 5:1 in both themes

Every text colour token SHALL reach at least 5:1 against every surface it is drawn on, in the light and in the dark
theme, computed from `tokens.css`. This is stricter than WCAG 1.4.3 (4.5:1) and also applies to disabled-looking text
and placeholders: no text is exempt.

#### Scenario: Text on surfaces

- **WHEN** the page, card, raised-card and hover surfaces of each theme are computed
- **THEN** ink, ink-2, muted, disabled ink, accent text, accent-hi, link, danger, amber and success reach at least
  5:1 on each

#### Scenario: Fills and the sidebar

- **WHEN** the accent and accent-hi fills, the accent tint and the sidebar and its hover or active fill are computed
- **THEN** accent-ink on both accent fills, accent text on its tint, and the three sidebar text tiers on the sidebar
  and on its hover fill reach at least 5:1

#### Scenario: Status tones

- **WHEN** each status tone's text is computed over its own tint on each surface
- **THEN** it reaches at least 5:1

#### Scenario: Disabled-looking text

- **WHEN** a disabled button or field is shown
- **THEN** its text reaches at least 5:1 against its background, and it is told apart from an enabled one by
  something other than colour
