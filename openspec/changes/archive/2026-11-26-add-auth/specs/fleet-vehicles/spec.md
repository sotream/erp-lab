# Spec Delta

## ADDED Requirements

### Requirement: Fleet access by role
Reading vehicles (list, lookup) SHALL require any of the five erp-lab roles. Registering a vehicle, changing its
status and recording mileage SHALL require `fleet-manager` or `admin`; other roles SHALL get 403 and nothing changes.
Authorization SHALL be checked after authentication (401) and before request validation (400).

#### Scenario: Sales reads, cannot write
- **WHEN** a `sales` user lists vehicles and then registers one
- **THEN** the list is 200 and the registration is 403 with no vehicle created

#### Scenario: Fleet manager writes
- **WHEN** a `fleet-manager` user registers a vehicle and sends it to service
- **THEN** both calls succeed

#### Scenario: Admin writes
- **WHEN** an `admin` user records mileage
- **THEN** the call succeeds

#### Scenario: Forbidden before invalid
- **WHEN** an `accountant` user posts an invalid registration
- **THEN** the response is 403, not 400
