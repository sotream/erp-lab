## MODIFIED Requirements

### Requirement: Final invoice on a return

When Billing receives `ContractReturned`, it SHALL read the contract and the return (by `returnId`) and store one
final invoice: kind `FINAL`, customer from the contract, the excess-mileage part (months, km per year, allowance,
driven, excess, rate, charge), the damage lines in order, any late-return line and any early-termination part;
amount = charge + damages total + rent + early part. A contract SHALL have at most one; if it has one, Billing SHALL
resend the reply without any read.

#### Scenario: Worked example becomes a final invoice

- **WHEN** `ContractReturned` for the worked example (charge 187.50, damages 350.00 and 420.55) is handled on
  2027-08-15
- **THEN** one `FINAL` invoice exists with amount 11691.66 (187.50 + 770.55 + 10420.98 + 312.63), issue date
  2027-08-15, due date 2027-08-29, status `ISSUED`,
  the excess part 8 months, 15000 km per year, 10000 allowance, 11250 driven, 1250 excess, rate 0.15, charge 187.50,
  the two damage lines in order, and an early-termination part of 41 installments, 10420.98 and 312.63

#### Scenario: Damages only

- **WHEN** a return on the contract end is below the allowance with one damage of 120.00
- **THEN** the final invoice has charge 0.00 and amount 120.00

#### Scenario: Late return with excess and damages

- **WHEN** the worked-example contract is returned on 2031-01-11 with an excess-mileage charge of 187.50 and one
  damage of 350.00
- **THEN** the final invoice amount is 643.06 (187.50 + 350.00 + 105.56)

#### Scenario: Second returned event

- **WHEN** a second `ContractReturned` with a new `eventId` arrives for a contract that has its final invoice
- **THEN** no further invoice is created, the existing one is unchanged, neither Fleet nor the contract service is
  read, and `FinalInvoiceIssued` with the existing invoice id is published again

### Requirement: Final invoice dates and status

The final invoice's issue date and `issuedOn` SHALL be today in Europe/Berlin when Billing handles the event
(injected clock), and its due date the issue date + 14 days. A final invoice above 0.00 SHALL be `ISSUED`; one of
0.00 SHALL be `PAID` at once and take no payment.

#### Scenario: Nothing to charge

- **WHEN** a return on the contract end is exactly at the allowance and has no damages
- **THEN** the final invoice has amount 0.00 and status `PAID`, and a payment for it gets 409

#### Scenario: Issued later than the return

- **WHEN** the return date is 2027-08-15 and Billing handles `ContractReturned` on 2027-08-17 (Berlin)
- **THEN** the issue date is 2027-08-17 and the due date 2027-08-31, and months of use still count to 2027-08-15

### Requirement: Installments after the return are voided

In the transaction that stores the final invoice, every `SCHEDULED` installment of the contract whose due date is
after the return date SHALL become `VOID`. Installments due on or before the return date, and every `ISSUED`,
`OVERDUE` or `PAID` installment, SHALL stay as they are and remain payable. The voided installments SHALL be paid
off by the early-termination part defined in `early-termination`.

#### Scenario: Worked example voids the rest

- **WHEN** the worked-example contract (48 installments, start 2027-01-01) is returned on 2027-08-15 and installments
  1 to 7 are issued or paid
- **THEN** installments 1 to 7 are unchanged, installment 8 (due 2027-09-01, still `SCHEDULED`) and 9 to 48 are `VOID`,
  41 in all

#### Scenario: Next installment already issued

- **WHEN** the same contract is returned on 2027-08-20, after installment 8 was issued on 2027-08-18
- **THEN** installment 8 stays `ISSUED` and payable, and installments 9 to 48 are `VOID`

#### Scenario: Due on the return date

- **WHEN** a `SCHEDULED` installment is due on the return date itself
- **THEN** it stays `SCHEDULED`

#### Scenario: Void races the job

- **WHEN** the vehicle was returned on 2027-08-15, Billing handles `ContractReturned` on 2027-08-18 (Berlin), and the
  final invoice transaction commits while the job run for 2027-08-18 is between reading and issuing installment 8
- **THEN** installment 8 is `VOID` and was never issued

### Requirement: Late fees on the final invoice

A final invoice SHALL become `OVERDUE` and earn late fees by the same rule as an installment (one-off 10.00, daily
0.05 %, cap 10 % of its amount, half-even), SHALL be paid like one, and its fees SHALL be waived like an
installment's, as defined in `fee-waiver`.

#### Scenario: Final invoice overdue

- **WHEN** the worked-example final invoice (11691.66, due 2027-08-29) is unpaid and the job runs on 2027-08-30
- **THEN** it is `OVERDUE` with a one-off fee of 10.00 dated 2027-08-30, and its fees are capped at 1169.17
  (1169.166 rounded half-even)

#### Scenario: Small final invoice

- **WHEN** a final invoice of 4.95 becomes overdue
- **THEN** its fee cap is 0.50 (0.495 rounded half-even) and the one-off fee is cut to 0.50

#### Scenario: Cap includes the rent

- **WHEN** the final invoice of a return on 2031-01-11 with no excess and no damages (amount 105.56) becomes overdue
- **THEN** its fee cap is 10.56 (10.556 rounded half-even) and the one-off fee is 10.00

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
- **THEN** the final invoice has no late-return line and its amount is 11691.66, with the early-termination part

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
