## ADDED Requirements

### Requirement: Record a return from the detail

For `fleet-manager` and `admin`, the detail of a `LEASED` vehicle without an open return SHALL offer "Record return"
from the lease start date (Berlin) on, and before it say "A return is possible from {date}". The form SHALL ask for
"Odometer (km)" and 0 to 10 damage lines ("Description", "Amount (EUR)"), show the damages total as the user types,
check the API's rules before sending, and ask to confirm first. Other users SHALL see no return form.

#### Scenario: Record a return

- **WHEN** user `fleet` opens a leased vehicle whose lease has started, enters 11262 km and two damages of 350.00 and
  420.55, and confirms
- **THEN** the form shows the damages total 770.55 before sending, one request is sent with the version read, and the
  detail then shows the recorded return

#### Scenario: Damage lines

- **WHEN** the user presses "Add damage" until there are 10 lines, then "Remove" on one
- **THEN** "Add damage" is disabled at 10 lines with the text "Up to 10 damages", and enabled again at 9

#### Scenario: Damage rows have their own names

- **WHEN** the form has three damage lines
- **THEN** their fields are labelled "Damage 1 description", "Damage 1 amount (EUR)" up to "Damage 3 …", each row has
  a button "Remove damage {n}", and the damages total is plain text, not a live region

#### Scenario: Focus after adding and removing

- **WHEN** the user presses "Add damage", then "Remove damage 1" while two lines exist, then removes the last line
- **THEN** focus goes to the new row's description, then to the next row's description, then to "Add damage"

#### Scenario: Confirmation text

- **WHEN** the user submits a valid form
- **THEN** the confirmation says "Record the return? The contract will be closed and this cannot be undone."

#### Scenario: Invalid input is caught before sending

- **WHEN** the user enters a reading below the current mileage, a blank damage description or an amount of 20000.01
- **THEN** no request is sent and each field says why

#### Scenario: Lease not started

- **WHEN** user `fleet` opens a leased vehicle whose lease starts 2027-01-01 and today in Berlin is 2026-12-31
- **THEN** the detail says "A return is possible from 2027-01-01" and offers no "Record return"

#### Scenario: Cancel the confirmation

- **WHEN** the user fills the form and cancels the confirmation
- **THEN** nothing is sent and the typed values stay

#### Scenario: Server rejects the return

- **WHEN** the API answers 422 for the reading, 400 for a damage field, or 409
- **THEN** a 422 or 400 marks and focuses the field it names; a 409 says the vehicle changed meanwhile and reloads it

#### Scenario: Read-only users

- **WHEN** user `sales` opens a leased vehicle
- **THEN** there is no "Record return" and no return form

### Requirement: Follow a return to "back in stock"

While a vehicle has an open return, its detail SHALL show, to users who may read it, the return (return date, odometer, km driven, a table
captioned "Damages" or "No damages recorded", the damages total) and "Return recorded. Waiting for the final invoice
and the contract to close." It SHALL check the vehicle every second for at most 30 seconds, then offer "Refresh".
Back `IN_STOCK`, the status region SHALL announce "Vehicle back in stock" once. Tests use fake or mocked timers.

#### Scenario: Saga completes

- **WHEN** a return was recorded and the vehicle becomes `IN_STOCK` within 30 seconds
- **THEN** the detail shows "In stock" with mileage 11262 and the status region announces "Vehicle back in stock"

#### Scenario: Still waiting

- **WHEN** the vehicle stays `LEASED` with its open return for 30 seconds
- **THEN** the detail stops checking and offers "Refresh"

#### Scenario: Open a vehicle that is being returned

- **WHEN** user `fleet` or `accountant` opens a vehicle with an open return
- **THEN** the return and the waiting text are shown, and no "Record return" is offered

#### Scenario: Users who may not read the return

- **WHEN** user `sales` opens a vehicle with an open return
- **THEN** only the waiting text is shown, the return is not requested, and no "Record return" is offered
