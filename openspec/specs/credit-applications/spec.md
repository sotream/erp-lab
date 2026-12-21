# credit-applications Specification

## Purpose
The lease application in the Customers module: submitting it with the vehicle and financial figures, mock scoring, and the automatic or officer decision. It covers who may submit, review and find applications.

## Requirements

### Requirement: Submit a lease application

The service SHALL accept a lease application on `POST /api/applications` with `customerId`, `vehicleId`,
`termMonths`, `downPayment`, `monthlyIncome` (for a company: its monthly revenue) and `monthlyObligations`, and
answer 201 with the application already scored and decided, a snapshot of the vehicle (VIN, make, model, list
price), the submission time and a `version`. Amounts are EUR with two decimals.

#### Scenario: Submit for an in-stock vehicle

- **WHEN** a `sales` user submits an application for a customer and an in-stock vehicle
- **THEN** the response is 201 with the vehicle's VIN, make, model and list price, a `score`, a `status`,
  `reasons` and a `version`

### Requirement: Application input is validated in a fixed order

The service SHALL check a submission in this order and answer with the first failure: 401 and 403; then 422 for the
fields that need no other service (every field present, `termMonths` 12 to 60, `downPayment` ≥ 0, `monthlyIncome` > 0,
`monthlyObligations` ≥ 0, ids that are UUIDs, unknown fields such as `monthlyRevenue`), naming every invalid field;
then 422 naming `customerId` for an unknown customer; then the vehicle check; then 422 naming `downPayment` when it
exceeds the list price.

#### Scenario: Invalid fields

- **WHEN** the term is 6 months and the monthly income is 0
- **THEN** the response is 422 naming `termMonths` and `monthlyIncome`, and the fleet service is not called

#### Scenario: Invalid fields while Fleet is down

- **WHEN** the term is 6 months and the fleet service does not answer
- **THEN** the response is 422, not 503

#### Scenario: Unknown customer

- **WHEN** the application names a customer that does not exist
- **THEN** the response is 422 naming `customerId`

#### Scenario: Down payment above the list price

- **WHEN** the down payment is 30000.00 and the vehicle's list price is 24000.00
- **THEN** the response is 422 naming `downPayment`

#### Scenario: Unknown field

- **WHEN** a company's application sends `monthlyRevenue` instead of `monthlyIncome`
- **THEN** the response is 422 naming `monthlyRevenue` and `monthlyIncome`

### Requirement: The vehicle must be available

When an application passes the first checks the service SHALL look the vehicle up in the fleet service with the
caller's identity. An unknown vehicle SHALL give 422 naming `vehicleId`; a vehicle that is not in stock SHALL give
409; a fleet service that cannot be reached or fails SHALL give 503. Nothing is stored in those cases, and the
service SHALL NOT change the vehicle.

#### Scenario: Unknown vehicle

- **WHEN** the fleet service answers 404 for the vehicle
- **THEN** the response is 422 naming `vehicleId`

#### Scenario: Vehicle not in stock

- **WHEN** the vehicle is leased
- **THEN** the response is 409 and no application is stored

#### Scenario: Fleet unavailable

- **WHEN** the fleet service does not answer
- **THEN** the response is 503 with a problem+json body and no application is stored

#### Scenario: Vehicle untouched

- **WHEN** an application for an in-stock vehicle is approved
- **THEN** the vehicle is still in stock in the fleet service

### Requirement: Mock scoring

The service SHALL score every application with a fixed rule and no external call. The monthly payment estimate is
(list price − down payment) ÷ term, rounded half-up to cents. The burden is (monthly obligations + estimate) ÷
monthly income, rounded half-up to 4 decimals; limits compare this rounded burden. The score is 100 × (1 − burden),
rounded half-up, clamped to 0..100.

#### Scenario: Score of a person

- **WHEN** a person with income 4000.00 and obligations 300.00 applies for a 24000.00 car with 4800.00 down over
  48 months
- **THEN** the estimate is 400.00, the burden 0.1750 and the score 83

#### Scenario: Rounding of the estimate

- **WHEN** the same person puts 1000.00 down over 60 months
- **THEN** the estimate is 383.33 and the burden 0.1708

#### Scenario: Nothing financed

- **WHEN** the down payment equals the list price
- **THEN** the estimate is 0.00

#### Scenario: Score clamped at zero

- **WHEN** a person with income 1000.00 and obligations 900.00 applies for a 30000.00 car with 3000.00 down over
  36 months
- **THEN** the burden is 1.6500 and the score 0

### Requirement: Decision from the burden

