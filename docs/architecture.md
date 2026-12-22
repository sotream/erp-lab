# Architecture

## Overview

erp-lab is a car-leasing ERP split into four modules: Fleet, Customers + Credit, Contracts and Billing (see
[domain](domain.md)). Each module is one Spring Boot service with its own database, plus one Module Federation
remote in the browser. A React shell hosts the remotes. A Spring Cloud Gateway is the only entry point for the API.
Services talk to each other through Kafka events, never through each other's databases.

Kafka needs a login on every listener, and each service can write only to the topics it owns ([ADR 0015](adr/0015-kafka-authentication.md)).

Today the gateway, sign-in ([security](security.md)), the shell, the local infra (Postgres, Kafka, Keycloak) and the Fleet, Customers, Contracts and Billing modules (services and remotes) exist. Fleet and Contracts exchange events for the contract-signing saga (see the rule below). Billing reads `contract.contract-events`, fetches the contract detail and, for a return or a swap, the return or the swap from Fleet with its service token, and publishes `FinalInvoiceIssued` through its own outbox.

![Architecture](images/architecture.svg)

## Containers

Solid is built or running now.

```mermaid
flowchart LR
    subgraph Browser
        shell["Shell<br/>React, MF host"]
        fleetmfe["Fleet remote"]
        custmfe["Customers remote"]
        contmfe["Contracts remote"]
        billmfe["Billing remote"]
        shell -. loads at runtime .-> fleetmfe & custmfe & contmfe & billmfe
    end

    gw["Gateway<br/>Spring Cloud Gateway :8080"]
    kc["Keycloak<br/>OIDC"]

    fleet["fleet-service :8081"]
    customer["customer-service :8082"]
    contract["contract-service :8083"]
    billing["billing-service :8084"]

    subgraph pg["Postgres 19, one instance"]
        dbs[("fleet, customer,<br/>contract, billing, gateway<br/>one database each")]
    end
    kafka[["Kafka<br/>KRaft, single broker"]]
    redis[("Redis<br/>sessions, rate limits")]

    shell -->|"/api/** (shell proxy)"| gw
    fleetmfe -->|"/api/fleet/** (same origin, via shell proxy)"| shell
    custmfe & contmfe & billmfe -->|"/api/** (same origin, via shell proxy)"| shell
    shell -. login .-> kc
    gw -. validate token .-> kc
    gw --> redis
    gw -->|"/api/fleet/**"| fleet
    gw -->|"/api/customers/**, /api/applications/**"| customer
    gw -->|"/api/contracts/**, /api/quotes"| contract
    gw -->|"/api/billing/**"| billing
    billing -->|"service token, GET /api/contracts/{id}"| contract
    billing -->|"service token, GET /api/fleet/returns/{id}"| fleet
    contract -->|"caller's token"| customer
    customer -->|"caller's token"| fleet
    fleet & customer & contract & billing --> dbs
    fleet & customer & contract & billing <-. events .-> kafka

```

