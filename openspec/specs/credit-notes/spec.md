# credit-notes Specification

## Purpose

Credit notes in Billing: how an accountant returns money paid on a settled invoice as a contract credit balance, how that balance pays open invoices oldest first, and the rules that keep notes, reasons and amounts consistent and private.

## Requirements

### Requirement: Issue a credit note on a paid invoice

An `accountant` or `admin` SHALL issue a credit note on a `PAID` invoice on
`POST /api/billing/invoices/{id}/credit-notes` with `amount`, `reason` and the invoice's `version`, answered 201 with
the invoice detail. The credit note SHALL keep the amount, the trimmed reason, `issuedBy` (the token's
`preferred_username`) and `issuedAt`, and SHALL NOT be undone. The invoice's `credited` SHALL grow by the amount and
its version by one; its paid amount, outstanding amount and status SHALL NOT change.

#### Scenario: Refund paid late fees

- **WHEN** installment 1 of the contracts worked example (316.67, due 2027-02-01; installment 2 issued 2027-02-15) was
  overdue with late fees 10.32 after the run on 2027-02-04, 326.99 was recorded the same day so it is `PAID`, and on
  2027-02-05 user `accountant` issues a credit note of 10.32 with reason "Bank transfer delayed by the bank"
- **THEN** the response is 201 with `Location` `/api/billing/invoices/{id}`, installment 1 is still `PAID` with paid
  326.99, outstanding 0.00, `credited` 10.32 and `creditable` 316.67, it lists the credit note with amount 10.32, the
  reason, `issuedBy` `accountant` and `issuedAt`, its version grew by one, and the contract credit balance is 10.32
  because the contract has no open invoice

#### Scenario: Admin issues a credit note

- **WHEN** user `admin` issues a credit note on a paid invoice
- **THEN** the response is 201 and `issuedBy` is `admin`

#### Scenario: Reason is trimmed

- **WHEN** the reason is "  Goodwill  "
- **THEN** the stored reason is "Goodwill"

#### Scenario: Amount as a string or a number

- **WHEN** one credit note sends `"amount": "1.00"` and another `"amount": 1.00` on a paid invoice
- **THEN** both answers are 201 and both credit notes are 1.00

### Requirement: Only cash paid on a settled invoice is creditable

The creditable amount of a `PAID` invoice SHALL be the sum of its payment entries of source `PAYMENT` (cash recorded
by users) minus the credit notes already issued on it. Allocations from a credit balance SHALL NOT count, so credit
cannot be credited again. Every invoice that is not `PAID` SHALL have a creditable amount of 0.00. A credit note above
the creditable amount SHALL get 422 with an error on `amount` ("must not exceed the creditable amount") and nothing
changes.

#### Scenario: Credit the whole cash paid

- **WHEN** a credit note of 326.99 is issued on the paid installment 1 (326.99 cash, nothing credited)
- **THEN** the response is 201, `credited` is 326.99 and `creditable` 0.00

#### Scenario: Above the cash paid

- **WHEN** a credit note of 327.00 is issued on that invoice
- **THEN** the response is 422 with an error on `amount` and nothing changes

#### Scenario: Net of earlier credit notes

- **WHEN** installment 1 (326.99 cash) already has a credit note of 10.32 and credit notes of 316.68 and then 316.67
  are issued
- **THEN** the first answer is 422 and the second 201, and `credited` is 326.99

#### Scenario: Invoice not paid

- **WHEN** credit notes of 0.01 are issued on a `SCHEDULED`, a `VOID`, an `ISSUED` invoice with 100.00 cash and an
  `OVERDUE` invoice with 316.67 cash and open fees
- **THEN** each answer is 422 with an error on `amount` and nothing changes

#### Scenario: Paid by the balance only

- **WHEN** installment 2 became `PAID` by an allocation of 316.67 from the balance, and a credit note of 0.01 is issued
  on it
- **THEN** the response is 422 on `amount`, and its `creditable` is 0.00

#### Scenario: Paid partly by the balance

- **WHEN** installment 2 received 10.32 from the balance and 306.35 cash, so it is `PAID`, and credit notes of 306.36
  and then 306.35 are issued on it
