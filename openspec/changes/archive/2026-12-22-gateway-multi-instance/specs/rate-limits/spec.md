## ADDED Requirements

### Requirement: Instances share one allowance

The rate limits SHALL count per user or address across all gateway instances, not per instance.

#### Scenario: Two instances

- **WHEN** a limit of 2 is used once on each of two instances and then tried again
- **THEN** the third request is answered 429
