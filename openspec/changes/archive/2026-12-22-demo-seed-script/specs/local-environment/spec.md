## ADDED Requirements

### Requirement: Generated demo data for both tenants
`scripts/seed-demo.py` SHALL fill both demo tenants of a running full stack with freshly generated customers,
vehicles, applications, contracts and invoices, created through the public API so that the sagas run. For payment
history it SHALL move the dates of signed contracts into the past in the databases and restart `billing-service`.
It SHALL refuse a tenant that already has customers. It SHALL never print passwords.

#### Scenario: Seeding a fresh stack
- **WHEN** the script runs against a stack with no customers
- **THEN** each tenant has draft, signed, cancelled and closed contracts, and paid and overdue invoices

#### Scenario: Running it twice
- **WHEN** the script runs again
- **THEN** it exits non-zero and adds nothing
