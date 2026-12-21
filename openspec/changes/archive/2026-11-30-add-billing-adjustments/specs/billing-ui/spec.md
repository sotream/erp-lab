## ADDED Requirements

### Requirement: Waive late fees from the detail

An `OVERDUE` invoice with late fees above 0.00 and no waiver SHALL offer `accountant` and `admin` a "Waive late fees"
form with a visible "Reason" field (up to 500 characters). A valid submit SHALL open a modal dialog headed "Waive late
fees" naming the amount to waive (the smaller of late fees and outstanding), with "Waive fees" and "Cancel"; only
"Waive fees" sends the reason and the invoice's version.

#### Scenario: Fees waived

- **WHEN** user `accountant` opens overdue installment 1 (late fees 10.32, outstanding 326.99), enters the reason
  "Bank transfer delayed by the bank", presses "Waive late fees" and then "Waive fees"
- **THEN** one request is sent, the status region announces "Late fees waived" once, focus is on the heading, the
  waive form is gone, outstanding shows 316.67, the "Late fees waived" section shows 10.32, `accountant`, the date and
  the reason, and the payment form's "Amount" is prefilled with 316.67

#### Scenario: Confirmation text

- **WHEN** the accountant submits a valid reason on that invoice
- **THEN** the dialog says "Waive late fees of 10.32? No more late fees will be charged on this invoice. This cannot be
  undone."

#### Scenario: Cancel the confirmation

- **WHEN** the accountant opens the dialog and presses "Cancel" or Escape
- **THEN** nothing is sent, the reason stays, and focus is on "Waive late fees"

#### Scenario: Reason missing

- **WHEN** the accountant presses "Waive late fees" with an empty or blank reason
- **THEN** no dialog opens, no request is sent, and "Reason" is marked invalid with "Enter a reason" and focused

#### Scenario: Only fees open

- **WHEN** the accountant waives an overdue invoice whose amount is paid and whose fees of 10.32 are open
- **THEN** the status shows "Paid", and neither the payment form nor the waive form is offered

#### Scenario: Changed meanwhile

- **WHEN** the service answers 409 to the waiver
- **THEN** the alert region says the invoice was changed by someone else, the detail reloads, and if the waive form is
  still offered it keeps the typed reason and the next request sends the new version

#### Scenario: Server rejects the reason

- **WHEN** the service answers 422 with an error on `reason`
- **THEN** "Reason" is marked invalid, described by the server message and focused; the alert region stays empty

#### Scenario: Not allowed after all

- **WHEN** the service answers 403 to a waiver
- **THEN** exactly one alert is shown and the form keeps the reason

#### Scenario: Not offered

- **WHEN** user `sales` or `credit` opens an overdue invoice with fees, or user `accountant` opens an issued, a paid, a
  void, an overdue invoice without fees, or a waived invoice
- **THEN** there is no "Waive late fees" form

### Requirement: Waived fees on the detail

A waived invoice SHALL show a "Late fees waived" section with the amount, who waived and the date in Europe/Berlin,
plus the reason, rendered as text, only when the service sends it. The Late fees fact SHALL read "{late fees}, waived
{amount}" and the late fees table SHALL stay.

#### Scenario: Waiver seen by an accountant

- **WHEN** user `accountant` opens a waived invoice whose reason is `<b>Goodwill</b>`
- **THEN** the "Late fees waived" section shows the reason as the literal text `<b>Goodwill</b>`, and the late fees
  table still lists the waived lines

#### Scenario: Waiver seen by a reader

- **WHEN** user `sales` opens a waived invoice (the service sends no reason)
- **THEN** the "Late fees waived" section shows amount, who and date, and has no "Reason" entry

#### Scenario: Partial waiver reads clearly

- **WHEN** a user opens an invoice of 316.67 with late fees 10.32 and 320.00 paid, whose fees were waived for 6.99
- **THEN** the Late fees fact reads "10.32, waived 6.99", amount paid 320.00 and outstanding 0.00

### Requirement: Late-return rows on a final invoice

The Return section of a final invoice with a late return SHALL also show "Contract end", "Days late", "Monthly
payment" and "Late-return rent"; without a late return these rows SHALL be absent.

#### Scenario: Late return in the detail

- **WHEN** a user opens the final invoice of the worked-example contract returned on 2031-01-11
- **THEN** the Return section also shows "Contract end" 2031-01-01, "Days late" 10, "Monthly payment" 316.67 and
  "Late-return rent" 105.56

#### Scenario: On-time final invoice

- **WHEN** a user opens the worked-example final invoice (returned 2027-08-15)
- **THEN** the Return section has none of the four late-return rows
