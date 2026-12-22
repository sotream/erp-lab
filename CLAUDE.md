# erp-lab

Training project: an ERP for a car-leasing company. The goal is to practice Spring Boot microservices and
Module Federation microfrontends on a domain with real rules. It is not production software.

## Domain in one screen

| Module | Owns | Service | Remote |
| --- | --- | --- | --- |
| Fleet | vehicles, VIN, status (in stock, leased, in service, sold), mileage, return inspection | `fleet-service` | `fleet-mfe` |
| Customers + Credit | customers (person/company), lease application, mock scoring, decision | `customer-service` | `customer-mfe` |
| Contracts | calculator (term, down payment, residual value, km limit), contract, payment schedule, closing | `contract-service` | `contract-mfe` |
| Billing | monthly invoices, payments, overdue, late fees, final invoice | `billing-service` | `billing-mfe` |

Sagas: contract signing (scoring, reserve vehicle, contract, schedule; rejection or cancel releases the vehicle),
vehicle return (inspection, excess mileage, damages, final invoice, contract closed, vehicle back in stock, or in
service when damaged), vehicle swap (old car freed, replacement leased on the same contract, swap invoice if
charges), vehicle buyout (sell vehicle, buyout invoice, contract closed; a return or swap first rejects it).
Out of scope: multi-currency, taxes, double-entry accounting, real scoring, insurance, resale, BI, HR.

## Stack

- Backend: Java 25, Spring Boot 4, Spring Cloud Gateway, Postgres (database per service), Redis (gateway sessions and rate limits), Flyway, Kafka with
  transactional outbox and idempotent consumers, Keycloak (OIDC), JUnit 5 + Testcontainers.
- Frontend: React shell + one remote per module, Module Federation 2 + Rspack, pnpm workspace.
- Money: `BigDecimal`, EUR only.
- Toolchain pins: `.sdkmanrc` (Java), `.nvmrc` (Node), `packageManager` in `frontend/package.json` (pnpm).

## Layout

```
services/    Gradle multi-project: gateway + one service per module + `messaging` (shared library)
frontend/    pnpm workspace: shell + remotes
infra/       Postgres init, Dockerfiles, nginx config
scripts/     infra.sh, test-affected.sh and their self-tests
docs/        domain, architecture, sagas, module guides, ADRs, screenshots
openspec/    specs and changes
```

## Commands

- Infra: `scripts/infra.sh up` (add `--app` for gateway and shell in containers), `stop`, `reset`, `seed` (opt-in demo data).
- Toolchain first: `nvm use` (Node 26) and Java 25 (`sdk env`, or `JAVA_HOME=$HOME/.sdkman/candidates/java/current`).
  The default Node on this machine is older and breaks Vitest.
- Tests: `scripts/test-affected.sh` runs only what your change touches. Do not run the full suite during
  development. `--full` is for the end of a change and for CI.

## How work happens

- No code without an OpenSpec change in `openspec/changes/`. Specs hold testable scenarios; `tasks.md` holds one
  task per commit, each tagged with the model that does it.
- Loop: propose, spec review, tests first (written from specs, red), implement, code review, verify, archive.
- Tests written by the tester role are not edited by implementers. If one looks wrong, stop and escalate.
- Decisions that outlive one change go into `docs/adr/`.
- Branch per change, PR into `main`. Only the owner merges.
- Conventional Commits (`feat:`, `fix:`, `docs:`, `test:`, `chore:`), one commit per task.
- Code, commits and docs are in English.
- Whoever changes behavior updates the docs in the same change.

Role agents live in `.claude/agents/`. Area rules live in `.claude/rules/` and load for the files you touch.
