## MODIFIED Requirements

### Requirement: Non-text contrast reaches 3:1

The focus indicator SHALL reach at least 3:1 against the page, card and sidebar surfaces it is drawn on. Field
borders, radio buttons, checkboxes and any colour cue that carries meaning SHALL reach at least 3:1 against their
adjacent colour as rendered. Status is never shown by colour alone.

#### Scenario: Focus indicator

- **WHEN** the focus colour is checked against the page and card surfaces and the sidebar
- **THEN** it reaches at least 3:1 against each

#### Scenario: Controls as rendered

- **WHEN** a form with text fields, a select and radio buttons is shown
- **THEN** each control's boundary reaches at least 3:1 against the surface around it

#### Scenario: Status as text

- **WHEN** the vehicle list, the applications list and the contract list show items in different statuses
- **THEN** each status is written as text in the row, not shown by colour alone

## ADDED Requirements

### Requirement: Visible text contrast is at least 5:1

Every visible text on every audited screen and state SHALL reach at least 5:1 against its rendered background,
including field values, placeholders and status labels (status colours are checked only here, as rendered). Text the general rules leave undecided fails
unless this check measured it.

#### Scenario: Every screen and state

- **WHEN** the contrast check runs on every screen and state of the screens and states requirements, with animations and transitions
  stopped
- **THEN** no visible text, field value or placeholder is below 5:1

#### Scenario: The check itself

- **WHEN** the contrast check runs on a fixture page with one text at 4.6:1 and one at 5.2:1 on a card, and on texts
  that are faded by an ancestor's opacity, drawn over a gradient, or coloured by a text fill colour
- **THEN** it fails naming the 4.6:1 text and the faded text, and measures each of the others with its real colours

#### Scenario: Unresolved contrast fails

- **WHEN** the general audit cannot decide the contrast of a text and the contrast check did not measure it
- **THEN** the audit fails and names that element

## REMOVED Requirements

### Requirement: Rendered text contrast reaches 5:1

**Reason**: it described glass surfaces and the dusk colour, which no longer exist.

**Migration**: "Visible text contrast is at least 5:1".
