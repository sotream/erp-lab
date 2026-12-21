## MODIFIED Requirements

### Requirement: Vehicle detail

`/fleet/{id}` SHALL show the vehicle's fields and its status, offer only the status moves the lifecycle allows from
the current status (none for `SOLD` and `LEASED`), and offer "Record mileage" (not for `SOLD`), which opens a dialog
"Record mileage" with the field "Mileage reading", "Cancel" and "Save". Each action SHALL send the version it read;
after success the detail SHALL show the returned vehicle. Controls disabled while an action runs keep 5:1 text and
look disabled by more than colour.

#### Scenario: Allowed moves only
- **WHEN** the vehicle is `IN_STOCK`
- **THEN** the actions offered are "Send to service", "Mark as sold" and "Record mileage", and nothing else

#### Scenario: Selling asks first
- **WHEN** the user clicks "Mark as sold"
- **THEN** the UI asks to confirm, says it cannot be undone, and sends the request only after confirmation

#### Scenario: Mileage recorded
- **WHEN** a fleet manager presses "Record mileage", enters a reading at or above the current mileage and at most
  2,000,000, and presses "Save"
- **THEN** one request is sent with the version read, the dialog closes, the detail shows the new mileage, and the
  status region says "Mileage recorded"

#### Scenario: Invalid mileage reading
- **WHEN** the user saves a reading that is empty, not a whole number, below the current mileage, or 2,000,001
- **THEN** no request is sent, the dialog stays open, and the field says why

#### Scenario: Mileage at the limits
- **WHEN** the vehicle has 12000 km and the user saves 12000, and on another try 2,000,000
- **THEN** each reading is accepted and sent

#### Scenario: Action fails or is clicked twice
- **WHEN** a status action or "Save" in the mileage dialog is clicked twice quickly, and then the API answers 5xx
- **THEN** one request is sent, the controls are disabled while it runs with their text still readable, and the
  detail (or the open dialog, for the mileage) shows that nothing changed

#### Scenario: Someone else changed it
- **WHEN** the API answers 409 for a stale version
- **THEN** the detail says the vehicle changed meanwhile (inside the mileage dialog when it is open), reloads it and
  shows the current values

#### Scenario: Unknown vehicle
- **WHEN** the API answers 404
- **THEN** the heading is "Vehicle not found" and a link leads back to the list

### Requirement: Record a return from the detail

For `fleet-manager` and `admin`, the detail of a `LEASED` vehicle without an open return SHALL offer "Record return"
from the lease start date (Berlin) on, and before it say "A return is possible from {date}". It opens a dialog
"Record return" with "Odometer (km)", 0 to 10 damage lines ("Description", "Amount (EUR)") and a live damages total.
"Continue" checks the API's rules and shows the confirmation step; only "Confirm" sends. Other users SHALL see no
return form.

#### Scenario: Record a return

- **WHEN** user `fleet` opens a leased vehicle whose lease has started, presses "Record return", enters 11262 km and
  two damages of 350.00 and 420.55, presses "Continue" and then "Confirm"
- **THEN** the dialog shows the damages total 770.55 before sending, one request is sent with the version read, the
  dialog closes, focus is on the vehicle heading, and the detail then shows the recorded return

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

- **WHEN** the user presses "Continue" on a valid form
- **THEN** the confirmation step says "Record the return? The contract will be closed and this cannot be undone. A
  return before the contract end can be an early termination: the final invoice then adds the remaining principal of
  the installments not yet issued and a 3 % penalty."

#### Scenario: Invalid input is caught before sending

- **WHEN** the user enters a reading below the current mileage, a blank damage description or an amount of 20000.01
- **THEN** no request is sent, the confirmation step does not appear, and each field says why

#### Scenario: Lease not started

- **WHEN** user `fleet` opens a leased vehicle whose lease starts 2027-01-01 and today in Berlin is 2026-12-31
- **THEN** the detail says "A return is possible from 2027-01-01" and offers no "Record return"

#### Scenario: Cancel the confirmation

- **WHEN** the user fills the form, presses "Continue", and then "Back" or Escape
- **THEN** nothing is sent, the dialog shows the form with the typed values and damage lines, and focus is on
  "Continue"

#### Scenario: Server rejects the return

- **WHEN** the API answers 422 for the reading, 400 for a damage field, or 409
- **THEN** a 422 or 400 shows the form step again and marks and focuses the field it names; a 409 says inside the
  dialog that the vehicle changed meanwhile and reloads it

#### Scenario: Read-only users

- **WHEN** user `sales` opens a leased vehicle
- **THEN** there is no "Record return" and no return form
