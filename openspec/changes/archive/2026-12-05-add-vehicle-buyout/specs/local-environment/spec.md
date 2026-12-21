## ADDED Requirements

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
