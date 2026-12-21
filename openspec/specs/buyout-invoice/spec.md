# buyout-invoice Specification

## Purpose

The closing invoice Billing issues when a contract is bought out: its price (residual value, the principal of the voided future installments and rent after the contract end), how it is stored, read and replied to, and how it coexists with the final invoice of a return.

## Requirements

### Requirement: Buyout invoice on a buyout

On `ContractBoughtOut` Billing SHALL read the contract with its service token and, in one transaction, store one
invoice of kind `BUYOUT` for the contract, void the installments the buyout ends, and publish `FinalInvoiceIssued`
with the contract id and the invoice id, keyed by the contract id. A contract SHALL have at most one closing invoice
(`FINAL` or `BUYOUT`). The buyout invoice SHALL have no installment numbers, no return, no km and no damage lines.

#### Scenario: Worked example in the window

- **WHEN** the worked-example contract (start 2027-01-01, 48 installments, residual 7200.00) is bought out on
  2030-12-10, installments 1 to 47 are issued or paid and installment 48 (due 2031-01-01) is `SCHEDULED`
- **THEN** installment 48 is `VOID`, one `BUYOUT` invoice exists with amount 7479.97 (residual 7200.00 plus the
  principal 279.97 of installment 48), and one `FinalInvoiceIssued` with its id is published

#### Scenario: Unpaid due installment stays payable

- **WHEN** the worked-example contract is bought out on 2030-12-10 while installment 47 (due 2030-12-01, 316.67) is
  `OVERDUE` with a one-off late fee
- **THEN** installment 47 stays `OVERDUE` with its fee and is not part of the buyout invoice, the buyout invoice is
  7479.97, and the customer owes both

#### Scenario: Last installment already issued

- **WHEN** the worked-example contract is bought out on 2030-12-20, after installment 48 was issued on 2030-12-18
- **THEN** installment 48 stays `ISSUED` and payable with its 316.75, nothing is voided and the buyout invoice is
  7200.00

#### Scenario: On the contract end

- **WHEN** the worked-example contract is bought out on 2031-01-01
- **THEN** nothing is voided, no rent is charged and the buyout invoice is 7200.00

#### Scenario: Window start while installment 47 is still scheduled

- **WHEN** the worked-example contract is bought out on 2030-12-01 while the job has been down and installment 47
  (due 2030-12-01) is still `SCHEDULED`
- **THEN** installment 47 is not voided (it is not due after the buyout date), stays `SCHEDULED`, is issued by the
  job later and stays payable; installment 48 is voided and the buyout invoice is 7479.97

#### Scenario: Buyout on the last row's due date

- **WHEN** the worked-example contract is bought out on 2031-01-01 while installment 48 (due that day) is still
  `SCHEDULED`
- **THEN** installment 48 is not voided and stays payable, no rent is charged (0 days late) and the buyout invoice is
  7200.00

#### Scenario: Contract already has its closing invoice

- **WHEN** a `ContractBoughtOut` with a new `eventId` arrives for a contract that already has its `BUYOUT` invoice
- **THEN** no second invoice is stored, nothing is read, and `FinalInvoiceIssued` with the existing invoice id is
  published again

### Requirement: Buyout price

The amount SHALL be the contract's stored residual value plus the stored principal of the installments this invoice
voids (`SCHEDULED`, due after the buyout date; interest forgiven, no penalty) plus, for a buyout after the contract
end (due date of the last row), rent of the contract's `monthlyPayment` (not the last row's payment) `× daysLate / 30`,
rounded once half-even. Installments not voided stay payable and are not in the amount. No km or damage is charged.

#### Scenario: Interest of the voided row is forgiven

- **WHEN** the worked-example contract is bought out on 2030-12-01
- **THEN** the remaining principal is 279.97 (installment 48's payment 316.75 minus its interest 36.78), the stored
  `installmentsVoided` is 1, there is no penalty, and the amount is 7479.97

#### Scenario: Buyout after the contract end

- **WHEN** the worked-example contract is bought out on 2031-01-11 (monthly payment 316.67)
- **THEN** nothing is voided, `daysLate` is 10, the rent is 105.56 (105.5567 rounded) and the amount is 7305.56

#### Scenario: Zero residual

- **WHEN** a contract with residual 0.00 is bought out after its last installment was issued and before its end
- **THEN** the buyout invoice is 0.00 and `PAID` at once and takes no payment (409)

#### Scenario: Rounding half-even

- **WHEN** a contract with monthly payment 300.15 is bought out 1 day after its end and nothing is voided
- **THEN** the rent is 10.00 (10.005 rounded half-even)

### Requirement: Buyout invoice dates and status

The issue date and `issuedOn` SHALL be today (Berlin) at handling, due 14 days later; above 0.00 it is `ISSUED`. The buyout date decides the due dates compared and
the days of rent; the installments' status at handling decides what is voided (intended, as for an early
termination): one issued meanwhile stays payable in full. Payments, the job, late fees (cap 10 %), waivers, credit notes and the credit balance
SHALL treat it like any invoice.

