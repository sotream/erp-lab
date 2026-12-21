# Contracts

Contracts prices leases, keeps draft contracts and signs them (the contract-signing saga). It is a Spring service (`services/contract-service`, package `lab.erp.contract`, database `contract`, port 8083). The remote is `frontend/remotes/contracts`. This page covers the calculator, draft contracts and signing.


## Tenants

Contracts, schedules and swap history belong to the tenant in the caller's token ([ADR 0023](../adr/0023-tenant-model.md),
[ADR 0024](../adr/0024-tenant-data-isolation.md)). Another tenant's contract is a 404 and a token without a valid
`tenant_id` gets 403. The calls to Customers forward the caller's token, so they run in the same tenant. A Kafka event runs
as the tenant in its `tenantId` ([ADR 0026](../adr/0026-tenant-in-events.md)); one without a valid tenant is skipped.
Billing reads contracts with its service token and names the tenant in `X-Tenant-Id`, which this service accepts only from
that role. The saga gauges (`erp_saga_contracts`) count all tenants
through the `contract_sys` login, which can only read `contract` ([ADR 0025](../adr/0025-system-login.md)).
## Calculator API

All paths go through the gateway (route `contracts`: `/api/contracts/**` and `/api/quotes` go to `contract-service`). Errors are `application/problem+json` with `errors: [{field, message}]`; wrong types and formats are 422 too. Quoting needs `sales`, `credit-officer`, `accountant` or `admin`: other roles get 403, a missing token 401, both before validation.

| Method and path    | Purpose                                                             | Roles   |
|--------------------|---------------------------------------------------------------------|---------|
| `POST /api/quotes` | Price a lease. Stores nothing.                                      | sales, credit-officer, accountant, admin |
| `POST /api/contracts` | Prepare a draft from an approved application. 201 with `Location`. | sales, admin |
| `GET /api/contracts/{id}` | Detail with the schedule. | sales, credit-officer, accountant, admin |
| `GET /api/contracts` | List, newest first (then id). Filters `status`, `customerId`, `applicationId`; `page` from 0, `size` 1 to 100 (default 20). Returns `{items, page, size, total}`; items have no schedule. Bad paging, an unknown status or a non-UUID gives 400. | sales, credit-officer, accountant, admin |
| `POST /api/contracts/{id}/sign` | Body `{version}`; 202 with the contract in `SIGNING` (`signedBy`, `signedAt`). | sales, admin |
| `POST /api/contracts/{id}/buyout` | Body `{version}`; 202 with the contract in `BUYING_OUT` (see "Vehicle buyout"). | sales, admin |
| `POST /api/contracts/{id}/cancel` | Body `{version, reason}`; returns the full contract with `cancellation{reason, cancelledBy, cancelledAt}`. | sales, admin |

Request: `listPrice` (above 0, at most 10 integer digits, 2 decimals), `downPayment` (0 or more, 2 decimals), `termMonths` (12 to 60), `residualPercent` (whole number 0 to 50), `kmPerYear` (10000 to 50000 in steps of 5000), optional `startDate` (not in the past; default the first day of next month). Down payment plus residual value must be less than the list price, else 422 on `downPayment`. `kmPerYear` does not change the price; it is kept for excess-mileage billing at vehicle return.

Response: `residualValue`, `monthlyPayment`, `totalPayments`, `totalInterest`, `annualRate` (`"0.0590"`) and `schedule[]` of `{number, dueDate, payment, interest, principal, balance}`. Amounts are strings with two decimals. The rate comes from `CONTRACT_ANNUAL_RATE` (default `0.0590`, 0 to below 1, at most 4 decimals; the service refuses to start otherwise).

## Formula

With `r` = annual rate / 12, `n` = term, `pv` = list price - down payment, `fv` = residual value = list price x residual percent / 100:

```
f = (1 + r)^n
payment = (pv - fv / f) x r / (1 - 1 / f)        (r = 0: (pv - fv) / n)
```

Row `i` is due `startDate + i months` (clamped to the end of a shorter month, never drifting). Interest = previous balance x r; principal = payment - interest. The last row's principal is balance - fv, so its balance is exactly `fv`.

## Worked example

24000.00 car, 4800.00 down, 48 months, 30 % residual, 15000 km, 5.90 %, start 2027-01-01: residual 7200.00, monthly payment 316.67, row 1 due 2027-02-01 (interest 94.40, principal 222.27, balance 18977.73), row 48 due 2031-01-01 with payment 316.75 and balance 7200.00, total of payments 15200.24, total interest 3200.24. The real response is in `frontend/fixtures/quote-worked-example.json`; regenerate it with `ERP_WRITE_FIXTURES=1 ./gradlew :services:contract-service:test` and `pnpm -C frontend format`.

