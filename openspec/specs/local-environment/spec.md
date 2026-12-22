# local-environment Specification

## Purpose
Lets a developer start, stop and reset all local infrastructure that erp-lab services need with one command each.

## Requirements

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

### Requirement: Full stack includes Fleet
`scripts/infra.sh up --app` SHALL also build and start the fleet service (using the `fleet` database) and the Fleet
remote, each healthy before the command returns. The fleet service SHALL be reachable through the gateway and the
shell origin, and the Fleet remote SHALL serve its `mf-manifest.json` on `FLEET_MFE_PORT` (default 3001).

#### Scenario: Fleet through the shell
- **WHEN** the developer runs `scripts/infra.sh up --app`
- **THEN** `GET /api/fleet/vehicles` on the shell port returns 200 with a JSON page
- **AND** `GET /mf-manifest.json` on the Fleet remote port returns 200

#### Scenario: Remote assets load cross-origin
- **WHEN** a request for the Fleet remote's `mf-manifest.json` carries `Origin: http://localhost:3000`
- **THEN** the response allows that origin with `Access-Control-Allow-Origin`

#### Scenario: Fleet data survives a restart
- **WHEN** a vehicle is registered through the shell origin, and the developer runs `scripts/infra.sh stop` then
  `scripts/infra.sh up --app`
- **THEN** the vehicle is still listed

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

### Requirement: End-to-end sign-in in the full stack
With `scripts/infra.sh up --app`, a real browser SHALL be able to sign in on the shell origin as a dev user, use
Fleet according to the user's role, and sign out.

#### Scenario: Fleet manager round trip
- **WHEN** a browser signs in as `fleet`, registers a vehicle in Fleet, and signs out
- **THEN** the vehicle is listed for the next signed-in user and `/api/me` is 401 after sign-out

#### Scenario: Sales is read-only end to end
- **WHEN** a browser signs in as `sales` and opens Fleet
- **THEN** vehicles are listed and no write control is shown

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

### Requirement: Full stack runs the vehicle return

`scripts/infra.sh up --app` SHALL give the billing service the fleet service's address inside the network, so the
return saga runs end to end in containers: Fleet records the return, contract-service orchestrates, Billing reads the
contract and the return with its service token and replies on `billing.billing-events`.

#### Scenario: Return through the shell

- **WHEN** the full-stack test signs a contract that starts today (Berlin), and `fleet` records a return through the
  shell with an odometer above the handover mileage and one damage
