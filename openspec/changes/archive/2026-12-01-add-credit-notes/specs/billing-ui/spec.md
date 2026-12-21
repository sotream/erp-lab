## ADDED Requirements

### Requirement: Issue a credit note from the detail

An invoice whose `creditable` from the service is above 0.00 SHALL offer `accountant` and `admin` an "Issue credit
note" form with the visible fields "Amount" (empty, hint "Up to {creditable}" tied to it) and "Reason" (up to 500
characters); the client checks the amount against `creditable` and never computes it. A valid submit SHALL open a
modal dialog headed "Issue credit note" with "Issue" and "Cancel"; only "Issue" sends amount, trimmed reason and
version.

#### Scenario: Credit note issued

- **WHEN** user `accountant` opens the paid installment 1 (`creditable` 326.99) of a contract with no open invoice,
  enters 10.32 and the reason "Bank transfer delayed by the bank", presses "Issue credit note" and then "Issue"
- **THEN** one request is sent, the status region announces "Credit note issued" once, focus is on the heading, the
  "Credit notes" table lists 10.32 with the reason, the "Credited" fact shows 10.32, the form is empty with the hint
  "Up to 316.67" (the new `creditable`), and the contract credit balance shows 10.32

#### Scenario: Confirmation text

- **WHEN** the accountant submits a valid amount of 10.32 and a reason
- **THEN** the dialog says "Issue a credit note of 10.32? The amount goes to the contract's credit balance and pays
  its open invoices, oldest first. This cannot be undone."

#### Scenario: Cancel the confirmation

- **WHEN** the accountant opens the dialog and presses "Cancel" or Escape
- **THEN** nothing is sent, amount and reason stay, and focus is on "Issue credit note"

#### Scenario: Fields missing or wrong

- **WHEN** the accountant presses "Issue credit note" with an empty amount, an amount of 0, an amount with three
  decimals, an amount above the creditable amount, or a blank reason
- **THEN** no dialog opens, no request is sent, each wrong field is marked invalid ("Enter an amount up to
  {creditable}" or "Enter a reason") and the first of them is focused

#### Scenario: Submitted again while sending

- **WHEN** the accountant presses "Issue", and while that request is still pending presses Enter in "Reason" (or
  "Issue credit note") again
- **THEN** no dialog opens, exactly one request is sent, and after the answer no dialog is open

#### Scenario: Changed meanwhile

- **WHEN** the service answers 409 to the credit note
- **THEN** the alert region says the invoice was changed by someone else, the detail reloads, and if the form is still
  offered it keeps the typed amount and reason and the next request sends the new version

#### Scenario: Server rejects a field

- **WHEN** the service answers 422 with an error on `amount` or on `reason`
- **THEN** that field is marked invalid, described by the server message and focused; the alert region stays empty

#### Scenario: Not allowed after all

- **WHEN** the service answers 403 to a credit note
- **THEN** exactly one alert is shown and the form keeps its values

#### Scenario: Not offered

- **WHEN** user `sales` or `credit` opens a paid invoice, or user `accountant` opens a scheduled, a void, an issued or
  an overdue invoice with payments, a final invoice of 0.00, an invoice paid only from the balance, or an invoice
  whose cash is fully credited (each with `creditable` "0.00")
- **THEN** there is no "Issue credit note" form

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
