# final-invoice Specification

## Purpose

The final invoice Billing issues when a leased vehicle comes back: months of use, km allowance, the excess-mileage
charge, damage lines, dates and status, voiding of unissued installments, and the reply that lets the contract close.

## Requirements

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

The km allowance SHALL be the contract's km per year × months of use / 12, rounded half-even to a whole km. Km driven
SHALL be the km of the whole lease: the return's prior km plus its odometer minus its start km. Excess km SHALL be km
driven minus the allowance minus the excess km of all swap invoices stored for the contract, and 0 when negative;
there is no tolerance and nothing billed at a swap is refunded. Without swaps the numbers are unchanged.

#### Scenario: Below the allowance

- **WHEN** a return shows fewer km driven than the allowance
- **THEN** excess km are 0, never negative

#### Scenario: Return after a billed swap

- **WHEN** the worked-example contract (15000 km per year, start 2027-01-01) had a swap invoice with 1250 excess km,
  and the replacement is returned on 2027-08-15 with prior km 7500, start km 300 and odometer 4300
- **THEN** months of use are 8, the allowance is 10000 km, km driven 11500, excess km already billed 1250, excess km
  250 and the charge 37.50, and the final invoice shows `kmExcessBilled` 1250 (shown only when the contract has swap
  invoices)

#### Scenario: Swap without a swap invoice

- **WHEN** a contract had a swap whose amount was 0.00, and the replacement is returned with prior km 6000
- **THEN** the prior km count as driven, excess km already billed are 0 and the final invoice has no
  `kmExcessBilled`

#### Scenario: Less driven after a billed swap

- **WHEN** a swap billed 1250 excess km and the lease shows 10500 km driven at a return with an allowance of 10000
- **THEN** excess km are 0 and the charge 0.00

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

### Requirement: The return read is checked

For `ContractReturned`, Billing SHALL use the contract only when it is `RETURNING` or `CLOSED` with the event's
`returnId`, a vehicle id, a start date and km per year, and the return only when its contract and vehicle match and it
meets Fleet's rules (return date, km ranges, prior km 0 to 2,000,000 or absent as 0, valid damage lines). A failed
check, a 404 "Return not found" or "Contract not found" SHALL skip the event without retry.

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

#### Scenario: Damage amount not a plain decimal

- **WHEN** the return read has a damage line with amount "1E+3" or "+100.00"
- **THEN** the event is skipped and no final invoice exists

#### Scenario: Bad prior km

- **WHEN** the return read has `priorKm` -1, 2000001 or "abc"
- **THEN** the event is skipped and no final invoice exists

#### Scenario: Return without prior km

- **WHEN** the return read has no `priorKm`
- **THEN** the final invoice is computed with prior km 0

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

### Requirement: The monthly payment is checked

For `ContractReturned`, Billing SHALL use the contract only when it also has a monthly payment: a plain decimal
string (digits, optionally a point and 1 or 2 decimals; no sign, exponent or spaces) with an amount above 0 and up to
1,000,000.00. A missing or bad monthly payment SHALL skip the event without retry, like a missing km per year, with
the same ERROR line and without the value.

#### Scenario: Returned contract without its monthly payment

- **WHEN** the answer for a `ContractReturned` has no monthly payment
- **THEN** no final invoice exists for that contract and the event is skipped

#### Scenario: Bad monthly payment

- **WHEN** the answer for a `ContractReturned` has monthly payment "0.00", "-1.00", "316.675", "1000000.01",
  "1e400", "1E+3", "+316.67", "100.000" or the number 316.67 instead of a string
- **THEN** no final invoice exists for that contract, the event is skipped, and the ERROR line has no amount
