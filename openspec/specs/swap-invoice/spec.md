# swap-invoice Specification

## Purpose

The swap invoice Billing issues when a leased vehicle is replaced on the same contract: the excess-mileage and damage charges up to the swap date, its dates and status, and how it is stored and applied once without changing the installments.

## Requirements

### Requirement: Swap charges use the return formula up to the swap date

For a swap Billing SHALL apply the final invoice's months-of-use, allowance and excess rules with the swap date as
the end: km driven = prior km + odometer − start km; excess km = km driven − allowance − excess km already billed (the sum
of the excess km of all swap invoices stored for the contract), 0 when negative. The charge SHALL be excess km × 0.15 with 2 decimals
half-even, and the amount the charge plus the damages total.

#### Scenario: Worked example

- **WHEN** a swap of the worked-example contract (15000 km per year, start 2027-01-01) on 2027-05-10 has start km 12,
  odometer 7512, prior km 0 and one damage of 420.00, with no earlier swap invoice
- **THEN** months of use are 5, the allowance 6250, km driven 7500, excess km already billed 0, excess km 1250, the
  charge 187.50 and the amount 607.50

#### Scenario: Exactly at the allowance

- **WHEN** a swap of the same contract on 2027-05-10 shows 6250 km driven in the lease and no damages
- **THEN** excess km are 0, the amount is 0.00 and no swap invoice is stored

#### Scenario: One km over

- **WHEN** the same swap shows 6251 km driven and no damages
- **THEN** excess km are 1 and a swap invoice of 0.15 is stored

#### Scenario: Earlier swap already billed

- **WHEN** a second swap of the same contract on 2027-08-15 shows prior km 7500, start km 300 and odometer 4300, and
  the first swap invoice billed 1250 excess km
- **THEN** months of use are 8, the allowance 10000, km driven 11500, excess km already billed 1250, excess km 250
  and the charge 37.50

#### Scenario: Driving less after a billed swap

- **WHEN** the first swap billed 1250 excess km and a second swap on 2027-08-15 shows 10500 km driven in the lease
- **THEN** excess km are 0 and nothing is refunded

### Requirement: Swap invoice on a swap

On `ContractVehicleSwapped` Billing SHALL read the contract and the swap and, when the amount is above 0.00, store
one invoice of kind `SWAP` with the customer, the swap id and date, the excess-mileage part (excess km already billed
always as a number, 0 when none) and the damage lines in order. A swap SHALL get at most one invoice. A swap invoice SHALL NOT void or change any installment and is not a
final invoice.

#### Scenario: Worked example becomes a swap invoice

- **WHEN** `ContractVehicleSwapped` for the worked-example swap is handled on 2027-05-10
- **THEN** one `SWAP` invoice exists with amount 607.50, issue date 2027-05-10, due date 2027-05-24, status `ISSUED`,
  the excess part 5, 15000, 6250, 7500, 0, 1250, 0.15, 187.50 and the damage line "Dented door" 420.00, and every
  installment of the contract is unchanged

#### Scenario: Damages only

- **WHEN** a swap within the allowance has one damage of 120.00
- **THEN** the swap invoice has charge 0.00 and amount 120.00

#### Scenario: Contract already returning or closed

- **WHEN** `ContractVehicleSwapped` is handled after the contract became `RETURNING`, or `CLOSED`, and the swap is
  above the allowance
- **THEN** the swap invoice is stored as for a `SIGNED` contract

#### Scenario: Second event for the same swap

- **WHEN** a second `ContractVehicleSwapped` with a new `eventId` arrives for a swap that has its invoice
- **THEN** no further invoice is created and the existing one is unchanged

### Requirement: Swap invoice dates and status

A swap invoice's issue date and `issuedOn` SHALL be today in Europe/Berlin when Billing handles the event, its due
date the issue date + 14 days, and its status `ISSUED`. It SHALL become `OVERDUE`, earn late fees, take payments,
waivers and credit notes like any issued invoice.

#### Scenario: Late fees on a swap invoice

- **WHEN** the worked-example swap invoice is unpaid after its due date and the daily job runs
- **THEN** it is `OVERDUE` and earns late fees by the existing rules, capped at 10 % of 607.50

#### Scenario: Waiver and credit note keep the km

- **WHEN** late fees on a swap invoice with 1250 excess km are waived, and after payment a credit note is issued on
  it, and a later swap or return of the contract is billed
- **THEN** the swap invoice still has 1250 excess km and the later invoice counts 1250 as already billed

### Requirement: The swap read is checked

Billing SHALL use the contract only when it is `SIGNED`, `BUYING_OUT`, `RETURNING` or `CLOSED`, has its terms and lists the event's
`swapId`, and the swap only when it matches the event and meets Fleet's rules (km ranges, prior km 0 to 2,000,000,
valid damage lines). A failed check or a 404 "Swap not found" or "Contract not found" SHALL skip the event without
retry, with one ERROR line of ids only. Other read failures SHALL be retried, with Billing's service token.

#### Scenario: Swap not found

- **WHEN** Fleet answers 404 "Swap not found" and a valid event follows
- **THEN** no swap invoice exists, the event is not retried and the next event is handled

#### Scenario: Swap of another contract

- **WHEN** the swap read names another contract id, or the contract does not list the `swapId`
- **THEN** the event is skipped and no swap invoice exists

#### Scenario: Swap of a buying-out contract

- **WHEN** a swap recorded just before a buyout's sale reaches Billing while the contract is `BUYING_OUT`
- **THEN** the swap invoice is issued as for a `SIGNED` contract

#### Scenario: Fleet unavailable, then back

- **WHEN** Fleet answers 503 to the first two swap reads and 200 to the third
- **THEN** the swap invoice is created once, after the third read

#### Scenario: What a skip logs

- **WHEN** a `ContractVehicleSwapped` is skipped
- **THEN** one ERROR line names topic, partition, offset and contract id, and has no `eventId`, raw JSON, customer
  data, damage text or amount

### Requirement: Swap events are applied once

Each `ContractVehicleSwapped` SHALL be applied at most once by its `eventId`. Billing SHALL apply the swaps and the
return of one contract one after the other, also when they are handled at the same time, so each sees the excess km
billed before it. Billing SHALL publish no
event for a swap.

#### Scenario: Same event twice

- **WHEN** the same `ContractVehicleSwapped` is delivered twice
- **THEN** one swap invoice exists and the contract and the swap were read once

#### Scenario: Two swaps in a burst

- **WHEN** events for the first and the second swap of one contract arrive back to back
- **THEN** the second swap invoice shows the first one's excess km as already billed

#### Scenario: Swap and return handled at the same time

- **WHEN** the `ContractReturned` of a contract is handled while its earlier `ContractVehicleSwapped` is still being
  stored (held open in the test)
- **THEN** the return waits for the swap and its final invoice counts the swap invoice's excess km as already billed
