## ADDED Requirements

### Requirement: Prepare a draft contract

The service SHALL create a `DRAFT` contract on `POST /api/contracts` from `applicationId`, `residualPercent`,
`kmPerYear` and an optional `startDate`, taking term, down payment, customer and vehicle from the application (read
from the customer service with the caller's identity). The contract stores the terms, rate, customer name, vehicle
snapshot, quote results and schedule; the answer is 201 with `Location` and `version`.

#### Scenario: Terms come from the application

- **WHEN** the prepare request also sends `termMonths`
- **THEN** the response is 422 naming `termMonths`

#### Scenario: Draft from an approved application

- **WHEN** a `sales` user prepares a contract for an approved application with 30 % residual and 15000 km per year
- **THEN** the response is 201 with status `DRAFT`, the application's term and down payment, the vehicle snapshot,
  the monthly payment and a schedule with one row per month

### Requirement: Only approved applications become contracts

The service SHALL answer 422 naming `applicationId` when the application does not exist, 409 when it is not
`APPROVED` or already has a contract that is not `CANCELLED`, 422 naming `residualPercent` when the application's
down payment plus the residual value would not leave anything financed, and 503 when the customer service cannot be
reached, fails or cannot find the application's customer. Nothing is stored in those cases.

#### Scenario: Application in review

- **WHEN** the application is `IN_REVIEW`
- **THEN** the response is 409 and no contract exists

#### Scenario: Second contract for one application

- **WHEN** a draft already exists for the application
- **THEN** a second prepare gives 409

#### Scenario: After a cancelled draft

- **WHEN** the only contract for the application is `CANCELLED`
- **THEN** a new draft can be prepared

#### Scenario: Parallel prepares

- **WHEN** two prepares for the same approved application arrive at the same time
- **THEN** one gets 201 and the other 409

#### Scenario: Nothing financed

- **WHEN** the application's down payment is 20000.00 on a 24000.00 car and the residual is 20 %
- **THEN** the response is 422 naming `residualPercent`

#### Scenario: No token

- **WHEN** a prepare has no token
- **THEN** the response is 401

#### Scenario: Customer service down

- **WHEN** the customer service does not answer
- **THEN** the response is 503 problem+json and nothing is stored

#### Scenario: Invalid fields first

- **WHEN** the residual is 60 % and the customer service is down
- **THEN** the response is 422 naming `residualPercent`

### Requirement: Prepare checks run in a fixed order

Preparing SHALL check in the order 401, 403, field validation (422), application lookup (422 or 503), customer
lookup (503), status (409), financing (422), so field errors never wait for the customer service.

#### Scenario: Field errors before the lookup

- **WHEN** the residual is 60 % and the application is in review
- **THEN** the response is 422 naming `residualPercent`

### Requirement: Customer snapshot

The contract SHALL copy only the customer's id and display name: "First Last" for a person, the company name for a
company.

#### Scenario: Customer names

- **WHEN** drafts are prepared for a person Olena Koval and for the company Nordlicht Logistik GmbH
- **THEN** their `customerName` is "Olena Koval" and "Nordlicht Logistik GmbH", and no email or date of birth is
  stored

### Requirement: Cancel a draft

A `sales` or `admin` user SHALL cancel a `DRAFT` on `POST /api/contracts/{id}/cancel` with the current `version`
and a reason of 1 to 500 characters. Cancelling anything that is not a draft, or with a stale version, SHALL give
409; an unknown id 404; checks run in the order 401, 403, 422, 404, 409.

#### Scenario: Cancel a draft

- **WHEN** user `sales` cancels a draft with reason "Customer changed the car"
- **THEN** the status is `CANCELLED` with the reason, who cancelled and when

#### Scenario: Stale version

- **WHEN** a cancel carries a version other than the stored one
- **THEN** the response is 409 and the draft is unchanged

#### Scenario: Cancel twice

- **WHEN** a cancelled contract is cancelled again
- **THEN** the response is 409

### Requirement: Find contracts

The service SHALL return one contract on `GET /api/contracts/{id}` (404 when unknown) and a page on
`GET /api/contracts`, newest first then by id, filtered optionally by `status`, `customerId` and `applicationId`,
with `page` (from 0) and `size` (1 to 100, default 20). Bad paging, an unknown status or a non-UUID id SHALL give
400.

#### Scenario: Paging out of range

- **WHEN** a user lists contracts with `size=101` or `page=-1`
- **THEN** the response is 400 problem+json

#### Scenario: Newest first

- **WHEN** three drafts were prepared one after another
- **THEN** the list returns them newest first

#### Scenario: Contracts of an application

- **WHEN** a user lists contracts with an application's id
- **THEN** only that application's contracts are returned

### Requirement: Contract access by role

Reading contracts SHALL need `sales`, `credit-officer`, `accountant` or `admin`; preparing and cancelling SHALL need
`sales` or `admin`. Others get 403 and missing or invalid tokens 401, before any other check. Error bodies and logs
SHALL NOT contain customer names or amounts.

#### Scenario: Credit officer reads but cannot prepare

- **WHEN** user `credit` lists contracts and then prepares one
- **THEN** the list is 200 and the prepare is 403

#### Scenario: Fleet manager has no access

- **WHEN** user `fleet` lists contracts
- **THEN** the response is 403
