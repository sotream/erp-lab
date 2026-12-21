## MODIFIED Requirements

### Requirement: One command starts the infrastructure
`scripts/infra.sh up` SHALL start Postgres, Kafka and Keycloak locally and SHALL return only after every container
reports healthy. Host ports SHALL come from `.env` (`POSTGRES_PORT`, `KAFKA_PORT`, `KEYCLOAK_PORT`, `GATEWAY_PORT`,
`SHELL_PORT`) with defaults 5432, 9092, 8180, 8080, 3000, so the stack can coexist with other local projects.
Every port published on the host, in every compose profile, SHALL be bound to loopback (`127.0.0.1`) only.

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

#### Scenario: Every host port on loopback
- **WHEN** `docker compose --profile '*' config` is rendered with default ports
- **THEN** every published port of every service has `host_ip` `127.0.0.1`, and no service publishes a port without
  a `host_ip`

#### Scenario: Running stack publishes nothing on other interfaces
- **WHEN** the full stack runs (`scripts/infra.sh up --app`)
- **THEN** `docker ps` shows every published port of the project bound to `127.0.0.1` and none to `0.0.0.0` or `::`

### Requirement: Full stack includes Customers

`scripts/infra.sh up --app` SHALL also start the customer service (on its own `customer` database, listening on
`8082` inside the compose network and publishing no host port) and the customer remote (port `CUSTOMERS_MFE_PORT`,
default 3002), and the shell SHALL load the remote from its container. The full-stack test SHALL sign in as `sales`,
register a customer and submit an application that goes to review, then sign in as `credit` and approve it.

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

### Requirement: Full stack includes Contracts

`scripts/infra.sh up --app` SHALL also start the contract service (on its own `contract` database, listening on
`8083` inside the compose network and publishing no host port) and the contract remote (port `CONTRACTS_MFE_PORT`,
default 3003), and the shell SHALL load the remote from its container. The full-stack test SHALL take an application
approved by `credit`, prepare a contract as `sales`, see its schedule, sign it, and cancel it before its start.

#### Scenario: Contract flow end to end

- **WHEN** the full-stack test runs against `scripts/infra.sh up --app`
- **THEN** `sales` prepares a draft from the approved application and its schedule has one row per month; signing it
  shows "Signed" and the vehicle is `LEASED`; cancelling it shows "Cancelled" and the vehicle is `IN_STOCK` again

#### Scenario: Contract data survives a restart

- **WHEN** the stack is stopped and started again
- **THEN** the contract and its schedule are still there

### Requirement: Services in containers reach Kafka

The Kafka broker SHALL advertise an internal listener for containers next to the host listener, both requiring SASL
authentication, and fleet-service, contract-service and billing-service under `scripts/infra.sh up --app` SHALL
connect to it with their own principal and start only once Kafka is healthy, which it SHALL report only after its ACLs
exist.

#### Scenario: Saga messages flow in the full stack

- **WHEN** the full stack runs and a contract is signed
- **THEN** the fleet service receives the reservation command and the contract service receives the reply

#### Scenario: Every topic flows with its own principal

- **WHEN** the full stack runs a contract from signing through a vehicle return to `CLOSED`
- **THEN** messages pass on `fleet.vehicle-commands`, `fleet.vehicle-events`, `contract.contract-events` and
  `billing.billing-events`, each produced and consumed by the principals in the ACL table

#### Scenario: Healthy only with ACLs

- **WHEN** `scripts/infra.sh up` returns
- **THEN** the broker already holds every ACL of the ACL table

#### Scenario: ACLs after a restart

- **WHEN** the developer runs `scripts/infra.sh stop` then `scripts/infra.sh up`
- **THEN** the broker holds the same ACLs again and the ACL checks still hold

### Requirement: Full stack includes Billing

`scripts/infra.sh up --app` SHALL also start the billing service (on its own `billing` database, listening on `8084`
inside the compose network and publishing no host port, reaching Kafka, Keycloak and the contract service inside the
network) and the billing remote (port `BILLING_MFE_PORT`, default 3004), and the shell SHALL load the remote from its
container.

#### Scenario: Signed contract reaches Billing

- **WHEN** the full-stack test signs a contract and Fleet reserves the vehicle
- **THEN** `GET /api/billing/invoices?contractId={id}` as `accountant` returns one `SCHEDULED` invoice per schedule
  row, which proves the event and the service-token read work in the network

#### Scenario: Cancel reaches Billing

- **WHEN** that signed contract is cancelled before its start
- **THEN** its invoices become `VOID`

#### Scenario: Billing visible by role

- **WHEN** each dev user signs in to the full stack
- **THEN** `sales`, `credit`, `accountant` and `admin` see "Billing" in the navigation and `fleet` does not, and
  `fleet` gets 403 from `/api/billing/invoices` through the shell

#### Scenario: Billing client secret missing

- **WHEN** `.env` has no `ERP_BILLING_CLIENT_SECRET` and `scripts/infra.sh up` runs
- **THEN** it stops before starting any container with a message that names `ERP_BILLING_CLIENT_SECRET`

#### Scenario: Billing data survives a restart

- **WHEN** the stack is stopped and started again
- **THEN** the invoices are still there

## ADDED Requirements

### Requirement: Services in containers publish no host port
Under `scripts/infra.sh up --app`, fleet-service, customer-service, contract-service and billing-service SHALL publish
no host port. They SHALL be reachable only inside the compose network. The gateway, the shell, the four remotes,
Postgres, Kafka and Keycloak keep their loopback host ports.

#### Scenario: No service port in the compose file
- **WHEN** `docker compose --profile app config` is rendered with default ports
- **THEN** the four services have no published port, and the gateway, shell, remotes, Postgres, Kafka and Keycloak each
  publish their configured port on `127.0.0.1`

