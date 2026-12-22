## ADDED Requirements

### Requirement: Database enforcement of the tenant registry

The `tenant` table SHALL be protected by row-level security that also binds its owner. The gateway SHALL query as a
login that owns nothing, is no superuser and cannot bypass row-level security, and that may only read and update rows.
A transaction SHALL reach only the row of the tenant it names, the name SHALL NOT remain on a pooled connection, and
the gateway SHALL name the tenant of the signed token.

#### Scenario: No tenant, no rows

- **WHEN** the gateway's login or the owner queries the table with no tenant named
- **THEN** it sees no rows and can change none

#### Scenario: Other tenant's row

- **WHEN** a transaction names `acme`
- **THEN** it sees only `acme`, updating `beta` changes nothing, and renaming the `acme` row to another id is refused

#### Scenario: No new or removed tenants

- **WHEN** the gateway's login inserts or deletes a tenant
- **THEN** the database refuses

#### Scenario: Lookups still work

- **WHEN** users of `acme` and `beta` call the API
- **THEN** each is accepted and sees their own tenant, and an unknown tenant is refused
