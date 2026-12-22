## MODIFIED Requirements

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
