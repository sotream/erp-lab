## MODIFIED Requirements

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

### Requirement: The return read is checked

For `ContractReturned`, Billing SHALL use the contract only when it is `RETURNING` or `CLOSED` with the event's
`returnId`, a vehicle id, a start date and km per year, and the return only when its contract and vehicle match the
contract and it meets Fleet's rules (return date, start km from 0, odometer from start km to 2,000,000, 0 to 10 valid
damage lines with plain decimal amounts). A failed check, a 404 "Return not found" or "Contract not found" SHALL
skip the event without retry.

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

#### Scenario: What a skip logs

- **WHEN** a `ContractReturned` is skipped
- **THEN** one ERROR line names topic, partition, offset and contract id, and has no `eventId`, raw JSON, customer
  data, damage text or amount