#### Scenario: Handled later than the buyout

- **WHEN** a buyout dated 2030-12-10 is handled by Billing on 2030-12-12
- **THEN** the invoice is issued 2030-12-12, due 2030-12-26, and installment 48 is voided

#### Scenario: Last installment issued before Billing handles the buyout

- **WHEN** a buyout dated 2030-12-10 (before installment 48's issue date 2030-12-18) is handled on 2030-12-19, after
  the job issued installment 48
- **THEN** installment 48 stays `ISSUED` and payable with 316.75, nothing is voided and the buyout invoice is 7200.00:
  the customer pays 36.78 (installment 48's interest) more than with a handling on 2030-12-10

#### Scenario: Late fees on a buyout invoice

- **WHEN** the 7479.97 buyout invoice stays unpaid long enough
- **THEN** its late fees stop at 748.00 (10 % of 7479.97, rounded)

#### Scenario: Job races the voiding

- **WHEN** a buyout dated 2030-12-10 is handled on 2030-12-18, the same day the job issues installment 48
- **THEN** either installment 48 is issued and the amount is 7200.00, or it is voided and the amount is 7479.97; never
  both voided and charged, and never issued and voided

### Requirement: The buyout read is checked

Billing SHALL use the contract only when it is `BUYING_OUT`, or `CLOSED` with a `buyout` block, its `buyout.date`
is on or after the window start (due date of row n−1), its residual value is a plain decimal from 0.00 to the contract's
`vehicle.listPrice` (the price the lease was calculated on), and it has a monthly payment and a principal on every row. A failed check or a 404 SHALL skip the event
without retry, with one ERROR line of ids only. Other read failures SHALL be retried.

#### Scenario: Contract not buying out

- **WHEN** the contract read answers a `SIGNED` contract, or one without `buyout`
- **THEN** no buyout invoice exists, the event is not retried and the next event is handled

#### Scenario: Bad residual or date

- **WHEN** the read answers a residual "-1.00", "1E+3", a residual above the list price, or a buyout date before the
  window start
- **THEN** the event is skipped and no invoice exists

#### Scenario: Contract service unavailable, then back

- **WHEN** contract-service answers 503 to the first two reads and 200 to the third
- **THEN** the buyout invoice is created once, after the third read

#### Scenario: What a skip logs

- **WHEN** a `ContractBoughtOut` is skipped
- **THEN** one ERROR line names topic, partition, offset and contract id, and has no `eventId`, raw JSON, customer data
  or amount; the contract stays `BUYING_OUT` and the car `SOLD` (a stuck buyout, no automatic fix)

### Requirement: A return never closes a bought-out contract

Billing SHALL NOT reply to a `ContractReturned` for a contract that has a `BUYOUT` invoice: it writes the dedupe row,
logs one ERROR line with ids only and publishes nothing. A closing invoice whose insert loses SHALL be looked up among
`FINAL` and `BUYOUT`; a reply SHALL name only an invoice of the handler's own kind, otherwise the event is skipped the
same way.

#### Scenario: Return after a buyout invoice

- **WHEN** a `ContractReturned` arrives for a contract that has a `BUYOUT` invoice
- **THEN** no `FINAL` invoice is stored, no `FinalInvoiceIssued` is published and one ERROR line names the contract id

#### Scenario: Lost insert against the other kind

- **WHEN** a buyout invoice insert loses to an existing `FINAL` invoice of the contract
- **THEN** nothing is voided or published and one ERROR line names the contract id

### Requirement: Buyout events are applied once

Each `ContractBoughtOut` SHALL be applied at most once by its `eventId`. Malformed events (bad JSON, a missing or
non-UUID `eventId` or `contractId`) SHALL be skipped without logging their payload.

#### Scenario: Same event twice

- **WHEN** the same `ContractBoughtOut` is delivered twice
- **THEN** one buyout invoice exists and one `FinalInvoiceIssued` is published

#### Scenario: Two events for one contract in parallel

- **WHEN** two `ContractBoughtOut` with different `eventId`s for one contract are handled at the same time
- **THEN** one buyout invoice exists, the voided installments are voided once, and both publish `FinalInvoiceIssued`
  with that invoice's id

#### Scenario: Malformed event

- **WHEN** a `ContractBoughtOut` with a non-UUID `contractId` arrives, followed by a valid one
- **THEN** the first is skipped without its payload in the log and the second is handled
