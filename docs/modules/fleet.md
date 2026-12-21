# Fleet

Fleet keeps the register of vehicles the company owns: what each one is, what it is worth, how far it has driven and whether it is free to lease. It is a Spring service (`services/fleet-service`, package `lab.erp.fleet`, database `fleet`) and a Module Federation remote (`frontend/remotes/fleet`, route `/fleet`).

Fleet owns the vehicle record and its lifecycle. It knows no customer and no contract state: it only records which contract id holds a `LEASED` vehicle. It consumes `ReserveVehicle`, `ReleaseVehicle` and `SellVehicle` and replies with `VehicleReserved`, `VehicleReservationRejected`, `VehicleSold` or `VehicleSaleRejected` (see [Reserve and release](#reserve-and-release)). It also records the return inspection of a leased car and publishes `VehicleReturned` (see [Return inspection](#return-inspection)). A leased car can be swapped for another one in one step (see [Vehicle swap](#vehicle-swap)).

## Permissions

Every Fleet endpoint needs a signed-in user. Reading (list, detail) is open to all five roles. Writing (register, status, mileage, record a return, swap a vehicle) needs `fleet-manager` or `admin`. Reading a return or a swap needs `fleet-manager`, `admin`, `accountant` or the service role `billing-service`, which gets 403 on every other Fleet path (it reads swaps and returns only). Other roles get 403 and see read-only screens. `fleet-service` enforces this itself, so a direct call to its port without a valid token gets 401. The role check comes before validation (400). See [security](../security.md).

## Lifecycle

```mermaid
stateDiagram-v2
    [*] --> IN_STOCK: register
    IN_STOCK --> IN_SERVICE
    IN_SERVICE --> IN_STOCK
    IN_STOCK --> SOLD
    SOLD --> [*]
    IN_STOCK --> LEASED: ReserveVehicle
    LEASED --> IN_STOCK: ReleaseVehicle
    LEASED --> IN_SERVICE: ReleaseVehicle after a damaged return
    LEASED --> SOLD: SellVehicle (buyout)
```

The API allows the three moves without a message name. `LEASED` is never a source or a target through the API (a request gets 409, even with the current `version`); only the two commands below move a vehicle in or out of it. `SOLD` is final, whether set by hand or by the buyout command.

## Reserve and release

Commands arrive on topic `fleet.vehicle-commands` (key `vehicleId`, consumer group `fleet-service`), replies leave on `fleet.vehicle-events` (key `contractId`). Payloads are flat JSON with `eventId`, `type`, `occurredAt`, `contractId`, `vehicleId` (and `reason` on a rejection, `returnId` on `VehicleReturned`); `ReserveVehicle` also carries an optional `startDate` (`yyyy-MM-dd`) and `SellVehicle` a required `buyoutDate` (`yyyy-MM-dd`, year 1970 to 2200); examples are in [`docs/events`](../events). A vehicle response carries `contractId`, the holder of a `LEASED` vehicle, else `null`. The database enforces `(status = 'LEASED') = (contract_id is not null)`, and `vehicle_lease_prior_km_check` does the same for the carried km and `vehicle_lease_list_price_check` for the lease list price (see [Vehicle swap](#vehicle-swap)).

| Command | Vehicle | Result |
|---|---|---|
| `ReserveVehicle` | unknown | `VehicleReservationRejected`, `NOT_FOUND` |
| | `IN_STOCK` | `LEASED` with the holder, the lease start date (`startDate`, null when absent), the handover mileage, carried km 0 and the lease list price (the car's `listPrice`), `VehicleReserved` |
| | `LEASED` for the same contract | unchanged (start, handover and lease list price kept), `VehicleReserved` again |
| | anything else, or a car this contract swapped out (a `vehicle_swap` row with its contract and old vehicle), even `IN_STOCK` | unchanged, `VehicleReservationRejected`, `NOT_IN_STOCK` |
| `ReleaseVehicle` | `LEASED` and the sender is the holder | `IN_SERVICE` after a damaged return (an open return of that contract with at least one damage line), else `IN_STOCK`; holder, lease start, handover, carried km and lease list price cleared, the open return `COMPLETED`; no reply |
| | anything else | nothing |
| `SellVehicle` | unknown | `VehicleSaleRejected`, `NOT_FOUND` |
| | `SOLD` to the same contract (`sold_contract_id`) | unchanged, `VehicleSold` again (no update, same `version`) |
| | not `LEASED`, or held by another contract (also a car this contract swapped out) | unchanged, `VehicleSaleRejected`, `NOT_HELD` |
| | `LEASED` by the sender, with an open return of that contract | unchanged, `VehicleSaleRejected`, `RETURNED` |
| | `LEASED` by the sender, no open return | `SOLD`; holder and every lease column (start, handover, carried km, lease list price) cleared; `sold_contract_id` and `sold_on` (`buyoutDate`) set; mileage kept; `VehicleSold` |

A sold car shows `soldOn` on the detail and in the list (null for a car sold by hand through the status API). The database enforces the sale with `vehicle_sale_shape_check`: `sold_contract_id` and `sold_on` are both set or both null, and only a `SOLD` car carries them. Races: the sale bumps `version`, so a return or swap with an older `version` gets 409; a return recorded first makes the sale answer `RETURNED`, and a swap that commits first makes it answer `NOT_HELD`. If the sale and a return or swap commit together, the `@Version` check lets one win and the loser retries on fresh state. Return and swap already need `LEASED`, so nothing moves a sold car.

Each command is applied once per `eventId` (table `processed_event`). The state change and the reply row in `outbox` commit in one transaction; a relay publishes the rows at least once. A lost `@Version` race (for example a manual move at the same moment) rolls back and the command is retried on fresh state. Malformed messages (bad JSON, unknown `type`, missing or non-UUID ids, a `startDate` that is not an ISO date, a `SellVehicle` without an ISO `buyoutDate` in 1970 to 2200) are skipped and logged with topic, partition and offset only. See [ADR 0008](../adr/0008-transactional-outbox-and-idempotent-consumers.md).

## Return inspection

A `LEASED` car is returned in two steps: the fleet manager records the inspection here, and the close of the contract releases the car later. Recording a return does not change the status: the car stays `LEASED` with its holder, its mileage becomes the reading, its `version` grows by 1 and the vehicle shows the open return as `returnId`. Fleet writes the return (`vehicle_return` and `vehicle_return_damage`, status `RECORDED`) and a `VehicleReturned` row (ids only) in one transaction. When the contract closes, `ReleaseVehicle` frees the car and marks the return `COMPLETED`. A damaged return (at least one damage line) ends `IN_SERVICE`, so the car needs the manual move `IN_SERVICE` to `IN_STOCK` before it can be leased again (rule `VehicleStatus.afterInspection`); an undamaged one ends `IN_STOCK`. A release without an open return (cancel, compensation) always gives `IN_STOCK`. See [ADR 0012](../adr/0012-vehicle-return-saga.md).

- **Lease start**: Fleet stores the `startDate` of `ReserveVehicle` as `leaseStartDate`. A return is accepted only when today in Europe/Berlin is on or after it. A lease from before this change (or a command without `startDate`) has no start date and accepts a return on any date.
- **Carried km**: `lease_prior_km` is the km driven in earlier cars of the lease: 0 at reserve, cleared at release, not null exactly while `LEASED` (check `vehicle_lease_prior_km_check`). A return copies it into `vehicle_return.prior_km` and the return response shows it as `priorKm`; a swap sets the replacement's carried km to the old car's carried km plus its km driven.
- **Handover mileage**: Fleet stores the mileage at reserve as the return's `startKm`, not the mileage at the start date. Km driven between the reserve (at signing) and the start date therefore count as driven. Leases signed before this change got the mileage at the migration.
- **Input**: `version` and `damages` are required; `odometerKm` is a whole number from 0 to 2,000,000 and not below the vehicle's mileage (422 otherwise); at most 10 damage lines, each with a description of 1 to 200 characters after trimming (no NUL) and an `amount` above 0 and at most 20000.00 with up to 2 decimals, as a plain decimal string or number (`"1e3"` is rejected). A shape error is 400 with `errors: [{field, message}]` and never echoes the sent value.
- **Order of checks**, only the first failure is reported: token (401), role (403), token without `preferred_username` (403), request shape (400), vehicle exists (404), `version` is current (409), vehicle is `LEASED` (409), no open return (409), lease start reached (409), odometer not below the mileage (422). A failed request writes and publishes nothing. One return per contract: a second one gets 409 also after the first was completed.
- **Reading**: `GET /api/fleet/returns/{id}` returns `id`, `vehicleId`, `contractId`, `returnDate`, `startKm`, `odometerKm`, `kmDriven`, `priorKm`, `damages[{description, amount}]`, `damagesTotal`, `status` (`RECORDED` or `COMPLETED`), `recordedBy`, `recordedAt`, `completedAt`. An unknown or non-UUID id is 404 with the detail "Return not found" (Billing matches on it). Damage text is personal-data prone, see [security](../security.md).

## Vehicle swap

A `LEASED` car can be replaced by an `IN_STOCK` one while the lease runs (damaged car, breakdown). One call does both cars in one local transaction, so either both change or nothing does; contract-service follows through the `VehicleSwapped` event (see [ADR 0020](../adr/0020-vehicle-swap.md)).

- **What happens**: the old car gets the reading as its mileage, loses holder, lease start, handover and carried km, and becomes `IN_SERVICE` when at least one damage line was recorded, else `IN_STOCK` (the same `VehicleStatus.afterInspection` rule as a return). The replacement becomes `LEASED` for the same contract with the same lease start, its own mileage as handover, carried km = the old car's carried km + its km driven, and the old car's lease list price (the old car's is cleared). Both `version`s grow by 1. The swap (`vehicle_swap`, `vehicle_swap_damage`) and a `VehicleSwapped` outbox row (vehicle facts and the odometer only, no damage text or amount) are written in the same transaction. The swap date is today in Europe/Berlin.
- **Who**: `fleet-manager` and `admin`; the token must carry `preferred_username` (it becomes `recordedBy`), checked before the body is read.
- **Order of checks**, only the first failure is reported: token (401), role (403), token without `preferred_username` (403), request shape (400), vehicle exists (404), `version` is current (409), vehicle is `LEASED` (409), no open return (409), lease start reached (409), replacement exists and is another car (422 on `replacementVehicleId`), replacement is `IN_STOCK` (409 "The replacement vehicle is not in stock"), price band (422 on `replacementVehicleId`), odometer not below the mileage (422 on `odometerKm`), km in the lease (carried km + odometer - handover) at most 2,000,000 (422 on `odometerKm`, "The lease would exceed 2000000 km"). A failed request writes and publishes nothing.
- **Price band**: `|replacement.listPrice - lease| * 10 <= lease`, with `lease` the old car's `leaseListPrice`, the price the lease was calculated on, exact and inclusive. The message states it in cents, lower bound rounded up, upper bound rounded down: for 24000.00 it is 21600.00 to 26400.00; for 24000.05 it is 21600.05 to 26400.05. The list filters `minListPrice` and `maxListPrice` give the same set. `lease_list_price` is set at reserve, inherited by the replacement and cleared at release and on the swapped-out car, so a chain of swaps never drifts; it is not null exactly while `LEASED`. Fleet V7 backfilled it from the old car of the lease's first swap, else from the car's own list price. See [ADR 0021](../adr/0021-swap-price-band-on-lease-price.md).
- **Concurrency**: both cars are updated by SQL guarded by `version` (old car, first) and `status = 'IN_STOCK'` plus `version` (replacement, second). A zero-row update is a 409 and rolls everything back, so of two writes on the same car exactly one wins. A concurrent `ReserveVehicle` of the replacement meets the version and one of them loses (the reserve is then answered `NOT_IN_STOCK`).
- **Input**: as for a return, plus `replacementVehicleId` (a UUID). Damage text and amounts are never echoed in an error and never logged.
- **Reading**: `GET /api/fleet/swaps/{id}` returns `id`, `contractId`, `oldVehicleId`, `newVehicleId`, `swapDate`, `startKm`, `odometerKm`, `kmDriven`, `priorKm`, `newStartKm`, `damages[{description, amount}]`, `damagesTotal`, `oldVehicleStatus`, `recordedBy`, `recordedAt`. An unknown or non-UUID id is 404 "Swap not found" (Billing matches on it).

Swap a vehicle. Returns 201 with `Location: /api/fleet/swaps/<swapId>` and the swap.

```bash
curl -i -b "$JAR" -H "X-XSRF-TOKEN: $XSRF" -X POST http://localhost:3000/api/fleet/vehicles/$ID/swap \
  -H 'Content-Type: application/json' \
  -d '{"version":3,"replacementVehicleId":"'$NEW'","odometerKm":7512,"damages":[{"description":"Dented door","amount":"420.00"}]}'
```

Read a swap (`fleet-manager`, `admin`, `accountant`, `billing-service`). Returns 200.

```bash
SWAP=<id from the response above>
curl -b "$JAR" http://localhost:3000/api/fleet/swaps/$SWAP
```

## Tenants

Vehicles, returns and swaps belong to the tenant in the caller's token (ADR [0023](../adr/0023-tenant-model.md),
[0024](../adr/0024-tenant-data-isolation.md)). Another tenant's vehicle is a 404, a VIN is unique per tenant, and a token
without a valid `tenant_id` gets 403. A Kafka command runs as the tenant in its `tenantId` ([ADR 0026](../adr/0026-tenant-in-events.md)); one without a valid tenant is
skipped. The outbox relay publishes every tenant's replies through the `fleet_sys` login. Billing reads returns and swaps
with its service token and names the tenant in `X-Tenant-Id`, accepted only from that role.

## Rules

- **VIN**: 17 characters of `A-H J-N P R-Z 0-9` (no I, O, Q). The service trims it and upper-cases it. The check digit is not validated. A VIN is registered once, whatever the status of the existing vehicle.
- **make, model**: not blank, at most 60 characters.
- **year**: 1990 to next calendar year.
- **listPrice**: EUR, above 0 and at most 10,000,000.00, up to 2 decimals. Accepted as a JSON string or number, always returned as a string with 2 places (`"19999.9"` returns `"19999.90"`). A third decimal is rejected, not rounded.
- **mileageKm**: whole number, 0 to 2,000,000. A new reading must be higher than the current one. An equal reading changes nothing (no write, same `version`). A lower reading gets 422. A `SOLD` vehicle accepts no reading. A `LEASED` vehicle does, for the return inspection.
- **version**: every status and mileage request carries the `version` the client read. A mismatch gets 409 and changes nothing. Each change adds 1.

Status and mileage requests are checked in this order, and only the first failure is reported:

1. Request shape (400)
2. Vehicle exists (404)
3. `version` is current (409)
4. Lifecycle (409) or mileage rule (422)

## API

The examples go through the shell origin, which proxies `/api` to the gateway (see [ADR 0004](../adr/0004-same-origin-api-proxy.md)). They need the full stack (see below) and a session: first sign in as `fleet` with the cookie jar from [security](../security.md#call-the-api-with-curl), which sets `JAR` and `XSRF`. Every call sends `-b "$JAR"`, and writes add the CSRF header. Without a session the API answers 401. Each call returns the vehicle as JSON: `id`, `vin`, `make`, `model`, `year`, `listPrice`, `mileageKm`, `status`, `version`, `contractId`, `leaseStartDate`, `leaseListPrice` (two decimals, `null` unless `LEASED`) and `returnId` (the open return; `null` when none).

Register. Returns 201 with `Location: /api/fleet/vehicles/<id>`, status `IN_STOCK`, `version` 0. Use a VIN that is not registered yet.

```bash
curl -i -b "$JAR" -H "X-XSRF-TOKEN: $XSRF" -X POST http://localhost:3000/api/fleet/vehicles \
  -H 'Content-Type: application/json' \
  -d '{"vin":"WVWZZZ1KZAW000001","make":"Volkswagen","model":"Golf","year":2024,"listPrice":"28990.00","mileageKm":12}'
```

The next calls use the `id` from the response:

```bash
ID=<id from the register response>
```

List. Returns 200 with `{items, page, size, total}`, newest first. `status` filters; `minListPrice` and `maxListPrice` filter by list price, both inclusive and optional (plain decimals from 0 with at most 2 decimals; 400 when malformed or min is above max, `1e3` is rejected); `page` starts at 0, `size` is 1 to 100 (default 20).

```bash
curl -b "$JAR" 'http://localhost:3000/api/fleet/vehicles?status=IN_STOCK&page=0&size=20'

# in stock between 21600.00 and 26400.00
curl -b "$JAR" 'http://localhost:3000/api/fleet/vehicles?status=IN_STOCK&minListPrice=21600.00&maxListPrice=26400.00'
```

Get one. Returns 200.

```bash
curl -b "$JAR" http://localhost:3000/api/fleet/vehicles/$ID
```

Change status. Returns 200 with `version` plus one.

```bash
curl -b "$JAR" -H "X-XSRF-TOKEN: $XSRF" -X POST http://localhost:3000/api/fleet/vehicles/$ID/status \
  -H 'Content-Type: application/json' \
  -d '{"status":"IN_SERVICE","version":0}'
```

Record mileage. Returns 200 with `version` plus one.

```bash
curl -b "$JAR" -H "X-XSRF-TOKEN: $XSRF" -X POST http://localhost:3000/api/fleet/vehicles/$ID/mileage \
  -H 'Content-Type: application/json' \
  -d '{"mileageKm":1500,"version":1}'
```

Record a return. Returns 201 with `Location: /api/fleet/returns/<returnId>` and the return. The vehicle must be `LEASED` and the `version` current.

```bash
curl -i -b "$JAR" -H "X-XSRF-TOKEN: $XSRF" -X POST http://localhost:3000/api/fleet/vehicles/$ID/return \
  -H 'Content-Type: application/json' \
  -d '{"version":3,"odometerKm":11262,"damages":[{"description":"Scratch on the rear bumper","amount":"350.00"},{"description":"Cracked windscreen","amount":420.55}]}'
```

Read a return (`fleet-manager`, `admin`, `accountant`). Returns 200.

```bash
RETURN=<id from the response above>
curl -b "$JAR" http://localhost:3000/api/fleet/returns/$RETURN
```

### Errors

Errors are `application/problem+json`.

| Status | When                                                                                          |
|--------|-----------------------------------------------------------------------------------------------|
| 400    | Invalid body or query. The body has `errors: [{field, message}]`.                              |
| 401    | No session (through the gateway), or no valid token (direct call).                            |
| 403    | The user's role may not write (or read a return or a swap), or the token has no `preferred_username` when recording a return or a swap. |
| 404    | The id is unknown or not a UUID. Detail "Vehicle not found" on every vehicle path (get, status, mileage, return, swap), "Return not found" or "Swap not found" on reads; never the id, also not in `instance`. |
| 409    | Duplicate VIN, stale `version`, a move the lifecycle forbids, a reading for a sold vehicle, or a return that is not allowed (vehicle not `LEASED`, return already open, before the lease start), or a swap that is not allowed (the same, or a replacement that is not `IN_STOCK`). |
| 422    | Mileage reading, or return or swap odometer, below the current one (the problem names both values); a swap replacement that is unknown, the same car or outside the price band; a swap that would exceed 2,000,000 km in the lease. Swap 422s carry `errors: [{field, message}]`. |
| 503    | The gateway cannot reach the fleet service.                                                   |

```json
{"detail":"Invalid request","status":400,"title":"Bad Request",
 "errors":[{"field":"vin","message":"must be 17 characters of A-H J-N P R-Z 0-9"}]}
```

## Screens

| Path          | Screen                                                                                       |
|---------------|----------------------------------------------------------------------------------------------|
| `/fleet`      | Vehicle list: table with a status filter in the URL (`?status=`), pages of 20, each row links to the detail. |
| `/fleet/new`  | Register form: same rules as the API, field errors inline, opens the detail on success.       |
| `/fleet/<id>` | Vehicle detail: fields, only the status moves the lifecycle allows, "Record mileage", which opens a dialog with "Mileage reading", "Cancel" and "Save". "Mark as sold" opens a dialog that asks for confirmation ("Cancel", "Confirm"). A stale version reloads the vehicle and says so inside the open dialog. A leased vehicle also shows "Record return" and, once its lease has started and its start date is known, "Swap vehicle" (dialogs, below), or the return panel. A vehicle sold by a buyout (`soldOn` set) also shows "Sold on {date} (buyout)"; a sold vehicle has no action, and a 409 on a return or swap of a car that turned out sold closes the dialog and shows the conflict message in the page alert. |

![Fleet list](../screenshots/fleet-list.png)

![Fleet detail](../screenshots/fleet-detail.png)

![Swap vehicle dialog](../screenshots/swap-dialog.png)

**Return form** (`fleet-manager` and `admin`, a `LEASED` vehicle without a `returnId`). Before the lease start in Berlin (the check is skipped when the start is unknown) the detail says "A return is possible from {date}". Otherwise "Record return" opens a dialog "Record return" with: odometer (km), up to 10 damage rows (description, amount in EUR; "Add damage", "Remove damage n") and a live total. Checks mirror the API (odometer a whole number, not below the current mileage, at most 2,000,000; description required, at most 200 characters; amount above 0 and at most 20000.00 with up to 2 decimals). Money stays a string and the total is summed in cents, no float math. "Continue" checks the rules and shows a confirmation step in the same dialog ("Record the return? The contract will be closed and this cannot be undone. A return before the contract end can be an early termination: the final invoice then adds the remaining principal of the installments not yet issued and a 3 % penalty."), with "Back" (or Escape) to return to the fields with their values and "Confirm" to send. The step stays while the request runs and falls back to the fields when it fails. A 422 marks the odometer and a 400 marks the named row field (`damages[2].amount` is the third row); a 409 reloads the vehicle and says so in the dialog, a 403 shows "You are not allowed to do that." in the dialog.

**Return panel** (a vehicle with a `returnId`): "Return recorded. Waiting for the final invoice and the contract to close.", and for `fleet-manager`, `admin` and `accountant` the return date, odometer, km driven, the damages table (caption "Damages") or "No damages recorded", and the total. Other roles see only the waiting text and no request for the return is made. The detail reads the vehicle every second for 30 s; then "Refresh" appears. When the vehicle leaves `LEASED`, the status region announces once "Vehicle back in stock" for `IN_STOCK` or "Vehicle sent to service" for `IN_SERVICE` (a return with damages).

**Swap dialog** (`fleet-manager` and `admin`, a `LEASED` vehicle without a `returnId`, from the lease start in Berlin; before it the "A return is possible from {date}" line stays and no swap is offered). "Swap vehicle" opens a dialog of that name with the price band line "Price band: {lower} to {upper} EUR, from the leased price {x}" (`x` is the vehicle's `leaseListPrice`; the band is computed from it in integer cents with `BigInt`, lower rounded up, upper rounded down; a vehicle without a lease list price shows the "could not be loaded" state, loads no replacements and cannot be sent), a native "Replacement vehicle" choice of the in-stock vehicles in the band ("{make} {model} · {VIN} · {listPrice}"; every page of `GET /api/fleet/vehicles?status=IN_STOCK&minListPrice=&maxListPrice=&size=100` is loaded; "No vehicle in stock between {lower} and {upper}" when there is none), "Odometer (km)" and the damage rows of the return form (one shared component). "Continue" checks the fields and shows the confirmation in the same dialog ("Swap the vehicle? The contract continues with {VIN}. The old vehicle goes to In service, and excess km and damages are billed on a separate invoice. This cannot be undone."; "In stock" when there are no damage rows) with "Back" (or Escape) and "Confirm". A 422 or 400 returns to the fields and marks the one it names; a 409 says in the dialog that the vehicle or the replacement changed meanwhile and reloads the vehicle and the choice. On success the dialog closes, focus moves to the heading and the detail shows a "Swap" section: "Vehicle swapped. The contract now uses {VIN}." (the VIN links to the replacement), the swap date, odometer, km driven and damages total. The section shows until the page is reloaded.

The return form and the mileage dialog share their rules in one file (`frontend/remotes/fleet/src/vehicle-rules.ts`). The server stays the authority.

## Accessibility

- Every screen renders one `<h1>` outside its loading, error and 404 branches, so it keeps focus. `useScreenTitle` from `@erp/ui` sets the title (`Vehicles · Fleet`; on the list and the detail `Loading: …` and `Error: …` prefixes while loading or after a failed load; a 404 is its own state with the heading "Vehicle not found") and moves focus to the h1 after a navigation, not on first load.
- The vehicle table has a visually hidden caption "Vehicles" and `scope="col"` headers. Its wrapper becomes a focusable named region only while it overflows (`TableRegion` from `@erp/ui`).
- One visually hidden `role="status"` per screen: "Loading vehicles…", then "{n} vehicles" 500 ms after the list settled; on the detail "Loading vehicle…", the vehicle name once loaded, "Mileage recorded", "Status changed to …", "Vehicle sold", "Vehicle swapped". After a return is recorded: "Return recorded", and "Vehicle back in stock" (`IN_STOCK`) or "Vehicle sent to service" (`IN_SERVICE`) when the poll sees the vehicle leave `LEASED`. Errors use the screen's `role="alert"`.
- Field errors set `aria-invalid` and `aria-describedby` only while the error exists. Each dialog is named by its heading and takes focus on its first field ("Cancel" in the sell dialog); Escape, "Close" and "Cancel" close it and give focus back to its opener, a click on the backdrop only when nothing was typed. Errors of a request show in the dialog's own alert above its buttons, not on the page. After a dialog's action succeeds (mileage, sold, return) it closes, the focus goes to the h1 and the status region says it. If a reload or poll makes the action unavailable, the dialog closes and the message moves to the page. In the return form every damage row has its own names ("Damage 1 description", "Damage 1 amount (EUR)", "Remove damage 1"); the live total is plain text, not a live region, so typing is not announced. "Add damage" moves focus to the new row's description, "Remove damage" to the next row's description (or "Add damage" when the last row went), and a server error focuses the marked field.
- Text on the page background sits on the sand page (title, pager); inputs have an opaque fill, 3:1 borders, links use `accent-hi`, row links are at least 24 px high.

## Motion

Opening a vehicle morphs its list row into the detail card, and "Back to list" morphs the card back into the row. This uses the View Transitions API, so it runs in Chromium. Other browsers, and users who prefer reduced motion, get an instant change. The detail shows the row's data at once and keeps status and mileage actions disabled until fresh data arrives. The list shows the last page you saw at once, then refreshes it. A successful status move fades and scales the new status in once. It does not animate on load or with reduced motion.

## Run it

Full stack: the gateway, the fleet service, the shell and the Fleet remote in containers.

```bash
scripts/infra.sh up --app
```

Open http://localhost:3000/fleet and sign in (dev users are in [security](../security.md)). Stop it with `scripts/infra.sh stop`.

Fleet alone, with the infrastructure up (Postgres is enough). `bootRun` reads the repo `.env` (port and DB password), so no exports are needed:

```bash
scripts/infra.sh up
./gradlew :services:fleet-service:bootRun           # API on http://localhost:8081
pnpm -C frontend --filter fleet dev                 # UI on http://localhost:3001/fleet
```

The remote's dev server proxies `/api` to `ERP_GATEWAY_URL` (default `http://localhost:8080`). To use the UI standalone against the service you just started, run the gateway too (`./gradlew :services:gateway:bootRun`).
