# Spec Delta

## Purpose

Lets a developer start, stop and reset all local infrastructure that erp-lab services need with one command each.

## ADDED Requirements

### Requirement: One command starts the infrastructure
`scripts/infra.sh up` SHALL start Postgres, Kafka and Keycloak locally and SHALL return only after every container
reports healthy. Host ports SHALL come from `.env` (`POSTGRES_PORT`, `KAFKA_PORT`, `KEYCLOAK_PORT`, `GATEWAY_PORT`,
`SHELL_PORT`) with defaults 5432, 9092, 8180, 8080, 3000, so the stack can coexist with other local projects.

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

### Requirement: Database per service
Postgres SHALL provide a separate database and a separate login for each planned service: `fleet`, `customer`,
`contract`, `billing`. A service login SHALL NOT be able to connect to another service's database.

#### Scenario: Service databases exist on first start
- **WHEN** the infrastructure starts with an empty Postgres volume
- **THEN** databases `fleet`, `customer`, `contract`, `billing` exist, each owned by its own login

#### Scenario: Cross-database access is denied
- **WHEN** the `fleet` login tries to connect to the `billing` database
- **THEN** the connection is refused with a permission error

### Requirement: Data survives restart and can be reset
`scripts/infra.sh stop` SHALL stop and remove all erp-lab containers and networks, keeping only the data volumes.
`scripts/infra.sh reset` SHALL remove the containers, networks and volumes, deleting all local data.

#### Scenario: Stop leaves no containers behind
- **WHEN** the infrastructure runs (with or without `--app`) and the developer runs `scripts/infra.sh stop`
- **THEN** no container or network of the compose project exists, and the data volumes still exist

#### Scenario: Restart keeps data
- **WHEN** a table with rows exists in `fleet`, and the developer runs `scripts/infra.sh stop` then `scripts/infra.sh up`
- **THEN** the rows are still there

#### Scenario: Reset wipes data
- **WHEN** the developer runs `scripts/infra.sh reset` and then `scripts/infra.sh up`
- **THEN** the service databases exist and are empty

### Requirement: Full stack runs in containers
`scripts/infra.sh up --app` SHALL also build and start every app that exists (gateway, shell) as containers, on
`GATEWAY_PORT` and `SHELL_PORT`. Without `--app`, no app containers start.

#### Scenario: Infrastructure only
- **WHEN** the developer runs `scripts/infra.sh up`
- **THEN** no gateway or shell container is running

#### Scenario: Full stack
- **WHEN** the developer runs `scripts/infra.sh up --app`
- **THEN** `GET /actuator/health` on the gateway port returns `UP`
- **AND** `/` on the shell port serves the shell, and `/fleet` serves the shell too (no 404)

#### Scenario: Remote manifest replaced in the running container
- **WHEN** the full stack runs and the developer edits the shell's `remotes.json` on the host and reloads the page
- **THEN** the shell shows the edited navigation without rebuilding the shell image
