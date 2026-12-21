## MODIFIED Requirements

### Requirement: The contract read is checked

Billing SHALL check a 200 answer before it stores anything: a known status (`DRAFT`, `SIGNING`, `SIGNED`,
`RETURNING`, `CLOSED` or `CANCELLED`), a customer id, a customer name of 1 to 250 characters, and 1 to 120 schedule
rows numbered 1 to n in due-date order, each with a due date and a payment above 0 as a plain decimal string
(digits, optionally a point and 1 or 2 decimals). A failed check SHALL skip the event like a malformed one, without
retry.

#### Scenario: 200 with an empty schedule

- **WHEN** the contract service answers 200 for a `SIGNED` contract with an empty schedule
- **THEN** no invoices exist for it, the event is not retried, and the next event is handled

#### Scenario: 200 with bad rows

- **WHEN** the answer has a row with payment 0.00, a row with payment "1E+2", a row with payment
  "100.000", a row without a due date, a missing
  status, or a customer name of 300 characters
- **THEN** no invoices exist for that contract and the event is skipped

#### Scenario: What a skip logs

- **WHEN** an event is skipped after a 404 or a failed check
- **THEN** the log line has the topic, partition, offset and contract id, and no `eventId`, no raw JSON, no customer id
  or name and no amount
