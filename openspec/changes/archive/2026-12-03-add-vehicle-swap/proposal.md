## Why

A customer whose car breaks down or must go back to the workshop mid-lease can today only return it, which closes the
contract and bills an early termination. Leasing companies swap the car instead and keep the contract running. The
owner wants that swap: same contract, same payment, a like-for-like car, and the old car inspected and charged like a
return.

## What Changes

- **Swap in Fleet.** A `fleet-manager` or `admin` swaps the vehicle of an active lease from the Fleet detail of the
  `LEASED` car: `POST /api/fleet/vehicles/{id}/swap` with the version read, the replacement vehicle id, the old car's
  odometer reading and 0 to 10 damage lines (the return's rules). The swap date is today in Europe/Berlin. "Active"
  is decided in Fleet as for a return: the car is `LEASED`, has no open return and its lease start date has come.
- **Like for like.** The replacement must be `IN_STOCK`, another vehicle, and its `listPrice` within ±10 % of the
  current vehicle's `listPrice` (inclusive, exact decimals; `listPrice` is the only price Fleet stores). Payment,
  schedule and installments are not touched.
- **Atomic in Fleet.** In one transaction the old car gets the reading and leaves the lease (`IN_SERVICE` when at least
  one damage line was recorded, otherwise `IN_STOCK`, no holder), the replacement becomes `LEASED` for the same
  contract with the same lease start and its current mileage as handover, and a swap record is stored with the
  inspection. Fleet publishes `VehicleSwapped`. A second swap of the same lease is allowed later.
- **Damaged return goes to service (owner decision).** The same rule now applies to the return: at the close, a car
  whose return recorded at least one damage is released to `IN_SERVICE` instead of `IN_STOCK`. **BREAKING
  (behaviour)**: the return saga's end state changes for damaged cars; the fleet manager moves the car back to stock
  with the existing status change.
- **A lease cannot take back a swapped-out car**: a late `ReserveVehicle` of that contract for it is rejected.
- **Price filters on the vehicle list**: `minListPrice` and `maxListPrice` (inclusive) on `GET /api/fleet/vehicles`,
  used by the replacement picker.
- **Km carry over.** The replacement carries the km already driven in the lease (`priorKm`). Returns and swaps store
  it, and every excess-mileage computation uses the km driven in the whole lease.
- **contract-service orchestrates the follow-up**, as for the return: on `VehicleSwapped` a `SIGNED` contract takes the
  new vehicle (id, VIN, make, model), appends a swap history row (old and new vehicle, date, odometer of the old car,
  handover km of the new one) and publishes `ContractVehicleSwapped` to Billing. Any `CANCELLED` contract sends
  `ReleaseVehicle` for the replacement (compensation). The contract's `listPrice` stays the price the lease was
  calculated on.
- **Swap invoice in Billing.** Billing reads the contract and the swap (new Fleet read for `billing-service`) and
  issues a separate invoice of kind `SWAP`: excess mileage with the return formula up to the swap date (started months
  from the contract start, km driven in the lease, minus excess km billed at earlier swaps) plus the damages. Due 14
  days after issue, late fees like any invoice. No invoice when the amount is 0.00. It never voids installments and is
  not a final invoice.
- **Final invoice counts the whole lease.** km driven = prior km + km on the returned car; excess km already billed at
  swaps are deducted. Unchanged for a lease without swaps.
- **Events.** `VehicleSwapped` (Fleet) carries ids plus the new car's VIN, make and model and the swap's km and date,
  so Contracts needs no Fleet read; `ContractVehicleSwapped` carries ids only. No amounts, names or damage text travel.
  ADR 0020 records the swap saga, the event rule and the "damaged car goes to service" rule.
- **UI.** Fleet: a "Swap vehicle" button opens the swap form in a modal (`Dialog` from `@erp/ui`): replacement picked
  from in-stock cars in the price band, odometer, damages, a confirmation step; then a result panel. Contracts: "Vehicle swaps" table on the detail. Billing: swap invoices ("Swap" in
  the list, a "Swap" section on the detail).
- Docs: ADR 0020, event catalog, `docs/domain.md` scenario 4, `docs/modules/{fleet,contracts,billing}.md`,
  `docs/architecture.md`, `docs/security.md`, `docs/accessibility.md`.

Out of scope: swapping before the lease start, a swap requested or approved in Contracts, credit or overdue checks
before a swap, re-pricing or a new schedule, a price band against the originally leased car (the band follows the
current car, see design), undoing or correcting a swap, a swap history screen in Fleet, README and screenshots
(deferred by the owner).

## Capabilities

### New Capabilities

- `vehicle-swap`: the swap in Fleet: who, when, the price band and replacement rules, the inspection of the old car,
  what happens to both cars, km carried over, the swap record and its read, the event.
- `swap-invoice`: the invoice Billing issues for a swap: allowance up to the swap date, excess km already billed, the
  damage lines, dates, the zero case, the swap read and its checks.

### Modified Capabilities

- `fleet-vehicles`: event fields include `VehicleSwapped`; `billing-service` may also read a swap; reserve starts 0
  carried km and rejects a car the lease swapped out; release clears carried km and sends a damaged returned car to
  `IN_SERVICE`; price filters on the list.
- `vehicle-return`: the return stores and shows `priorKm`; a damaged return ends `IN_SERVICE`; `billing-service` may
  also read a swap.
- `final-invoice`: km driven in the whole lease minus excess km billed at swaps; the return read checks `priorKm`.
- `contracts`: vehicle swapped, swap history on the detail, `ContractVehicleSwapped`, compensation for a cancelled
  contract.
- `billing`: invoice kind `SWAP` in find results; `ContractVehicleSwapped` is a known event, applied once per swap.
- `fleet-ui`: swap a vehicle from the detail; the return follow-up announces "Vehicle sent to service".
- `contracts-ui`: swap history on the contract detail.
- `billing-ui`: swap invoices in the list and detail.
- `accessibility`: the swap states in Fleet, Contracts and Billing are audited.
- `local-environment`: the full stack runs a swap; the full-stack return (with a damage) ends `IN_SERVICE`.

## Dependencies

- **`adopt-form-dialogs` lands first.** It adds the shared `Dialog` component to `@erp/ui` (native `<dialog>`, full-
  screen sheet on mobile, centred modal on desktop) and moves the detail-page action forms, the return form included,
  into modals opened by a button. This change builds the swap form on that `Dialog` and on the return form's damage
  rows as `adopt-form-dialogs` leaves them, following its ADR 0019 (action forms in dialogs): no button inside
  repeats the opener's name, the confirmation is a step inside the same dialog (Continue / Back / Confirm), errors
  stay in the dialog. It adds no local confirmation dialog. This change's own ADR is therefore 0020. Rebase on `main` after
  `adopt-form-dialogs` merges and before group 5 (Fleet remote).

## Impact

- `services/fleet-service`: V6 migration (prior km, `vehicle_swap`, damage lines), swap API and read API, security
  matchers, `VehicleSwapped` in the outbox, reserve and release keep prior km, release after a damaged return,
  list price filters.
- `services/contract-service`: V6 migration (swap history), `VehicleSwapped` handler and compensation,
  `ContractVehicleSwapped`, `swaps` on the detail.
- `services/billing-service`: V9 migration (kind `SWAP`, swap columns), `FleetClient` swap read, handler, prior km
  and billed excess in the final invoice, API fields.
- `frontend/remotes/{fleet,contracts,billing}` (fleet: swap dialog, return follow-up message), `frontend/fixtures`, `frontend/stack-e2e`, `scripts/infra.test.sh`.
- No change to Kafka topics or ACLs, Keycloak, the gateway or Compose (Billing already reads Fleet).
