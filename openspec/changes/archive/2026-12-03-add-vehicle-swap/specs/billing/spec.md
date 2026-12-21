## MODIFIED Requirements

### Requirement: Duplicate and malformed contract events

Each contract event SHALL be applied at most once by its `eventId`. A contract SHALL get its installments and its
final invoice at most once, and each swap at most one swap invoice, whatever the `eventId`. Malformed events SHALL be
skipped without retry and logged with topic, partition and offset only: bad JSON, an unknown `type`, a missing or
non-UUID `eventId` or `contractId`, `ContractReturned` without a UUID `returnId`, `ContractVehicleSwapped` without a
UUID `swapId`.

#### Scenario: Same event twice

- **WHEN** the same `ContractSigned` event is delivered twice
- **THEN** the contract has one set of invoices and the contract service was read once

#### Scenario: Second signed event for the same contract

- **WHEN** a second `ContractSigned` with a new `eventId` arrives for a contract that already has invoices
- **THEN** no further invoices are created and the existing ones are unchanged

#### Scenario: Malformed event

- **WHEN** events with an unknown `type`, with a non-UUID `contractId`, a `ContractReturned` without `returnId` and a
  `ContractVehicleSwapped` without `swapId` arrive, followed by a valid `ContractSigned`
- **THEN** all four are skipped, the captured log does not contain their payload text, and the valid event creates
  its invoices

### Requirement: Find invoices

The service SHALL return one invoice with its payments and late fees on `GET /api/billing/invoices/{id}` (404 when
unknown) and a page on `GET /api/billing/invoices`, by due date then id, filtered optionally by `status`, `contractId`
and `customerId`, with `page` (from 0) and `size` (1 to 100, default 20). Bad paging, an unknown status or a non-UUID
SHALL give 400. Amounts are strings with two decimals. Every invoice SHALL show its `kind`, `INSTALLMENT`, `FINAL` or
`SWAP`.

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

#### Scenario: Final invoice in the contract's list

- **WHEN** a user lists the invoices of a returned contract
- **THEN** the final invoice is in the list with kind `FINAL`, ordered by its due date like the others

#### Scenario: Swap invoice in the contract's list

- **WHEN** a user lists the invoices of a contract with a swap invoice
- **THEN** the swap invoice is in the list with kind `SWAP`, ordered by its due date like the others

#### Scenario: Unknown invoice

- **WHEN** a user reads an invoice id that does not exist
- **THEN** the response is 404 problem+json
