## ADDED Requirements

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