- **THEN** the first answer is 422 and the second 201

#### Scenario: Final invoice of 0.00

- **WHEN** a credit note of 0.01 is issued on a final invoice of 0.00 (`PAID`, no payment)
- **THEN** the response is 422 on `amount`

### Requirement: The credit balance of a contract

Each contract SHALL have a credit balance: the sum of its credit notes minus the sum of its allocations. It SHALL
never be below 0.00 and is not paid out. A balance with no open invoice to pay SHALL stay, also when the contract is
closed or cancelled, and SHALL be shown on the detail of every invoice of the contract. For every invoice `credited`
SHALL never exceed its cash paid.

#### Scenario: Balance waits for the next invoice

- **WHEN** the contract of the refund example has a balance of 10.32 and installment 2 is `SCHEDULED`, and the job runs
  on 2027-02-15
- **THEN** installment 2 is `ISSUED` with paid 10.32 and outstanding 306.35, its payments list one entry of 10.32 with
  source `CREDIT` dated 2027-02-15, and the balance is 0.00

#### Scenario: Balance left on a closed contract

- **WHEN** a credit note of 10.32 is issued on a paid invoice of a closed contract whose invoices are all `PAID` or
  `VOID`
- **THEN** the balance is 10.32, later job runs leave it at 10.32, and every invoice of the contract shows
  `creditBalance` "10.32"

#### Scenario: Cancelled contract keeps its balance

- **WHEN** a contract whose installment 1 is `PAID` by 326.99 cash gets a credit note of 10.32 through the API while
  its other invoices are `SCHEDULED`, then receives `ContractCancelled`, and the job runs on the following days
- **THEN** the `SCHEDULED` invoices become `VOID` without any allocation, the balance stays 10.32, and the
  invariants hold

#### Scenario: Invariants

- **WHEN** any scenario of this capability has run
- **THEN** for each contract the balance equals the sum of its credit notes minus the sum of its `CREDIT` entries, and
  for each invoice `credited` is at most the sum of its `PAYMENT` entries

### Requirement: The balance pays open invoices oldest first

When a credit note is issued, in the same transaction, the contract's balance SHALL pay the contract's `ISSUED` and
`OVERDUE` invoices (final ones included) by due date, then id; `SCHEDULED`, `VOID` and `PAID` invoices, so also the
credited one, SHALL never get an allocation. Each invoice SHALL get the smaller of the balance and its outstanding
amount until the balance is 0.00, become `PAID` when nothing is outstanding, and have its version bumped by one.

#### Scenario: Balance pays an overdue invoice

- **WHEN** installment 2 (316.67, due 2027-03-01, nothing paid) is `OVERDUE` with late fees 10.16 after the run on
  2027-03-03, and that day a credit note of 200.00 is issued on the paid installment 1 (326.99 cash)
- **THEN** installment 2 has paid 200.00, outstanding 126.83 and stays `OVERDUE`, with a `CREDIT` entry of 200.00 dated
  2027-03-03, and the balance is 0.00

#### Scenario: Several open invoices

- **WHEN** a contract has an `OVERDUE` invoice with outstanding 126.99 and a later `ISSUED` invoice with outstanding
  316.67, and a credit note of 300.00 is issued on a paid invoice of the contract with enough cash
- **THEN** the overdue invoice gets 126.99 and is `PAID`, the issued one gets 173.01 with outstanding 143.66, and the
  balance is 0.00

#### Scenario: Balance larger than what is open

- **WHEN** a contract's only open invoice has outstanding 100.00 and a credit note of 150.00 is issued
- **THEN** that invoice gets 100.00 and is `PAID`, and the balance is 50.00

#### Scenario: Open fees end the overdue trap

- **WHEN** an `OVERDUE` installment of 316.67 with late fees 10.32 has received 316.67, so 10.32 is outstanding, and a
  credit note of 10.32 is issued on another paid invoice of the contract
- **THEN** the installment gets 10.32 and is `PAID`

#### Scenario: Unissued and void invoices are skipped

