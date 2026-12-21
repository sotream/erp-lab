# ui-icons Specification

## Purpose
The shared inline-SVG icon set used by every remote and the shell: its drawing rules, accessible naming, and the icons shown on primary actions and for Billing.

## Requirements

### Requirement: Shared icon set

The shared icon set SHALL draw each icon as inline SVG on a 24px grid with a 1.75px stroke in the current text
colour, with no fills and no external files. It SHALL contain at least `car`, `users`, `document`, `calculator`
(for the coming contracts calculator), `plus`, `search`, `sign-out`, `arrow-left`, `check` and `x`. Without a title
an icon is hidden from assistive technology; with a title it is an image named by that title. An unknown or missing
name renders nothing.

#### Scenario: Decorative by default

- **WHEN** a screen renders the `plus` icon without a title
- **THEN** the SVG has `aria-hidden="true"`, `focusable="false"`, a 24×24 view box and the current colour as stroke

#### Scenario: Labelled icon

- **WHEN** a screen renders the `check` icon with title "Approved"
- **THEN** the SVG has role `img` and the accessible name "Approved"

#### Scenario: Unknown or missing name

- **WHEN** a screen asks for the name `rocket`, or for no name
- **THEN** nothing is rendered and nothing is thrown

### Requirement: Icons on primary actions

Primary actions SHALL show an icon before their text and keep the text as their accessible name.

#### Scenario: Fleet actions

- **WHEN** a fleet manager opens the vehicle list and then a vehicle
- **THEN** "Add vehicle" shows `plus` and "Back to list" shows `arrow-left`

#### Scenario: Customers actions

- **WHEN** a sales user opens the customer list, a customer and an application
- **THEN** "Register customer" shows `plus`, "New application" shows `document`, the search field shows `search`
  next to it while its accessible name stays "Search", and "Back to customers" and "Back to applications" show
  `arrow-left`

#### Scenario: Decision buttons

- **WHEN** a credit officer opens an application in review and presses "Decide"
- **THEN** "Decide" shows `check`, and in the dialog "Approve" shows `check` and "Reject" shows `x`, each keeping its
  accessible name

### Requirement: Receipt icon for Billing

The shared icon set SHALL contain a `receipt` icon, drawn like every other icon (inline SVG on the 24px grid, 1.75px
stroke in the current text colour, no fill), for the Billing navigation entry.

#### Scenario: Receipt icon renders

- **WHEN** a screen renders the `receipt` icon without a title
- **THEN** an SVG with `aria-hidden="true"`, a 24×24 view box and the current colour as stroke is rendered
