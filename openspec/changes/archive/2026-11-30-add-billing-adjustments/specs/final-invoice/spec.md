## ADDED Requirements

### Requirement: Contract end and days late

The contract end SHALL be the due date of the contract's last schedule row (the start date plus the term in months,
clamped as in the schedule). Days late SHALL be the calendar days from the contract end to the return's date, both
Europe/Berlin calendar dates with no time of day, and 0 when the return is on or before the contract end. They SHALL
count to the return date, not to the day Billing issues the invoice.

#### Scenario: Contract end on a clamped month end

- **WHEN** a 13-month contract starting 2027-01-31 (last row due 2028-02-29) is returned on 2028-03-01
- **THEN** the contract end is 2028-02-29 and days late are 1

#### Scenario: Issued later than the return

- **WHEN** the worked-example contract is returned on 2031-01-11 and Billing handles `ContractReturned` on 2031-01-14
- **THEN** days late are still 10 and the rent 105.56

### Requirement: Rent for a late return

When days late are above 0, the final invoice SHALL have a late-return line, also when the rent rounds to 0.00: the contract's monthly payment × days
late / 30, computed exactly and rounded once half-even to cents, with no multiplier. A return with 0 days late SHALL
have no late-return line.

#### Scenario: Return on the contract end

- **WHEN** the worked-example contract (48 months, start 2027-01-01, monthly payment 316.67, last row due 2031-01-01)
  is returned on 2031-01-01
- **THEN** the final invoice has no late-return line

#### Scenario: Early return

- **WHEN** the worked-example contract is returned on 2027-08-15
- **THEN** the final invoice has no late-return line and its amount stays 958.05

#### Scenario: One day late

- **WHEN** the worked-example contract is returned on 2031-01-02
- **THEN** days late are 1 and the late-return rent is 10.56 (316.67 / 30 = 10.5556…)

#### Scenario: Monthly payment, not the last row

- **WHEN** the worked-example contract is returned on 2031-01-11
- **THEN** days late are 10 and the rent is 105.56 (3166.70 / 30), not the 105.58 the last row's 316.75 would give

#### Scenario: Several months late

- **WHEN** the worked-example contract is returned on 2031-03-10
- **THEN** days late are 68 and the rent is 717.79 (21533.56 / 30 = 717.7853…)

#### Scenario: Leap day counts

- **WHEN** a 12-month contract starting 2027-02-28 with monthly payment 300.00 ends 2028-02-28 and is returned on
  2028-03-01
- **THEN** days late are 2 and the rent is 20.00

#### Scenario: Half-even rounding

- **WHEN** a contract with monthly payment 300.15 and one with 300.45 are each returned 1 day after their end
- **THEN** the rents are 10.00 (10.005) and 10.02 (10.015)

#### Scenario: Rent that rounds to zero

- **WHEN** a contract with monthly payment 0.01 is returned 1 day after its end
- **THEN** the late-return line exists with days late 1 and rent 0.00, and `final.lateReturn` has `charge` "0.00"

#### Scenario: Late return in the invoice detail

- **WHEN** the worked-example contract is returned on 2031-01-11 within its km allowance and without damages, and a
  user reads its final invoice
- **THEN** the amount is "105.56", the status `ISSUED`, and `final` has `lateReturn` with `contractEnd` 2031-01-01,
  `daysLate` 10, `monthlyPayment` "316.67" and `charge` "105.56"

#### Scenario: No late return in the detail

- **WHEN** a user reads the final invoice of an on-time or early return, or one issued before this change
- **THEN** `final` has no `lateReturn`

### Requirement: The monthly payment is checked

For `ContractReturned`, Billing SHALL use the contract only when it also has a monthly payment: a string with an
amount above 0 and up to 1,000,000.00 with at most 2 decimals. A missing or bad monthly payment SHALL skip the event
without retry, like a missing km per year, with the same ERROR line and without the value.

#### Scenario: Returned contract without its monthly payment

- **WHEN** the answer for a `ContractReturned` has no monthly payment
- **THEN** no final invoice exists for that contract and the event is skipped

#### Scenario: Bad monthly payment

- **WHEN** the answer for a `ContractReturned` has monthly payment "0.00", "-1.00", "316.675", "1000000.01",
  "1e400" or the number 316.67 instead of a string
- **THEN** no final invoice exists for that contract, the event is skipped, and the ERROR line has no amount

## MODIFIED Requirements

### Requirement: Final invoice on a return

When Billing receives `ContractReturned`, it SHALL read the contract and the return (by `returnId`) with its service
token and store one final invoice: kind `FINAL`, customer from the contract, the excess-mileage part (months, km per
year, allowance, driven, excess, rate, charge), the damage lines in order and any late-return line; amount = charge +
damages total + rent. A contract SHALL have at most one; if it has one, Billing SHALL re-publish the reply without any
read.

#### Scenario: Worked example becomes a final invoice

- **WHEN** `ContractReturned` for the worked example (charge 187.50, damages 350.00 and 420.55) is handled on
  2027-08-15
- **THEN** one `FINAL` invoice exists with amount 958.05, issue date 2027-08-15, due date 2027-08-29, status `ISSUED`,
  the excess part 8 months, 15000 km per year, 10000 allowance, 11250 driven, 1250 excess, rate 0.15, charge 187.50,
  and the two damage lines in order

#### Scenario: Damages only

- **WHEN** a return is below the allowance with one damage of 120.00
- **THEN** the final invoice has charge 0.00 and amount 120.00

#### Scenario: Late return with excess and damages

- **WHEN** the worked-example contract is returned on 2031-01-11 with an excess-mileage charge of 187.50 and one
  damage of 350.00
- **THEN** the final invoice amount is 643.06 (187.50 + 350.00 + 105.56)

#### Scenario: Second returned event

- **WHEN** a second `ContractReturned` with a new `eventId` arrives for a contract that has its final invoice
- **THEN** no further invoice is created, the existing one is unchanged, neither Fleet nor the contract service is
  read, and `FinalInvoiceIssued` with the existing invoice id is published again

### Requirement: Late fees on the final invoice

A final invoice SHALL become `OVERDUE` and earn late fees by the same rule as an installment (one-off 10.00, daily
0.05 %, cap 10 % of its amount, half-even), SHALL be paid like one, and its fees SHALL be waived like an
installment's, as defined in `fee-waiver`.

#### Scenario: Final invoice overdue

- **WHEN** the worked-example final invoice (958.05, due 2027-08-29) is unpaid and the job runs on 2027-08-30
- **THEN** it is `OVERDUE` with a one-off fee of 10.00 dated 2027-08-30, and its fees are capped at 95.80 (95.805
  rounded half-even)

#### Scenario: Small final invoice

- **WHEN** a final invoice of 4.95 becomes overdue
- **THEN** its fee cap is 0.50 (0.495 rounded half-even) and the one-off fee is cut to 0.50

#### Scenario: Cap includes the rent

- **WHEN** the final invoice of a return on 2031-01-11 with no excess and no damages (amount 105.56) becomes overdue
- **THEN** its fee cap is 10.56 (10.556 rounded half-even) and the one-off fee is 10.00
