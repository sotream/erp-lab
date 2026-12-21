## MODIFIED Requirements

### Requirement: Find invoices

The service SHALL return one invoice with its payments and late fees on `GET /api/billing/invoices/{id}` (404 when
unknown) and a page on `GET /api/billing/invoices`, by due date then id, filtered optionally by `status`, `contractId`
and `customerId`, with `page` (from 0) and `size` (1 to 100, default 20). Bad paging, an unknown status or a non-UUID
SHALL give 400. Amounts are strings with two decimals. Every invoice SHALL show its `kind`, `INSTALLMENT`, `FINAL`,
`SWAP` or `BUYOUT`.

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
- **THEN** the response has kind `FINAL`, no installment numbers, amount "11691.66", and `final` with `returnId`,
  `returnDate` 2027-08-15, `monthsOfUse` 8, `kmPerYear` 15000, `kmAllowance` 10000, `kmDriven` 11250, `kmExcess`
  1250, `ratePerKm` "0.15", `excessCharge` "187.50", the two `damages` lines, `damagesTotal` "770.55" and
  `earlyTermination` with `installmentsVoided` 41, `remainingPrincipal` "10420.98", `penaltyRate` "0.03" and
  `penalty` "312.63"

#### Scenario: Swap invoice detail

- **WHEN** a user reads the worked-example swap invoice
- **THEN** the response has kind `SWAP`, no installment numbers, amount "607.50", and `swap` with `swapId`,
  `swapDate` 2027-05-10, `monthsOfUse` 5, `kmPerYear` 15000, `kmAllowance` 6250, `kmDriven` 7500, `kmExcessBilled` 0,
  `kmExcess` 1250, `ratePerKm` "0.15", `excessCharge` "187.50", the `damages` line "Dented door" "420.00" and
  `damagesTotal` "420.00"

#### Scenario: Buyout invoice detail

- **WHEN** a user reads the worked-example buyout invoice (bought out 2030-12-10)
- **THEN** the response has kind `BUYOUT`, no installment numbers, no `final` and no `swap`, amount "7479.97", and
  `buyout` with `buyoutDate` 2030-12-10, `residualValue` "7200.00", `installmentsVoided` 1 and `remainingPrincipal`
  "279.97", and no late-use rows

#### Scenario: Buyout invoice after the contract end

- **WHEN** a user reads the buyout invoice of the worked-example contract bought out on 2031-01-11
- **THEN** `buyout` has `residualValue` "7200.00", no voided installments, and `contractEnd` 2031-01-01, `daysLate`
  10, `monthlyPayment` "316.67" and `lateUseCharge` "105.56"; the amount is "7305.56"

#### Scenario: Final invoice in the contract's list

- **WHEN** a user lists the invoices of a returned contract
- **THEN** the final invoice is in the list with kind `FINAL`, ordered by its due date like the others

#### Scenario: Swap invoice in the contract's list

- **WHEN** a user lists the invoices of a contract with a swap invoice
- **THEN** the swap invoice is in the list with kind `SWAP`, ordered by its due date like the others

#### Scenario: Unknown invoice

- **WHEN** a user reads an invoice id that does not exist
- **THEN** the response is 404 problem+json

### Requirement: The contract read is checked

Billing SHALL check a 200 answer before it stores anything: a known status (`DRAFT`, `SIGNING`, `SIGNED`,
`BUYING_OUT`, `RETURNING`, `CLOSED` or `CANCELLED`), a customer id, a customer name of 1 to 250 characters, and 1 to 120 schedule
rows numbered 1 to n in due-date order, each with a due date and a payment above 0 as a plain decimal string
(digits, optionally a point and 1 or 2 decimals). A failed check SHALL skip the event like a malformed one, without
retry.

#### Scenario: 200 with an empty schedule

- **WHEN** the contract service answers 200 for a `SIGNED` contract with an empty schedule
- **THEN** no invoices exist for it, the event is not retried, and the next event is handled

#### Scenario: 200 with bad rows

- **WHEN** the answer has a row with payment 0.00, a row with payment "1E+2", a row with payment
  "100.000", a row without a due date, a missing
  status, or a customer name of 300 characters
- **THEN** no invoices exist for that contract and the event is skipped

#### Scenario: Signed contract read while buying out

- **WHEN** Billing handles a late `ContractSigned` and the contract read answers status `BUYING_OUT`
- **THEN** the answer passes the check and the installments are stored as for a `SIGNED` contract

#### Scenario: What a skip logs

- **WHEN** an event is skipped after a 404 or a failed check
- **THEN** the log line has the topic, partition, offset and contract id, and no `eventId`, no raw JSON, no customer id
  or name and no amount