## Rounding

Intermediate values use `BigDecimal` at 34 digits (`DECIMAL128`), never `double`. Residual value, payment and each row's interest are rounded half-up to cents. The last row absorbs the accumulated rounding. See [ADR 0006](../adr/0006-lease-pricing.md).

## Draft contracts

`POST /api/contracts` takes `applicationId`, `residualPercent`, `kmPerYear` and an optional `startDate`; term, price and down payment come from the application, and other fields (such as `termMonths`) are 422. Checks run in a fixed order: token and role (401, 403), field validation (422), application lookup in customer-service (unknown: 422 on `applicationId`), customer lookup, then 409 unless the application is `APPROVED` and has no live contract, then 422 on `residualPercent` if down payment plus residual value reaches the list price. A customer-service outage, timeout, 401/403 or a missing customer is 503. The caller's token is forwarded. Parallel prepares for one application end with one 201 and one 409 (partial unique index on `application_id` where status is not `CANCELLED`).

The contract stores the customer's id and display name only ("First Last" or the company name), the vehicle snapshot, the rate in force and the schedule. `createdBy` and `cancelledBy` come from `preferred_username` (403 if the token has none).

Cancel checks fields (422), then existence (404), then the status and `version` (409 if the version is stale or the contract is not cancellable; parallel cancels are caught by the JPA `@Version`). A draft, a `SIGNING` contract and a `SIGNED` one whose start date is after today can be cancelled (`BUYING_OUT`, `RETURNING` and `CLOSED` give 409); all but a draft write `ReleaseVehicle`. Errors and logs carry no names or amounts.

## Signing

Statuses: `DRAFT`, `SIGNING`, `SIGNED`, `BUYING_OUT`, `RETURNING`, `CLOSED` (final), `CANCELLED` (the list filter accepts all seven). `POST /sign` checks 401, 403, 422 (`version` missing), 404, then 409 (stale version, not a draft, or `startDate` before today in Europe/Berlin). In one transaction it sets `SIGNING`, `signedBy`, `signedAt` and writes a `ReserveVehicle` row (`{eventId, type, occurredAt, contractId, vehicleId, startDate}`) to the outbox. A relay publishes the outbox to `fleet.vehicle-commands` (key `vehicleId`); replies arrive on `fleet.vehicle-events` (key `contractId`).

| Reply | Contract is | Result |
| --- | --- | --- |
| `VehicleReserved` | `SIGNING` | `SIGNED` (even after the start date) |
| `VehicleReserved` | `CANCELLED` | unchanged, `ReleaseVehicle` (compensation) |
| `VehicleReservationRejected` | `SIGNING` | `CANCELLED` by `system`, reason "The vehicle is no longer available" |
| any other, or a duplicate | | no change |

### Contract events for Billing

In the same transaction that makes a contract `SIGNED` (on `VehicleReserved`) the service writes a `ContractSigned` row to the outbox, and a cancel of a `SIGNED` contract writes `ContractCancelled` next to `ReleaseVehicle`. Both go to `contract.contract-events` (3 partitions), key `contractId`, ids only: `{eventId, type, occurredAt, contractId}` (examples `docs/events/ContractSigned.json`, `ContractCancelled.json`). Drafts, `SIGNING` contracts and system cancels write no contract event.

Billing reads a contract with a client-credentials token that carries only the realm role `billing-service`. That role may call `GET /api/contracts/{id}` and nothing else (list, quotes, prepare, sign and cancel stay 403). See [ADR 0011](../adr/0011-service-to-service-calls-with-client-credentials.md).

Consumers record `eventId` in `processed_event`; malformed messages (bad JSON, unknown type, missing or non-UUID ids, an invalid `reason`) are skipped and logged without the payload. Payload examples are in `docs/events/`. A contract stays `SIGNING` while Fleet is down; sales can cancel it. See [ADR 0008](../adr/0008-transactional-outbox-and-idempotent-consumers.md) and [ADR 0009](../adr/0009-contract-signing-saga-orchestration.md).

### Vehicle return

After Fleet records the return inspection the contract is closed in two steps (see [ADR 0012](../adr/0012-vehicle-return-saga.md)). The contract keeps `returnId`, `returnedAt` (when the contract learned of the return), `closedAt` and `finalInvoiceId`; each shows in the response once set.

