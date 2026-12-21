## MODIFIED Requirements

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

- **WHEN** `/billing/invoices/{id}` is shown as a final invoice with damages and the payment form, as a final
  invoice of 0.00 without damages, as a final invoice with a late return, and as a final invoice with an early
  termination
- **THEN** the heading is "Invoice"

#### Scenario: Fee waiver

- **WHEN** `/billing/invoices/{id}` is shown overdue with the waive form, after a blank reason, with the waiver
  confirmation dialog open, after 403, 409 and 422 on a waiver, and as a waived invoice
- **THEN** the heading is "Invoice" in every state, and the open dialog is named by its heading "Waive late fees"

#### Scenario: Credit note

- **WHEN** `/billing/invoices/{id}` is shown paid with the credit-note form, after empty fields, with the credit-note
  confirmation dialog open, after 403, 409 and 422 on a credit note, as a credited invoice with a balance (as an
  accountant and as a sales user), and as an invoice paid from the balance
- **THEN** the heading is "Invoice" in every state, and the open dialog is named by its heading "Issue credit note"