- **THEN** within 60 seconds the contract is `CLOSED` with a `finalInvoiceId`, the vehicle is `IN_SERVICE` (the return
  recorded a damage) with the new mileage and no holder, the return is `COMPLETED`, and `accountant` reads a `FINAL`
  invoice for the contract whose amount is the damage plus the excess charge plus the early-termination part: every
  installment is voided, so the remaining principal is the financed amount minus the residual value, plus 3 % (with
  the test's 28990.00 car, 8000.00 down, 30 % residual and 1350 km driven: 365.00 + 12293.00 + 368.79 = 13026.79)

#### Scenario: Return before the start through the shell

- **WHEN** the full-stack test signs a contract that starts tomorrow and `fleet` records a return
- **THEN** the answer is 409 and the vehicle stays `LEASED`

#### Scenario: Return roles through the shell

- **WHEN** `sales` records a return and `fleet` lists invoices through the shell
- **THEN** both answers are 403

#### Scenario: Browser flow

- **WHEN** in the browser `fleet` records a return with a damage on the vehicle detail and then `accountant` opens
  the contract's invoices
- **THEN** the vehicle detail announces "Vehicle sent to service" and the accountant sees a "Final" invoice

#### Scenario: From the closed contract to its final invoice

- **WHEN** in the browser `accountant` opens the closed contract in Contracts and follows its "Final invoice" link
- **THEN** the Billing remote shows that final invoice

### Requirement: Observability profile

`scripts/infra.sh up --observability` SHALL start the full app stack plus Prometheus, Tempo and Grafana and return when
all are healthy. Without that flag none of the three SHALL start. Their host ports SHALL come from `.env`
(`PROMETHEUS_PORT`, `TEMPO_PORT`, `GRAFANA_PORT`, defaults 9090, 3200, 3300) and SHALL be bound to loopback only.
`stop` and `reset` SHALL remove them too.

#### Scenario: Started with the flag

- **WHEN** a developer runs `scripts/infra.sh up --observability`
- **THEN** the app stack, Prometheus, Tempo and Grafana are running and healthy

#### Scenario: Not started without the flag

- **WHEN** a developer runs `scripts/infra.sh up` or `scripts/infra.sh up --app`
- **THEN** no Prometheus, Tempo or Grafana container runs

#### Scenario: Loopback only

- **WHEN** the compose configuration is rendered with default ports
- **THEN** Prometheus publishes 9090, Tempo 3200 and Grafana 3300, each on `127.0.0.1` only

#### Scenario: Stop removes them

- **WHEN** the observability stack runs and the developer runs `scripts/infra.sh stop`
- **THEN** no container of the compose project remains

### Requirement: Prometheus scrapes every backend process

Prometheus SHALL scrape `/actuator/prometheus` of the gateway and of every service inside the compose network.

#### Scenario: Targets up

- **WHEN** the observability stack has run for one scrape interval
- **THEN** Prometheus reports five targets (gateway, fleet-service, customer-service, contract-service,
  billing-service), all up

#### Scenario: Outbox gauge per service

- **WHEN** Prometheus is queried for `erp_outbox_unsent`
- **THEN** it returns one series each for fleet-service, contract-service and billing-service

### Requirement: Grafana starts provisioned

Grafana SHALL start after Prometheus and Tempo are healthy, with a Prometheus and a Tempo data source and one dashboard, "erp-lab", with panels for HTTP
request rate, latency and errors per service, Kafka consumer lag, outbox backlog, contracts in `SIGNING` and
`RETURNING`, and overdue invoices. Sign-up and update checks SHALL be off.

#### Scenario: Dashboard provisioned

- **WHEN** the observability stack is healthy and the Grafana API is asked for the dashboard with uid `erp-lab`
  with the admin credentials from `.env`
- **THEN** the dashboard exists and has a panel for each of the seven topics above

#### Scenario: Data sources provisioned

- **WHEN** the Grafana API lists the data sources
- **THEN** a Prometheus and a Tempo data source exist and their health checks pass

### Requirement: Traces reach Tempo

With the observability profile, the gateway and every service SHALL export their spans to Tempo. Without it they SHALL
not try to export.

#### Scenario: Trace of a request through the shell

- **WHEN** the infra self-check calls `GET /api/fleet/vehicles` on the shell origin as a signed-in user with a
  `traceparent` of trace id T
- **THEN** within 30 seconds Tempo returns trace T with spans of the services `gateway` and `fleet-service`
- **AND** the gateway's JSON log has an access line with trace id T

#### Scenario: App stack without the profile

- **WHEN** the stack runs with `scripts/infra.sh up --app`
- **THEN** no service logs a trace export error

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

### Requirement: Local secrets are generated
`scripts/init-env.sh` SHALL create `.env` from `.env.example`. Every key whose name ends in `_PASSWORD` or `_SECRET`
SHALL get a new random value of 32 characters drawn from letters and digits only, different for each key and on
each run. Every other key, comment and blank line SHALL be copied as it is, in the same order. `.env` SHALL be
readable and writable by its owner only (mode 600). `.env.example` SHALL keep its throwaway values.

#### Scenario: First setup
- **WHEN** there is no `.env` and a developer runs `scripts/init-env.sh`
- **THEN** `.env` exists, has every key of `.env.example` once and in the same order, the command exits 0, and no
  temporary file is left in the repo root

#### Scenario: Secrets are random letters and digits
- **WHEN** `scripts/init-env.sh` has created `.env`
- **THEN** every key ending in `_PASSWORD` or `_SECRET` has a 32-character value of `A-Z`, `a-z` and `0-9` only,
  no two of them are equal, and none equals its value in `.env.example`

#### Scenario: Other keys copied
- **WHEN** `scripts/init-env.sh` has created `.env`
- **THEN** every key that does not end in `_PASSWORD` or `_SECRET` (for example `KEYCLOAK_ADMIN`, `SHELL_PORT`,
  `ERP_RATE_LIMIT_WRITES_PERIOD`) has exactly its `.env.example` value

#### Scenario: New values on every run
- **WHEN** `scripts/init-env.sh` runs twice, with `.env` removed in between
- **THEN** each generated key has a different value the second time

#### Scenario: Owner-only file
- **WHEN** `scripts/init-env.sh` has created `.env`, whatever the caller's umask
- **THEN** the mode of `.env` is 600

#### Scenario: openssl absent
- **WHEN** there is no `.env`, `openssl` is not on `PATH`, and a developer runs `scripts/init-env.sh`
- **THEN** the command exits non-zero with a message that names `openssl`, creates no `.env`, leaves no temporary
  file in the repo root and prints no generated value

#### Scenario: No temporary file after a failure
- **WHEN** `scripts/init-env.sh` fails after it started writing (for example `.env` appears before it is created)
- **THEN** no temporary file is left in the repo root

### Requirement: An existing .env is never overwritten
Without `--missing`, `scripts/init-env.sh` SHALL leave an existing `.env` untouched, print a message on stderr that
names `--missing`, and exit non-zero. Any other argument SHALL print the usage on stderr and exit non-zero without
touching `.env`.

#### Scenario: Refused when .env exists
- **WHEN** `.env` exists and a developer runs `scripts/init-env.sh`
- **THEN** the command exits non-zero, stderr says `.env` exists and names `--missing`, and `.env` is byte for byte
  unchanged

#### Scenario: Concurrent create does not clobber
- **WHEN** `.env` does not exist when `scripts/init-env.sh` starts but another process creates it before the script
  puts its own `.env` in place
- **THEN** the command exits non-zero, the other process's `.env` is byte for byte unchanged, and no temporary file
  is left in the repo root

#### Scenario: Unknown argument
- **WHEN** a developer runs `scripts/init-env.sh --force`
- **THEN** the command prints the usage on stderr, exits non-zero, and creates or changes no `.env`

### Requirement: Missing keys are added to an older .env
`scripts/init-env.sh --missing` SHALL append to `.env` only the keys that `.env.example` has and `.env` lacks, in
their `.env.example` order, generating values for the `_PASSWORD` and `_SECRET` ones and copying the others. It SHALL
not change, reorder or remove any line already in `.env`, and SHALL leave `.env` with mode 600.
With nothing missing
it SHALL change nothing and exit 0. Without an `.env` it SHALL exit non-zero and tell the developer to run the script
without `--missing`.

#### Scenario: Older .env without the Kafka keys
- **WHEN** `.env` has every key except `KAFKA_ADMIN_PASSWORD`, `FLEET_KAFKA_PASSWORD`, `CONTRACT_KAFKA_PASSWORD` and
  `BILLING_KAFKA_PASSWORD`, and a developer runs `scripts/init-env.sh --missing`
- **THEN** the old lines of `.env` are unchanged at its start, the four keys follow once each with generated
  32-character letters-and-digits values, and the command exits 0

#### Scenario: Missing plain key copied
- **WHEN** `.env` lacks `GRAFANA_PORT` and `GRAFANA_ADMIN_PASSWORD` and a developer runs `scripts/init-env.sh --missing`
- **THEN** `GRAFANA_PORT` is appended with its `.env.example` value and `GRAFANA_ADMIN_PASSWORD` with a generated one

#### Scenario: Values the developer set are kept
- **WHEN** `.env` sets `POSTGRES_PASSWORD=my-own` and `SHELL_PORT=3010` and a developer runs
  `scripts/init-env.sh --missing`
- **THEN** `.env` still has `POSTGRES_PASSWORD=my-own` and `SHELL_PORT=3010`, each once

#### Scenario: Nothing missing
- **WHEN** `.env` already has every key of `.env.example` and a developer runs `scripts/init-env.sh --missing`
- **THEN** `.env` is byte for byte unchanged and the command exits 0

#### Scenario: No .env to upgrade
- **WHEN** there is no `.env` and a developer runs `scripts/init-env.sh --missing`
- **THEN** the command exits non-zero, says to run `scripts/init-env.sh` without `--missing`, and creates no `.env`

#### Scenario: Upgrade tightens the mode
- **WHEN** `.env` has mode 644 and lacks one key, and a developer runs `scripts/init-env.sh --missing`
- **THEN** the mode of `.env` is 600 afterwards

### Requirement: Upgrade warns about database passwords
When `scripts/init-env.sh --missing` appends `POSTGRES_PASSWORD` or a key ending in `_DB_PASSWORD`, it SHALL warn on
stderr, naming those keys but not their values, that an existing Postgres volume keeps its old passwords until
`scripts/infra.sh reset` or an `ALTER ROLE`.

#### Scenario: Database password appended
- **WHEN** `.env` lacks `BILLING_DB_PASSWORD` and a developer runs `scripts/init-env.sh --missing`
- **THEN** `BILLING_DB_PASSWORD` is appended with a generated value, stderr names `BILLING_DB_PASSWORD` and says an
  existing Postgres volume needs `scripts/infra.sh reset` or an `ALTER ROLE`, and the value appears in neither stdout
  nor stderr

#### Scenario: No warning without a database password
- **WHEN** `.env` lacks only the four Kafka passwords and a developer runs `scripts/init-env.sh --missing`
- **THEN** stderr carries no Postgres warning

### Requirement: Secret values are never printed
`scripts/init-env.sh` SHALL never write a generated or existing secret value to stdout or stderr, in any mode or
error path. It MAY print key names.

#### Scenario: Output of a first setup
- **WHEN** `scripts/init-env.sh` creates `.env`
- **THEN** none of the generated values in `.env` appears in the command's stdout or stderr

#### Scenario: Output of an upgrade
- **WHEN** `scripts/init-env.sh --missing` appends generated keys
- **THEN** stdout names the appended keys and contains none of their values, and no value already in `.env` appears
  in stdout or stderr

### Requirement: The first start creates .env with generated secrets
When `.env` is missing, `scripts/infra.sh` SHALL create it through `scripts/init-env.sh` before it runs any Compose
command, so a fresh checkout never starts on the throwaway values of `.env.example`. When `.env` exists,
`scripts/infra.sh` SHALL not touch it.

#### Scenario: Up without .env
- **WHEN** there is no `.env` and a developer runs `scripts/infra.sh up`
- **THEN** `.env` exists with mode 600 and generated values for every `_PASSWORD` and `_SECRET` key before the first
  Compose command runs

#### Scenario: Up with an existing .env
- **WHEN** `.env` exists and a developer runs `scripts/infra.sh up`, `stop` or `reset`
- **THEN** `.env` is byte for byte unchanged

### Requirement: Postgres runs version 19
The local Postgres SHALL be major version 19. The integration tests of every service SHALL run against the same
Postgres image and tag as the local stack.

#### Scenario: Fresh start on 19
- **WHEN** a project with no Postgres volume runs `scripts/infra.sh up`
- **THEN** Postgres reports server version 19 and the service databases exist, each owned by its own login

#### Scenario: Tests use the stack's image
- **WHEN** the Postgres image of the compose file is compared with the Postgres image of each service's tests
- **THEN** they are the same image and tag, and no test names another Postgres tag

### Requirement: Old Postgres 17 data is refused
A Postgres volume that holds Postgres 17 data SHALL NOT be started as an empty Postgres 19 database, and SHALL NOT be
changed by the attempt. `scripts/infra.sh reset` followed by `scripts/infra.sh up` SHALL start Postgres 19 on an
empty volume.

#### Scenario: Old volume refused
- **WHEN** the project's Postgres volume holds Postgres 17 data and the developer runs `scripts/infra.sh up`
- **THEN** the command exits non-zero, the Postgres container exits non-zero and its log says the data is from an
  older Postgres, and no file in the volume is added, removed or changed (the image may create the empty directories `19/docker`)

#### Scenario: Reset, then start on 19
- **WHEN** the developer runs `scripts/infra.sh reset` on that project and then `scripts/infra.sh up`
- **THEN** Postgres reports server version 19 and the service databases exist and are empty

### Requirement: Demo data on request
`scripts/infra.sh seed` SHALL insert a fixed set of demo vehicles into `fleet` and demo customers into `customer`:
10 vehicles with VINs starting `SEED` and 6 customers with emails ending `@seed.example.com`. It SHALL run only when
called, SHALL insert each demo row at most once, SHALL keep every other row, SHALL fail unless every demo row is
present afterwards, and SHALL print no value from `.env`.

#### Scenario: Seed a fresh stack
- **WHEN** the services have started once on empty databases and the developer runs `scripts/infra.sh seed`
- **THEN** the command exits zero and a signed-in fleet user lists these vehicles (VIN, make, model, status):
  - `SEED0000000000001` Volkswagen Golf, in stock
  - `SEED0000000000002` Skoda Octavia, in stock
  - `SEED0000000000003` BMW 320d, in stock
  - `SEED0000000000004` Audi A4, in stock
  - `SEED0000000000005` Toyota Corolla, in stock
  - `SEED0000000000006` Renault Clio, in stock
  - `SEED0000000000007` Tesla Model 3, in stock
  - `SEED0000000000008` Ford Focus, in service
  - `SEED0000000000009` Opel Astra, in service
  - `SEED0000000000010` Mercedes-Benz C 200, sold
- **AND** a signed-in sales user lists these customers (name, kind, email):
  - Anna Becker, person, `anna.becker@seed.example.com`
  - Jonas Weber, person, `jonas.weber@seed.example.com`
  - Maria Schmidt, person, `maria.schmidt@seed.example.com`
  - Lukas Fischer, person, `lukas.fischer@seed.example.com`
  - Nordlicht Logistik GmbH, company, registration `HRB 10101`, `nordlicht@seed.example.com`
  - Rheinblick Bau AG, company, registration `HRB 20202`, `rheinblick@seed.example.com`

#### Scenario: Seed twice
- **WHEN** the developer runs `scripts/infra.sh seed` a second time
- **THEN** the command exits zero and every demo vehicle and customer exists exactly once

#### Scenario: Seed keeps other data
- **WHEN** a vehicle and a customer were created through the app before `scripts/infra.sh seed` runs
- **THEN** both still exist unchanged next to the demo rows

#### Scenario: Seed before the services ran
- **WHEN** the service databases have no tables yet (only `scripts/infra.sh up` since the last reset) and the
  developer runs `scripts/infra.sh seed`
- **THEN** the command exits non-zero with a message that the services must start once first, no table is
  created, and no row is inserted in either database

#### Scenario: Seed with the stack stopped
- **WHEN** no Postgres container of the project runs and the developer runs `scripts/infra.sh seed`
- **THEN** the command exits non-zero with a message to start the stack first

#### Scenario: Demo rows are valid through the app
- **WHEN** the demo data is seeded
- **THEN** each demo vehicle and customer reads back through the gateway with the fields listed above, and a demo
  in-stock vehicle accepts a status change to in service through the app

#### Scenario: No seed without the command
- **WHEN** the developer runs `scripts/infra.sh reset` and `scripts/infra.sh up --app` without `seed`
- **THEN** the service databases hold no vehicle and no customer

#### Scenario: No secret in the seed output
- **WHEN** `scripts/infra.sh seed` runs, with success or with the refusal before the services ran
- **THEN** its stdout and stderr contain no value of a `*_PASSWORD` or `*_SECRET` key from `.env`

### Requirement: Full stack runs the vehicle swap

`scripts/infra.sh up --app` SHALL run the swap end to end in containers: Fleet swaps the vehicles, contract-service
applies the swap and announces it, and Billing reads the contract and the swap with its service token and issues the
swap invoice.

#### Scenario: Swap through the shell

- **WHEN** the full-stack test signs a contract that starts today (Berlin) and `fleet` swaps its vehicle through the
  shell for an in-stock vehicle within the price band, with an odometer 500 km above the handover mileage and one
  damage of 420.00
- **THEN** the old vehicle is `IN_SERVICE` with no holder, the replacement is `LEASED` for the contract, within 60
  seconds the contract's vehicle is the replacement with one swap in its history, and `accountant` reads one `SWAP`
  invoice for the contract with amount 420.00 (500 km are within the first month's allowance)

#### Scenario: Swap roles and band through the shell

- **WHEN** `sales` swaps a vehicle, and `fleet` swaps to a vehicle 20 % more expensive
- **THEN** the answers are 403 and 422

#### Scenario: Browser flow

- **WHEN** in the browser `fleet` swaps the vehicle from its detail and then `accountant` opens the contract's
  invoices
- **THEN** the detail shows "Vehicle swapped" and the accountant sees a "Swap" invoice

### Requirement: Full stack runs the vehicle buyout

`scripts/infra.sh up --app` SHALL run the buyout end to end in containers: contract-service orders the sale, Fleet
sells the car, Billing reads the contract with its service token and issues the buyout invoice, and the contract
closes. The test SHALL move a signed contract into its buyout window by rewriting its dates in the test project's own
databases (`erp-lab-test`), never in the dev project.

#### Scenario: Buyout through the shell

- **WHEN** the full-stack test signs a 36-month contract, shifts its start, schedule, invoices and lease start 35
  months into the past, and `sales` requests the buyout through the shell
- **THEN** within 60 seconds the contract is `CLOSED` with a `buyout` block and a `finalInvoiceId`, the vehicle is
  `SOLD` with `soldOn` today and no holder, and `accountant` reads one `BUYOUT` invoice whose `residualValue` is the
  contract's residual value

#### Scenario: Buyout refused through the shell

- **WHEN** `sales` requests the buyout of a contract outside its window, `fleet` requests one, and `fleet` records a
  return of the sold vehicle
- **THEN** the answers are 409, 403 and 409

#### Scenario: Browser flow

- **WHEN** in the browser `sales` opens a signed contract that starts today
- **THEN** the detail says "A buyout is possible from {date}." and offers no "Buy out vehicle"

### Requirement: Gateway database

The local stack SHALL provide a database and login `gateway`, created with the others on an empty data directory,
whose password is `GATEWAY_DB_PASSWORD`.

#### Scenario: Gateway database exists

- **WHEN** the stack starts on an empty data directory
- **THEN** database `gateway` exists, owned by login `gateway`, not connectable by the other service logins, and the
  gateway migrates it and serves the tenants `acme` and `beta`

### Requirement: Generated demo data for both tenants
`scripts/seed-demo.py` SHALL fill both demo tenants of a running full stack with freshly generated customers,
vehicles, applications, contracts and invoices, created through the public API so that the sagas run. For payment
history it SHALL move the dates of signed contracts into the past in the databases and restart `billing-service`.
It SHALL refuse a tenant that already has customers. It SHALL never print passwords.

#### Scenario: Seeding a fresh stack
- **WHEN** the script runs against a stack with no customers
- **THEN** each tenant has draft, signed, cancelled and closed contracts, and paid and overdue invoices

#### Scenario: Running it twice
- **WHEN** the script runs again
- **THEN** it exits non-zero and adds nothing
