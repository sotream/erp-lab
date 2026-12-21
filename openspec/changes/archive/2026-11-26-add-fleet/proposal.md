# Proposal

## Why

The skeleton runs, but it holds no domain yet. Fleet comes first: every later module needs a vehicle to lease, bill
and take back. It is also the first full slice through the stack (service, gateway route, remote, shell), so it
proves the pattern every other module will copy.

## What Changes

- New `fleet-service` (Spring Boot 4, its own `fleet` database, Flyway). It registers vehicles (VIN, make, model,
  year, list price in EUR, mileage), lists and filters them, records mileage and moves a vehicle between `IN_STOCK`,
  `IN_SERVICE` and `SOLD`. `LEASED` exists in the model but only the contract saga may set it (`add-contracts`).
  Concurrent edits are caught with a version check.
- Gateway route `/api/fleet/**` to `fleet-service`.
- The shell proxies `/api/**` to the gateway, in the dev server and in the shell container, so remotes call the
  API on their own origin.
- New `fleet` remote (`frontend/remotes/fleet`, Module Federation 2, exposes `./App`) with the vehicle list (status
  filter), the vehicle detail (change status, record mileage) and the register form. It is listed in `remotes.json`.
- Shared design tokens move from the shell into a workspace package, so the shell and every remote use the same
  Dusk glass tokens.
- Compose `app` profile gains `fleet-service` and the `fleet` remote.
- New screenshots (fleet list, vehicle detail) from fixture data, a Fleet module guide, ADR-0004 for the same-origin
  API proxy.
- Not in scope: Kafka events and the outbox (`add-contracts`, where the first consumer appears), authentication and
  roles (`add-auth`), deleting vehicles, photos, documents and service history.

## Capabilities

### New Capabilities

- `fleet-vehicles`: the vehicle register: registration, lookup, listing, mileage and the status lifecycle.
- `fleet-ui`: the Fleet screens a user works with: list, detail, register form, their states and validation.

### Modified Capabilities

- `api-gateway`: adds the route from `/api/fleet/**` to the fleet service.
- `frontend-shell`: the shell serves `/api/**` by proxying it to the gateway.
- `local-environment`: the full stack now includes the fleet service and the fleet remote.
- `ui-screenshots`: the screenshot set includes the Fleet list and vehicle detail.

## Impact

- New code: `services/fleet-service`, `frontend/remotes/fleet`, `frontend/packages/tokens`.
- Changed: gateway `application.yml`, shell (`rspack.config.ts`, tokens import), `infra/docker/nginx-spa.conf`,
  `docker-compose.yml`, `frontend/shell/public/remotes.json`, `frontend/screenshots`, `scripts/infra.test.sh`
  (tester), docs.
- API: `GET/POST /api/fleet/vehicles`, `GET /api/fleet/vehicles/{id}`, `POST /api/fleet/vehicles/{id}/status`,
  `POST /api/fleet/vehicles/{id}/mileage`. No authentication yet.
- Data: `fleet` database gets its first tables.
