# Proposal

## Why

A lease starts with a customer asking for a specific car. Today the ERP only knows vehicles: there is nowhere to
record who the customer is, what they ask for, or whether the company will finance them. The next change
(contracts and the signing saga) needs an approved application to start from, so customers and credit decisions
come first.

## What Changes

- New `customer-service` (Spring Boot, own `customer` database) with two areas:
  - **Customers**: register a person or a company, look them up, list and search them.
  - **Lease applications**: a customer applies for one in-stock vehicle with a term, a down payment and their
    income and obligations. A mock scoring rule scores it at once and decides: approved, rejected, or sent to
    review. A credit officer decides the applications in review, with a reason.
- The service checks the vehicle with `fleet-service` when the application is submitted and keeps a snapshot of it
  (VIN, make, model, list price). It does not reserve the vehicle; reservation is part of the contract saga.
- Permissions: `sales` registers customers and submits applications, `credit-officer` decides reviews, `sales`,
  `credit-officer` and `accountant` read, `fleet-manager` has no access, `admin` everything.
- The gateway routes `/api/customers/**` and `/api/applications/**` to the service.
- New `customer-mfe` remote (Module Federation, Dusk theme) in the shell under `/customers`, shown to the roles that
  may read: customer list and registration, customer detail with its applications, new application with a vehicle
  picker, the review queue and the application detail with score, reasons and the decision.
- Compose `app` profile, infra test, full-stack browser test, screenshots and docs cover the new module.
- Not in scope: editing or deleting customers, document uploads, real credit bureaus, withdrawing applications
  (the contract change adds cancellation), events on Kafka (the contract change adds the first ones), GDPR tooling.

## Capabilities

### New Capabilities

- `customers`: registering and finding persons and companies.
- `credit-applications`: lease applications, mock scoring, review decisions and their permissions.
- `customers-ui`: the customer remote's screens.

### Modified Capabilities

- `api-gateway`: routes for the customer service.
- `local-environment`: the full stack includes the customer service and remote.
- `ui-screenshots`: the customer screens are captured.

## Impact

- New: `services/customer-service`, `frontend/remotes/customers`, `docs/modules/customers.md`, Flyway migrations
  in the `customer` database (it already exists in the Postgres init).
- Changed: gateway routes, shell `remotes.json`, compose, `scripts/infra.test.sh`, `frontend/stack-e2e`,
  screenshots, `docs/security.md` role matrix, `docs/domain.md`, README.
- No new libraries beyond what fleet-service and the Fleet remote already use.
