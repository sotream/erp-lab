## MODIFIED Requirements

### Requirement: Screens and states of Fleet

The audited set SHALL contain each Fleet screen and state in the scenarios below, as a fleet manager and as a sales
user. A module screen's title is `{heading} · {Module} · erp-lab`; loading prefixes `Loading: `, a failed load
prefixes `Error: `, and a 404 is its own state with its own heading and no prefix. A state with an open dialog is
audited at 1280×800 and at 320×800.

#### Scenario: Fleet list

- **WHEN** `/fleet` is shown loading, empty, with a filter that matches nothing, failing with 500, and with 20+ rows
  and a pager
- **THEN** the heading is "Vehicles" in every state and the title follows the state

#### Scenario: Fleet register

- **WHEN** `/fleet/new` is shown as a form, after an invalid submit, after 400, 409 and 403, and to a sales user
- **THEN** the heading is "Register a vehicle" in every state

#### Scenario: Fleet detail

- **WHEN** `/fleet/{id}` is shown loading, 404, 500, in stock, sold, with the sell dialog open, with the "Record
  mileage" dialog open, after an invalid reading and after 409 in that dialog, and after 403, 409 and 422 on a write
- **THEN** the heading is "Vehicle" while loading or failed, "Vehicle not found" for 404, and "{make} {model}"
  otherwise

#### Scenario: Fleet return

- **WHEN** `/fleet/{id}` is shown leased before the lease start, with the "Record return" dialog open with two damage
  lines and with 10 damage lines, after an invalid "Continue", on the confirmation step, after 422 on the return, and
  with a recorded return while waiting and after the wait ran out
- **THEN** the heading is "{make} {model}" in every state, and an open dialog is named "Record return"

### Requirement: Screens and states of Customers

The audited set SHALL contain each Customers screen and state in the scenarios below, with the titles defined for
module screens. A state with an open dialog is audited at 1280×800 and at 320×800.

#### Scenario: Customer list, registration and detail

- **WHEN** `/customers` (sales, accountant) is shown loading, empty, with no match, failing and full; `/customers/new`
  as a form, invalid, after 403 and 422; and `/customers/{id}` loading, 404, 500 and full
- **THEN** the headings are "Customers", "Register customer", and the customer's name or "Customer not found"

#### Scenario: Applications

- **WHEN** `/customers/applications` (sales, credit officer) is shown loading, empty, failing and full;
  `/customers/{id}/apply` loading, 500, as a form, invalid, after 409 and 422; and `/customers/applications/{id}`
  loading, 404, in review, with the "Decide application" dialog open, after a blank reason in it, approved, rejected
  and after 409 on a decision
- **THEN** the headings are "Applications", "New application" and "Application", and "Application not found" for
  the 404

### Requirement: Screens and states of Contracts

The audited set SHALL contain each Contracts screen and state in the scenarios below, as a sales user and, for the
list and detail, as an accountant, with the titles defined for module screens. A state with an open dialog is audited
at 1280×800 and at 320×800.

#### Scenario: Contract list and calculator

- **WHEN** `/contracts` is shown loading, empty, failing and full, and `/contracts/calculator` as a form, invalid,
  with a quote and after 500 on the quote
- **THEN** the headings are "Contracts" and "Calculator"

#### Scenario: Prepare and detail

- **WHEN** `/contracts/new?applicationId={id}` is shown loading, with the application missing, as a form, invalid and
  after 409; and `/contracts/{id}` loading, 404, 500, as a draft, with the "Cancel draft" dialog open, after a blank
  reason in it, cancelled and after 403, 409 and 422 on cancel
- **THEN** the headings are "Prepare contract" and "Contract", and "Contract not found" for the 404

#### Scenario: Returning and closed

- **WHEN** `/contracts/{id}` is shown as a returning and as a closed contract, and `/contracts` filtered by "Closed"
- **THEN** the headings are "Contract" and "Contracts"

### Requirement: Screens and states of Billing

The audited set SHALL contain each Billing screen and state in the scenarios below, as an accountant and, for the
list and an issued invoice, as a sales user, with the titles defined for module screens. A state with an open dialog
is audited at 1280×800 and at 320×800.

#### Scenario: Invoice list

- **WHEN** `/billing` is shown loading, empty, failing, full with the pager, filtered with no match, and with a final
  invoice
- **THEN** the heading is "Invoices"

#### Scenario: Invoice detail and payment form

- **WHEN** `/billing/invoices/{id}` is shown loading, 404, 500, issued with "Record payment", with the "Record
  payment" dialog open, overdue with payments and fees, paid, and after 403, 409 and 422 on a payment
- **THEN** the heading is "Invoice", and "Invoice not found" for the 404, and an open dialog is named "Record payment"

#### Scenario: Final invoice

- **WHEN** `/billing/invoices/{id}` is shown as a final invoice with damages and "Record payment", as a final invoice
  of 0.00 without damages, as a final invoice with a late return, and as a final invoice with an early termination
- **THEN** the heading is "Invoice"

#### Scenario: Fee waiver

- **WHEN** `/billing/invoices/{id}` is shown overdue with the "Waive late fees" dialog open, after a blank reason, on
  its confirmation step, after 403, 409 and 422 on a waiver, and as a waived invoice
- **THEN** the heading is "Invoice" in every state, and the open dialog is named by its heading "Waive late fees"

#### Scenario: Credit note

- **WHEN** `/billing/invoices/{id}` is shown paid with the "Issue credit note" dialog open, after empty fields, on its
  confirmation step, after 403, 409 and 422 on a credit note, as a credited invoice with a balance (as an accountant
  and as a sales user), and as an invoice paid from the balance
- **THEN** the heading is "Invoice" in every state, and the open dialog is named by its heading "Issue credit note"

### Requirement: Status messages

Loading, success, result counts and a heading that changes after loading SHALL be announced in a polite status
region, errors in an alert region, without moving focus. Each message is in exactly one live region. While a dialog is
open, an error of the dialog's action is shown in the dialog's own alert region and not in the screen's; a success
closes the dialog and is announced in the screen's status region.

#### Scenario: Loading then failure

- **WHEN** the vehicle list is loading and then fails with 500
- **THEN** a status region says it is loading, and then one alert region holds the error text

#### Scenario: Success after save

- **WHEN** a fleet manager records a mileage reading in the "Record mileage" dialog and it is saved
- **THEN** the dialog is closed and one status region says the mileage was recorded

#### Scenario: Error inside a dialog

- **WHEN** the service answers 403 to a payment in the "Record payment" dialog
- **THEN** the dialog's alert region holds the message and the screen's alert region is empty

#### Scenario: Result count after it settles

- **WHEN** a user types in the customer search, or changes the vehicle filter
- **THEN** the number of results is announced in one status region only after the response arrives and 500 ms have
  passed without further input, and not while typing

#### Scenario: Heading changes after loading

- **WHEN** a user opens a vehicle and its heading changes from "Vehicle" to "{make} {model}"
- **THEN** the status region announces "{make} {model}"
