# tenant-settings Specification

## Purpose

The tenant registry, the admin API for a tenant's own name and look, and tenant onboarding.

## Requirements

### Requirement: Tenants live in a table

The gateway SHALL read the known tenants from a database table, not from configuration. A tenant has an id, a name,
an accent and logo initials. The demo tenants `acme` ("Acme Leasing") and `beta` ("Beta Fleet") exist after the first
start.

#### Scenario: A tenant added to the table is accepted

- **WHEN** a row for tenant `gamma` is inserted and a user whose token carries `tenant_id` `gamma` calls the API
- **THEN** the call is not refused for its tenant, with no restart

#### Scenario: A tenant missing from the table is refused

- **WHEN** a user's token carries a `tenant_id` that has no row
- **THEN** the call is answered 403 and reaches no service

#### Scenario: Me carries the branding

- **WHEN** a user of tenant `acme` calls `/api/me`
- **THEN** `tenant` holds `id`, `name`, `accent` and `initials`, with the defaults `terracotta` and the initials of
  the seed row

### Requirement: Tenant admin API

The gateway SHALL serve `GET /api/tenants`, `GET /api/tenants/{id}` and `PUT /api/tenants/{id}` to users with the
role `admin`, and only for the tenant of the caller's token.

#### Scenario: Admin lists and reads their tenant

- **WHEN** an admin of `acme` calls `GET /api/tenants` and `GET /api/tenants/acme`
- **THEN** the list holds exactly the tenant `acme` and the read answers 200 with its id, name, accent and initials

#### Scenario: Admin updates their tenant

- **WHEN** an admin of `acme` sends `PUT /api/tenants/acme` with name "Acme Cars", accent `ocean`, initials "ac"
- **THEN** the answer is 200 with initials "AC", and the next `/api/me` and `GET /api/tenants/acme` show the new
  values

#### Scenario: Another tenant is never reachable

- **WHEN** an admin of `acme` calls `GET /api/tenants/beta` or sends `PUT /api/tenants/beta`
- **THEN** the answer is 403 and the row of `beta` is unchanged

#### Scenario: An unknown id is 403 too

- **WHEN** an admin calls `GET /api/tenants/ghost`
- **THEN** the answer is 403, the same as for an existing foreign tenant

#### Scenario: Non-admin roles are refused

- **WHEN** a fleet manager, a sales user, an accountant or a credit officer calls any of the three endpoints for their
  own tenant
- **THEN** the answer is 403 problem+json and nothing changes

#### Scenario: Anonymous is 401

- **WHEN** a caller with no session calls `GET /api/tenants`
- **THEN** the answer is 401

#### Scenario: Invalid input is 400

- **WHEN** an admin sends a blank name, a name over 60 characters, an accent that is neither a preset nor `#rrggbb`, initials that are
  empty, longer than 3 or not letters and digits, or a body missing a field
- **THEN** the answer is 400 problem+json and the row is unchanged

#### Scenario: Name is trimmed, initials upper case

- **WHEN** an admin sends name "  Acme Cars  " and initials "ab1"
- **THEN** the stored name is "Acme Cars" and the initials are "AB1"

#### Scenario: A custom colour is accepted

- **WHEN** an admin sends accent `#1A2B3C`
- **THEN** the answer is 200 and the stored accent is `#1a2b3c`

### Requirement: Onboarding a tenant

A script SHALL create a tenant and its first admin user.

#### Scenario: Script validates its arguments

- **WHEN** `scripts/tenant-add.sh` runs with no arguments, an id that is not a lowercase slug, or a missing name or
  admin username
- **THEN** it prints a usage line and exits non-zero without touching the stack

#### Scenario: Script creates tenant and admin

- **WHEN** `scripts/tenant-add.sh gamma "Gamma Cars" gamma-admin` runs against the running stack
- **THEN** the tenant row exists and `gamma-admin` can sign in, lands in tenant `gamma` with the role `admin`

### Requirement: Tenant lookups are cached briefly

The gateway MAY answer a tenant lookup from memory for at most the configured time (30 seconds by default). A cached
entry SHALL only ever be returned for its own tenant id. A successful update through the admin API SHALL be visible at
once on the gateway that served it. A change made directly in the table, including a removed row, SHALL be visible
after at most that time. A tenant that was not found SHALL NOT be cached.

#### Scenario: Repeated calls within the time

- **WHEN** the row of `acme` changes directly in the table right after a call by an `acme` user
- **THEN** the next call within 30 seconds still shows the old name

#### Scenario: After the time

- **WHEN** 30 seconds have passed since the lookup
- **THEN** the next call shows the new name

#### Scenario: Update evicts

- **WHEN** an admin of `acme` saves a new name and `acme` had been looked up before
- **THEN** the next `/api/me` of an `acme` user shows the new name

#### Scenario: Other tenants

- **WHEN** `acme` and `beta` are both cached and `acme` is renamed
- **THEN** `beta` users see `beta`'s name only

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
