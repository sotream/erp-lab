## ADDED Requirements

### Requirement: Full stack includes Customers

`scripts/infra.sh up --app` SHALL also start the customer service (on its own `customer` database, port
`CUSTOMER_SERVICE_PORT`, default 8082) and the customer remote (port `CUSTOMERS_MFE_PORT`, default 3002), and the
shell SHALL load the remote from its container. The full-stack test SHALL sign in as `sales`, register a customer
and submit an application that goes to review, then sign in as `credit` and approve it.

#### Scenario: Customer flow end to end

- **WHEN** the full-stack test runs against `scripts/infra.sh up --app`
- **THEN** the application submitted by `sales` is approved, its decision shows `credit`, and the vehicle is still
  in stock

#### Scenario: Customers visible by role

- **WHEN** each dev user signs in to the full stack
- **THEN** `sales`, `credit`, `accountant` and `admin` see "Customers" in the navigation and `fleet` does not

#### Scenario: Customer data survives a restart

- **WHEN** the stack is stopped and started again
- **THEN** the customer and the application are still there

## MODIFIED Requirements

### Requirement: Keycloak starts with the erp-lab realm
`scripts/infra.sh up` SHALL start Keycloak with the `erp-lab` realm imported from the repository (roles, gateway
client, dev users), so no manual setup is needed after a reset. The gateway client SHALL list redirect and
post-logout URIs for the shell, the Fleet remote and the Customers remote origins on their configured ports.

#### Scenario: Realm after reset
- **WHEN** the developer runs `scripts/infra.sh reset` then `scripts/infra.sh up`
- **THEN** the realm `erp-lab` exists with its five roles and five dev users

#### Scenario: Redirect URIs for every origin
- **WHEN** the developer runs `scripts/infra.sh reset` then `scripts/infra.sh up`
- **THEN** the gateway client's redirect and post-logout URIs cover `SHELL_PORT`, `FLEET_MFE_PORT` and
  `CUSTOMERS_MFE_PORT`
