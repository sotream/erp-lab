## MODIFIED Requirements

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
- **THEN** the response has kind `FINAL`, no installment numbers, amount "11691.66", and `final` with `returnId`,
  `returnDate` 2027-08-15, `monthsOfUse` 8, `kmPerYear` 15000, `kmAllowance` 10000, `kmDriven` 11250, `kmExcess`
  1250, `ratePerKm` "0.15", `excessCharge` "187.50", the two `damages` lines, `damagesTotal` "770.55" and
  `earlyTermination` with `installmentsVoided` 41, `remainingPrincipal` "10420.98", `penaltyRate` "0.03" and
  `penalty` "312.63"

#### Scenario: Final invoice in the contract's list

- **WHEN** a user lists the invoices of a returned contract
- **THEN** the final invoice is in the list with kind `FINAL`, ordered by its due date like the others

#### Scenario: Unknown invoice

- **WHEN** a user reads an invoice id that does not exist
- **THEN** the response is 404 problem+json
