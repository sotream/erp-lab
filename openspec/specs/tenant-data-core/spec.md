# tenant-data-core Specification

## Purpose

How each service keeps one tenant from seeing or changing another tenant's data.

## Requirements

### Requirement: Request tenant

A service SHALL take the tenant of a request from the `tenant_id` claim of its access token. A token with a missing or
malformed claim SHALL get `403` `application/problem+json`. A header sent by a user SHALL NOT change the tenant. The
only exception is the billing service token (see `tenant-events`, "No fixed tenant for service calls").

#### Scenario: Token without tenant

- **WHEN** a fleet manager's token has no `tenant_id` claim and calls the vehicle list
- **THEN** the answer is 403

#### Scenario: Malformed tenant

- **WHEN** the claim is empty, upper case, contains a space or a semicolon, or is longer than 63 characters
- **THEN** the answer is 403

#### Scenario: Header ignored

- **WHEN** a user of tenant `beta` sends `X-Tenant-Id: acme`
- **THEN** the list shows tenant `beta` vehicles only

### Requirement: Vehicle data isolation

A tenant SHALL see and change only its own vehicles, returns and swaps. Another tenant's vehicle SHALL be answered as
not found. A VIN SHALL be unique per tenant.

#### Scenario: List

- **WHEN** `acme` and `beta` each registered a vehicle and `acme` lists vehicles
- **THEN** only the `acme` vehicle is listed

#### Scenario: Read and write across tenants

- **WHEN** `beta` reads, changes the status of or changes the mileage of an `acme` vehicle
- **THEN** each answer is 404 and the vehicle is unchanged

#### Scenario: Same VIN

- **WHEN** `acme` and `beta` both register VIN X
- **THEN** both succeed, and a second registration of X by either tenant answers 409

### Requirement: Database enforcement

Every tenant table SHALL carry a non-null `tenant_id` and SHALL be protected by row-level security that also binds the
table owner. The service SHALL connect as a role that owns no table and has no superuser or bypass privilege. The tenant
SHALL be set per transaction and SHALL NOT remain on a pooled connection.

#### Scenario: No tenant, no rows

- **WHEN** the service's login runs a query with no tenant set
- **THEN** it sees no rows and cannot insert one

#### Scenario: Other tenant's rows

- **WHEN** a transaction sets tenant `beta`
- **THEN** it sees only `beta` rows, changes and deletes none of `acme`, and cannot insert a row for `acme`

#### Scenario: Owner

- **WHEN** the schema owner queries a tenant table with no tenant set
- **THEN** it sees no rows

#### Scenario: Pool

- **WHEN** a request for tenant `beta` has finished
- **THEN** a later connection from the pool has no tenant set

### Requirement: Backfill

Rows that existed before the change SHALL belong to tenant `acme`.

#### Scenario: Migration

- **WHEN** V9 runs on a database with vehicles, returns and swaps
- **THEN** all of them have tenant `acme`

### Requirement: Customer data isolation

A tenant SHALL see and change only its own customers and lease applications. Another tenant's customer SHALL be
answered as not found. Email and registration number SHALL be unique per tenant.

#### Scenario: List and read

- **WHEN** `acme` and `beta` each registered a customer and `acme` lists or reads customers
- **THEN** only the `acme` customer is listed, and the `beta` customer's id answers 404

#### Scenario: Same email

- **WHEN** `acme` and `beta` register the same email
- **THEN** both succeed, and a second registration by either tenant answers 409

### Requirement: Contract data isolation

A tenant SHALL see and change only its own quotes, contracts and schedules. Another tenant's contract SHALL be
answered as not found.

#### Scenario: Contracts across tenants

- **WHEN** `beta` reads, signs or cancels an `acme` contract
- **THEN** each answer is 404 and the contract is unchanged

### Requirement: Billing data isolation

A tenant SHALL see and change only its own invoices and payments. A scheduled job SHALL act per tenant, and a job with
no tenant SHALL see no rows.

#### Scenario: Invoices across tenants

- **WHEN** `beta` reads or pays an `acme` invoice
- **THEN** each answer is 404 and the invoice is unchanged

#### Scenario: Overdue job

- **WHEN** the overdue job runs and both tenants have overdue invoices
- **THEN** each tenant's invoices are marked and fee-charged within that tenant, none across
