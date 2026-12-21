## MODIFIED Requirements

### Requirement: Record a payment from the detail

An issued or overdue invoice SHALL offer `accountant` and `admin` a "Record payment" button that opens a dialog
"Record payment" with the visible fields "Amount" (prefilled with the outstanding amount) and "Payment date" (a date
field, prefilled with today in Europe/Berlin, not later than today) and the buttons "Cancel" and "Save". Saving sends
the invoice's version; the dialog then closes and the detail shows the new state.

#### Scenario: Payment recorded

- **WHEN** user `accountant` presses "Record payment" on an issued invoice of 316.67, enters 100.00 and presses "Save"
- **THEN** the dialog closes, the status region announces "Payment recorded" once, focus is on the heading, the
  detail shows paid 100.00 and outstanding 216.67, the new payment is in the payments table, and "Record payment"
  opens again with "Amount" prefilled with 216.67

#### Scenario: Admin sees the form

- **WHEN** user `admin` opens an overdue invoice
- **THEN** "Record payment" is offered

#### Scenario: Payment date limited to today

- **WHEN** the browser clock is 2027-01-17T23:30:00Z and the accountant opens "Record payment"
- **THEN** "Payment date" is prefilled with 2027-01-18 and its maximum is 2027-01-18

#### Scenario: Invoice settled

- **WHEN** the accountant records the full outstanding amount
- **THEN** the status shows "Paid" and "Record payment" is gone

#### Scenario: Overpayment or bad date

- **WHEN** the service answers 422 with an error on `amount` or on `paidOn`
- **THEN** the dialog stays open, that field is marked invalid, described by the server message, and focused; no
  alert region holds a message

#### Scenario: Changed meanwhile

- **WHEN** the service answers 409, for example because the dialog stayed open overnight and the job charged a fee
- **THEN** the dialog says the invoice was changed by someone else, the detail reloads with the new fees and version,
  the dialog keeps every value the accountant edited, an "Amount" the accountant did not edit shows the new
  outstanding amount, and the next save sends the new version

#### Scenario: Untouched amount follows the reload

- **WHEN** the accountant opens "Record payment" on an overdue invoice with outstanding 326.99, edits only "Payment
  date", and the service answers 409 because a fee of 5.00 was charged meanwhile
- **THEN** "Amount" shows 331.99, "Payment date" keeps the edited date, and the dialog stays open; an "Amount" that was
  changed and then retyped to 326.99 before the save also shows 331.99, while one left at another value keeps it

#### Scenario: Not offered

- **WHEN** user `sales` or `credit` opens an issued invoice, or user `accountant` opens a scheduled, paid or void
  invoice
- **THEN** there is no "Record payment"

#### Scenario: Not allowed after all

- **WHEN** the service answers 403 to a payment
- **THEN** exactly one alert is shown, inside the dialog, and the dialog keeps its values

### Requirement: Waive late fees from the detail

An `OVERDUE` invoice with late fees above 0.00 and no waiver SHALL offer `accountant` and `admin` "Waive late fees",
which opens a dialog "Waive late fees" with a visible "Reason" (up to 500 characters), "Cancel" and "Continue". A
valid "Continue" SHALL show the confirmation step naming the amount to waive (the smaller of late fees and
outstanding), with "Back" and "Waive fees"; only "Waive fees" sends the reason and the version.

#### Scenario: Fees waived

- **WHEN** user `accountant` opens overdue installment 1 (late fees 10.32, outstanding 326.99), presses "Waive late
  fees", enters the reason "Bank transfer delayed by the bank", presses "Continue" and then "Waive fees"
- **THEN** one request is sent, the dialog closes, the status region announces "Late fees waived" once, focus is on
  the heading, "Waive late fees" is gone, outstanding shows 316.67, the "Late fees waived" section shows 10.32,
  `accountant`, the date and the reason, and "Record payment" opens with "Amount" prefilled with 316.67

#### Scenario: Confirmation text

- **WHEN** the accountant presses "Continue" with a valid reason on that invoice
- **THEN** the confirmation step says "Waive late fees of 10.32? No more late fees will be charged on this invoice.
  This cannot be undone."

#### Scenario: Cancel the confirmation

- **WHEN** the accountant reaches the confirmation step and presses "Back" or Escape
- **THEN** nothing is sent, the dialog shows "Reason" with the typed text, and focus is on "Continue"

#### Scenario: Reason missing

- **WHEN** the accountant presses "Continue" with an empty or blank reason
- **THEN** the confirmation step does not appear, no request is sent, and "Reason" is marked invalid with "Enter a
  reason" and focused

#### Scenario: Only fees open

- **WHEN** the accountant waives an overdue invoice whose amount is paid and whose fees of 10.32 are open
- **THEN** the status shows "Paid", and neither "Record payment" nor "Waive late fees" is offered

#### Scenario: Changed meanwhile

- **WHEN** the service answers 409 to the waiver
- **THEN** the detail reloads; if "Waive late fees" is still offered the dialog shows the form step with the typed
  reason and says the invoice was changed by someone else, and the next request sends the new version; otherwise the
  dialog closes and the screen's alert region says so

#### Scenario: Server rejects the reason

- **WHEN** the service answers 422 with an error on `reason`
- **THEN** the dialog shows the form step, "Reason" is marked invalid, described by the server message and focused;
  no alert region holds a message

