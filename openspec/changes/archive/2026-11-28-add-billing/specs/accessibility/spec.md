## ADDED Requirements

### Requirement: Screens and states of Billing

The audited set SHALL contain each Billing screen and state in the scenarios below, as an accountant and, for the
list and an issued invoice, as a sales user, with the titles defined for module screens.

#### Scenario: Invoice list

- **WHEN** `/billing` is shown loading, empty, failing, full with the pager, and filtered with no match
- **THEN** the heading is "Invoices"

#### Scenario: Invoice detail and payment form

- **WHEN** `/billing/invoices/{id}` is shown loading, 404, 500, issued with the form, overdue with payments and fees,
  paid, and after 403, 409 and 422 on a payment
- **THEN** the heading is "Invoice", and "Invoice not found" for the 404
