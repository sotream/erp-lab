## MODIFIED Requirements

### Requirement: Customer list and registration

`/customers` SHALL list customers by name with kind, email and registration number, a search field labelled "Search
customers" that filters by `q`, paging, and loading, empty and error states. Users who may register see "Register
customer", which opens a form for a person or a company that shows each field error from the service next to its
field and opens the new customer's detail on success.

#### Scenario: Search

- **WHEN** a user types "kov" in the field labelled "Search customers"
- **THEN** the list shows only matching customers

#### Scenario: Register a person

- **WHEN** user `sales` registers a person with valid data
- **THEN** the new customer's detail opens

#### Scenario: Field errors

- **WHEN** the service answers 422 naming `dateOfBirth`
- **THEN** the form shows that error next to the date of birth and keeps the other values

#### Scenario: Read-only users

- **WHEN** user `credit` or `accountant` opens the list
- **THEN** there is no "Register customer" action, while `sales` and `admin` see it

#### Scenario: Empty, loading and error

- **WHEN** the list is loading, the service returns no customers, or the service fails
- **THEN** the list shows loading rows, "No customers yet" with "Register customer" for writers, or an error with a
  retry action

### Requirement: Customer detail

`/customers/{id}` SHALL show the customer's data and their applications (status, vehicle, submitted date, score),
newest first, each linking to its application. Users who may submit see "New application".

#### Scenario: Applications of a customer

- **WHEN** a user opens a customer with two applications
- **THEN** both are listed with their status and vehicle

#### Scenario: New application only for submitters

- **WHEN** users `sales` and `credit` open a customer
- **THEN** only `sales` sees "New application"

#### Scenario: Unknown customer

- **WHEN** a user opens a customer id that does not exist
- **THEN** the heading is "Customer not found" and a link leads back to the list

### Requirement: Review queue and decision

`/customers/applications` SHALL list applications with a status filter; for a credit officer it SHALL open filtered
to "In review". The application detail SHALL show the customer, the vehicle snapshot, the amounts, the payment
estimate, score, status, reasons and any decision. For an application in review, a `credit-officer` sees approve and
reject actions that need a reason; a 409 reloads the application and says it changed.

#### Scenario: Credit officer approves

- **WHEN** user `credit` approves an application in review with a reason
- **THEN** the detail shows "Approved", the reason, `credit` and the time

#### Scenario: Others cannot decide

- **WHEN** user `sales` opens an application in review
- **THEN** there are no approve or reject actions

#### Scenario: Unknown application

- **WHEN** a user opens an application id that does not exist
- **THEN** the heading is "Application not found" and a link leads back to the applications

#### Scenario: Decided meanwhile

- **WHEN** the decision gets 409
- **THEN** the application reloads and the page says it was changed by someone else