- **WHEN** a credit note of 50.00 is issued on a contract whose other invoices are `SCHEDULED` or `VOID`
- **THEN** none of them changes or gets a payment entry, and the balance is 50.00

### Requirement: An allocation counts as a payment

An allocation SHALL be stored as a payment entry with `source` `CREDIT`, `paidOn` the Berlin date it is applied and
`recordedBy` `system`; payments recorded by users have `source` `PAYMENT`. It SHALL count as a payment for paid,
outstanding, status, the daily late-fee base, the waived amount of a later waiver and the outstanding amount a later
payment is checked against. It SHALL NOT count as cash for the creditable amount.

#### Scenario: Daily fees from the next day

- **WHEN** the allocation of 200.00 of "Balance pays an overdue invoice" is dated 2027-03-03 and the job runs on
  2027-03-04 and 2027-03-05
- **THEN** the line dated 2027-03-03 is 0.16 (0.05 % of 316.67, the allocation is not before that day) and the line
  dated 2027-03-04 is 0.06 (0.05 % of 116.67, 0.058335 rounded half-even)

#### Scenario: Payment checked against the new outstanding amount

- **WHEN** installment 2 has outstanding 306.35 after an allocation of 10.32, and payments of 306.36 and then 306.35
  are recorded with its current version
- **THEN** the first answer is 422 on `amount`, the second 201 and the invoice is `PAID`

#### Scenario: Waiver after an allocation

- **WHEN** an `OVERDUE` installment of 316.67 with late fees 10.32 and nothing paid gets an allocation of 316.67, so
  10.32 is outstanding, and its fees are waived
- **THEN** the waived amount is 10.32, outstanding is 0.00 and the invoice is `PAID`

### Requirement: The daily job applies the balance

After its per-invoice steps (issue, mark overdue, charge fees), each run of the daily job (00:05 Europe/Berlin and at
start-up) SHALL apply the balance of every contract with a balance above 0.00 by the same rule, dated the run's
business date. It SHALL be safe to run any number of times. An invoice created between runs, such as a final invoice,
SHALL wait for the next run.

#### Scenario: Run twice

- **WHEN** the job runs twice on 2027-02-15 for the contract with a balance of 10.32
- **THEN** installment 2 has exactly one `CREDIT` entry of 10.32 and the balance is 0.00

#### Scenario: Early termination final invoice takes the balance on the next run

- **WHEN** the worked-example contract, installments 1 to 7 paid, has a balance of 50.00 from a credit note on
  2027-08-01, its return on 2027-08-15 voids installments 8 to 48 and issues the final invoice of 11691.66, and the
  job runs on 2027-08-16
- **THEN** `FinalInvoiceIssued` was published as before, the voided installments got nothing, the final invoice gets
  50.00 with outstanding 11641.66, and the balance is 0.00

#### Scenario: Invoice issued with a future due date is paid before it is due

- **WHEN** a contract has a balance of 316.67 and the normal run on 2027-02-15 issues installment 2 (due 2027-03-01)
- **THEN** after the run installment 2 is `PAID` and no fee line is ever added to it

#### Scenario: Catch-up run charges first

- **WHEN** a late `ContractSigned` makes one run issue an installment whose due date has passed, and the contract has a
  balance
- **THEN** that run marks it `OVERDUE` with its one-off fee first and then applies the balance to amount and fee

### Requirement: Credit-note checks run in a fixed order

Checks SHALL run in this order: 401; 403 (role, or a `preferred_username` that is missing, blank or longer than 255
characters) before the body is read; 400 for a malformed body; 422 on the fields (unknown or wrongly typed fields,
`amount` not above 0.00 or beyond 2 decimals or 10 integer digits, `reason` blank, invisible only or over 500
characters after trimming, `version` missing); 404; 409 for a stale version; 422 on `amount` above the creditable
amount.

#### Scenario: Invalid fields

- **WHEN** credit notes are sent without `amount`, with amounts 0, -1.00, 1.001 and 12345678901.00, without `reason`,
  with `"reason": null`, with reason "   ", with a reason of 501 characters, with an array as reason, without
  `version`, and with an unknown field `paidOn`
