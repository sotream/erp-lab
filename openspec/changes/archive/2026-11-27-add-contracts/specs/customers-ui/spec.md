## ADDED Requirements

### Requirement: Prepare contract from an approved application

The application detail SHALL show a "Prepare contract" link to `/contracts/new?applicationId={id}` when the
application is `APPROVED` and the user may prepare contracts (`sales`, `admin`).

#### Scenario: Link on an approved application

- **WHEN** user `sales` or `admin` opens an approved application
- **THEN** a "Prepare contract" link points to the contract remote's prepare page for that application

#### Scenario: No link otherwise

- **WHEN** user `sales` opens an application in review, or user `credit` opens an approved one
- **THEN** there is no "Prepare contract" link
