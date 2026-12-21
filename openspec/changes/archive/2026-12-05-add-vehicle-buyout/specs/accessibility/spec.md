## ADDED Requirements

### Requirement: Screens and states of the vehicle buyout

The audited set SHALL contain the buyout states of Contracts, Billing and Fleet in the scenarios below, with the
titles defined for module screens. A state with an open dialog is audited at 1280×800 and at 320×800.

#### Scenario: Contract buyout

- **WHEN** `/contracts/{id}` is shown signed before the window, signed in the window with the "Buy out vehicle" dialog
  open, after 409 in it, buying out, after a rejected buyout, and closed by a buyout, as a sales user; and closed by a
  buyout as an accountant; and `/contracts` filtered by "Buying out"
- **THEN** the headings are "Contract" and "Contracts", and the open dialog is named by its heading "Buy out vehicle"

#### Scenario: Buyout invoice

- **WHEN** `/billing/invoices/{id}` is shown as a buyout invoice in the window, after the contract end, and of 0.00
- **THEN** the heading is "Invoice"

#### Scenario: Sold vehicle

- **WHEN** `/fleet/{id}` is shown for a vehicle sold through a buyout
- **THEN** the heading is "{make} {model}"