| Message | Contract is | Result |
| --- | --- | --- |
| `VehicleReturned` (`fleet.vehicle-events`) for the contract's vehicle | `SIGNED` or `BUYING_OUT` (the buyout block is cleared) | `RETURNING`, `ContractReturned {returnId}` to `contract.contract-events` |
| `VehicleReturned` | any other status, or another vehicle | no change |
| `FinalInvoiceIssued` (`billing.billing-events`, key `contractId`, `{eventId, type, occurredAt, contractId, invoiceId}`) | `RETURNING` | `CLOSED`, `ReleaseVehicle` (no contract event) |
| `FinalInvoiceIssued` | `BUYING_OUT` | `CLOSED`, no `ReleaseVehicle` (the car is sold) |
| `FinalInvoiceIssued` | any other status | no change |

Both consumers dedupe by `eventId` and skip malformed messages without logging the payload. `billing.billing-events` is declared here too (3 partitions) so the listener starts before Billing has run. Examples: `docs/events/VehicleReturned.json`, `ContractReturned.json`, `FinalInvoiceIssued.json`.

#### Stuck return

If Billing skips `ContractReturned` (contract or return not found, or a failed check), nothing replies: the contract stays `RETURNING` and the vehicle stays `LEASED` with an open return. Billing logs one ERROR with topic, partition, offset and contract id. There is no automatic fix; a dead-letter topic or a manual repair is a later change.

### Vehicle swap

Fleet swaps the car of an active lease in one transaction and publishes `VehicleSwapped` on `fleet.vehicle-events` (key `contractId`; example `docs/events/VehicleSwapped.json`, see [ADR 0020](../adr/0020-vehicle-swap.md)). The contract then follows:

| `VehicleSwapped` for | Result |
| --- | --- |
| a `SIGNED` or `BUYING_OUT` contract whose vehicle is the event's `vehicleId` | (a `BUYING_OUT` one becomes `SIGNED` again, buyout block cleared) vehicle id, VIN, make and model become the new car's, one history row is added, `version` rises by 1 (a cancel with the old `version` is 409), `ContractVehicleSwapped {swapId}` goes to `contract.contract-events` (example `docs/events/ContractVehicleSwapped.json`). Status, terms, `listPrice`, `monthlyPayment` and the schedule stay as they were |
| a `CANCELLED` contract (by a user or by `system`) | `ReleaseVehicle` for the new car, nothing else, no contract event |
| a known `swapId` | no change |
| anything else (unknown contract, other status, another vehicle) | no change, one ERROR line (see below) |

`listPrice` is the price the lease was calculated on, the price of the car signed, not of the replacement. The contract detail (not the list) has `swaps`, oldest first: `swapId`, `swapDate`, `oldVehicle {id, vin}`, `newVehicle {id, vin}`, `odometerKm`, `newStartKm`; an empty list when there is none. The `billing-service` role sees it on the detail it may read. History lives in `contract_vehicle_swap` (named checks on the km and on old and new car being different). The consumer dedupes by `eventId` and by `swapId`, and validates strictly: UUIDs, a 17-character VIN, make and model of 1 to 60 characters without control characters, an ISO `swapDate` in 1970 to 2200, and km as JSON integers from 0 to 2,000,000. Anything else is skipped and logged without the payload.

#### Stuck swap

A `VehicleSwapped` that fits no contract logs one ERROR with topic, partition, offset, contract id, swap id and both vehicle ids (never the payload). The contract keeps the old car while Fleet shows the new one as leased, and Billing never sees a `ContractVehicleSwapped`. Ordered events make this unreachable in normal use. There is no automatic fix; a manual repair is a later change.

### Vehicle buyout

The lessee buys the car at the end of the lease (see [ADR 0022](../adr/0022-vehicle-buyout.md)). `POST /api/contracts/{id}/buyout` checks 401, 403, 422 (`version` missing), 404, then 409 for a stale version, a status other than `SIGNED`, or today (Europe/Berlin) before the window start `startDate + (termMonths - 1) months` (clamped like the schedule; served as `buyoutFrom` on the detail, not the list). There is no window end: after the contract end a `SIGNED` contract can still be bought out. In one transaction the contract becomes `BUYING_OUT`, stores `buyout {date (today, Berlin), requestedBy, requestedAt}` and writes `SellVehicle {eventId, type, occurredAt, contractId, vehicleId, buyoutDate}` to `fleet.vehicle-commands` (key `vehicleId`). A `BUYING_OUT` contract cannot be cancelled. The `buyout` block shows while `BUYING_OUT` and once `CLOSED` by a buyout (`buyoutFrom` is only meant for the UI on `SIGNED` and `BUYING_OUT` contracts; the backend returns it on every detail.) (a `CLOSED` contract with `returnId` was returned; the database check `contract_buyout_shape_check` makes them exclusive). Gauge: `erp_saga_contracts{status="BUYING_OUT"}`.

