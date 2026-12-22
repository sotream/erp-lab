# tenant-events Specification

## Purpose

How the tenant travels with events, commands and service-to-service calls.

## Requirements

### Requirement: Events carry the tenant

Every event and command SHALL carry `tenantId`, the tenant of the transaction that wrote it. Writing one with no tenant
SHALL fail.

#### Scenario: Tenant in the envelope

- **WHEN** a `beta` request causes an event
- **THEN** the outbox row and the payload both say `tenantId` `beta`

#### Scenario: No tenant

- **WHEN** code appends an event outside any tenant
- **THEN** it fails and nothing is written

### Requirement: Consumers act as the message's tenant

A listener SHALL handle a message as the tenant in it. A message with a missing or malformed `tenantId` SHALL be skipped as
malformed. Idempotence SHALL be per event id and the processed record SHALL carry the tenant.

#### Scenario: Two tenants, one saga each

- **WHEN** `acme` and `beta` each sign a contract
- **THEN** each vehicle reservation, contract and invoice change happens in its own tenant, and neither tenant sees the other's rows

#### Scenario: Missing tenant

- **WHEN** a message has no `tenantId`
- **THEN** it is skipped and logged with topic, partition and offset only

### Requirement: Relay across tenants

The outbox relay SHALL publish the rows of every tenant, using a login that has no other access.

#### Scenario: Relay

- **WHEN** both tenants have unsent rows
- **THEN** the relay publishes both and marks them sent, and the service login sees only its own tenant's rows

### Requirement: No fixed tenant for service calls

The billing service account SHALL carry no tenant. Billing SHALL name the tenant of the event it handles in `X-Tenant-Id`;
fleet and contract SHALL accept it only from a token with role `billing-service` and no tenant claim.

#### Scenario: Header from a user

- **WHEN** a user token of `beta` sends `X-Tenant-Id: acme`
- **THEN** the request runs as `beta`

#### Scenario: Header from billing

- **WHEN** the billing token sends `X-Tenant-Id: beta`
- **THEN** fleet reads the `beta` return, and a malformed tenant answers 403
