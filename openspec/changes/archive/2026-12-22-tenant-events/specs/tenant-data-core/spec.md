## REMOVED Requirements

### Requirement: Messages run as the default tenant

**Reason**: Every message carries its tenant and the default tenant setting is gone.
**Migration**: See `tenant-events` ("Consumers act as the message's tenant").

## MODIFIED Requirements

### Requirement: Request tenant

A service SHALL take the tenant of a request from the `tenant_id` claim of its access token. A token with a missing or
malformed claim SHALL get `403` `application/problem+json`. A header sent by a user SHALL NOT change the tenant. The
only exception is the billing service token (see `tenant-events`, "No fixed tenant for service calls").

#### Scenario: Token without tenant

- **WHEN** a fleet manager's token has no `tenant_id` claim and calls the vehicle list
- **THEN** the answer is 403

#### Scenario: Malformed tenant

- **WHEN** the claim is empty, upper case, contains a space or a semicolon, or is longer than 63 characters
- **THEN** the answer is 403

#### Scenario: Header ignored

- **WHEN** a user of tenant `beta` sends `X-Tenant-Id: acme`
- **THEN** the list shows tenant `beta` vehicles only
