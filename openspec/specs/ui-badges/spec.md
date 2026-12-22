# ui-badges Specification

## Purpose

The one status badge all screens use, so a status always reads the same and never by colour alone.

## Requirements

### Requirement: Shared status badge

Every status shown in a table, list or detail view SHALL be rendered by the shared `Badge` from `@erp/ui`, with a
tone from success, warning, danger, info, neutral or accent. The status text SHALL be the badge content, and a shape
marker SHALL accompany it, so colour is never the only signal. Text over the badge tint SHALL reach 5:1 on the page, card and
dialog surfaces.

#### Scenario: Status as text

- **WHEN** a vehicle list shows a vehicle that is in stock
- **THEN** the row contains the text "In stock" in an element with tone `success`, and no `aria-label` replaces it

#### Scenario: Contrast

- **WHEN** the tone tokens are checked against the card and dialog surfaces
- **THEN** every tone's text reaches at least 5:1 over its tint
