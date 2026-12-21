# lease-calculator Specification

## Purpose
The stateless lease quote in the Contracts service: from list price, down payment, term, residual value and km limit it computes the monthly payment, totals, payment schedule and due dates at the configured annual rate, and stores nothing.

## Requirements

### Requirement: Quote a lease

The contract service SHALL answer `POST /api/quotes` with `listPrice`, `downPayment`, `termMonths` (12 to 60),
`residualPercent` (0 to 50, whole number) and `kmPerYear` (10000 to 50000 in steps of 5000) and an optional `startDate` with the residual value,
the monthly payment, payment and interest totals, the rate and the schedule. It SHALL store nothing. Amounts are strings with two decimals; the rate is a string such as
`"0.0590"`.

#### Scenario: Worked example

- **WHEN** a user quotes a 24000.00 car with 4800.00 down, 48 months, 30 % residual and 15000 km per year at the
  configured annual rate of 5.90 %
- **THEN** the residual value is 7200.00, the monthly payment 316.67, the total of payments 15200.24 and the total
  interest 3200.24

#### Scenario: Invalid input

- **WHEN** the term is 6, the residual is 60 % and the km per year is 12000
- **THEN** the response is 422 naming `termMonths`, `residualPercent` and `kmPerYear`

#### Scenario: Number rules

- **WHEN** the list price is -1.00, the down payment 10.005 and the residual 30.5
- **THEN** the response is 422 naming `listPrice`, `downPayment` and `residualPercent` (wrong types and formats are
  422 too, never 400)

### Requirement: Something must be financed

The down payment plus the residual value SHALL be less than the list price; otherwise the quote SHALL give 422
naming `downPayment`. The list price SHALL be above 0 with at most 10 integer digits, the down payment at least 0,
both with at most two decimals.

#### Scenario: Equal to the list price

- **WHEN** a 24000.00 car is quoted with 16800.00 down and 30 % residual (7200.00)
- **THEN** the response is 422 naming `downPayment`

#### Scenario: Whole price paid down

- **WHEN** the down payment equals the list price and the residual is 0 %
- **THEN** the response is 422 naming `downPayment`

### Requirement: Monthly payment

The monthly payment SHALL be the annuity that pays the financed amount (list price − down payment) down to the
residual value over the term at the monthly rate (annual rate ÷ 12), rounded half-up to cents. With an annual rate of
0 the payment SHALL be (financed amount − residual value) ÷ term, rounded half-up. The residual value is list price ×
residual percent ÷ 100, rounded half-up to cents.

#### Scenario: No residual

- **WHEN** the same car is quoted with 0 % residual
- **THEN** the monthly payment is 450.03, the last payment 450.18, the total of payments 21601.59 and the total
  interest 2401.59

#### Scenario: Zero rate

- **WHEN** the service runs with an annual rate of 0 and a 12000.00 car is quoted with 0.00 down, 12 months and 0 %
  residual
- **THEN** the monthly payment is 1000.00 and the total interest 0.00

### Requirement: Payment schedule

The schedule SHALL have one row per month with the number, due date, payment, interest, principal and the balance
after the payment. Interest is the previous balance × monthly rate, rounded half-up to cents; principal is the
payment − interest. The last row SHALL absorb rounding so that its balance equals the residual value exactly.

#### Scenario: First and last row

- **WHEN** the worked example is quoted with start date 2027-01-01
- **THEN** row 1 is due 2027-02-01 with interest 94.40, principal 222.27 and balance 18977.73, and row 48 is due
  2031-01-01 with payment 316.75 and balance 7200.00

### Requirement: Due dates

Row i SHALL be due on the start date plus i months, clamped to the end of a shorter month and never drifting. The
start date defaults to the first day of the next month and SHALL NOT be in the past.

#### Scenario: End of month

- **WHEN** a quote starts on 2027-01-31
- **THEN** row 1 is due 2027-02-28, row 2 on 2027-03-31 and row 13 on 2028-02-29

#### Scenario: Default start date

- **WHEN** today is 2026-12-15 and no start date is given
- **THEN** the start date is 2027-01-01 and row 1 is due 2027-02-01

#### Scenario: Start date in the past

- **WHEN** today is 2026-12-15 and the start date is 2026-12-01
- **THEN** the response is 422 naming `startDate`

#### Scenario: Balances only fall

- **WHEN** the worked example, a 12-month quote with 0 % residual, and a 60-month quote with 50 % residual are made
- **THEN** in each, every row's balance is lower than the one before, and the payments add up to the total of
  payments

### Requirement: The annual rate is configured

The service SHALL use one annual rate from its configuration, a decimal from 0 (inclusive) to 1 (exclusive) with at
most four decimals, and SHALL refuse to start with any other value.

#### Scenario: Invalid rate

- **WHEN** the service is started with an annual rate of -0.01, 1.0 or 0.05905
- **THEN** it does not start

### Requirement: Quote access

Quoting SHALL need `sales`, `credit-officer`, `accountant` or `admin`; others get 403 and missing or invalid tokens
401, before input is validated.

#### Scenario: Fleet manager cannot quote

- **WHEN** user `fleet` posts a quote
- **THEN** the response is 403
