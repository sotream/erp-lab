## ADDED Requirements

### Requirement: Gateway database

The local stack SHALL provide a database and login `gateway`, created with the others on an empty data directory,
whose password is `GATEWAY_DB_PASSWORD`.

#### Scenario: Gateway database exists

- **WHEN** the stack starts on an empty data directory
- **THEN** database `gateway` exists, owned by login `gateway`, not connectable by the other service logins, and the
  gateway migrates it and serves the tenants `acme` and `beta`
