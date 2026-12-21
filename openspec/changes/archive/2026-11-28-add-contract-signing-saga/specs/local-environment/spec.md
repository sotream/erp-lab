## ADDED Requirements

### Requirement: Services in containers reach Kafka

The Kafka broker SHALL advertise an internal listener for containers next to the host listener, and fleet-service
and contract-service under `scripts/infra.sh up --app` SHALL connect to it and start only once Kafka is healthy.

#### Scenario: Saga messages flow in the full stack

- **WHEN** the full stack runs and a contract is signed
- **THEN** the fleet service receives the reservation command and the contract service receives the reply

## MODIFIED Requirements

### Requirement: Full stack includes Contracts

`scripts/infra.sh up --app` SHALL also start the contract service (on its own `contract` database, port
`CONTRACT_SERVICE_PORT`, default 8083) and the contract remote (port `CONTRACTS_MFE_PORT`, default 3003), and the shell
SHALL load the remote from its container. The full-stack test SHALL take an application approved by `credit`,
prepare a contract as `sales`, see its schedule, sign it, and cancel it before its start.

#### Scenario: Contract flow end to end

- **WHEN** the full-stack test runs against `scripts/infra.sh up --app`
- **THEN** `sales` prepares a draft from the approved application and its schedule has one row per month; signing it
  shows "Signed" and the vehicle is `LEASED`; cancelling it shows "Cancelled" and the vehicle is `IN_STOCK` again

#### Scenario: Contract data survives a restart

- **WHEN** the stack is stopped and started again
- **THEN** the contract and its schedule are still there
