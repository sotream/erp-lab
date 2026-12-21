## Why

A signed contract has a binding payment schedule, but nothing turns it into invoices, records what the customer pays
or charges for late payment. Billing is the fourth module in `docs/domain.md` (scenario 2, monthly billing) and the
last one without a service or a remote. The signing saga now gives a reliable "contract signed" moment to start from.

## What Changes

- contract-service publishes `ContractSigned` when a contract becomes `SIGNED` and `ContractCancelled` when a `SIGNED`
  contract is cancelled before its start, through its outbox, on a new topic keyed by contract id. Payloads carry
  only ids.
- contract-service lets a new service role `billing-service` read one contract (`GET /api/contracts/{id}`).
- New `billing-service` (Spring Boot, own `billing` database, port 8084). It consumes the contract events
  idempotently, fetches the payment schedule from contract-service with its own service token (client credentials,
  new confidential Keycloak client `erp-billing`), and keeps one invoice per schedule row.
- A daily job (00:05 Europe/Berlin, also once at startup) issues invoices 14 days before their due date, marks unpaid
  invoices overdue the day after the due date and charges late fees: a one-off 10.00 plus 0.05 % of the unpaid
  amount per completed overdue day (charged the next morning), capped at 10 % of the invoice amount. Running it
  twice changes nothing. Only schedule rows are invoiced; the down payment and the residual value are not.
- A cancelled contract voids its invoices that are not issued yet.
- An `accountant` or `admin` records payments (amount, date) on an issued or overdue invoice; partial payments are
  allowed, overpayment is 422. `sales`, `credit-officer`, `accountant` and `admin` read invoices.
- Gateway route `/api/billing/**`.
- New `billing` remote (port 3004) under `/billing`: invoice list with status filter and pager, invoice detail with
  payments and late fees, and the record-payment form. A new `receipt` icon for its navigation entry.
- Compose services, realm client and URIs, `.env.example`, `scripts/infra.test.sh` and `frontend/stack-e2e` cover
  Billing. `docs/modules/billing.md`, `docs/events/ContractSigned.json` and `ContractCancelled.json`, and ADR 0011
  (service-to-service calls with client credentials).

Out of scope, first follow-up first: waiving fees (and recalculating fees after a payment recorded more than a day
late), the final invoice of the vehicle-return saga, invoicing the down payment or the residual value, invoice
numbering for customers, dunning letters, reminders or emails, refunds and credit notes, reversing or editing a
payment, payment imports from a bank, events published by billing-service, invoices for contracts signed before this
change, taxes, README and screenshots (deferred by the owner until development is finished).

## Capabilities

### New Capabilities

- `billing`: invoices from signed contracts, voiding on cancel, the daily issue and overdue job, payments, finding
  invoices, roles.
- `late-fees`: when late fees accrue and stop, the formula, the cap and the rounding.
- `billing-ui`: the billing remote's screens.

### Modified Capabilities

- `contracts`: contract events for Billing and read access for the billing service account.
- `role-access`: the `billing-service` service role, held by no user.
- `api-gateway`: route for the billing service.
- `local-environment`: the full stack includes the billing service and remote.
- `accessibility`: the Billing screens and states are audited.
- `ui-icons`: a `receipt` icon for Billing.

## Impact

- New: `services/billing-service`, `frontend/remotes/billing`, `docs/modules/billing.md`, `docs/events/Contract*.json`,
  `docs/adr/0011-*.md`.
- Existing local `.env` files need the new `ERP_BILLING_CLIENT_SECRET` line (compose refuses to start without it).
- Changed: `services/contract-service` (outbox event type, topic, publish on signed and cancel, security matcher),
  gateway routes, `infra/keycloak/realm-erp-lab.json` (client, service account, role, 3004 URIs),
  `docker-compose.yml`, `.env.example`, `frontend/shell/public/remotes.json`, `frontend/package.json` (`dev`),
  `frontend/packages/icons`, `scripts/infra.test.sh`, `frontend/stack-e2e`, `docs/architecture.md`,
  `docs/domain.md`, `docs/security.md`, `docs/development.md`, `docs/modules/contracts.md`.
- No new libraries: `spring-boot-starter-oauth2-client` is already in the catalog. `scripts/test-affected.sh` and
  `settings.gradle.kts` pick up the new service and remote by directory, so they do not change.
- Depends on `add-contract-signing-saga` (this branch is based on it).
