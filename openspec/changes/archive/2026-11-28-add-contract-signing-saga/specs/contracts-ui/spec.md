## ADDED Requirements

### Requirement: Sign from the detail

For `sales` (as for cancel), a draft's detail SHALL offer "Sign contract". While the contract is `SIGNING` the detail
SHALL show "Signing" and check the contract every second for at most 30 seconds, then offer "Refresh". The status
region SHALL announce "Contract signed" or "The vehicle is no longer available" once. A 409 on sign reloads the
contract and says it changed. Tests drive the polling with fake or mocked timers.

#### Scenario: Sign a draft

- **WHEN** user `sales` signs a draft and Fleet reserves the vehicle
- **THEN** the detail shows "Signing", then "Signed", and the status region announces "Contract signed"

#### Scenario: Vehicle no longer available

- **WHEN** user `sales` signs a draft and Fleet rejects the reservation
- **THEN** the detail shows "Cancelled" with the reason "The vehicle is no longer available", announced once

#### Scenario: Still signing

- **WHEN** a contract stays `SIGNING` for 30 seconds
- **THEN** the detail stops checking and offers "Refresh"

#### Scenario: Sign on a stale contract

- **WHEN** user `sales` signs a draft that changed meanwhile and the service answers 409
- **THEN** the detail reloads the contract and says it changed

#### Scenario: Others cannot sign

- **WHEN** user `credit` opens a draft
- **THEN** there is no "Sign contract" action

## MODIFIED Requirements

### Requirement: Contract list and detail

`/contracts` SHALL list contracts newest first with customer, vehicle, monthly payment, status and a status filter
(Draft, Signing, Signed, Cancelled), with loading, empty and error states. `/contracts/{id}` SHALL show the terms,
snapshot, totals and schedule; for `sales` a draft offers "Cancel draft" and a signing or not-yet-started signed
contract "Cancel contract", each needing a reason; a 409 reloads the contract and says it changed. An unknown id
shows "Contract not found".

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

#### Scenario: Empty and error

- **WHEN** there are no contracts, or the service fails
- **THEN** the list shows "No contracts yet", or an error with a retry action

#### Scenario: Unknown contract

- **WHEN** a user opens a contract id that does not exist
- **THEN** the heading is "Contract not found", the title is "Contract not found · Contracts · erp-lab", and a link
  leads back to the list
