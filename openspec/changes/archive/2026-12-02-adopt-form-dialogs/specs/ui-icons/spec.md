## MODIFIED Requirements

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
