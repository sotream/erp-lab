# late-fees Specification

## Purpose

Defines the late fee on an overdue invoice: when it starts, how much accrues each day, when it stops, its cap and its
rounding, so every amount can be checked by hand.

## Requirements

### Requirement: One-off fee when an invoice becomes overdue

When an invoice becomes `OVERDUE`, the job SHALL add one fee line of kind `ONE_OFF`, amount 10.00, dated the first
overdue day (due date plus one day), whatever day the job actually runs. An invoice gets at most one `ONE_OFF` line.

#### Scenario: First overdue day

- **WHEN** installment 1 (316.67, due 2027-02-01, nothing paid) is marked overdue by the run on 2027-02-02
- **THEN** it has a `ONE_OFF` line of 10.00 dated 2027-02-02 and no `DAILY` line yet

#### Scenario: Marked late after missed runs

- **WHEN** the first run after the due date 2027-02-01 happens on 2027-02-05
- **THEN** the `ONE_OFF` line is still dated 2027-02-02 and there is only one

### Requirement: Daily fee for each completed overdue day

For each overdue day d that has ended (from the due date plus one day up to the day before the business date), the job
SHALL add one `DAILY` line dated d of 0.05 % of the amount unpaid at the start of d (amount minus payments dated
before d, never below 0.00). So the run on the morning of d + 1 charges d. Fees earn no fees. Missed days are caught up.

#### Scenario: First two overdue days

- **WHEN** installment 1 (316.67, nothing paid) has had runs on 2027-02-02, 2027-02-03 and 2027-02-04
- **THEN** it has `DAILY` lines of 0.16 dated 2027-02-02 and 2027-02-03, and late fees are 10.32

#### Scenario: Catch up missed days

- **WHEN** the first run after the due date 2027-02-01 happens on 2027-02-05
- **THEN** there are three `DAILY` lines of 0.16 dated 2027-02-02 to 2027-02-04, and late fees are 10.48

#### Scenario: Partial payment lowers the daily fee from the next day

- **WHEN** 200.00 is paid with `paidOn` 2027-02-03 on overdue installment 1 (316.67) and the job runs on 2027-02-04 and
  2027-02-05
- **THEN** the line dated 2027-02-03 is 0.16 and the line dated 2027-02-04 is 0.06 (0.05 % of 116.67)

#### Scenario: Payment dated yesterday, recorded today after the run

- **WHEN** the run on 2027-02-04 has charged the line dated 2027-02-03, and later that day 316.67 is recorded on
  installment 1 with `paidOn` 2027-02-03
- **THEN** the line dated 2027-02-03 (0.16) is correct and stays, the run on 2027-02-05 adds no `DAILY` line, and late
  fees are 10.32

#### Scenario: Leap day counts

- **WHEN** an unpaid invoice due 2028-02-28 is handled by the runs on 2028-03-01 and 2028-03-02
- **THEN** it has `DAILY` lines dated 2028-02-29 and 2028-03-01

### Requirement: Late fees are capped

The sum of all fee lines of an invoice, the `ONE_OFF` line included, SHALL NOT exceed 10 % of the invoice amount,
rounded to cents half-even. The line that would pass the cap SHALL be cut to the remainder, and no line is added once
the cap is reached.

#### Scenario: Cap reached

- **WHEN** installment 1 (316.67, cap 31.67) stays unpaid and the job runs every day up to 2027-06-19
- **THEN** late fees are 31.60 after the run on 2027-06-17 (last line dated 2027-06-16), the run on 2027-06-18 adds a
  line of 0.07 dated 2027-06-17, late fees are 31.67, and the run on 2027-06-19 adds no line

#### Scenario: Cap below the one-off fee

- **WHEN** an invoice of 50.00 (cap 5.00) becomes overdue
- **THEN** its `ONE_OFF` line is 5.00 and no `DAILY` line is ever added

#### Scenario: Cap rounding

- **WHEN** an invoice of 316.65 becomes overdue
- **THEN** its cap is 31.66

### Requirement: Fee amounts are rounded half-even

Every fee line SHALL be computed exactly in decimal and rounded to cents with half-even rounding. A line that comes
out as 0.00, the `ONE_OFF` line included, SHALL NOT be stored. Amounts are EUR without a currency field.

#### Scenario: Half-even on the daily fee

- **WHEN** the unpaid amount at the start of an overdue day is 30.00, 50.00, 70.00 or 116.67
- **THEN** the `DAILY` line is 0.02, 0.02, 0.04 or 0.06

#### Scenario: Daily fee that rounds to zero

- **WHEN** the unpaid amount at the start of an overdue day is 10.00
- **THEN** no `DAILY` line is stored for that day

#### Scenario: Cap of zero

- **WHEN** an invoice of 0.04 (cap 0.00) becomes overdue and the job runs on the following days
- **THEN** it is `OVERDUE` and has no fee line at all

### Requirement: Fees stop when the amount is paid

No `DAILY` line SHALL be added for a day that starts with the invoice amount fully paid, and no line of any kind for a
`PAID` or `VOID` invoice or for an invoice whose fees were waived, from the waiver on and for every day before it
that was not charged yet. Stored fee lines SHALL NOT change, also when a payment is recorded later with an earlier
`paidOn` or the fees are waived. Unpaid fees keep the invoice `OVERDUE` until they are paid or waived.

#### Scenario: Amount paid, fees still open

- **WHEN** overdue installment 1 (316.67) receives 316.67 with `paidOn` 2027-02-03 and the job runs daily until
  2027-02-10
- **THEN** the last `DAILY` line is dated 2027-02-03, late fees stay 10.32, and the invoice is `OVERDUE` with outstanding
  10.32

#### Scenario: Paid invoice

- **WHEN** an invoice becomes `PAID` and the job runs on the following days
- **THEN** no fee line is added

#### Scenario: Backdated payment

- **WHEN** after the runs up to 2027-02-04 a payment of 316.67 is recorded with `paidOn` 2027-02-01 on installment 1
- **THEN** the stored lines (10.00, 0.16 dated 2027-02-02 and 0.16 dated 2027-02-03) stay, no later `DAILY` line is
  added, and the invoice stays `OVERDUE` with outstanding 10.32

#### Scenario: No fees after a waiver

- **WHEN** installment 1 (316.67, nothing paid) has its fees of 10.32 waived on 2027-02-04 after the run, and the job
  runs every day until 2027-02-10
- **THEN** no fee line is added, late fees stay 10.32, the invoice stays `OVERDUE` with outstanding 316.67

#### Scenario: Missed days are not caught up after a waiver

- **WHEN** the job did not run between 2027-02-03 and 2027-02-07, the fees of installment 1 are waived on 2027-02-06,
  and the job runs on 2027-02-08
- **THEN** no line is added for 2027-02-03 to 2027-02-07
