## MODIFIED Requirements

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