#### Scenario: Not allowed after all

- **WHEN** the service answers 403 to a waiver
- **THEN** exactly one alert is shown, inside the dialog, and the dialog keeps the reason

#### Scenario: Not offered

- **WHEN** user `sales` or `credit` opens an overdue invoice with fees, or user `accountant` opens an issued, a paid, a
  void, an overdue invoice without fees, or a waived invoice
- **THEN** there is no "Waive late fees"

### Requirement: Issue a credit note from the detail

An invoice whose `creditable` from the service is above 0.00 SHALL offer `accountant` and `admin` "Issue credit
note", which opens a dialog "Issue credit note" with "Amount" (empty, hint "Up to {creditable}" tied to it), "Reason"
(up to 500 characters), "Cancel" and "Continue". The client checks the amount against `creditable` and never computes
it. A valid "Continue" SHALL show the confirmation step with "Back" and "Issue"; only "Issue" sends amount, trimmed
reason and version.

#### Scenario: Credit note issued

- **WHEN** user `accountant` opens the paid installment 1 (`creditable` 326.99) of a contract with no open invoice,
  presses "Issue credit note", enters 10.32 and the reason "Bank transfer delayed by the bank", presses "Continue" and
  then "Issue"
- **THEN** one request is sent, the dialog closes, the status region announces "Credit note issued" once, focus is on
  the heading, the "Credit notes" table lists 10.32 with the reason, the "Credited" fact shows 10.32, "Issue credit
  note" opens again with empty fields and the hint "Up to 316.67" (the new `creditable`), and the contract credit
  balance shows 10.32

#### Scenario: Confirmation text

- **WHEN** the accountant presses "Continue" with a valid amount of 10.32 and a reason
- **THEN** the confirmation step says "Issue a credit note of 10.32? The amount goes to the contract's credit balance
  and pays its open invoices, oldest first. This cannot be undone."

#### Scenario: Cancel the confirmation

- **WHEN** the accountant reaches the confirmation step and presses "Back" or Escape
- **THEN** nothing is sent, the dialog shows amount and reason as typed, and focus is on "Continue"

#### Scenario: Fields missing or wrong

- **WHEN** the accountant presses "Continue" with an empty amount, an amount of 0, an amount with three decimals, an
  amount above the creditable amount, or a blank reason
- **THEN** the confirmation step does not appear, no request is sent, each wrong field is marked invalid ("Enter an
  amount up to {creditable}" or "Enter a reason") and the first of them is focused

#### Scenario: Submitted again while sending

- **WHEN** the accountant presses "Issue", and while that request is still pending presses "Issue" or Enter again
- **THEN** exactly one request is sent, the dialog cannot be closed until the answer, and after a success the dialog
  is closed

#### Scenario: Changed meanwhile

- **WHEN** the service answers 409 to the credit note
- **THEN** the detail reloads; if "Issue credit note" is still offered the dialog shows the form step with the typed
  amount and reason and says the invoice was changed by someone else, and the next request sends the new version;
  otherwise the dialog closes and the screen's alert region says so

#### Scenario: Server rejects a field

- **WHEN** the service answers 422 with an error on `amount` or on `reason`
- **THEN** the dialog shows the form step, that field is marked invalid, described by the server message and focused;
  no alert region holds a message

#### Scenario: Not allowed after all

- **WHEN** the service answers 403 to a credit note
- **THEN** exactly one alert is shown, inside the dialog, and the dialog keeps its values

#### Scenario: Not offered

- **WHEN** user `sales` or `credit` opens a paid invoice, or user `accountant` opens a scheduled, a void, an issued or
  an overdue invoice with payments, a final invoice of 0.00, an invoice paid only from the balance, or an invoice
  whose cash is fully credited (each with `creditable` "0.00")
- **THEN** there is no "Issue credit note"

### Requirement: Final invoices in the list and detail

The invoice list SHALL show "Final" in the installment column for a final invoice. Its detail SHALL show "Final
invoice" instead of the installment, a "Return" section (return date, months of use, km per year, km allowance, km
driven, excess km, rate per km, excess mileage charge) and a table captioned "Damages" or "No damages recorded",
beside the usual amounts, payments, late fees and "Record payment". A final invoice of 0.00 SHALL say "Nothing to
pay".

#### Scenario: Final invoice in the list

- **WHEN** the list contains the worked-example final invoice
- **THEN** its row shows "Final" as installment, due date 2027-08-29, amount 11691.66 and status "Issued"

#### Scenario: Final invoice detail

- **WHEN** an accountant opens the worked-example final invoice and presses "Record payment"
- **THEN** the detail shows "Final invoice", the Return section with 2027-08-15, 8, 15,000, 10,000, 11,250, 1,250,
  0.15 and 187.50, the Damages table with "Scratched rear bumper" 350.00 and "Cracked windscreen" 420.55, the
  amount 11691.66, and the dialog's "Amount" is prefilled with 11691.66

#### Scenario: Nothing to pay

- **WHEN** a user opens a final invoice of 0.00
- **THEN** it shows "Paid", "No damages recorded" and "Nothing to pay", and no "Record payment"

#### Scenario: Final invoice opened by its address

- **WHEN** a user opens `/billing/invoices/{id}` for a final invoice directly
- **THEN** the final invoice detail renders
