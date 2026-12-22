<img src="docs/images/logo.svg" alt="" width="64" height="64">

# erp-lab

A training ERP for a car-leasing company. It is a playground for Spring Boot 4 microservices and Module Federation 2
microfrontends on a domain with real rules. It is not production software.

![erp-lab dashboard in the light theme: receivables, overdue, fleet utilisation, needs attention and upcoming installments](docs/screenshots/shell-home.png)

The UI has a light theme (default) and a dark one; the toggle is in the bar, and the system preference decides until you pick.

![The same dashboard in the dark theme](docs/screenshots/shell-home-dark.png)

![Invoice list with its KPI strip](docs/screenshots/billing-list.png)

## Modules

| Module | What it does | Guide |
| --- | --- | --- |
| Fleet | Vehicles, VIN, status, mileage, return inspection, vehicle swap, sale on buyout | [Fleet](docs/modules/fleet.md) |
| Customers and credit | Customers, lease applications, mock scoring, decisions | [Customers](docs/modules/customers.md) |
| Contracts | Lease calculator, contracts, payment schedule, closing, buyout | [Contracts](docs/modules/contracts.md) |
| Billing | Monthly invoices, payments, overdue, late fees, final invoice, swap and buyout invoices, credit notes | [Billing](docs/modules/billing.md) |

Four sagas tie them together: contract signing (scoring, reserve the vehicle, contract, schedule), vehicle return
(inspection, excess mileage, damages, final invoice, contract closed, vehicle back in stock or to service if damaged),
vehicle swap (both cars in one step, history on the contract, a swap invoice for excess km and damages) and vehicle
buyout (the car is sold to the lessee, a buyout invoice for the residual value and the voided principal, contract
closed).

## What it does

- Fleet: register vehicles, move their status, record mileage, return a car with an inspection, swap a car in the
  middle of a lease, mark a car sold when the lessee buys it out.
- Customers: lease applications, mock scoring, a decision.
- Contracts: calculator, the signing saga, cancel, early termination with a payoff, swap history, a buyout from the
  due date of the second-to-last installment.
- Billing: monthly invoices, payments, overdue invoices and late fees, fee waiver, a final invoice with excess km,
  damages and rent for a late return, a swap invoice, a buyout invoice, credit notes and a contract credit balance.
- UI: action forms open in dialogs, and become a bottom sheet on a phone.

![Architecture](docs/images/architecture.svg)

| | |
| --- | --- |
| ![Fleet list](docs/screenshots/fleet-list.png)<br>Fleet list | ![Swap a vehicle](docs/screenshots/swap-dialog.png)<br>Swap dialog |
| ![Application detail](docs/screenshots/application-detail.png)<br>Application with its scoring | ![Contract with vehicle swaps](docs/screenshots/contract-swaps.png)<br>Contract with its swap history |
| ![Buy out a vehicle](docs/screenshots/contract-buyout-dialog.png)<br>Buyout dialog on a signed contract | ![Buyout invoice](docs/screenshots/invoice-buyout.png)<br>Buyout invoice with its residual value |
| ![Overdue invoice](docs/screenshots/invoice-overdue.png)<br>Overdue invoice with late fees | ![Record payment on a phone](docs/screenshots/payment-sheet-phone.png)<br>Record a payment, 390 px phone viewport |

## Stack

- Backend: Java 25, Spring Boot 4, Spring Cloud Gateway, Postgres 19 (database per service), Flyway, Kafka, Keycloak, Redis (gateway sessions).
- Frontend: React shell and one remote per module, Module Federation 2, Rspack, pnpm workspace.
- Tests: JUnit 5, Testcontainers, Vitest, Playwright.

## Quick start

Prerequisites: Java 25, Node 26 (`nvm use`), Docker.

```bash
scripts/infra.sh up --app
```

This builds and starts everything in containers. If `.env` is missing, it first runs `scripts/init-env.sh`, which
creates `.env` with generated secrets. The shell opens on http://localhost:3000 and the gateway on
http://localhost:8080.

Read the dev password:

```bash
grep '^ERP_DEV_PASSWORD=' .env
```

To generate a password by hand:

```bash
openssl rand -base64 48 | tr -dc A-Za-z0-9 | head -c 32
```

Demo vehicles and customers are opt-in. After the services have started once, run:

```bash
scripts/infra.sh seed
```

For a full data set for both tenants (contracts, invoices, payments, overdue) use `scripts/seed-demo.sh` on a fresh
full stack instead; see [Development](docs/development.md).

Upgrading an older `.env`: run `scripts/init-env.sh --missing`, then `scripts/infra.sh stop` and `up`.

Coming from Postgres 17: run `scripts/infra.sh reset` once (it deletes the local data), then `up`. See
[Development](docs/development.md).

## Dev users

| User | Role |
| --- | --- |
| `sales` | `sales` |
| `credit` | `credit-officer` |
| `fleet` | `fleet-manager` |
| `accountant` | `accountant` |
| `admin` | `admin` |
| `beta-sales`, `beta-credit`, `beta-fleet`, `beta-accountant`, `beta-admin` | the same roles, tenant Beta Fleet |
| `no-tenant` | `sales`, but no tenant: sees "No access" |

All of them share the password `ERP_DEV_PASSWORD` from `.env`. See [Security](docs/security.md).

