## MODIFIED Requirements

### Requirement: Contract list and detail

`/contracts` SHALL list contracts newest first with customer, vehicle, monthly payment, status and a status filter
(Draft, Signing, Signed, Returning, Closed, Cancelled). `/contracts/{id}` SHALL show the terms, snapshot, totals and
schedule. For `sales` a draft offers "Cancel draft" and a signing or not-yet-started signed one "Cancel contract";
each opens a dialog of that title with "Reason", "Keep contract" and "Confirm".

#### Scenario: Schedule on the detail

- **WHEN** a user opens a 48-month contract
- **THEN** the schedule shows 48 rows with due date, payment, interest, principal and balance

#### Scenario: Cancel a draft

- **WHEN** user `sales` presses "Cancel draft", enters a reason and presses "Confirm"
- **THEN** the dialog closes, focus is on the heading, the status region says "Contract cancelled", and the detail
  shows "Cancelled", the reason and who cancelled

#### Scenario: Cancel while signing

- **WHEN** user `sales` opens a `SIGNING` contract and cancels it with a reason in the "Cancel contract" dialog
- **THEN** the detail shows "Cancelled" and stops checking the contract

#### Scenario: Cancel a signed contract

- **WHEN** user `sales` opens a `SIGNED` contract whose start date is in the future
- **THEN** it offers "Cancel contract", and after a cancel with a reason in its dialog it shows "Cancelled"

#### Scenario: Reason missing

- **WHEN** user `sales` presses "Confirm" in the "Cancel draft" dialog with an empty or blank reason
- **THEN** no request is sent, the dialog stays open, and "Reason" is marked invalid with "Enter a reason" and focused

#### Scenario: Enter does not cancel

- **WHEN** user `sales` types a reason in the "Cancel draft" dialog and presses Enter in "Reason"
- **THEN** no request is sent and the dialog stays open; only "Confirm" cancels

#### Scenario: Keep the contract

- **WHEN** user `sales` types a reason in the "Cancel draft" dialog and presses "Keep contract" or Escape
- **THEN** nothing is sent, the dialog closes, the draft is unchanged and focus is on "Cancel draft"

#### Scenario: Changed meanwhile

- **WHEN** the service answers 409 to a cancel
- **THEN** the contract reloads; if it still offers a cancel the dialog stays open with the reason and says the
  contract changed, otherwise the dialog closes and the detail says it changed

#### Scenario: Others cannot cancel

- **WHEN** user `credit` opens a draft
- **THEN** there is no "Cancel draft" action

#### Scenario: Filter by the new statuses

- **WHEN** the user picks "Closed" in the status filter
- **THEN** the list asks for `status=CLOSED` and shows the status label "Closed" on each row

#### Scenario: Empty and error

- **WHEN** there are no contracts, or the service fails
- **THEN** the list shows "No contracts yet", or an error with a retry action

#### Scenario: Unknown contract

- **WHEN** a user opens a contract id that does not exist
- **THEN** the heading is "Contract not found", the title is "Contract not found · Contracts · erp-lab", and a link
  leads back to the list
