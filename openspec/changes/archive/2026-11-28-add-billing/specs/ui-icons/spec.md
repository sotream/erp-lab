## ADDED Requirements

### Requirement: Receipt icon for Billing

The shared icon set SHALL contain a `receipt` icon, drawn like every other icon (inline SVG on the 24px grid, 1.75px
stroke in the current text colour, no fill), for the Billing navigation entry.

#### Scenario: Receipt icon renders

- **WHEN** a screen renders the `receipt` icon without a title
- **THEN** an SVG with `aria-hidden="true"`, a 24×24 view box and the current colour as stroke is rendered