Observability (optional, `scripts/infra.sh up --observability`): Prometheus scrapes `/actuator/prometheus` of the gateway and the four services, the same five processes export spans over OTLP HTTP to Tempo, and Grafana shows both. See [development](development.md#observability).

## A request, end to end

```mermaid
sequenceDiagram
    participant B as Browser
    participant S as Shell (nginx or dev server)
    participant R as Fleet remote
    participant G as Gateway
    participant F as fleet-service

    B->>S: GET /
    S-->>B: shell bundle
    B->>S: GET /remotes.json
    S-->>B: name, url, route, label per remote
    Note over B: validate entries, registerRemotes, build routes and nav
    B->>R: GET mf-manifest.json (on first visit to the route)
    R-->>B: manifest and chunks
    B->>S: GET /api/fleet/vehicles (same origin)
    S->>G: proxy /api to the gateway
    G->>F: route by path prefix
    F-->>G: JSON or problem+json
    G-->>S: response
    S-->>B: response
```

If a remote fails to load or render, the shell shows "Module unavailable: <label>" for that route only.

## Rules that hold everywhere

- Database per service. No service reads another service's tables ([ADR 0002](adr/0002-one-postgres-database-per-service.md)). The gateway has its own, holding the tenant registry ([ADR 0027](adr/0027-tenant-registry.md)).
- Events go through a transactional outbox. Consumers are idempotent ([ADR 0008](adr/0008-transactional-outbox-and-idempotent-consumers.md)).
  A service writes the message to its `outbox` table in the same transaction as the state change; a relay polls
  unsent rows in `seq` order and publishes them to Kafka (at least once). A consumer inserts the `eventId` into
  `processed_event` in the transaction that applies the event, so a duplicate does nothing. The relay, the outbox insert (`OutboxWriter`), the dedupe insert (`ProcessedEvents`) and the retrying error handler live in the shared `services/messaging` library ([ADR 0013](adr/0013-shared-messaging-library.md)). Each service creates the tables in its own migration: `outbox` (`seq` bigserial primary key, `event_id` uuid unique, `topic`, `message_key`, `payload`, `created_at`, nullable `sent_at`, nullable `traceparent` (the W3C trace context of the request that wrote the row), and a partial index on `seq` where `sent_at` is null) and `processed_event` (`event_id` uuid primary key, `processed_at`). The relay sends each row inside an `outbox send` span that continues the stored `traceparent` (a row without one starts a new trace), so one trace runs from the request through the outbox delay to the consumer; relay ticks themselves create no spans. Topics today:
  `fleet.vehicle-commands` (contracts to fleet, key `vehicleId`) and `fleet.vehicle-events` (fleet to contracts, key
  `contractId`) and `contract.contract-events` (contracts to billing: `ContractSigned`, `ContractCancelled`, `ContractReturned`, `ContractVehicleSwapped`, `ContractBoughtOut`) and `billing.billing-events` (billing to contracts: `FinalInvoiceIssued`, key `contractId`). The vehicle-return saga adds `VehicleReturned` on `fleet.vehicle-events`, see [ADR 0012](adr/0012-vehicle-return-saga.md). The buyout saga adds `SellVehicle` on `fleet.vehicle-commands`, `VehicleSold` and `VehicleSaleRejected` on `fleet.vehicle-events` and `ContractBoughtOut` on `contract.contract-events`; Billing answers with `FinalInvoiceIssued` for the `BUYOUT` invoice, see [ADR 0022](adr/0022-vehicle-buyout.md). Payload examples are the event catalog in [`docs/events`](events).
- Every error is `application/problem+json`, with no stack trace.
- The gateway routes `/api/<module>/**`. Each service change adds its own route. Browsers reach it through the shell's `/api` proxy ([ADR 0004](adr/0004-same-origin-api-proxy.md)).
- The shell knows remotes only at runtime, from `remotes.json`. Deploying a remote means publishing its
  `mf-manifest.json` and updating its URL ([ADR 0003](adr/0003-runtime-remote-manifest.md)).
- Money is `BigDecimal`, EUR only.

## Repo layout

```
services/    Gradle multi-project: gateway, one service per module and the shared messaging library
frontend/    pnpm workspace: shell, remotes/fleet now, one remote per module
infra/       Postgres init, Dockerfiles, nginx config
scripts/     infra.sh, test-affected.sh and their self-tests
docs/        domain, architecture, module guides, ADRs, screenshots
openspec/    specs and changes
```

## Frontend packages

**Look.** `@erp/tokens` holds the A6a palette ("sand and terracotta") as CSS variables: warm sand page and surfaces
(`--color-paper*`), warm ink text (`--color-ink*`, `--color-muted`), one terracotta accent (`--color-accent*`,
`--color-data` for charts), a warm near-black sidebar (`--ink-*`), status tones (`--tone-*`), radii and the soft
`--shadow-card`. Light is the default; `html[data-theme='dark']` swaps the values. The shell sets the attribute before
the first render from `localStorage` (`erp.theme`, written by the toggle in the bar) or `prefers-color-scheme`, so
every remote follows without code of its own. Panels are opaque surfaces with a hairline; there is no blur, aurora or
gradient fill. A Vitest check in the tokens package holds every text token to 5:1 on every surface in both themes.

**Typeface.** Body text and tables use Inter 4.1, headings and big numbers use Inter too (weight 650 and 700, tight tracking, tabular figures); there is no serif and no second face. The variable WOFF2 (OFL 1.1) lives in
`frontend/packages/tokens/fonts/`, with `SOURCE.md` recording the release and the SHA-256 of each file. Every app
loads it through `@erp/tokens/fonts.css`, so the file is served from that app's own origin; inside the shell the
remotes use the shell's copy. `font-feature-settings: 'ss02'` is set on `body` for the whole UI (slashed zero, serifed
capital I, tailed l), and form controls inherit it.

**Accent and motion.** Primary buttons are a flat `--color-accent` fill, and the active navigation item has a
`--color-marker` bar. Only the brand mark, a sidebar note and loading skeletons use a gradient. The shell home reads `description` and `count` from `remotes.json`
for its cards. List screens show a KPI strip (`Kpi`, `KpiStrip`, `SegmentBar` in `@erp/ui`) computed from the page
they already loaded.

`@erp/icons` (`frontend/packages/icons`) is the shared inline-SVG icon set (24px grid, 1.75px stroke, current text
colour). Add `"@erp/icons": "workspace:*"` and render `<Icon name="plus" />`; names are listed in `iconNames`. Icons
are decorative by default (`aria-hidden`); pass `title` to make one a labelled image. Unknown or missing names render
nothing.

`Logo` from the same package is the erp-lab mark (64 grid, one filled path, `currentColor`), decorative unless given a
`title`. `docs/images/logo.svg` is its hand-made copy for the README, with fixed ink and terracotta colours that follow
`prefers-color-scheme`; a test in the icons package fails if the path drifts.

**Dialogs.** `Dialog` from `@erp/ui` is the one modal for action forms on detail screens (ADR 0019). It is a native
`<dialog>` opened with `showModal()` when mounted; the screen unmounts the form to close it. Escape, "Close" and
"Cancel" close it, a backdrop click closes it only when nothing was typed, and nothing closes while a request runs.
Focus enters the first field, and returns to the opener or the screen heading. Its styles are `.ui-dialog*` in
`@erp/tokens/base.css`. Create flows stay pages.

## See also

- [ADR 0001: Java 25 and Spring Boot 4](adr/0001-java-25-spring-boot-4.md)
- [ADR 0002: One Postgres database per service](adr/0002-one-postgres-database-per-service.md)
- [ADR 0003: Runtime remote manifest](adr/0003-runtime-remote-manifest.md)
- [ADR 0004: Same-origin API proxy](adr/0004-same-origin-api-proxy.md)
- [Fleet](modules/fleet.md)
- [Domain](domain.md)
- [Development](development.md)
