## ADDED Requirements

### Requirement: Any gateway instance serves any request

When several gateway instances run, a user's session SHALL be valid on all of them, a sign-in started on one SHALL be
able to finish on another, and a sign-out on one SHALL apply to all.

#### Scenario: Sign-in across instances

- **WHEN** a sign-in starts on one instance and Keycloak's callback reaches a second
- **THEN** the user is signed in on both and calls relayed by either reach the services

#### Scenario: Sign-out across instances

- **WHEN** the user signs out on one instance
- **THEN** the other answers 401
