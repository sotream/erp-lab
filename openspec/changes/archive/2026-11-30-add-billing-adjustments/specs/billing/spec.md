## MODIFIED Requirements

### Requirement: Unpaid invoices become overdue

The job SHALL mark an `ISSUED` invoice with an outstanding amount `OVERDUE` when the business date is after its due
date, and charge late fees as defined in `late-fees`. An invoice paid in full on or before its due date never becomes
overdue. Outstanding = amount + late fees - waived fees - paid, where waived fees are 0.00 until a waiver as defined
in `fee-waiver`.

#### Scenario: Overdue the day after the due date

- **WHEN** installment 1 (due 2027-02-01, nothing paid) is `ISSUED` and the job runs with the business date 2027-02-01,
  then with 2027-02-02
- **THEN** it is still `ISSUED` after the first run and `OVERDUE` after the second

#### Scenario: Month end

- **WHEN** an unpaid invoice is due 2027-02-28 and the job runs with the business date 2027-03-01
- **THEN** it is `OVERDUE`

#### Scenario: Paid on the due date

- **WHEN** installment 1 is paid in full with `paidOn` 2027-02-01 and the job runs with the business date 2027-02-02
- **THEN** it is `PAID` and has no late fees

#### Scenario: Partly paid by the due date

- **WHEN** 100.00 of installment 1 was paid by 2027-02-01 and the job runs with the business date 2027-02-02
- **THEN** it is `OVERDUE`

#### Scenario: Issued and overdue in one run

- **WHEN** a late `ContractSigned` stores installment 1 (issue date 2027-01-18, due 2027-02-01) on 2027-02-05 and the
  job runs with the business date 2027-02-05
- **THEN** the one run makes it `ISSUED` with `issuedOn` 2027-02-05, then `OVERDUE`, with the `ONE_OFF` line dated
  2027-02-02 and `DAILY` lines for 2027-02-02 to 2027-02-04, late fees 10.48

#### Scenario: Outstanding after a waiver

- **WHEN** an overdue invoice of 316.67 with late fees 10.32 and 100.00 paid has its fees waived
- **THEN** its outstanding amount is 216.67 (316.67 + 10.32 - 10.32 - 100.00)
