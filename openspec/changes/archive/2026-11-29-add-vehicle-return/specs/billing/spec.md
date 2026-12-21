## MODIFIED Requirements

### Requirement: Invoices from a signed contract

When billing receives `ContractSigned`, it SHALL read the contract and, if it is `SIGNED`, `RETURNING` or `CLOSED`,
store one `SCHEDULED` invoice per schedule row: kind `INSTALLMENT`, installment = row number of the total rows,
amount = row payment, due date = row due date, issue date = due date minus 14 days, plus contract id, customer id and
display name. Any other status gets none. Down payment and residual value are not invoiced.

#### Scenario: Signed contract becomes invoices

- **WHEN** `ContractSigned` arrives for the worked-example contract (48 rows, start 2027-01-01, monthly payment 316.67)
- **THEN** 48 `SCHEDULED` invoices exist for it; installment 1 of 48 has amount 316.67, due date 2027-02-01 and issue
  date 2027-01-18; installment 48 has amount 316.75 and due date 2031-01-01; late fees and paid are 0.00

#### Scenario: Down payment and residual value are not invoiced

- **WHEN** the worked-example contract (down payment 4800.00, residual value 7200.00) gets its invoices
- **THEN** the invoice amounts add up to 15200.24, the contract's total of payments, and no invoice carries the down
  payment or the residual value

#### Scenario: Issue date across a month boundary

- **WHEN** a schedule row is due 2027-03-10, and another is due 2028-02-29
- **THEN** their issue dates are 2027-02-24 and 2028-02-15

#### Scenario: Contract starting on a month end

- **WHEN** a contract starting 2027-01-31 is signed
- **THEN** installment 1 is due 2027-02-28 and has the issue date 2027-02-14

#### Scenario: Contract cancelled before the schedule was read

- **WHEN** `ContractSigned` arrives but the contract service already reports the contract as `CANCELLED`
- **THEN** no invoices exist for it

#### Scenario: Billing lagged behind a return

- **WHEN** `ContractSigned` and then `ContractReturned` for the same contract are handled only after the contract is
  already `CLOSED`, returned on 2027-08-15
- **THEN** the installments are created from the schedule, then those due after 2027-08-15 that are still
  `SCHEDULED` become `VOID`, and the final invoice exists

### Requirement: The contract read is checked

Billing SHALL check a 200 answer before it stores anything: a known status (`DRAFT`, `SIGNING`, `SIGNED`,
`RETURNING`, `CLOSED` or `CANCELLED`), a customer id, a customer name of 1 to 250 characters, and 1 to 120 schedule
rows numbered 1 to n in due-date order, each with a due date and a payment above 0 with at most 2 decimals. An answer
that fails the check SHALL be skipped like a malformed event, without retry.

#### Scenario: 200 with an empty schedule

- **WHEN** the contract service answers 200 for a `SIGNED` contract with an empty schedule
- **THEN** no invoices exist for it, the event is not retried, and the next event is handled

#### Scenario: 200 with bad rows

- **WHEN** the answer has a row with payment 0.00, a row without a due date, a missing status, or a customer name of
  300 characters
- **THEN** no invoices exist for that contract and the event is skipped

#### Scenario: What a skip logs

- **WHEN** an event is skipped after a 404 or a failed check
- **THEN** the log line has the topic, partition, offset and contract id, and no `eventId`, no raw JSON, no customer id
  or name and no amount

### Requirement: Duplicate and malformed contract events

Each contract event SHALL be applied at most once, by its `eventId`, and a contract SHALL get its installments at most
once and its final invoice at most once, whatever the `eventId`. Malformed events (bad JSON, a `type` other than
`ContractSigned`, `ContractCancelled` or `ContractReturned`, a missing or non-UUID `eventId` or `contractId`, or a
`ContractReturned` without a UUID `returnId`) SHALL be skipped without retry and logged with topic, partition and
offset only.

#### Scenario: Same event twice

- **WHEN** the same `ContractSigned` event is delivered twice
- **THEN** the contract has one set of invoices and the contract service was read once

#### Scenario: Second signed event for the same contract

- **WHEN** a second `ContractSigned` with a new `eventId` arrives for a contract that already has invoices
- **THEN** no further invoices are created and the existing ones are unchanged

#### Scenario: Malformed event

- **WHEN** events with an unknown `type`, with a non-UUID `contractId` and a `ContractReturned` without `returnId`
  arrive, followed by a valid `ContractSigned`
- **THEN** all three are skipped, the captured log does not contain their payload text, and the valid event creates
  its invoices

### Requirement: Find invoices

The service SHALL return one invoice with its payments and late fees on `GET /api/billing/invoices/{id}` (404 when
unknown) and a page on `GET /api/billing/invoices`, by due date then id, filtered optionally by `status`, `contractId`
and `customerId`, with `page` (from 0) and `size` (1 to 100, default 20). Bad paging, an unknown status or a non-UUID
SHALL give 400. Amounts are strings with two decimals. Every invoice SHALL show its `kind`, `INSTALLMENT` or `FINAL`.

#### Scenario: Invoices of a contract

- **WHEN** a user lists invoices with a contract's id
- **THEN** only that contract's invoices are returned, installment 1 first, with `total` 48

#### Scenario: Filter by status

- **WHEN** a user lists invoices with `status=OVERDUE`
- **THEN** only overdue invoices are returned

#### Scenario: Paging out of range

- **WHEN** a user lists invoices with `size=101`, `page=-1`, `status=LATE` or `contractId=abc`
- **THEN** each response is 400 problem+json

#### Scenario: Detail with payments and fees

- **WHEN** a user reads an overdue invoice that has one payment and three fee lines
- **THEN** the response has amount, late fees, paid, outstanding, status, version, the payment and the three fee lines
  with their dates, kinds and amounts

#### Scenario: Final invoice detail

- **WHEN** a user reads the worked-example final invoice
- **THEN** the response has kind `FINAL`, no installment numbers, amount "958.05", and `final` with `returnId`,
  `returnDate` 2027-08-15, `monthsOfUse` 8, `kmPerYear` 15000, `kmAllowance` 10000, `kmDriven` 11250, `kmExcess`
  1250, `ratePerKm` "0.15", `excessCharge` "187.50", the two `damages` lines and `damagesTotal` "770.55"

#### Scenario: Final invoice in the contract's list

- **WHEN** a user lists the invoices of a returned contract
- **THEN** the final invoice is in the list with kind `FINAL`, ordered by its due date like the others

#### Scenario: Unknown invoice

- **WHEN** a user reads an invoice id that does not exist
- **THEN** the response is 404 problem+json
