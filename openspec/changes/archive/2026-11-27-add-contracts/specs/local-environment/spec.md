## ADDED Requirements

### Requirement: Full stack includes Contracts

`scripts/infra.sh up --app` SHALL also start the contract service (on its own `contract` database, port
`CONTRACT_SERVICE_PORT`, default 8083) and the contract remote (port `CONTRACTS_MFE_PORT`, default 3003), and the shell SHALL load
the remote from its container. The full-stack test SHALL take an application approved by `credit`, prepare a contract as `sales`, see its schedule,
and cancel it.

#### Scenario: Contract flow end to end

- **WHEN** the full-stack test runs against `scripts/infra.sh up --app`
- **THEN** `sales` prepares a draft from the approved application, its schedule has one row per month, and
  cancelling it makes it "Cancelled"

#### Scenario: Contract data survives a restart

- **WHEN** the stack is stopped and started again
- **THEN** the contract and its schedule are still there

## MODIFIED Requirements

### Requirement: Keycloak starts with the erp-lab realm
`scripts/infra.sh up` SHALL start Keycloak with the `erp-lab` realm imported from the repository (roles, gateway
client, dev users), so no manual setup is needed after a reset. The gateway client SHALL list redirect and
post-logout URIs for the shell, the Fleet, Customers and Contracts remote origins on their configured ports.

#### Scenario: Realm after reset
- **WHEN** the developer runs `scripts/infra.sh reset` then `scripts/infra.sh up`
- **THEN** the realm `erp-lab` exists with its five roles and five dev users

#### Scenario: Redirect URIs for every origin
- **WHEN** the developer runs `scripts/infra.sh reset` then `scripts/infra.sh up`
- **THEN** the gateway client's redirect and post-logout URIs cover `SHELL_PORT`, `FLEET_MFE_PORT`,
  `CUSTOMERS_MFE_PORT` and `CONTRACTS_MFE_PORT`
