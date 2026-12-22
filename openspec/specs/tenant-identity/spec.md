# tenant-identity Specification

## Purpose

How a signed-in user gets a tenant and how the gateway checks it and passes it on.

## Requirements

### Requirement: Tenant claim gate

The gateway SHALL require a known tenant on every signed-in `/api/**` call. The tenant is the `tenant_id` claim of the
user's token. A missing, blank, non-text or unknown tenant SHALL get `403` `application/problem+json`, and the call
SHALL NOT reach a service. An unauthenticated call SHALL still get `401`.

#### Scenario: Known tenant

- **WHEN** a signed-in user whose tenant is `acme` calls a service route
- **THEN** the call is routed

#### Scenario: Claim missing

- **WHEN** a signed-in user without a `tenant_id` claim calls `/api/me` or a service route
- **THEN** the answer is 403 `application/problem+json` and no service is called

#### Scenario: Unknown tenant

- **WHEN** a signed-in user whose `tenant_id` is `ghost` calls a service route
- **THEN** the answer is 403 and no service is called

#### Scenario: Not signed in

- **WHEN** a caller without a session calls `/api/me`
- **THEN** the answer is 401, not 403

### Requirement: Tenant in `/api/me`

`/api/me` SHALL return the tenant as `{id, name}` next to the user and roles.

#### Scenario: Tenant shown

- **WHEN** a user of tenant `beta` calls `/api/me`
- **THEN** the body has `tenant.id` `beta` and `tenant.name` "Beta Fleet"

### Requirement: Tenant passed to services and logs

The gateway SHALL send the tenant id to services in `X-Tenant-Id`, replacing any value from the client, and SHALL write
it in its access log line.

#### Scenario: Client header replaced

- **WHEN** a user of tenant `acme` sends `X-Tenant-Id: beta`
- **THEN** the service receives `X-Tenant-Id: acme`

#### Scenario: Access log

- **WHEN** a user of tenant `beta` makes a routed call
- **THEN** the gateway's access line contains `tenant=beta`

### Requirement: Realm tenants

The `erp-lab` realm SHALL give every demo user a `tenant_id` attribute and put it in the access and ID tokens. The
existing demo users belong to tenant `acme` ("Acme Leasing"). Tenant `beta` ("Beta Fleet") has its own users. One
demo user has no tenant, to exercise the refusal.

#### Scenario: Sign in as each tenant

- **WHEN** `fleet` and `beta-fleet` sign in
- **THEN** `/api/me` names Acme Leasing and Beta Fleet

#### Scenario: Account without a tenant

- **WHEN** `no-tenant` signs in
- **THEN** `/api/me` answers 403
