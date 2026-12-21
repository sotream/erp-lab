## ADDED Requirements

### Requirement: Screens and states of the vehicle swap

The audited set SHALL contain the swap states of Fleet, Contracts and Billing in the scenarios below, with the
titles defined for module screens.

#### Scenario: Fleet swap

- **WHEN** `/fleet/{id}` is shown leased with the swap dialog open (with replacements and with none in the band),
  with one damage line, after an invalid submit, at the confirmation step, after 409 and 422 on the swap, and after a
  successful swap, as a fleet manager; leased as a sales user; and after a damaged return announced "Vehicle sent to
  service"
- **THEN** the heading is "{make} {model}" in every state and the open dialog is named by its heading "Swap vehicle"

#### Scenario: Contract with swaps

- **WHEN** `/contracts/{id}` is shown for a contract with two swaps
- **THEN** the heading is the contract heading and the "Vehicle swaps" table has a caption and column headers

#### Scenario: Swap invoice

- **WHEN** `/billing/invoices/{id}` is shown as a swap invoice with damages and the payment form, and as a final
  invoice with excess km billed at swaps
- **THEN** the heading is "Invoice"
