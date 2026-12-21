## MODIFIED Requirements

### Requirement: Saga states are measured

contract-service SHALL expose the number of contracts in `SIGNING`, in `BUYING_OUT` and in `RETURNING` as a gauge
tagged by status.
billing-service SHALL expose the number of invoices in `OVERDUE` as a gauge. Each value SHALL be the count at the time
of the scrape.

#### Scenario: Contracts by saga state

- **WHEN** contract-service holds two contracts in `SIGNING`, one in `RETURNING` and others in `SIGNED`
- **THEN** `/actuator/prometheus` shows `erp_saga_contracts` 2 for status `SIGNING` and 1 for status `RETURNING`

#### Scenario: Buyouts in flight

- **WHEN** contract-service holds one contract in `BUYING_OUT`
- **THEN** `erp_saga_contracts` shows 1 for status `BUYING_OUT`

#### Scenario: State changes between scrapes

- **WHEN** a `SIGNING` contract becomes `SIGNED` after a scrape
- **THEN** the next scrape shows the `SIGNING` value one lower

#### Scenario: Overdue invoices

- **WHEN** billing-service holds three `OVERDUE` invoices and one becomes `PAID`
- **THEN** `erp_invoices_overdue` shows 3 before the payment and 2 after it
