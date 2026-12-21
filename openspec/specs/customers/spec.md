# customers Specification

## Purpose
The customer register in the Customers service: registering a person or a company once, finding customers, and keeping customer data out of errors and logs. It states which roles may read or change customers.

## Requirements

### Requirement: Register a customer

The customer service SHALL register a customer of kind `PERSON` or `COMPANY` on `POST /api/customers` and answer
201 with the customer and a `Location` header. A person has first name, last name, date of birth and email; a
company has name, registration number and email. Every customer gets a generated id and the time it was
registered.

#### Scenario: Register a person

- **WHEN** a `sales` user posts a person "Olena Koval", born 1990-04-12, email `olena@example.com`
- **THEN** the response is 201 with `kind` `PERSON`, the given fields, an `id` and `registeredAt`

#### Scenario: Register a company

- **WHEN** a `sales` user posts a company "Nordlicht Logistik GmbH", registration number `HRB 123456`, email
  `fleet@nordlicht.example`
- **THEN** the response is 201 with `kind` `COMPANY` and the given fields

### Requirement: Customer input is validated

The service SHALL reject invalid customer input with 422 and an `application/problem+json` body that names every
invalid field. Names SHALL be 1 to 100 characters after trimming, email SHALL be a valid address, a person SHALL be
at least 18 years old on the day of registration and born after 1900-01-01, and fields of the other kind SHALL NOT
be sent.

#### Scenario: Underage person

- **WHEN** a person is posted whose date of birth is less than 18 years before today
- **THEN** the response is 422 naming `dateOfBirth`

#### Scenario: Missing and malformed fields

- **WHEN** a person is posted with an empty last name and email `not-an-email`
- **THEN** the response is 422 naming `lastName` and `email`

#### Scenario: Mixed kinds

- **WHEN** a company is posted with a `dateOfBirth`
- **THEN** the response is 422 naming `dateOfBirth`

### Requirement: A customer is registered once

The service SHALL reject a second customer with the same email (case-insensitive), and a second company with the
same registration number (ignoring case and spaces), with 409.

#### Scenario: Duplicate email

- **WHEN** a customer is posted with `OLENA@example.com` after `olena@example.com` was registered
- **THEN** the response is 409 and no second customer exists

#### Scenario: Parallel duplicates

- **WHEN** two registrations with the same email arrive at the same time
- **THEN** one gets 201 and the other 409

#### Scenario: Duplicate registration number

- **WHEN** a company is posted with `hrb123456` after `HRB 123456` was registered
- **THEN** the response is 409

### Requirement: Find customers

The service SHALL return one customer on `GET /api/customers/{id}` (404 when unknown) and a page of customers on
`GET /api/customers` ordered by name, then id, with `page` (from 0), `size` (1 to 100, default 20), `total`, and an
optional `q` that matches a name, email or registration number case-insensitively by substring, with `%` and `_`
matched literally. Out-of-range paging or an id that is not a UUID SHALL give 400 problem+json.

#### Scenario: Search by part of a name

- **WHEN** a user lists customers with `q=kov`
- **THEN** the page contains "Olena Koval" and no customer whose name, email and registration number lack "kov"

#### Scenario: Wildcards are literal

- **WHEN** a user lists customers with `q=%`
- **THEN** only customers whose name, email or registration number contains `%` are returned

#### Scenario: Paging out of range

- **WHEN** a user lists customers with `size=500`, `size=0` or `page=-1`
- **THEN** the response is 400 problem+json

#### Scenario: Unknown customer

- **WHEN** a user gets a customer id that does not exist
- **THEN** the response is 404 with a problem+json body

### Requirement: Customer data stays out of errors and logs

Error responses SHALL name fields but SHALL NOT echo submitted or stored values (names, emails, dates of birth,
registration numbers), and the service SHALL NOT log them.

#### Scenario: Duplicate does not reveal the existing customer

- **WHEN** a registration gets 409 for a duplicate email
- **THEN** the problem+json body contains neither the submitted email nor any data of the existing customer

### Requirement: Customer access by role

Reading customers SHALL need `sales`, `credit-officer`, `accountant` or `admin`; registering SHALL need `sales` or
`admin`. Other signed-in users get 403, missing or invalid tokens get 401, and permission is checked before input is
validated.

#### Scenario: Credit officer reads but cannot register

- **WHEN** user `credit` lists customers and then posts a customer
- **THEN** the list is 200 and the post is 403

#### Scenario: Fleet manager has no access

- **WHEN** user `fleet` lists customers
- **THEN** the response is 403

#### Scenario: Forbidden before invalid

- **WHEN** user `accountant` posts an invalid customer
- **THEN** the response is 403, not 422
