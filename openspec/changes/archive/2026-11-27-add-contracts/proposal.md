# Proposal

## Why

An approved application is a promise, not a lease. The company needs to price the lease (monthly payment for the
term, down payment, residual value and yearly kilometres), turn the approved application into a contract, and show
the customer the payment schedule. Billing (next changes) charges from that schedule, and the signing saga (the
change after this one) activates the contract and reserves the car. This change builds the contract foundation; the
saga gets its own change.

## What Changes

- New `contract-service` (Spring Boot, own `contract` database, port 8083):
  - **Calculator**: a quote for a list price, down payment, term, residual value and kilometres per year, with the
    monthly payment from a fixed annual rate and the full payment schedule. Nothing is stored.
  - **Contracts**: a `sales` user prepares a draft contract from an `APPROVED` application (read from the customer
    service with the caller's identity). The draft stores the terms, the vehicle and customer snapshot and its
    payment schedule. One contract per application. A draft can be cancelled.
- Permissions: `sales` prepares and cancels drafts; `sales`, `credit-officer` and `accountant` read; `fleet-manager`
  none; `admin` everything.
- The gateway routes `/api/contracts/**` and `/api/quotes` to the service.
- New `contracts` remote (port 3003) in the shell under `/contracts`: calculator, contract list, draft from an
  approved application, contract detail with schedule, cancel. The customer remote's approved application gets a
  "Prepare contract" link.
- Compose, realm redirect URIs, infra and browser full-stack tests, screenshots and docs.
- Not in scope (next change `add-contract-signing-saga`): signing, activating, reserving or releasing the vehicle,
  Kafka and the outbox. Also not here: billing, closing at return, early termination, changing a draft's terms
  (cancel and prepare again).

## Capabilities

### New Capabilities

- `lease-calculator`: quotes and payment schedules.
- `contracts`: draft contracts from approved applications, cancelling, finding, permissions.
- `contracts-ui`: the contract remote's screens.

### Modified Capabilities

- `customers-ui`: "Prepare contract" on approved applications.
- `api-gateway`: routes for the contract service.
- `local-environment`: the full stack includes the contract service and remote.
- `ui-screenshots`: the contract screens are captured.

## Impact

- New: `services/contract-service`, `frontend/remotes/contracts`, `docs/modules/contracts.md`.
- Changed: gateway routes, customers remote (one link), shell `remotes.json`, compose, realm, `.env.example`,
  `scripts/infra.test.sh`, `frontend/stack-e2e`, screenshots, `docs/security.md`, `docs/domain.md`, README.
- No new libraries.
