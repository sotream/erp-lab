## Purpose

The final invoice Billing issues when a leased vehicle comes back: months of use, km allowance, the excess-mileage
charge, damage lines, dates and status, voiding of unissued installments, and the reply that lets the contract close.

## ADDED Requirements

### Requirement: Months of use

Months of use SHALL be counted from the contract's start date to the return date. Whole months = the largest m such
that the start date plus m months (clamped to a shorter month's end, as in the schedule) is on or before the return
date. Every started month SHALL count in full: if days remain after the whole months, one month is added. The result
SHALL be at least 1 and has no upper limit.

#### Scenario: Partial month counts in full

- **WHEN** a contract starts 2027-01-01 and the vehicle is returned on 2027-08-15
- **THEN** whole months are 7 (2027-08-01 is on or before the return, 2027-09-01 is not) and months of use are 8

#### Scenario: Exactly on a month boundary

- **WHEN** a contract starts 2027-01-01 and the vehicle is returned on 2027-02-01
- **THEN** months of use are 1

#### Scenario: Return on the start date

- **WHEN** a contract starts 2027-01-01 and the vehicle is returned on 2027-01-01
- **THEN** months of use are 1

#### Scenario: Start on a month end

- **WHEN** a contract starts 2027-01-31 and the vehicle is returned on 2027-02-28, and in a second case on 2027-03-01
- **THEN** months of use are 1 in the first case (2027-01-31 plus 1 month is 2027-02-28) and 2 in the second

#### Scenario: Month end, second month

- **WHEN** a contract starts 2027-01-31 and the vehicle is returned on 2027-03-30, and in a second case on 2027-03-31
- **THEN** months of use are 2 in both cases (2027-01-31 plus 2 months is 2027-03-31)

#### Scenario: Legacy lease returned before its start

- **WHEN** a lease from before this change starts 2027-01-01 and its vehicle is returned on 2026-12-20
- **THEN** months of use are 1

#### Scenario: Return after the term end

- **WHEN** a 24-month contract starts 2027-01-01 and the vehicle is returned on 2029-03-10
- **THEN** months of use are 27

### Requirement: Km allowance and excess mileage

The km allowance SHALL be the contract's km per year × months of use / 12, rounded half-even to a whole km (with the
km limits a contract allows, 10000 to 50000 in steps of 5000, a half never occurs). Km driven SHALL be the return's
odometer minus its start km. Excess km SHALL be km driven minus the allowance, and 0 when that is negative; there is
no tolerance.

#### Scenario: Below the allowance

- **WHEN** a return shows fewer km driven than the allowance
- **THEN** excess km are 0, never negative

### Requirement: Excess-mileage charge

The excess-mileage charge SHALL be excess km × 0.15 EUR, exact decimal arithmetic with 2 decimals rounded half-even
(the product of whole km is exact). The rate SHALL be one constant for every contract.

#### Scenario: Worked example

- **WHEN** a contract with 15000 km per year starts 2027-01-01, and the vehicle is returned on 2027-08-15 with start km
  12 and odometer 11262
- **THEN** months of use are 8, the allowance is 10000 km, km driven 11250, excess km 1250 and the charge 187.50

#### Scenario: Allowance with a fraction

- **WHEN** a contract with 10000 km per year starts 2027-01-01 and the vehicle is returned on 2027-05-20 after 4200 km
- **THEN** months of use are 5, the allowance is 4167 km (4166.67 rounded), excess km 33 and the charge 4.95

#### Scenario: Exactly at the allowance

- **WHEN** a contract with 10000 km per year starts 2027-01-01 and the vehicle is returned on 2027-02-01 after 833 km
- **THEN** the allowance is 833 km (833.33 rounded), excess km 0 and the charge 0.00

#### Scenario: One km over

- **WHEN** the same return shows 834 km driven
- **THEN** excess km are 1 and the charge is 0.15

### Requirement: Final invoice on a return

When Billing receives `ContractReturned`, it SHALL read the contract and the return (by `returnId`) with its service
token and store one final invoice: kind `FINAL`, customer from the contract, the excess-mileage part (months, km per
year, allowance, driven, excess, rate, charge) and the return's damage lines in order; amount = charge + damages
total. A contract SHALL have at most one; if it has one, Billing SHALL re-publish the reply without any read.

#### Scenario: Worked example becomes a final invoice

- **WHEN** `ContractReturned` for the worked example (charge 187.50, damages 350.00 and 420.55) is handled on
  2027-08-15
- **THEN** one `FINAL` invoice exists with amount 958.05, issue date 2027-08-15, due date 2027-08-29, status `ISSUED`,
  the excess part 8 months, 15000 km per year, 10000 allowance, 11250 driven, 1250 excess, rate 0.15, charge 187.50,
  and the two damage lines in order

#### Scenario: Damages only

- **WHEN** a return is below the allowance with one damage of 120.00
- **THEN** the final invoice has charge 0.00 and amount 120.00

#### Scenario: Second returned event

- **WHEN** a second `ContractReturned` with a new `eventId` arrives for a contract that has its final invoice
- **THEN** no further invoice is created, the existing one is unchanged, neither Fleet nor the contract service is
  read, and `FinalInvoiceIssued` with the existing invoice id is published again

### Requirement: Final invoice dates and status

