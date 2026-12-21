## ADDED Requirements

### Requirement: Event field values are text, numbers or booleans

A service SHALL put only text, number and boolean values into the fields of a message it writes to its outbox. Any
other value (a date, an id object, a list, a nested object) SHALL be refused when the message is written, before
anything is stored, with an error that names the field and the value's type but not the value.

#### Scenario: Plain values are written

- **WHEN** a message is written with a text, an integer, a long, a decimal and a boolean field
- **THEN** one outbox row is stored and its payload has the text as a JSON string, the numbers as JSON numbers and the
  boolean as a JSON boolean, after `eventId`, `type` and `occurredAt`

#### Scenario: Other values are refused

- **WHEN** a message is written with a field whose value is a UUID object, a date, a list or a map
- **THEN** the write fails, no outbox row is stored, and the error names the field and the type without the value

#### Scenario: Null value is refused

- **WHEN** a message is written with a field whose value is null
- **THEN** the write fails, no outbox row is stored, and the error names the field

#### Scenario: Today's events are unchanged

- **WHEN** Fleet, Contracts and Billing publish their existing events
- **THEN** every payload is the same as before this change