## Observability

```bash
scripts/infra.sh up --observability
```

This starts the app stack plus Prometheus, Tempo and Grafana. Grafana is on http://localhost:3300. Sign in as
`admin` with `GRAFANA_ADMIN_PASSWORD` from `.env`. See [ADR 0014](docs/adr/0014-observability.md).

## Stop and reset

```bash
scripts/infra.sh stop     # keeps the Postgres data
scripts/infra.sh reset    # also deletes the data
```

## Tests

`scripts/test-affected.sh` runs only the tests your change touches. The dev loop with hot reload is in
[Development](docs/development.md).

## Tenancy

Users belong to one tenant: "Acme Leasing" (`acme`, the five users above) or "Beta Fleet" (`beta`, the `beta-*` users).
The tenant is a `tenant_id` user attribute in Keycloak, sent as a token claim. The gateway checks it on every `/api`
call (403 if missing or unknown), shows it in `/api/me` and the shell, and passes it to services as `X-Tenant-Id`.
Every service isolates its data per tenant with Postgres row-level security, and events carry `tenantId`.
Tenants are rows of a `tenant` table in the gateway's database, not configuration. A tenant's admin edits the tenant
name, accent colour (a preset or any colour, adjusted to stay readable) and logo initials under Settings in the shell, through
`GET/PUT /api/tenants/{id}` (admin only, own tenant only, 403 otherwise). A new tenant is created with
`scripts/tenant-add.sh <id> "<Name>" <admin-username>` ([development](docs/development.md#add-a-tenant)). A dev stack from
before tenancy phase 3 has Kafka messages without `tenantId`: reset it once
([how](docs/development.md#old-kafka-messages-without-a-tenant)). See [ADR 0023](docs/adr/0023-tenant-model.md),
[0024](docs/adr/0024-tenant-data-isolation.md), [0026](docs/adr/0026-tenant-in-events.md) and [0027](docs/adr/0027-tenant-registry.md).

## Docs

- [Domain](docs/domain.md), [Architecture](docs/architecture.md), [Development](docs/development.md),
  [Security](docs/security.md), [Accessibility](docs/accessibility.md)
- Module guides: [Fleet](docs/modules/fleet.md), [Customers](docs/modules/customers.md),
  [Contracts](docs/modules/contracts.md), [Billing](docs/modules/billing.md)
- Event catalog: [`docs/events/`](docs/events/), one example payload per event.

### ADRs

Decisions that outlive one change, in [`docs/adr/`](docs/adr/):

- [0001: Java 25 and Spring Boot 4](docs/adr/0001-java-25-spring-boot-4.md)
- [0002: One Postgres database per service](docs/adr/0002-one-postgres-database-per-service.md)
- [0003: Runtime remote manifest](docs/adr/0003-runtime-remote-manifest.md)
- [0004: Same-origin API proxy](docs/adr/0004-same-origin-api-proxy.md)
- [0005: BFF through the gateway](docs/adr/0005-bff-through-the-gateway.md)
- [0006: Lease pricing](docs/adr/0006-lease-pricing.md)
- [0007: Contrast floor, screen titles and focus](docs/adr/0007-contrast-floor-screen-titles-focus.md)
- [0008: Transactional outbox and idempotent consumers](docs/adr/0008-transactional-outbox-and-idempotent-consumers.md)
- [0009: Contract signing saga orchestration](docs/adr/0009-contract-signing-saga-orchestration.md)
- [0010: Keycloak on the app origin](docs/adr/0010-keycloak-on-the-app-origin.md)
- [0011: Service-to-service calls with client credentials](docs/adr/0011-service-to-service-calls-with-client-credentials.md)
- [0012: Vehicle return saga](docs/adr/0012-vehicle-return-saga.md)
- [0013: Shared messaging library](docs/adr/0013-shared-messaging-library.md)
- [0014: Observability](docs/adr/0014-observability.md)
- [0015: Kafka authentication](docs/adr/0015-kafka-authentication.md)
- [0016: Rent for a late return](docs/adr/0016-rent-for-a-late-return.md)
- [0017: Payoff for an early termination](docs/adr/0017-early-termination-payoff.md)
- [0018: Credit notes and the contract credit balance](docs/adr/0018-credit-notes-and-contract-balance.md)
- [0019: Action forms in dialogs](docs/adr/0019-action-forms-in-dialogs.md)
- [0020: Vehicle swap](docs/adr/0020-vehicle-swap.md)
- [0021: Swap price band on the lease price](docs/adr/0021-swap-price-band-on-lease-price.md)
- [0022: Vehicle buyout](docs/adr/0022-vehicle-buyout.md)
- [0023: Tenant model](docs/adr/0023-tenant-model.md)
- [0024: Tenant data isolation](docs/adr/0024-tenant-data-isolation.md)
- [0025: System login for cross-tenant work](docs/adr/0025-system-login.md)
- [0026: The tenant travels in the event](docs/adr/0026-tenant-in-events.md)
- [0027: Tenant registry in the gateway](docs/adr/0027-tenant-registry.md)

## How work is done

Every change is an OpenSpec change with specs and tasks, see [`openspec/`](openspec/).

## License

[MIT](LICENSE). The Inter font in `frontend/packages/tokens/fonts/` keeps its own OFL license.
