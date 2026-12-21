## MODIFIED Requirements

### Requirement: Screens and states of Fleet

The audited set SHALL contain each Fleet screen and state in the scenarios below, as a fleet manager and as a sales
user. A module screen's title is `{heading} · {Module} · erp-lab`; loading prefixes `Loading: `, a failed load
prefixes `Error: `, and a 404 is its own state with its own heading and no prefix.

#### Scenario: Fleet list

- **WHEN** `/fleet` is shown loading, empty, with a filter that matches nothing, failing with 500, and with 20+ rows
  and a pager
- **THEN** the heading is "Vehicles" in every state and the title follows the state

#### Scenario: Fleet register

- **WHEN** `/fleet/new` is shown as a form, after an invalid submit, after 400, 409 and 403, and to a sales user
- **THEN** the heading is "Register a vehicle" in every state

#### Scenario: Fleet detail

- **WHEN** `/fleet/{id}` is shown loading, 404, 500, in stock, sold, with the sell dialog open, and after 403, 409
  and 422 on a write
- **THEN** the heading is "Vehicle" while loading or failed, "Vehicle not found" for 404, and "{make} {model}"
  otherwise

#### Scenario: Fleet return

- **WHEN** `/fleet/{id}` is shown leased before the lease start, leased with the return form and two damage lines,
  with 10 damage lines, after an invalid submit, with the return confirmation open, after 422 on the return, and
  with a recorded return while waiting and after the wait ran out
- **THEN** the heading is "{make} {model}" in every state

### Requirement: Screens and states of Contracts

The audited set SHALL contain each Contracts screen and state in the scenarios below, as a sales user and, for the
list and detail, as an accountant, with the titles defined for module screens.

#### Scenario: Contract list and calculator

- **WHEN** `/contracts` is shown loading, empty, failing and full, and `/contracts/calculator` as a form, invalid,
  with a quote and after 500 on the quote
- **THEN** the headings are "Contracts" and "Calculator"

#### Scenario: Prepare and detail

- **WHEN** `/contracts/new?applicationId={id}` is shown loading, with the application missing, as a form, invalid and
  after 409; and `/contracts/{id}` loading, 404, 500, as a draft, cancelled and after 403, 409 and 422 on cancel
- **THEN** the headings are "Prepare contract" and "Contract", and "Contract not found" for the 404

#### Scenario: Returning and closed

- **WHEN** `/contracts/{id}` is shown as a returning and as a closed contract, and `/contracts` filtered by "Closed"
- **THEN** the headings are "Contract" and "Contracts"

### Requirement: Screens and states of Billing

The audited set SHALL contain each Billing screen and state in the scenarios below, as an accountant and, for the
list and an issued invoice, as a sales user, with the titles defined for module screens.

#### Scenario: Invoice list

- **WHEN** `/billing` is shown loading, empty, failing, full with the pager, filtered with no match, and with a final
  invoice
- **THEN** the heading is "Invoices"

#### Scenario: Invoice detail and payment form

- **WHEN** `/billing/invoices/{id}` is shown loading, 404, 500, issued with the form, overdue with payments and fees,
  paid, and after 403, 409 and 422 on a payment
- **THEN** the heading is "Invoice", and "Invoice not found" for the 404

#### Scenario: Final invoice

- **WHEN** `/billing/invoices/{id}` is shown as a final invoice with damages and the payment form, and as a final
  invoice of 0.00 without damages
- **THEN** the heading is "Invoice"
