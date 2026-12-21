# billing-ui Specification

## Purpose

The billing remote's screens: the invoice list, the invoice detail with payments and late fees, and the form an
accountant uses to record a payment.

## Requirements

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

### Requirement: Early-termination rows on a final invoice

The Return section of a final invoice with an early-termination part SHALL also show "Installments voided",
"Remaining principal" and "Early termination penalty (3 %)"; the labels are fixed text, the rate in the last one
is not read from `penaltyRate`. Without the part these rows SHALL be absent.

#### Scenario: Early termination in the detail

- **WHEN** a user opens the worked-example final invoice (returned 2027-08-15)
- **THEN** the Return section also shows "Installments voided" 41, "Remaining principal" 10420.98 and "Early
  termination penalty (3 %)" 312.63, and the amount is 11691.66

#### Scenario: Final invoice without early termination

- **WHEN** a user opens the final invoice of the worked-example contract returned on 2031-01-11, or a final invoice
  of 0.00
- **THEN** the Return section has none of the three early-termination rows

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

### Requirement: Credit notes and the balance on the detail

An invoice with credit notes SHALL show a "Credited" fact and a table captioned "Credit notes" (by issue time) with
date (Europe/Berlin), issued by and amount, plus a "Reason" column rendered as text only when the service sends
reasons. Without credit notes both are absent. The detail SHALL show a "Contract credit balance" fact when the
contract's balance is above 0.00. A payment entry with source `CREDIT` SHALL read "Credit balance" in the "Recorded
by" column.

#### Scenario: Seen by an accountant

- **WHEN** user `accountant` opens an invoice with a credit note whose reason is `<b>Goodwill</b>`
- **THEN** the "Credit notes" table shows the reason as the literal text `<b>Goodwill</b>`

#### Scenario: Seen by a reader

- **WHEN** user `sales` opens that invoice (the service sends no reasons)
- **THEN** the "Credit notes" table has the date, issued by and amount columns and no "Reason" column

#### Scenario: Paid from the balance

- **WHEN** a user opens installment 2 after the job applied 10.32 from the balance on 2027-02-15
- **THEN** the payments table lists 2027-02-15, 10.32 and "Credit balance", and outstanding shows 306.35

#### Scenario: No credit notes and no balance

- **WHEN** a user opens an invoice of a contract without credit notes
- **THEN** there is no "Credit notes" table, no "Credited" fact and no "Contract credit balance" fact

#### Scenario: Paid final invoice

- **WHEN** user `accountant` opens a `FINAL` invoice of 958.05 that is `PAID` by cash
- **THEN** there is no payment form and no "Nothing to pay"; "Nothing to pay" is shown only for a final invoice whose
  amount is 0.00

### Requirement: Swap invoices in the list and detail

The invoice list SHALL show "Swap" in the installment column for a swap invoice. Its detail SHALL show "Swap invoice"
instead of the installment, a "Swap" section with the swap's excess-mileage facts (excess km billed before only when
above 0) and a table captioned "Damages" or "No damages recorded", beside the usual amounts and actions. A final
invoice with excess km billed at swaps SHALL show them in its Return section.

#### Scenario: Swap invoice in the list

- **WHEN** the list contains the worked-example swap invoice
- **THEN** its row shows "Swap" as installment, due date 2027-05-24, amount 607.50 and status "Issued"

#### Scenario: Swap invoice detail

- **WHEN** an accountant opens the worked-example swap invoice
- **THEN** the detail shows "Swap invoice", the Swap section with 2027-05-10, 5, 15,000, 6,250, 7,500, 1,250, 0.15
  and 187.50 and no "excess km billed before" row, the Damages table with "Dented door" 420.00 and the amount 607.50

#### Scenario: Final invoice after a billed swap

- **WHEN** a user opens a final invoice with `kmExcessBilled` 1250
- **THEN** its Return section shows "Excess km billed at swaps" 1,250

### Requirement: Buyout invoices in the list and detail

The list SHALL show "Buyout" in the installment column for a buyout invoice. Its detail SHALL show "Buyout invoice"
and a "Buyout" section (buyout date, residual value; installments voided and remaining principal when set; contract
end, days after it and late-use rent when set) and "Unpaid invoices of this contract stay payable.", beside the usual
amounts and actions. A buyout invoice of 0.00 SHALL say "Nothing to pay".

#### Scenario: Buyout invoice in the list

- **WHEN** the list contains the worked-example buyout invoice issued 2030-12-10
- **THEN** its row shows "Buyout" as installment, due date 2030-12-24, amount 7479.97 and status "Issued"

#### Scenario: Buyout invoice detail

- **WHEN** an accountant opens the worked-example buyout invoice
- **THEN** the detail shows "Buyout invoice", the Buyout section with 2030-12-10, 7200.00, "Installments voided" 1
  and "Remaining principal" 279.97, no km, damage or late-use rows, the amount 7479.97 and "Record payment"

#### Scenario: Buyout after the contract end

- **WHEN** an accountant opens the buyout invoice of a buyout on 2031-01-11
- **THEN** the Buyout section shows contract end 2031-01-01, 10 days and rent 105.56, and no voided rows
