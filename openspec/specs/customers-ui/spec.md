# customers-ui Specification

## Purpose
The Customers module's screens, loaded into the shell as a remote: the customer list and registration, the customer detail, new lease applications, the credit officer's review queue and decision, and preparing a contract from an approved application.

## Requirements

### Requirement: Customers is a remote of the shell

The customer screens SHALL be a Module Federation remote listed in the shell manifest under `/customers` with label
"Customers" and roles `sales`, `credit-officer` and `accountant`, so only those users (and `admin`) see it. It SHALL
also run on its own origin for development, with the same sign-in.

#### Scenario: Visible to permitted roles

- **WHEN** users `sales`, `credit`, `accountant` and `admin` sign in
- **THEN** each sees "Customers" in the shell navigation, and user `fleet` does not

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

### Requirement: New application

The new application form SHALL let a `sales` user pick an in-stock vehicle from the fleet (VIN, make, model, list
price), enter the term, down payment, income and obligations, see the monthly payment estimate as they type, and
submit. On success it SHALL open the application, showing its decision at once. A 409 (vehicle no longer in stock)
SHALL be shown as "This vehicle is no longer in stock" and keep the form.

#### Scenario: Submit and see the decision

- **WHEN** user `sales` submits a valid application
- **THEN** the application opens with its status, score and reasons

#### Scenario: Estimate while typing

- **WHEN** the user picks a 24000.00 car and enters 4800.00 down over 48 months
- **THEN** the form shows a monthly estimate of 400.00, and shows no estimate while the term is outside 12 to 60 or
  a field is empty

#### Scenario: No vehicle in stock

- **WHEN** the fleet has no vehicle in stock
- **THEN** the form says no vehicle is available and cannot be submitted

#### Scenario: Vehicle taken meanwhile

- **WHEN** the service answers 409
- **THEN** the form shows "This vehicle is no longer in stock" and keeps the entered values

### Requirement: Review queue and decision

`/customers/applications` SHALL list applications with a status filter; for a credit officer it SHALL open filtered
to "In review". The application detail SHALL show the customer, the vehicle snapshot, the amounts, the payment
estimate, score, status, reasons and any decision. For an application in review, a `credit-officer` sees "Decide",
which opens a dialog "Decide application" with "Reason", "Cancel", "Reject" and "Approve"; both decisions need a
reason.

#### Scenario: Credit officer approves

- **WHEN** user `credit` presses "Decide" on an application in review, enters a reason and presses "Approve"
- **THEN** the dialog closes, focus is on the heading, and the detail shows "Approved", the reason, `credit` and the
  time

#### Scenario: Credit officer rejects

- **WHEN** user `credit` presses "Decide", enters a reason and presses "Reject"
- **THEN** the dialog closes and the detail shows "Rejected" and the reason

#### Scenario: Reason missing

- **WHEN** user `credit` presses "Approve" or "Reject" in the dialog with an empty or blank reason
- **THEN** no request is sent, the dialog stays open, and "Reason" is marked invalid with "Enter a reason" and focused

#### Scenario: Others cannot decide

- **WHEN** user `sales` opens an application in review
- **THEN** there is no "Decide" and no approve or reject action

#### Scenario: Unknown application

- **WHEN** a user opens an application id that does not exist
- **THEN** the heading is "Application not found" and a link leads back to the applications

#### Scenario: Decided meanwhile

- **WHEN** the decision gets 409
- **THEN** the application reloads; if it is still in review the dialog stays open with the reason and says it was
  changed by someone else, otherwise the dialog closes and the page says it was changed by someone else

### Requirement: Prepare contract from an approved application

The application detail SHALL show a "Prepare contract" link to `/contracts/new?applicationId={id}` when the
application is `APPROVED` and the user may prepare contracts (`sales`, `admin`).

#### Scenario: Link on an approved application

- **WHEN** user `sales` or `admin` opens an approved application
- **THEN** a "Prepare contract" link points to the contract remote's prepare page for that application

#### Scenario: No link otherwise

- **WHEN** user `sales` opens an application in review, or user `credit` opens an approved one
- **THEN** there is no "Prepare contract" link