A person with burden ≤ 0.3500 and a company with burden ≤ 0.1000 SHALL be `APPROVED`; a person with burden ≤ 0.5000
and a company with burden ≤ 0.2000 SHALL be `IN_REVIEW`; anything else SHALL be `REJECTED`. A down payment below
10 % of the list price SHALL turn `APPROVED` into `IN_REVIEW`. `reasons` SHALL name each rule that set the outcome;
each reason mentions "burden" or "down payment".

#### Scenario: Approved person

- **WHEN** the burden is 0.1750 and the down payment is 20 % of the list price
- **THEN** the status is `APPROVED` and a reason mentions the burden

#### Scenario: Limits are inclusive

- **WHEN** a person's burden is exactly 0.3500, or 0.5000
- **THEN** the status is `APPROVED`, or `IN_REVIEW`

#### Scenario: Low down payment goes to review

- **WHEN** the burden is 0.1708 and the down payment is 1000.00 on a 24000.00 car
- **THEN** the status is `IN_REVIEW` and a reason mentions the down payment

#### Scenario: Down payment of exactly 10 %

- **WHEN** the burden is within the approval limit and the down payment is exactly 10 % of the list price
- **THEN** the status is `APPROVED`

#### Scenario: Rejected person

- **WHEN** a person with income 2000.00 and obligations 800.00 applies for a 30000.00 car with 3000.00 down over
  36 months
- **THEN** the estimate is 750.00, the burden 0.7750 and the status `REJECTED`

#### Scenario: Company thresholds

- **WHEN** a company with monthly revenue 50000.00 and obligations 2000.00 applies for a 60000.00 car with 12000.00
  down over 48 months
- **THEN** the estimate is 1000.00, the burden 0.0600, the score 94 and the status `APPROVED`

#### Scenario: Company limits

- **WHEN** a company's burden is exactly 0.1000, or 0.2000, or 0.2001
- **THEN** the status is `APPROVED`, or `IN_REVIEW`, or `REJECTED`

### Requirement: A credit officer decides reviews

A `credit-officer` or `admin` SHALL decide an `IN_REVIEW` application on `POST /api/applications/{id}/decision`
with `decision` (`APPROVED` or `REJECTED`), `reason` (1 to 500 characters after trimming) and the application's
current `version`. The service SHALL store who decided (the user's username) and when. Checks run in the order 401,
403, 422 (decision, reason, version), 404, 409 (not in review, or stale version).

#### Scenario: Approve after review

- **WHEN** user `credit` approves an application in review with reason "Stable employment, confirmed by phone"
- **THEN** the status is `APPROVED`, and the decision shows the reason, `credit` and the time

#### Scenario: Already decided

- **WHEN** a credit officer decides an application that is `APPROVED` or `REJECTED`
- **THEN** the response is 409

#### Scenario: Stale version

- **WHEN** the decision carries a version older than the stored one
- **THEN** the response is 409 and nothing changes

#### Scenario: Parallel decisions

- **WHEN** two credit officers decide the same application with the same version at the same time
- **THEN** one gets 200 and the other 409

#### Scenario: Invalid decision

- **WHEN** the decision is `MAYBE`, the reason is empty or 501 characters long, or the version is missing
- **THEN** the response is 422 naming the invalid fields

#### Scenario: Unknown application

- **WHEN** a credit officer decides an application id that does not exist
- **THEN** the response is 404

#### Scenario: Forbidden before not found

- **WHEN** user `sales` decides an application id that does not exist
- **THEN** the response is 403

### Requirement: Find applications

The service SHALL return one application on `GET /api/applications/{id}` (404 when unknown) and a page on
`GET /api/applications`, newest first then by id, filtered optionally by `status` and `customerId`, with paging as
for customers. An unknown `status` value or an id that is not a UUID SHALL give 400; an unknown `customerId` gives
an empty page.

#### Scenario: Review queue

- **WHEN** a credit officer lists applications with `status=IN_REVIEW`
- **THEN** only applications in review are returned, newest first

#### Scenario: A customer's applications

- **WHEN** a user lists applications with `customerId` of one customer
- **THEN** only that customer's applications are returned

#### Scenario: Bad filter

- **WHEN** a user lists applications with `status=PARKED`
- **THEN** the response is 400 problem+json

### Requirement: Application access by role

Reading applications SHALL need `sales`, `credit-officer`, `accountant` or `admin`; submitting SHALL need `sales` or
`admin`; deciding SHALL need `credit-officer` or `admin`. Others get 403 and missing or invalid tokens 401, before
any other check.

#### Scenario: Sales cannot decide

- **WHEN** user `sales` posts a decision
- **THEN** the response is 403

#### Scenario: Credit officer cannot submit

- **WHEN** user `credit` submits an application
- **THEN** the response is 403

#### Scenario: Fleet manager cannot read

- **WHEN** user `fleet` lists applications
- **THEN** the response is 403
