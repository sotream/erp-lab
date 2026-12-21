## ADDED Requirements

### Requirement: Tenant in the header

The shell SHALL show the signed-in user's tenant name in the user menu. When `/api/me` answers 403 the shell SHALL
show a "No access" message with a Sign out action and SHALL NOT start another login.

#### Scenario: Tenant name

- **WHEN** a user of tenant "Beta Fleet" is signed in
- **THEN** the user menu shows "Beta Fleet"

#### Scenario: No tenant

- **WHEN** `/api/me` answers 403
- **THEN** the shell shows "No access" and a "Sign out" button, and no login starts
