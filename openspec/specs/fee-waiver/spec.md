# fee-waiver Specification

## Purpose

Waiving the late fees of an overdue invoice in Billing: who may do it, which amount is waived, how the invoice stays settled by the new outstanding amount, and how the reason is kept private.

## Requirements

### Requirement: Waive the late fees of an invoice

An `accountant` or `admin` SHALL waive the late fees of an `OVERDUE` invoice on
`POST /api/billing/invoices/{id}/fee-waiver` with a `reason` and the invoice's current `version`. The answer is 200
with the updated invoice. One waiver covers every fee line; there is no partial waiver. The fee lines SHALL stay
unchanged as a record. The invoice SHALL keep the reason (trimmed), the token's `preferred_username` as `waivedBy`
and the time as `waivedAt`, and its version SHALL grow by one.

#### Scenario: Waive the fees of an overdue installment

- **WHEN** after the runs up to 2027-02-04 installment 1 (316.67, nothing paid, late fees 10.32, outstanding 326.99) is
  waived by user `accountant` with reason "Bank transfer delayed by the bank"
- **THEN** the response is 200, late fees are still 10.32 with the same three fee lines, the waiver shows amount
  10.32, `waivedBy` `accountant`, `waivedAt` and the reason, outstanding is 316.67, the status is `OVERDUE`, and the
  version grew by one

### Requirement: The waived amount is the unpaid part of the fees

The waived amount SHALL be the smaller of the late fees and the outstanding amount. Fees already paid SHALL stay
paid; nothing is refunded.

#### Scenario: Only the fees were open

- **WHEN** overdue installment 1 has received 316.67 and its late fees of 10.32 are open, and its fees are waived
- **THEN** the waived amount is 10.32, outstanding is 0.00 and the invoice is `PAID`

#### Scenario: Part of the fees already paid

- **WHEN** overdue installment 1 (316.67, late fees 10.32) has received 320.00, so 6.99 is outstanding, and its fees
  are waived
- **THEN** the waived amount is 6.99, paid stays 320.00, outstanding is 0.00 and the invoice is `PAID`

#### Scenario: Final invoice

- **WHEN** a final invoice of 958.05 (a return on the contract end, so without an early-termination part) is overdue
  with its one-off fee of 10.00 and its fees are waived
- **THEN** the waived amount is 10.00 and outstanding is 958.05

#### Scenario: Admin waives

- **WHEN** user `admin` waives the fees of an overdue invoice
- **THEN** the response is 200 and `waivedBy` is `admin`

#### Scenario: Reason is trimmed

- **WHEN** the reason is "  Goodwill  "
- **THEN** the stored reason is "Goodwill"

### Requirement: A waived invoice stays settled by the new outstanding amount

After a waiver the outstanding amount SHALL be amount + late fees − waived amount − paid. Payments SHALL be checked
against it, and the invoice SHALL become `PAID` when it reaches 0.00, as for any payment.

#### Scenario: Pay the rest after a waiver

- **WHEN** installment 1 was waived with outstanding 316.67 and 316.67 is recorded
- **THEN** the response is 201 and the invoice is `PAID`

#### Scenario: Overpayment after a waiver

- **WHEN** 316.68 is recorded on that invoice
- **THEN** the response is 422 with an error on `amount`

#### Scenario: List shows the new outstanding amount

- **WHEN** a user lists the invoices of that contract after the waiver
- **THEN** installment 1 shows outstanding 316.67

### Requirement: Which invoices can be waived

Only an `OVERDUE` invoice with late fees above 0.00 and no waiver SHALL be waived. A second waiver, an invoice
without late fees, and a `SCHEDULED`, `ISSUED`, `PAID` or `VOID` invoice SHALL get 409 and nothing changes. A waiver
SHALL NOT be undone or replaced.

#### Scenario: Second waiver

- **WHEN** the fees of a waived invoice are waived again with its current version and another reason
- **THEN** the response is 409, and the waived amount, reason, `waivedBy` and `waivedAt` are those of the first waiver

#### Scenario: Overdue without fees

- **WHEN** an invoice of 0.04 (fee cap 0.00) is `OVERDUE` with no fee line and its fees are waived
- **THEN** the response is 409

#### Scenario: Invoice in another status

- **WHEN** fees are waived on a `SCHEDULED`, an `ISSUED`, a `PAID` and a `VOID` invoice, the `PAID` one with late
  fees that were paid
- **THEN** each answer is 409 and nothing changes

### Requirement: Waiver checks run in a fixed order

Checks SHALL run in this order: 401; 403 (a role other than `accountant` or `admin`, or a token whose
`preferred_username` is missing, blank or longer than 255 characters), before the body is read; 400 for a malformed
body; 422 on the fields (unknown fields, wrong types, `reason` absent, null, blank or longer than 500 characters after
trimming, or made only of invisible characters, `version` missing); 404; 409 (stale version, or an invoice that
cannot be waived).

#### Scenario: Invalid fields

- **WHEN** waivers are sent without `reason`, with `"reason": null`, with reason "   ", with a reason of 501
  characters, with an array as reason (`["x"]`), without `version`, and with an unknown field `amount`
