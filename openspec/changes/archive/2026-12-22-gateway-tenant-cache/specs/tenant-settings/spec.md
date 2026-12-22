## ADDED Requirements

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
