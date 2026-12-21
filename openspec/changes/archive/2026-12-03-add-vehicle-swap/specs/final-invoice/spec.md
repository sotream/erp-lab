## MODIFIED Requirements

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
