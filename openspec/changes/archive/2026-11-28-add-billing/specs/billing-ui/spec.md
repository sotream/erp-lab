## Purpose

The billing remote's screens: the invoice list, the invoice detail with payments and late fees, and the form an
accountant uses to record a payment.

## ADDED Requirements

### Requirement: Billing in the navigation

The shell SHALL show "Billing" with the `receipt` icon at `/billing` to `sales`, `credit-officer`, `accountant` and
`admin`, and hide it from `fleet-manager`. The remote owns every path below `/billing` and works standalone on its
own port.

#### Scenario: Visible for the accountant

- **WHEN** user `accountant` signs in
- **THEN** the navigation has a "Billing" link with an icon, and it opens the invoice list

#### Scenario: Hidden for the fleet manager

- **WHEN** user `fleet` signs in and opens `/billing`
- **THEN** there is no "Billing" link and the page shows "Page not found"

### Requirement: Invoice list

`/billing` SHALL list invoices by due date with customer, installment ("3 of 48"), due date, amount, outstanding and
status, a Status filter (All, Scheduled, Issued, Overdue, Paid, Void), a pager labelled "Pages" when there is more than
one page, and loading, empty and error states. The heading is "Invoices" and the title "Invoices · Billing · erp-lab".

#### Scenario: Full list

- **WHEN** a user opens `/billing` and the service returns invoices
- **THEN** a table captioned "Invoices" shows one row per invoice, and each customer name links to that invoice

#### Scenario: Filter by status

- **WHEN** the user is on page 2 and picks "Overdue"
- **THEN** the list asks for `status=OVERDUE` from page 0, shows only those invoices and the pager reads "Page 1 of …"

#### Scenario: Pager

- **WHEN** the service reports 45 invoices with a page size of 20 and the user presses "Next" twice
- **THEN** the pager reads "Page 3 of 3" and "Next" is disabled

#### Scenario: Empty and error

- **WHEN** there are no invoices, no invoices match the filter, or the service fails
- **THEN** the list shows "No invoices yet", "No invoices match.", or an error with a "Retry" action

### Requirement: Invoice detail

`/billing/invoices/{id}` SHALL show the customer, a link to the contract, installment, issue date, due date,
`issuedOn`, amount, late fees, paid, outstanding and status, a payments table and a late fees table. The heading is
"Invoice"; an unknown id shows "Invoice not found" with a link back to the list.

#### Scenario: Overdue invoice

- **WHEN** a user opens an overdue invoice with one payment and three fee lines
- **THEN** the payments table (captioned "Payments") shows date, amount and recorded by, and the late fees table
  (captioned "Late fees") shows date, kind ("One-off" or "Daily") and amount for each line

#### Scenario: Only late fees are open

- **WHEN** a user opens an overdue invoice whose amount is paid but whose late fees of 10.32 are not
- **THEN** the detail says "Invoice amount paid, late fees of 10.32 still open" next to the status, so the open fees
  are not mistaken for an unpaid instalment

#### Scenario: Link to the contract

- **WHEN** a user opens an invoice
- **THEN** a link "Contract" leads to `/contracts/{contractId}` as a plain link

#### Scenario: Nothing paid yet

- **WHEN** a user opens an issued invoice without payments or fees
- **THEN** the page says "No payments yet" and "No late fees" instead of empty tables

#### Scenario: Unknown invoice

- **WHEN** a user opens an invoice id that does not exist
- **THEN** the heading is "Invoice not found", the title is "Invoice not found · Billing · erp-lab", and a link leads
  back to the list

#### Scenario: Load fails

- **WHEN** the invoice cannot be loaded
- **THEN** the title starts with "Error: " and the page offers "Retry"

### Requirement: Record a payment from the detail

An issued or overdue invoice SHALL offer a "Record payment" form to `accountant` and `admin` with the visible fields
"Amount" (prefilled with the outstanding amount) and "Payment date" (a date field, prefilled with today in
Europe/Berlin, not later than today). Saving sends the invoice's version; the detail then shows the new state.

#### Scenario: Payment recorded

- **WHEN** user `accountant` records 100.00 on an issued invoice of 316.67
- **THEN** the status region announces "Payment recorded" once, the detail shows paid 100.00 and outstanding 216.67,
  the new payment is in the payments table, and "Amount" is prefilled with 216.67

#### Scenario: Admin sees the form

- **WHEN** user `admin` opens an overdue invoice
- **THEN** the "Record payment" form is offered

#### Scenario: Payment date limited to today

- **WHEN** the browser clock is 2027-01-17T23:30:00Z and the accountant opens the form
- **THEN** "Payment date" is prefilled with 2027-01-18 and its maximum is 2027-01-18

#### Scenario: Invoice settled

- **WHEN** the accountant records the full outstanding amount
- **THEN** the status shows "Paid" and the form is gone

#### Scenario: Overpayment or bad date

- **WHEN** the service answers 422 with an error on `amount` or on `paidOn`
- **THEN** that field is marked invalid, described by the server message, and focused; the alert region stays empty

#### Scenario: Changed meanwhile

- **WHEN** the service answers 409, for example because the form stayed open overnight and the job charged a fee
- **THEN** the alert region says the invoice was changed by someone else, the detail reloads with the new fees and
  version, the form keeps the typed amount and date, and the next save sends the new version

#### Scenario: Not offered

- **WHEN** user `sales` or `credit` opens an issued invoice, or user `accountant` opens a scheduled, paid or void
  invoice
- **THEN** there is no "Record payment" form

#### Scenario: Not allowed after all

- **WHEN** the service answers 403 to a payment
- **THEN** exactly one alert is shown and the form keeps its values
