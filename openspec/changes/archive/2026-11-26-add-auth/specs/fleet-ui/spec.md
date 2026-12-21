# Spec Delta

## ADDED Requirements

### Requirement: Write actions follow the user's roles
The Fleet screens SHALL show "Add vehicle", "Register a vehicle", the register form, status actions and the mileage
reading only to `fleet-manager` and `admin`. Other users SHALL see the same data read-only. If the API still answers
403, the screen SHALL say the user is not allowed to do that and change nothing.

#### Scenario: Read-only for sales
- **WHEN** a `sales` user opens `/fleet` and a vehicle detail
- **THEN** the list and detail show, with no add, status or mileage controls

#### Scenario: Register form forbidden
- **WHEN** a `sales` user opens `/fleet/new` directly
- **THEN** the screen says only fleet managers can register vehicles and shows no form

#### Scenario: API forbids anyway
- **WHEN** an action returns 403
- **THEN** the screen shows that the user is not allowed and the vehicle is unchanged

#### Scenario: Session expired during work
- **WHEN** an API call returns 401
- **THEN** the browser is sent to the login and, after signing in, lands back on the page it was on
