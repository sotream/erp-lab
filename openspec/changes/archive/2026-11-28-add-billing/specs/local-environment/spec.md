## ADDED Requirements

### Requirement: Full stack includes Billing

`scripts/infra.sh up --app` SHALL also start the billing service (on its own `billing` database, port
`BILLING_SERVICE_PORT`, default 8084, reaching Kafka, Keycloak and the contract service inside the network) and the
billing remote (port `BILLING_MFE_PORT`, default 3004), and the shell SHALL load the remote from its container.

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