- **THEN** each answer is 422 problem+json naming the field, and nothing changes

#### Scenario: Reason of invisible characters only

- **WHEN** credit notes on a paid invoice have reasons made only of U+00A0 (no-break space), of U+200B (zero-width
  space), of U+FEFF (zero-width no-break space), of U+2003 (em space), or of a mix of them with spaces
- **THEN** each answer is 422 naming `reason`, and nothing changes

#### Scenario: Visible text with invisible characters

- **WHEN** a credit note's reason is "Goodwill" followed by U+00A0
- **THEN** the response is 201

#### Scenario: Malformed body

- **WHEN** a credit-note body is not valid JSON
- **THEN** the response is 400 problem+json "Malformed request body" and nothing changes

#### Scenario: Longest reason

- **WHEN** a credit note on a paid invoice has a reason of 500 characters
- **THEN** the response is 201

#### Scenario: Validation before existence

- **WHEN** a credit note with a blank reason names an unknown invoice id
- **THEN** the response is 422

#### Scenario: Unknown invoice

- **WHEN** a valid credit note names an invoice id that does not exist
- **THEN** the response is 404

#### Scenario: Stale version before the amount check

- **WHEN** a credit note on a `VOID` invoice carries a version other than the stored one
- **THEN** the response is 409 and nothing changes

#### Scenario: Token without a usable username

- **WHEN** a token with the role `accountant` has no `preferred_username`, a blank one, or one of 256 characters, and
  sends an invalid body
- **THEN** the response is 403 and nothing changes

### Requirement: Credit-note access by role

Issuing a credit note SHALL need `accountant` or `admin`. `sales`, `credit-officer`, `fleet-manager` and the
`billing-service` role SHALL get 403; a missing or invalid token 401, also with an invalid body.

#### Scenario: Readers cannot issue credit notes

- **WHEN** users `sales`, `credit` and `fleet` issue a credit note on a paid invoice
- **THEN** each answer is 403 and nothing changes

#### Scenario: Service role cannot issue credit notes

- **WHEN** a token that carries only `billing-service` issues a credit note
- **THEN** the response is 403

#### Scenario: No token

- **WHEN** a credit note has no token or an invalid one and an invalid body
- **THEN** the response is 401

### Requirement: Credit notes and concurrent changes

Credit notes, payments, waivers and the daily job SHALL exclude each other by the invoice version: the second
commit on the same version is refused (409) or, for the job, handled again on fresh state. Changes of one contract's
balance SHALL be serialized, so it is never spent twice. The scenarios use a contract with installment 1 `PAID` by
326.99 cash, installment 3 `PAID` by 316.67 cash and installment 2 `ISSUED` with outstanding 316.67.

#### Scenario: Credit note and payment on the paid-to invoice at once

- **WHEN** a credit note of 100.00 on installment 1 and a payment of 316.67 on installment 2 with its current version
  are sent at the same time
- **THEN** if the payment commits first, both are 201, installment 2 is `PAID` by cash and the balance is 100.00; if
  the credit note commits first, installment 2 has a `CREDIT` entry of 100.00 and outstanding 216.67, its version grew
  by one, the payment is 409 and the balance is 0.00

#### Scenario: Two credit notes on one contract at once

- **WHEN** credit notes of 200.00 on installment 1 and of 200.00 on installment 3 are sent at the same time
- **THEN** both are 201, installment 2 has `CREDIT` entries of 200.00 and 116.67 (in commit order) and is `PAID`, and
  the balance is 83.33

#### Scenario: Two credit notes on one invoice with the same version

- **WHEN** two credit notes of 10.00 on installment 1 with the same current version are sent at the same time, for
  example after a double click
- **THEN** one is 201 and the other 409, installment 1 has `credited` 10.00 and its version grew by one

#### Scenario: Job and credit note on the same invoice

- **WHEN** installment 2 is `OVERDUE` and a credit note on installment 1 applies the balance to it while the job is
  between reading and writing installment 2
