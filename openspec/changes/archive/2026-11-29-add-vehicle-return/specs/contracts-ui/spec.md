## ADDED Requirements

### Requirement: Returning and closed contracts

The contract detail SHALL show a `RETURNING` contract as "Returning" with "Return registered on {date}. Waiting for
the final invoice." and a `CLOSED` contract as "Closed" with its closing date and a plain link "Final invoice" to
`/billing/invoices/{finalInvoiceId}`. Neither offers a cancel action. Dates are shown in Europe/Berlin.

#### Scenario: Returning contract

- **WHEN** a user opens a `RETURNING` contract with `returnedAt` 2027-08-14T22:30:00Z
- **THEN** the detail shows "Returning" and "Return registered on 2027-08-15. Waiting for the final invoice." and no
  "Cancel contract"

#### Scenario: Closed contract

- **WHEN** a user opens a `CLOSED` contract
- **THEN** the detail shows "Closed", the closing date and a link "Final invoice" to the invoice in Billing, with no
  cancel action, and the schedule is still shown

## MODIFIED Requirements

### Requirement: Contract list and detail

`/contracts` SHALL list contracts newest first with customer, vehicle, monthly payment, status and a status filter
(Draft, Signing, Signed, Returning, Closed, Cancelled) and loading, empty and error states. `/contracts/{id}` SHALL
show the terms, snapshot, totals and schedule; for `sales` a draft offers "Cancel draft" and a signing or
not-yet-started signed one "Cancel contract", each with a reason; a 409 reloads the contract and says it
changed. An unknown id shows "Contract not found".

#### Scenario: Schedule on the detail

- **WHEN** a user opens a 48-month contract
- **THEN** the schedule shows 48 rows with due date, payment, interest, principal and balance

#### Scenario: Cancel a draft

- **WHEN** user `sales` cancels a draft with a reason
- **THEN** the detail shows "Cancelled", the reason and who cancelled

#### Scenario: Cancel while signing

- **WHEN** user `sales` opens a `SIGNING` contract and cancels it with a reason
- **THEN** the detail shows "Cancelled" and stops checking the contract

#### Scenario: Cancel a signed contract

- **WHEN** user `sales` opens a `SIGNED` contract whose start date is in the future
- **THEN** it offers "Cancel contract", and after a cancel with a reason it shows "Cancelled"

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