- **THEN** each answer is 422 problem+json naming the field, and nothing changes

#### Scenario: Reason of invisible characters only

- **WHEN** waivers on an overdue invoice with fees have reasons made only of U+00A0, of U+200B, of U+FEFF, of U+2003,
  or of a mix of them with spaces
- **THEN** each answer is 422 naming `reason`, and nothing changes

#### Scenario: Malformed body

- **WHEN** a waiver body is not valid JSON
- **THEN** the response is 400 problem+json "Malformed request body" and nothing changes

#### Scenario: Longest reason

- **WHEN** a waiver has a reason of 500 characters
- **THEN** the response is 200

#### Scenario: Validation before existence

- **WHEN** a waiver with a blank reason names an unknown invoice id
- **THEN** the response is 422

#### Scenario: Unknown invoice

- **WHEN** a valid waiver names an invoice id that does not exist
- **THEN** the response is 404

#### Scenario: Stale version

- **WHEN** a waiver carries a version other than the stored one, for example a page opened yesterday before the
  night's job charged a fee
- **THEN** the response is 409 and nothing changes

#### Scenario: Token without a usable username

- **WHEN** a token with the role `accountant` has no `preferred_username`, a blank one, or one of 256 characters, and
  sends an invalid body
- **THEN** the response is 403 and the version is unchanged

### Requirement: Waiver access by role

Waiving SHALL need `accountant` or `admin`. `sales`, `credit-officer`, `fleet-manager` and the `billing-service` role
SHALL get 403; a missing or invalid token 401, also with an invalid body.

#### Scenario: Readers cannot waive

- **WHEN** users `sales`, `credit` and `fleet` waive the fees of an overdue invoice
- **THEN** each answer is 403 and nothing changes

#### Scenario: Service role cannot waive

- **WHEN** a token that carries only `billing-service` waives fees
- **THEN** the response is 403

#### Scenario: No token

- **WHEN** a waiver has no token or an invalid one and an invalid body
- **THEN** the response is 401

### Requirement: Waivers and concurrent changes

A waiver, a payment and the daily job SHALL exclude each other by the invoice version: whatever commits second on
the same version is refused (409 for a request) or, for the job, handled again on the fresh state. A waiver SHALL be
stored at most once.

#### Scenario: Waiver commits while the job works

- **WHEN** a waiver on overdue installment 1 commits while the job is between reading and writing that invoice
- **THEN** the waiver is stored, the job handles the invoice again on the new state and adds no fee line

#### Scenario: Job commits before a waiver

- **WHEN** the job adds a fee line to installment 1 and then a waiver arrives with the version read before the run
- **THEN** the response is 409 and no waiver is stored

#### Scenario: Two waivers at once

- **WHEN** two waivers with the same current version are sent at the same time
- **THEN** one is 200 and the other 409, and one waiver is stored

#### Scenario: Waiver and payment at once

- **WHEN** a waiver and a payment with the same current version are sent at the same time
- **THEN** one is accepted and the other is 409, and the outstanding amount matches what was stored

### Requirement: The waiver is shown and kept private

Once the fees are waived, the invoice detail SHALL show `waiver` with `amount`, `waivedBy` and `waivedAt` to every
role that reads invoices, and its `reason` only to `accountant` and `admin`, since the reason is free text that may
name a person. Without a waiver there is no `waiver`; list items SHALL NOT carry it. Problem bodies and log lines
SHALL NOT contain the reason, the customer name or any amount.

#### Scenario: Detail of a waived invoice

- **WHEN** user `accountant` or `admin` reads the waived installment 1
- **THEN** the answer has `waiver` with amount "10.32", the reason, `waivedBy` `accountant` and `waivedAt`, and
  outstanding "316.67"

#### Scenario: Readers do not see the reason

- **WHEN** users `sales` and `credit` read the waived installment 1
- **THEN** each answer has `waiver` with amount "10.32", `waivedBy` and `waivedAt`, no `reason` field, and the
  response body does not contain the reason text

#### Scenario: Detail without a waiver

- **WHEN** a user reads an overdue invoice whose fees were not waived
- **THEN** the answer has no `waiver`

#### Scenario: Nothing private in errors and logs

- **WHEN** waivers with the reason "Customer Jane Doe in hospital" are answered 200, 409 and 422
- **THEN** no problem body and no captured log line contains the reason, the customer name or an amount

### Requirement: The database refuses a blank stored reason

The `invoice` table SHALL refuse a waived invoice whose reason is missing or consists only of spaces, by the named
check `invoice_waiver_shape_check`, so a writer other than the API cannot store a blank reason.

#### Scenario: Blank reason in the database

- **WHEN** an invoice row with waived fees above 0.00, `waivedBy` and `waivedAt` set and a reason of `''` or `'   '`
  is written directly to the database
- **THEN** the write fails on `invoice_waiver_shape_check`

#### Scenario: Existing waivers survive the migration

- **WHEN** a database at V5 with a waived invoice (reason "Goodwill") is migrated to V6
- **THEN** the invoice and its waiver are unchanged and the check is still named `invoice_waiver_shape_check`