| Message | Contract is | Result |
| --- | --- | --- |
| `VehicleSold` (`fleet.vehicle-events`) for the contract's vehicle | `BUYING_OUT` | unchanged, `ContractBoughtOut {eventId, type, occurredAt, contractId}` to `contract.contract-events` |
| `VehicleSaleRejected` (`reason` `NOT_FOUND`, `NOT_HELD` or `RETURNED`) | `BUYING_OUT` | `SIGNED`, block cleared; one INFO line with contract id, vehicle id and reason |
| `VehicleReturned` | `BUYING_OUT` | `RETURNING`, block cleared (Fleet rejects the sale with `RETURNED`; the late rejection changes nothing) |
| `VehicleSwapped` | `BUYING_OUT` | new car, `SIGNED`, block cleared; the old car's late rejection is filtered out by vehicle id |
| `FinalInvoiceIssued` (the `BUYOUT` invoice) | `BUYING_OUT` | `CLOSED` with `closedAt`, `finalInvoiceId`, no `ReleaseVehicle` |
| any of these | another status or another vehicle | no change |

Replies dedupe by `eventId`; malformed ones (non-UUID ids, another `reason`) are skipped and logged by position only. Examples: `docs/events/SellVehicle.json`, `VehicleSold.json`, `VehicleSaleRejected.json`, `ContractBoughtOut.json`. A real response: `frontend/fixtures/contract-buying-out.json`, `contract-bought-out.json`.

#### Stuck buyout

If Billing skips `ContractBoughtOut` (contract not found, a failed check, or a row-count mismatch), the contract stays `BUYING_OUT` and the car is `SOLD`. Billing logs one ERROR with topic, partition, offset and contract id. Remedy, in this order:

