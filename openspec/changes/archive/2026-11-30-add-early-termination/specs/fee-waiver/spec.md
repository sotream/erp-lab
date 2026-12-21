## MODIFIED Requirements

### Requirement: The waived amount is the unpaid part of the fees

The waived amount SHALL be the smaller of the late fees and the outstanding amount. Fees already paid SHALL stay
paid; nothing is refunded.

#### Scenario: Only the fees were open

- **WHEN** overdue installment 1 has received 316.67 and its late fees of 10.32 are open, and its fees are waived
- **THEN** the waived amount is 10.32, outstanding is 0.00 and the invoice is `PAID`

#### Scenario: Part of the fees already paid

- **WHEN** overdue installment 1 (316.67, late fees 10.32) has received 320.00, so 6.99 is outstanding, and its fees
  are waived
- **THEN** the waived amount is 6.99, paid stays 320.00, outstanding is 0.00 and the invoice is `PAID`

#### Scenario: Final invoice

- **WHEN** a final invoice of 958.05 (a return on the contract end, so without an early-termination part) is overdue
  with its one-off fee of 10.00 and its fees are waived
- **THEN** the waived amount is 10.00 and outstanding is 958.05

#### Scenario: Admin waives

- **WHEN** user `admin` waives the fees of an overdue invoice
- **THEN** the response is 200 and `waivedBy` is `admin`

#### Scenario: Reason is trimmed

- **WHEN** the reason is "  Goodwill  "
- **THEN** the stored reason is "Goodwill"