#### Scenario: Service ports closed on the host
- **WHEN** the full stack runs and nothing else listens on 8081 to 8084
- **THEN** connections to `localhost:8081`, `8082`, `8083` and `8084` are refused
- **AND** `GET /api/fleet/vehicles` through the shell origin still returns 200

### Requirement: Local processes listen on loopback only
The gateway and every service started with `bootRun`, and every rspack dev and preview server, SHALL listen on
`127.0.0.1` only by default. Containers SHALL override the Spring listen address so the compose network reaches them.

#### Scenario: Spring default listen address
- **WHEN** the gateway or a service starts without `SERVER_ADDRESS` in its environment
- **THEN** its HTTP server is bound to `127.0.0.1`

#### Scenario: Containers listen on the network
- **WHEN** `docker compose --profile app config` is rendered
- **THEN** the gateway and the four services each get `SERVER_ADDRESS=0.0.0.0`

#### Scenario: Dev servers on loopback
- **WHEN** the rspack configuration of the shell and of each remote is loaded
- **THEN** its dev server and preview server host is `127.0.0.1`

### Requirement: Kafka requires authentication
Every Kafka listener (host, internal and controller) SHALL require SASL PLAIN authentication. A client without
credentials or with a wrong password SHALL be refused before it can read metadata or messages. The only super user
SHALL be the broker principal `admin`.

#### Scenario: Anonymous client on the internal listener
- **WHEN** a client on the compose network connects to `kafka:19092` without SASL and lists topics
- **THEN** the request fails and no topic name is returned

#### Scenario: Anonymous client on the host listener
- **WHEN** a client on the host connects to `localhost:${KAFKA_PORT}` without SASL and lists topics
- **THEN** the request fails and no topic name is returned

#### Scenario: Wrong password
- **WHEN** a client connects as `fleet` with a wrong password
- **THEN** authentication fails

#### Scenario: Controller listener not open
- **WHEN** a client on the compose network connects to `kafka:9093` without SASL, and again with a SASL handshake as
  `fleet` or with a wrong `admin` password
- **THEN** each connection is refused before it can read metadata or change the cluster

### Requirement: Kafka rights follow topic ownership
Each Kafka-using service SHALL have its own principal holding only the literal ACLs that match the topics it
produces, consumes and declares, and its own consumer group, as listed in the scenario "ACL table is the whole
truth". No principal other than `admin` SHALL hold any other right. customer-service has no principal.

#### Scenario: A principal cannot forge another service's event
- **WHEN** a client authenticated as `fleet` produces a record to `contract.contract-events`
- **THEN** the produce fails with a topic authorization error and no consumer of that topic receives a record

#### Scenario: Billing cannot forge a vehicle return or a command
- **WHEN** a client authenticated as `billing` produces to `fleet.vehicle-events` and to `fleet.vehicle-commands`
- **THEN** both fail with a topic authorization error

#### Scenario: Contract cannot forge a final invoice
- **WHEN** a client authenticated as `contract` produces to `billing.billing-events`
- **THEN** the produce fails with a topic authorization error

#### Scenario: A principal cannot read a topic it does not consume
- **WHEN** a client authenticated as `billing` consumes `fleet.vehicle-commands` from the beginning
- **THEN** it fails with a topic authorization error and receives no record

#### Scenario: A principal cannot join another service's group
- **WHEN** a client authenticated as `contract` consumes `fleet.vehicle-events`, which it may read, with group `billing-service`
- **THEN** it fails with a group authorization error and the offsets of `billing-service` do not change

#### Scenario: ACL table is the whole truth
- **WHEN** the ACLs of the running broker are listed as `admin`
- **THEN** they are exactly the rows below (Write, Read, Create and Describe on topics; Read on groups), and no ACL
  names a wildcard or prefixed resource

| Principal | Write | Read | Group (read) | Create and describe |
|---|---|---|---|---|
| `fleet` | `fleet.vehicle-events` | `fleet.vehicle-commands` | `fleet-service` | `fleet.vehicle-commands`, `fleet.vehicle-events` |
| `contract` | `fleet.vehicle-commands`, `contract.contract-events` | `fleet.vehicle-events`, `billing.billing-events` | `contract-service` | the four topics |
| `billing` | `billing.billing-events` | `contract.contract-events` | `billing-service` | `contract.contract-events`, `billing.billing-events` |

### Requirement: Kafka credentials are required
The passwords of `admin`, `fleet`, `contract` and `billing` SHALL come from `.env` (`KAFKA_ADMIN_PASSWORD`,
`FLEET_KAFKA_PASSWORD`, `CONTRACT_KAFKA_PASSWORD`, `BILLING_KAFKA_PASSWORD`) with no default in compose or in the
Spring configuration. `.env.example` SHALL hold throwaway values.

#### Scenario: Password missing for compose
- **WHEN** `.env` lacks any one of the four variables and `scripts/infra.sh up` runs
- **THEN** it stops before starting any container with a message that names the missing variable

#### Scenario: Password missing for bootRun
- **WHEN** fleet-service starts with `bootRun` and `FLEET_KAFKA_PASSWORD` is set nowhere
- **THEN** Kafka refuses the service with a SASL authentication failure, because the unresolved `${FLEET_KAFKA_PASSWORD}` stays as literal text in the client settings; only compose names the missing variable

#### Scenario: Host processes authenticate
- **WHEN** the infrastructure runs and fleet-service, contract-service and billing-service run with `bootRun` and the
  repo `.env`
- **THEN** they connect to `localhost:${KAFKA_PORT}` with their own principal and the signing saga completes
