## MODIFIED Requirements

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