1. Act only after Billing logged that ERROR line for this contract id. No ERROR line means Fleet has not answered yet or Billing is still retrying: do nothing.
2. Check Fleet: in database `fleet`, `select status, sold_on from vehicle where sold_contract_id = '<contractId>';` must return exactly one row with status `SOLD`. Anything else: stop, it is not a stuck buyout.
3. Fix the cause (the contract data that failed Billing's check, or deploy the fix).
4. Publish a new `ContractBoughtOut` through contract-service's own outbox (the relay sends it; Billing treats it as a new event):

```sh
docker compose exec -T postgres psql -U postgres -d contract -v id="'<contractId>'" <<'SQL'
insert into outbox (event_id, topic, message_key, payload, created_at)
select e, 'contract.contract-events', :id,
       json_build_object('eventId', e, 'type', 'ContractBoughtOut',
         'occurredAt', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
         'contractId', :id)::text,
       now()
from gen_random_uuid() as e
where exists (select 1 from contract where id = :id and status = 'BUYING_OUT');
SQL
```

One row inserted (`INSERT 0 1`) means the event is queued; `INSERT 0 0` means the contract is not `BUYING_OUT`. Export `COMPOSE_PROJECT_NAME=erp-lab-test` for the rehearsal; on a real stack use its own project; never run it blind. Run it once per Billing ERROR line: a second run queues another `ContractBoughtOut`, which Billing treats as a repeat.

## Screens

The `contracts` remote serves `/contracts/*` (port 3003 standalone). Every screen has one `h1`, tables carry a visually hidden caption, errors use `role="alert"`, and loading or quote results are announced through a live region.

![Lease calculator](../screenshots/calculator.png)

![Contract detail](../screenshots/contract-detail.png)

![Contract with vehicle swaps](../screenshots/contract-swaps.png)

![Buy out vehicle dialog](../screenshots/contract-buyout-dialog.png)

| Route | Screen | Who |
| --- | --- | --- |
| `/contracts` | List, newest first, with a Status filter (All, Draft, Signing, Signed, Buying out, Returning, Closed, Cancelled), loading, empty and retry states | sales, credit-officer, accountant, admin |
| `/contracts/calculator` | Quote form (list price, down payment, term, residual percent, km per year, optional start date) with the result and the full schedule; nothing is saved | same |
| `/contracts/new?applicationId=<id>` | Prepare a draft from an approved application: shows customer, vehicle, VIN, term and down payment, asks for residual percent, km per year and an optional start date, and quotes live (300 ms debounce, stale answers dropped). 409 shows "not approved or already has a contract"; 422 marks the field and focuses it | sales, admin |
| `/contracts/:id` | Terms (the vehicle price is labelled "Leased at list price": the list price of the vehicle the lease started with), totals, cancellation, a "Vehicle swaps" table and the payment schedule. The table (caption "Vehicle swaps", `scope="col"` headers Date, From, To, Odometer at swap, Handover km of new vehicle; VINs as text, km with thousands separators) lists the swaps oldest first and is absent when there are none. Drafts show "Sign contract" (sales) and "Cancel draft" (sales, admin). While signing, the contract is polled every second for 30 s, then "Refresh" is offered; the status region announces "Contract signed" or the system cancel reason. "Cancel contract" is offered while signing and for a signed contract before its start date (Europe/Berlin). Either opener opens a dialog titled like the opener (kept while it is open) with a required "Reason", "Keep contract" and "Confirm". Enter in "Reason" does nothing; only "Confirm" cancels. Errors (403, a 409 that still allows the cancel) appear inside the dialog; the dialog closes when a poll or reload removes the action, and the page alert says the contract was changed. A stale version (409) reloads the contract. `RETURNING` shows "Return registered on {date}. Waiting for the final invoice." (Berlin date of `returnedAt`); `CLOSED` shows "Closed on {date}" and a plain link "Final invoice" to `/billing/invoices/{finalInvoiceId}`. Neither offers a cancel and neither polls. For sales and admin a `SIGNED` contract offers "Buy out vehicle" from `buyoutFrom` (Berlin date; before it the text "A buyout is possible from {date}."). The dialog (no fields; make, model, VIN, residual value and what Billing adds; "Keep lease", "Confirm") sends `POST /api/contracts/{id}/buyout` with the `version`; a 409 reloads the contract and follows the cancel dialog's rule. `BUYING_OUT` ("Buying out") shows "Buyout requested on {date}. Waiting for Fleet and Billing." and polls like `SIGNING` (1 s for 30 s, then "Refresh"); the poll stops on any other status: `CLOSED` announces "Contract bought out", `SIGNED` raises the alert "The buyout did not go through. Check the vehicle and try again.", `RETURNING` the alert "The buyout did not go through: the vehicle was returned.". A contract closed by a buyout shows "Bought out on {date}" and a link "Buyout invoice" instead of "Closed on" and "Final invoice" | read: all roles |

The customers remote links to the prepare page from an approved application ("Prepare contract", sales and admin) with a plain `<a href>`, so the remotes stay independent.

## Accessibility

- Every screen renders one `<h1>` outside its loading, error and 404 branches, so it keeps focus. `useScreenTitle` from `@erp/ui` sets the title (`Contracts · Contracts`, `Calculator · Contracts`, `Prepare contract · Contracts`, `Contract · Contracts`; `Loading: …` and `Error: …` prefixes while loading or after a failed load; an unknown contract is its own state with the heading "Contract not found") and moves focus to the h1 after a navigation, not on first load.
- The contract detail heading is always "Contract". The customer and the status are in the facts list, not part of the heading.
- The contract list and the payment schedule have a visually hidden caption ("Contracts", "Schedule", "Vehicle swaps") and `scope="col"` headers. Their wrapper becomes a focusable named region only while it overflows (`TableRegion` from `@erp/ui`).
- One live region per message. The detail page has one `role="status"` ("Loading contract…", then "Contract cancelled", "Contract signed" or "Contract bought out"); after a cancel or a buyout request focus moves to the h1 with `focusTitle()`. The "Buy out vehicle" dialog is named by its h2 and has no field. Prepare announces the quote and "Preparing contract…" in one persistent `role="status"` that also says "Loading…", the calculator in one `role="status"`. Errors use a `role="alert"` that exists only while there is an error.
- Field errors (calculator, Prepare, the cancel reason) set `aria-invalid` and `aria-describedby` only while the error exists, and focus goes to the first invalid field.
- Text on the page background sits on the sand page (title, pager, section headings); inputs have an opaque fill and 3:1 borders, links use `accent-hi` and are at least 24 px high. Tables scroll inside their wrapper at 320 px.

## Metrics

`erp_saga_contracts{status="SIGNING"|"BUYING_OUT"|"RETURNING"}` counts contracts in each saga state, read from the database on every scrape (NaN when the query fails).
