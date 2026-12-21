## ADDED Requirements

### Requirement: Contracts is a remote of the shell

The contract screens SHALL be a Module Federation remote listed in the shell manifest under `/contracts` with label
"Contracts" and roles `sales`, `credit-officer` and `accountant`, so only those users (and `admin`) see it, and
SHALL also run on its own origin for development with the same sign-in.

#### Scenario: Visible to permitted roles

- **WHEN** users `sales`, `credit`, `accountant` and `admin` sign in
- **THEN** each sees "Contracts" in the navigation, and user `fleet` does not

### Requirement: Calculator

`/contracts/calculator` SHALL let any reading user enter list price, down payment, term, residual percent, km per
year and an optional start date, show the service's quote (residual value, monthly payment, totals, rate) and the schedule, and show each field
error next to its field. It SHALL not change anything.

#### Scenario: Quote the worked example

- **WHEN** a user enters 24000.00, 4800.00, 48 months, 30 % and 15000 km
- **THEN** the page shows a monthly payment of 316.67 and a schedule of 48 rows

#### Scenario: Field errors

- **WHEN** the service answers 422 naming `residualPercent`
- **THEN** the error shows next to the residual field and the other values are kept

### Requirement: Prepare a contract

`/contracts/new?applicationId=…` SHALL show the approved application's customer, vehicle, term and down payment,
let a `sales` user choose residual percent, km per year and start date, show the quote as they change, and create
the draft on submit, then open it. A 409 SHALL say the application is not approved or already has a contract. Other
users see that they are not allowed to prepare contracts.

#### Scenario: Prepare and open the draft

- **WHEN** user `sales` prepares a contract for an approved application
- **THEN** the draft's detail opens with status "Draft"

#### Scenario: Already has a contract

- **WHEN** the service answers 409
- **THEN** the page says the application is not approved or already has a contract, and keeps the values

#### Scenario: Start date in the past

- **WHEN** the service answers 422 naming `startDate`
- **THEN** the error shows next to the start date and the other values are kept

#### Scenario: Not allowed

- **WHEN** user `credit` opens the prepare page
- **THEN** the page says they are not allowed to prepare contracts and shows no form

### Requirement: Contract list and detail

`/contracts` SHALL list contracts newest first with customer, vehicle, monthly payment, status and a status filter,
with loading, empty and error states. `/contracts/{id}` SHALL show the terms, the customer and vehicle snapshot, the
totals and the full schedule, and for a draft a "Cancel draft" action for `sales` that needs a reason; a 409 reloads
the contract and says it changed. An unknown id shows "Contract not found" with a link back.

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
