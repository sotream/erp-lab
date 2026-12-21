# early-termination Specification

## Purpose

The early-termination part of a final invoice in Billing: when a return that voids future installments is billed as one, the remaining principal and the penalty charged, and how the invoice detail shows them.

## Requirements

### Requirement: A return that voids installments is an early termination

A final invoice SHALL have an early-termination part exactly when, in the transaction that stores it, Billing voids at
least one installment of the contract (`SCHEDULED` and due after the return date). No request in Contracts SHALL be
needed: the recorded return is the termination, and the vehicle-return saga runs as before.

#### Scenario: Worked example returned early

- **WHEN** the worked-example contract (48 installments, start 2027-01-01) is returned on 2027-08-15 and installments
  1 to 7 are issued or paid
- **THEN** installments 8 to 48 are `VOID` and the final invoice has an early-termination part with 41 installments
  voided

#### Scenario: Return on the contract end

- **WHEN** the worked-example contract is returned on 2031-01-01, the due date of installment 48
- **THEN** no installment is voided and the final invoice has no early-termination part

#### Scenario: Late return

- **WHEN** the worked-example contract is returned on 2031-01-11
- **THEN** the final invoice has a late-return line and no early-termination part

#### Scenario: Last installment already issued

- **WHEN** the worked-example contract is returned on 2030-12-20, after installment 48 (due 2031-01-01) was issued on
  2030-12-18
- **THEN** installment 48 stays `ISSUED` and payable, nothing is voided and the final invoice has no early-termination
  part

#### Scenario: Saga runs unchanged

- **WHEN** an early return's final invoice is stored
- **THEN** Billing publishes `FinalInvoiceIssued` with the same fields as for any return

### Requirement: Remaining principal

The remaining principal SHALL be the sum of the `principal` of the contract's schedule rows whose installments the
final invoice voids, read from the contract with Billing's service token. It SHALL be exact, with no rounding. The
interest of those rows and the residual value SHALL NOT be charged. Installments that are `ISSUED`, `OVERDUE` or
`PAID` SHALL stay payable in full and SHALL NOT be part of the remaining principal.

#### Scenario: Worked example

- **WHEN** the worked-example contract is returned on 2027-08-15 with installments 8 to 48 voided
- **THEN** the remaining principal is 10420.98 (the balance 17620.98 after installment 7 minus the residual 7200.00)

#### Scenario: Next installment already issued

- **WHEN** the worked-example contract is returned on 2027-08-20, after installment 8 was issued on 2027-08-18
- **THEN** installment 8 stays `ISSUED` with its 316.67, installments 9 to 48 are voided and the remaining principal is
  10190.95

#### Scenario: Only the last installment voided

- **WHEN** the worked-example contract is returned on 2030-12-10, before installment 48 is issued
- **THEN** only installment 48 is voided and the remaining principal is 279.97, its stored principal

#### Scenario: Everything voided

- **WHEN** the worked-example contract is returned on its start date 2027-01-01, before installment 1 is issued
- **THEN** all 48 installments are voided and the remaining principal is 12000.00 (19200.00 financed minus the
  residual 7200.00)

#### Scenario: Contract without interest

- **WHEN** a 12-month contract with rate 0, start 2027-01-01 and rows of payment 100.00, interest 0.00 and principal
  100.00 is returned on 2027-06-15 with installments 1 to 5 issued
- **THEN** installments 6 to 12 are voided and the remaining principal is 700.00

### Requirement: Early termination penalty

The penalty SHALL be the remaining principal × 0.03, rounded once half-even to cents. The rate SHALL be one constant
for every contract. The early-termination part SHALL add the remaining principal and the penalty to the final
invoice amount, exactly.

#### Scenario: Worked example penalty

- **WHEN** the remaining principal is 10420.98
- **THEN** the penalty is 312.63 (312.6294 rounded) and the early-termination part adds 10733.61

#### Scenario: Next installment issued

- **WHEN** the remaining principal is 10190.95
- **THEN** the penalty is 305.73 (305.7285 rounded) and the part adds 10496.68

#### Scenario: Largest payoff of the worked example

- **WHEN** the remaining principal is 12000.00
- **THEN** the penalty is 360.00 and the part adds 12360.00

#### Scenario: Small payoff

- **WHEN** the remaining principal is 279.97
- **THEN** the penalty is 8.40 (8.3991 rounded) and the part adds 288.37

#### Scenario: Half-even rounding

- **WHEN** the voided rows' principal sums to 1000.50 for one contract and to 1001.50 for another
- **THEN** the penalties are 30.02 (30.015) and 30.04 (30.045)

#### Scenario: Zero principal

- **WHEN** the voided rows' principal sums to 0.00
- **THEN** the early-termination part exists with remaining principal 0.00 and penalty 0.00

### Requirement: Early termination in the invoice detail

