## MODIFIED Requirements

### Requirement: One command starts the infrastructure
`scripts/infra.sh up` SHALL start Postgres, Kafka and Keycloak locally and SHALL return only after every container
reports healthy. Host ports SHALL come from `.env` (`POSTGRES_PORT`, `KAFKA_PORT`, `KEYCLOAK_PORT`, `GATEWAY_PORT`,
`SHELL_PORT`) with defaults 5432, 9092, 8180, 8080, 3000, so the stack can coexist with other local projects.
Keycloak's port SHALL be bound to loopback only.

#### Scenario: Clean start
- **WHEN** a developer with Docker running and no erp-lab containers runs `scripts/infra.sh up`
- **THEN** Postgres, Kafka and Keycloak containers are running and healthy
- **AND** Postgres, Kafka and Keycloak accept connections on `localhost` at the ports set in `.env`

#### Scenario: Default ports
- **WHEN** `.env` sets no port variables
- **THEN** Postgres listens on `localhost:5432`, Kafka on `localhost:9092`, Keycloak on `localhost:8180`

#### Scenario: Start when already running
- **WHEN** the infrastructure is already running and the developer runs `scripts/infra.sh up` again
- **THEN** the command succeeds without recreating containers or losing data

#### Scenario: Keycloak on loopback only
- **WHEN** the infrastructure is running
- **THEN** the Keycloak container publishes its port on `127.0.0.1` only

### Requirement: Keycloak starts with the erp-lab realm
`scripts/infra.sh up` SHALL start Keycloak with the `erp-lab` realm imported from the repository (roles, gateway
client, dev users, the `lockout` test user, login theme `erp-lab`, temporary brute-force lockout), so no manual setup is needed after a reset.
The gateway client SHALL list redirect and post-logout URIs for the shell, the Fleet, Customers and Contracts remote
origins on their configured ports.

#### Scenario: Realm after reset
- **WHEN** the developer runs `scripts/infra.sh reset` then `scripts/infra.sh up`
- **THEN** the realm `erp-lab` exists with its five roles, five dev users and the `lockout` test user
- **AND** its login theme is `erp-lab` and brute-force detection is on, not permanent, after 5 failures

#### Scenario: Redirect URIs for every origin
- **WHEN** the developer runs `scripts/infra.sh reset` then `scripts/infra.sh up`
- **THEN** the gateway client's redirect and post-logout URIs cover `SHELL_PORT`, `FLEET_MFE_PORT`,
  `CUSTOMERS_MFE_PORT` and `CONTRACTS_MFE_PORT`
