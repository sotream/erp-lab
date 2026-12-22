## ADDED Requirements

### Requirement: Tenant changes apply at once

A change of a tenant, through the admin API or directly in the table, SHALL be visible on every gateway instance from
the next request, and a removed tenant SHALL be refused from the next request.

#### Scenario: Update through another instance

- **WHEN** an admin saves a new name on one instance
- **THEN** the next `/api/me` on another instance shows it

#### Scenario: Change in the table

- **WHEN** the row of `acme` changes directly in the table
- **THEN** the next call of an `acme` user shows the new value

## REMOVED Requirements

### Requirement: Tenant lookups are cached briefly

**Reason**: a cache per instance goes stale when another instance writes.

**Migration**: "Tenant changes apply at once".