- **THEN** the allocation is stored, the job handles installment 2 again on the new state, and the total of
  allocations never exceeds the total of credit notes

#### Scenario: Waiver with a version from before an allocation

- **WHEN** a credit note applies 100.00 to an `OVERDUE` installment 2 with fees, and then a waiver arrives with
  installment 2's version read before that
- **THEN** the waiver is 409 and installment 2 keeps its fees and its one `CREDIT` entry

### Requirement: Credit notes are shown and kept private

The invoice detail SHALL show `credited`, `creditable` (computed by the service), `creditNotes` (by `issuedAt`, then
id, each with `amount`, `issuedBy`, `issuedAt`), the contract's `creditBalance` and the `source` of each payment entry
to every role that reads invoices. Each `reason` SHALL be sent only to `accountant` and `admin`, since it is free text
that may name a person.

#### Scenario: Detail for an accountant

- **WHEN** user `accountant` or `admin` reads installment 1 of the refund example
- **THEN** the answer has `credited` "10.32", `creditable` "316.67", one credit note with amount "10.32", the reason,
  `issuedBy` `accountant` and `issuedAt`, `creditBalance` "10.32", and the payment of 326.99 with source `PAYMENT`

#### Scenario: Readers do not see the reason

- **WHEN** users `sales` and `credit` read that invoice
- **THEN** each answer has the credit note with amount, `issuedBy` and `issuedAt`, no `reason` field, and the response
  body does not contain the reason text

#### Scenario: Invoice without credit notes

- **WHEN** a user reads an `ISSUED` invoice of a contract without credit notes
- **THEN** the answer has `credited` "0.00", `creditable` "0.00", an empty `creditNotes` and `creditBalance` "0.00"

### Requirement: Credit-note reasons stay out of lists, errors and logs

List items SHALL NOT carry `creditNotes`, `creditBalance` or any reason. Problem bodies and log lines SHALL NOT
contain the reason, the customer name or any amount.

#### Scenario: List items

- **WHEN** a user lists the invoices of that contract
- **THEN** no item has `creditNotes`, `creditBalance` or a reason

#### Scenario: Nothing private in errors and logs

- **WHEN** credit notes with the reason "Customer Jane Doe in hospital" are answered 201, 409 and 422
- **THEN** no problem body and no captured log line contains the reason, the customer name or an amount

### Requirement: The database guards credit notes and balances

The database SHALL refuse, by the named checks `credit_note_amount_check`, `credit_note_reason_check`,
`credit_balance_not_negative_check`, `invoice_allocated_check`, `invoice_credited_check` and
`invoice_payment_source_check`: a credit note of 0.00 or less or with an empty or whitespace-only reason, a balance
below 0.00, `allocated` outside 0.00 to `paid`, `credited` outside 0.00 to `paid - allocated`, and a payment source
other than `PAYMENT` or `CREDIT`.

#### Scenario: Rejected rows

- **WHEN** a credit note of 0.00, credit notes with reasons `''`, `'   '` and a tab and newline, a balance of -0.01, an
  invoice with `allocated` above `paid`, an invoice with `credited` above `paid - allocated`, and a payment entry with
  source `REFUND` are written directly to the database
- **THEN** each write fails on the named check

#### Scenario: Existing data survives the migration

- **WHEN** a database at V7 with a paid invoice and a waived invoice is migrated to V8
- **THEN** their payments have source `PAYMENT`, their `credited` and `allocated` are 0.00, there are no balances, and
  their amounts, statuses and waivers are unchanged

### Requirement: The database allows credit only on paid invoices

The `invoice` table SHALL refuse a `credited` above 0.00 on an invoice whose status is not `PAID`, by the named check
`invoice_credited_paid_check`, so a writer other than the API cannot credit an open invoice.

#### Scenario: Credited open invoice

- **WHEN** an `ISSUED` invoice with 100.00 cash and `credited` 10.00 is written directly to the database
- **THEN** the write fails on `invoice_credited_paid_check`

#### Scenario: Credited paid invoice

- **WHEN** the database holds the credited installment 1 of the refund example
- **THEN** it satisfies `invoice_credited_paid_check`
