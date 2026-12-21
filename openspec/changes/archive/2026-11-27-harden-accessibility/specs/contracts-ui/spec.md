## MODIFIED Requirements

### Requirement: Contract list and detail

`/contracts` SHALL list contracts newest first with customer, vehicle, monthly payment, status and a status filter,
with loading, empty and error states. `/contracts/{id}` SHALL show the terms, the customer and vehicle snapshot, the
totals and the full schedule, and for a draft a "Cancel draft" action for `sales` that needs a reason; a 409 reloads
the contract and says it changed. An unknown id shows the heading "Contract not found" with a link back.

#### Scenario: Schedule on the detail

- **WHEN** a user opens a 48-month contract
- **THEN** the schedule shows 48 rows with due date, payment, interest, principal and balance

#### Scenario: Cancel a draft

- **WHEN** user `sales` cancels a draft with a reason
- **THEN** the detail shows "Cancelled", the reason and who cancelled

#### Scenario: Others cannot cancel

- **WHEN** user `credit` opens a draft
- **THEN** there is no "Cancel draft" action

#### Scenario: Empty and error

- **WHEN** there are no contracts, or the service fails
- **THEN** the list shows "No contracts yet", or an error with a retry action

#### Scenario: Unknown contract

- **WHEN** a user opens a contract id that does not exist
- **THEN** the heading is "Contract not found", the title is "Contract not found · Contracts · erp-lab", and a link
  leads back to the list