The final invoice's issue date and `issuedOn` SHALL be today in Europe/Berlin when Billing handles the event
(injected clock), and its due date the issue date + 14 days. A final invoice above 0.00 SHALL be `ISSUED`; one of
0.00 SHALL be `PAID` at once and take no payment.

#### Scenario: Nothing to charge

- **WHEN** a return is exactly at the allowance and has no damages
- **THEN** the final invoice has amount 0.00 and status `PAID`, and a payment for it gets 409

#### Scenario: Issued later than the return

- **WHEN** the return date is 2027-08-15 and Billing handles `ContractReturned` on 2027-08-17 (Berlin)
- **THEN** the issue date is 2027-08-17 and the due date 2027-08-31, and months of use still count to 2027-08-15

### Requirement: Installments after the return are voided

In the transaction that stores the final invoice, every `SCHEDULED` installment of the contract whose due date is
after the return date SHALL become `VOID`. Installments due on or before the return date, and every `ISSUED`,
`OVERDUE` or `PAID` installment, SHALL stay as they are and remain payable. An early return SHALL cost nothing else.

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

- **WHEN** the final invoice transaction commits while the job is between reading and issuing installment 8
- **THEN** installment 8 is `VOID` and was never issued

### Requirement: Late fees on the final invoice

A final invoice SHALL become `OVERDUE` and earn late fees by the same rule as an installment (one-off 10.00, daily
0.05 %, cap 10 % of its amount, half-even), and SHALL be paid like one. Fee waiving is not part of this change.

#### Scenario: Final invoice overdue

- **WHEN** the worked-example final invoice (958.05, due 2027-08-29) is unpaid and the job runs on 2027-08-30
- **THEN** it is `OVERDUE` with a one-off fee of 10.00 dated 2027-08-30, and its fees are capped at 95.80 (95.805
  rounded half-even)

#### Scenario: Small final invoice

- **WHEN** a final invoice of 4.95 becomes overdue
- **THEN** its fee cap is 0.50 (0.495 rounded half-even) and the one-off fee is cut to 0.50

### Requirement: The return read is checked

For `ContractReturned`, Billing SHALL use the contract only when it is `RETURNING` or `CLOSED` with the event's
`returnId`, a vehicle id, a start date and km per year, and the return only when its contract and vehicle match the contract and it satisfies Fleet's return
rules (return date, start km from 0, odometer from start km to 2,000,000, 0 to 10 valid damage lines). A failed check,
Fleet's 404 "Return not found" or the contract's 404 "Contract not found" SHALL skip the event without retry.

#### Scenario: Return not found

- **WHEN** Fleet answers 404 "Return not found" and a valid event follows
- **THEN** no final invoice exists for that contract, the event is not retried, and the next event is handled

#### Scenario: Return of another contract

- **WHEN** the return read names a different contract id or vehicle id than the contract
- **THEN** the event is skipped and no final invoice exists

#### Scenario: Returned contract without its terms

- **WHEN** the answer for a `ContractReturned` has no km per year or no start date
- **THEN** no final invoice exists for that contract and the event is skipped

#### Scenario: Contract not returning

- **WHEN** the contract read for `ContractReturned` reports `SIGNED`, or `RETURNING` with another `returnId`
- **THEN** the event is skipped and no final invoice exists

#### Scenario: What a skip logs

- **WHEN** a `ContractReturned` is skipped
- **THEN** one ERROR line names topic, partition, offset and contract id, and has no `eventId`, raw JSON, customer
  data, damage text or amount

### Requirement: Return read failures are retried

Any other failure of the contract or return read (no connection, timeout, 5xx, 401, 403, 429, other 4xx, another 404,
3xx) SHALL be retried until it succeeds, as for the schedule read; a 401 drops the cached token first. The read SHALL
use Billing's own service token.

#### Scenario: Fleet unavailable, then back

- **WHEN** Fleet answers 503 to the first two return reads and 200 to the third
- **THEN** the final invoice is created once, after the third read

#### Scenario: Service token on the return read

- **WHEN** Billing reads a return
- **THEN** Fleet receives a bearer token issued to the billing client that carries the role `billing-service`

### Requirement: Final invoice reply

Billing SHALL write `FinalInvoiceIssued` to its outbox in the transaction that stores the final invoice, and a relay
SHALL publish it at least once on `billing.billing-events`, keyed by the contract id, carrying only `eventId`,
`type`, `occurredAt`, `contractId` and `invoiceId`, matching `docs/events/FinalInvoiceIssued.json`. A rolled-back
transaction publishes nothing. Each `ContractReturned` SHALL be applied at most once by its `eventId`.

#### Scenario: Reply fields

- **WHEN** a final invoice is stored
- **THEN** one `FinalInvoiceIssued` with exactly the fields of its catalog example is published, with no amount

#### Scenario: Same event twice

- **WHEN** the same `ContractReturned` is delivered twice
- **THEN** one final invoice exists, the contract and the return were read once and one `FinalInvoiceIssued` is
  published

#### Scenario: Broker unavailable

- **WHEN** the relay cannot send the reply and later can
- **THEN** the reply is published afterwards and its row is marked sent

#### Scenario: Rollback leaves no reply

- **WHEN** the transaction that stores a final invoice rolls back
- **THEN** no final invoice, no voided installment and no outbox row remain
