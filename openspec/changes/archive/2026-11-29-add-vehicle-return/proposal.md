## Why

A signed contract never ends: there is no way to take a car back, charge excess mileage and damages, close the
contract and lease the car again. The vehicle-return saga is scenario 3 of `docs/domain.md` and the last saga the
domain defines; Fleet, Contracts and Billing now exist, so it can be built on the signing saga's outbox and
orchestrator.

## What Changes

- A `fleet-manager` or `admin` records the return inspection on a `LEASED` vehicle in the fleet remote: odometer
  reading (not below the recorded mileage) and 0 to 10 damage lines (description, amount up to 20 000.00). The return
  date is today in Europe/Berlin. A return is allowed from the lease start date on; before it the answer is 409.
  The vehicle's mileage takes the reading; the vehicle stays `LEASED` with its holder until the contract is closed.
- Fleet records the start date and the mileage at handover when it reserves a vehicle. **BREAKING (message)**:
  `ReserveVehicle` gains a `startDate` field; consumers ignore unknown fields, and Fleet accepts a command without it.
- contract-service orchestrates the saga: `VehicleReturned` from Fleet moves a `SIGNED` contract to the new status
  `RETURNING` and announces `ContractReturned` to Billing; `FinalInvoiceIssued` from Billing moves it to the new final
  status `CLOSED` and sends `ReleaseVehicle`, which puts the car back `IN_STOCK` with no holder.
- Billing reads the contract and the inspection (new fleet read for the `billing-service` role) with its existing
  service token and issues one final invoice: excess km (allowance = km per year × months of use / 12, every started
  month counts, 0.15 per km over it, no tolerance) plus the damages. It is due 14 days after issue, earns late fees
  like any invoice, and is `PAID` at once when it is 0.00. `SCHEDULED` installments due after the return date become
  `VOID`; issued ones stay as debt. Billing gets an outbox and publishes `FinalInvoiceIssued` on a new topic.
- Event payloads stay ids only: amounts, km and damage texts are read over REST, never sent through Kafka.
- UI: return form, return in progress and "back in stock" in Fleet; `Returning` and `Closed` (with a link to the final
  invoice) in Contracts; final invoices with their mileage and damage lines in Billing.
- ADR 0012 (vehicle-return saga), event catalog entries, module and architecture docs, full-stack tests.

Out of scope: waiving fees (separate follow-up), correcting or cancelling a recorded inspection, termination fees or
rent for a return after the term end, resale, insurance, photos or documents of damages, a return history per
vehicle, a dead-letter topic or timeout for a stuck saga, extracting the shared messaging module, README and
screenshots (deferred by the owner until development is finished).

## Capabilities

### New Capabilities

- `vehicle-return`: the return inspection in Fleet: who records it, when it is allowed, the odometer and damage
  rules, the return record and how Billing reads it, and the return event.
- `final-invoice`: months of use, km allowance, excess-mileage charge, the final invoice's lines, dates and status,
  voiding unissued installments, and the reply that lets the contract close.

### Modified Capabilities

- `fleet-vehicles`: reserve records the lease start and handover mileage; release completes an open return; event
  fields and access rules for returns.
- `contracts`: `RETURNING` and `CLOSED` statuses, the return saga steps, cancel and list rules, `startDate` on
  `ReserveVehicle`, `ContractReturned` for Billing.
- `billing`: invoices also for `RETURNING` and `CLOSED` contracts, the new event type, final invoices in find results.
- `fleet-ui`: record a return and follow it to "back in stock".
- `contracts-ui`: the returning and closed states and the link to the final invoice.
- `billing-ui`: final invoices in the list and the detail.
- `accessibility`: the new Fleet, Contracts and Billing states are audited.
- `local-environment`: the full stack runs the return saga end to end.

## Impact

- `services/fleet-service`: V4 migration (lease start, returns, damages), return API and read API, security matcher
  for `billing-service`, reserve and release changes, `VehicleReturned` in the outbox.
- `services/contract-service`: V4 migration (statuses, return and close columns), `startDate` in `ReserveVehicle`,
  handlers for `VehicleReturned` and `FinalInvoiceIssued`, listener on `billing.billing-events`, cancel and list rules.
- `services/billing-service`: V2 migration (invoice kind, final columns, damage lines, outbox), outbox relay (third
  copy), fleet client on the existing token, `ContractReturned` handler, API fields.
- `frontend/remotes/fleet`, `frontend/remotes/contracts`, `frontend/remotes/billing`, `frontend/fixtures`,
  `frontend/stack-e2e`, `scripts/infra.test.sh`, `docker-compose.yml` (`FLEET_SERVICE_URL` for billing).
- Docs: `docs/adr/0012-*.md`, `docs/events/*.json`, `docs/domain.md`, `docs/architecture.md`, `docs/security.md`,
  `docs/modules/{fleet,contracts,billing}.md`.
- No new library, no Keycloak change, no gateway change (`/api/fleet/**` already routes the new paths).