The invoice detail of a final invoice with an early-termination part SHALL show in `final` an `earlyTermination`
object with `installmentsVoided`, `remainingPrincipal`, `penaltyRate` and `penalty`, money as strings with two
decimals. A final invoice without the part, or one issued before this change, SHALL have no `earlyTermination`. The
invoice list SHALL NOT carry it.

#### Scenario: Worked example detail

- **WHEN** a user reads the worked-example final invoice (returned 2027-08-15, excess 187.50, damages 770.55)
- **THEN** the amount is "11691.66" and `final.earlyTermination` has `installmentsVoided` 41, `remainingPrincipal`
  "10420.98", `penaltyRate` "0.03" and `penalty` "312.63"

#### Scenario: Early termination only

- **WHEN** the worked-example contract is returned on 2030-12-10 within its km allowance and without damages
- **THEN** the final invoice is `ISSUED` with amount 288.37

#### Scenario: Final invoice from before the change

- **WHEN** a user reads a final invoice stored before this change
- **THEN** `final` has no `earlyTermination` and its amount is unchanged

### Requirement: The schedule principal is checked

For `ContractReturned`, Billing SHALL use the contract only when every schedule row has a `principal` that is a string
written as a plain decimal (digits, optionally a point and 1 or 2 decimals; no sign, no exponent) of at most
9,999,999,999.99 and not above that row's payment. Otherwise the event SHALL be skipped without retry, like a missing monthly payment, with the same
ERROR line and without the value. `ContractSigned` SHALL NOT check the principal.

#### Scenario: Row without principal

- **WHEN** the answer for a `ContractReturned` has a schedule row without `principal`
- **THEN** no final invoice exists for that contract, no installment is voided and the event is skipped

#### Scenario: Bad principal

- **WHEN** the answer for a `ContractReturned` has a row with principal "-0.01", "-0.00", "1.005", "10000000000.00",
  "1e3", "" or the number 1.00 instead of a string
- **THEN** no final invoice exists for that contract, the event is skipped, and the ERROR line has no amount

#### Scenario: Principal above the payment

- **WHEN** the answer for a `ContractReturned` has a row with payment "316.67" and principal "316.68"
- **THEN** no final invoice exists for that contract, the event is skipped, and the ERROR line has no amount

#### Scenario: Principal equal to the payment

- **WHEN** the answer for a `ContractReturned` has a row with payment "100.00" and principal "100.00", as on a contract
  without interest
- **THEN** the event is handled

#### Scenario: Plain whole number

- **WHEN** the answer for a `ContractReturned` has principal "5" on a voided row and "0.00" on another
- **THEN** the event is handled and those rows add 5.00 and 0.00 to the remaining principal

#### Scenario: Signed contract without principal

- **WHEN** the answer for a `ContractSigned` has rows without `principal`
- **THEN** the installments are created as before

### Requirement: Every voided installment has its schedule row

When Billing handles `ContractReturned` and an installment it would void has no row with the same number in the
contract's schedule, it SHALL skip the event like a failed check: no final invoice, no voided installment, no reply,
no retry, and one ERROR line with topic, partition, offset and contract id and no amount.

#### Scenario: Schedule shorter than the stored installments

- **WHEN** the worked-example contract has 48 stored installments and is returned on 2027-08-15, and the contract read
  at the return has only rows 1 to 47
- **THEN** no final invoice exists for that contract, installments 8 to 48 stay `SCHEDULED`, no `FinalInvoiceIssued`
  is published and the ERROR line has no amount

### Requirement: Early termination and concurrent changes

The voided installments and the remaining principal SHALL be decided in the transaction that stores the final
invoice, so the remaining principal always equals the principal of the installments that end up `VOID`. A second
`ContractReturned` for the same contract SHALL void nothing more and change no amount.

#### Scenario: Job issues first

- **WHEN** the vehicle was returned on 2027-08-15, the job run for 2027-08-18 commits the issue of installment 8, and
  then Billing handles `ContractReturned` on 2027-08-18 (Berlin)
- **THEN** installment 8 stays `ISSUED`, installments 9 to 48 are voided and the remaining principal is 10190.95

#### Scenario: Final invoice first

- **WHEN** the vehicle was returned on 2027-08-15, Billing handles `ContractReturned` on 2027-08-18 (Berlin), and the
  final invoice transaction commits while the job run for 2027-08-18 is between reading and issuing installment 8
- **THEN** installment 8 is `VOID` and was never issued, and the remaining principal is 10420.98

#### Scenario: Two returned events at once

- **WHEN** two `ContractReturned` with different `eventId`s for the same contract are handled in parallel
- **THEN** one final invoice exists with remaining principal 10420.98, 41 installments are `VOID`, and both events
  publish `FinalInvoiceIssued` with that invoice id

#### Scenario: Voided installment cannot be paid

- **WHEN** an accountant records a payment on a voided installment
- **THEN** the answer is 409 and the remaining principal is unchanged
