## Why

At the end of a lease the customer can today only hand the car back. Many lessees want to keep it, and leasing
companies sell it to them for the residual value agreed at signing. The owner wants that buyout: the customer buys the
car, the contract closes, and the car leaves the fleet as sold, with no return inspection.

## What Changes

- **Buyout in Contracts.** A `sales` or `admin` user buys out a `SIGNED` contract from its detail:
  `POST /api/contracts/{id}/buyout {version}`. The buyout date is today in Europe/Berlin. It is allowed from the
  **first day of the last month of the term** (`startDate` plus `termMonths − 1` months, which is the due date of
  installment n−1) and stays allowed **after the contract end until the car is returned** (owner decision: "until the
  car is returned"). Before that window only the early termination of ADR 0017 (a return) ends the lease.
- **New transient status `BUYING_OUT`**; the final status stays `CLOSED`, marked as a buyout by a `buyout` block on
  the contract (date, who, when). No new final status: every reader of `CLOSED` keeps working.
- **Saga, orchestrated by contract-service** (ADR 0009 / 0012 style): contract writes `SellVehicle` to Fleet; Fleet sells the car (`LEASED` → `SOLD`, holder cleared, sale date and contract stored) and
  replies `VehicleSold`, or `VehicleSaleRejected` (`NOT_FOUND`, `NOT_HELD`, `RETURNED`); on `VehicleSold` contract
  publishes `ContractBoughtOut`; Billing issues a `BUYOUT` invoice and replies `FinalInvoiceIssued` (reused: "the
  contract's closing invoice"); contract closes. A rejection puts the contract back to `SIGNED`.
- **Fleet is the arbiter of the races.** A return or a swap recorded first makes Fleet reject the sale; a sale first
  makes the return and swap 409 (the car is no longer `LEASED`). contract-service also applies `VehicleReturned` and
  `VehicleSwapped` to a `BUYING_OUT` contract. A `BUYING_OUT` contract cannot be cancelled (cancel is only possible
  before the start, so the two never overlap by date).
- **Price (Billing).** `BUYOUT` invoice = residual value (stored at signing) + the stored principal of the installments
  the buyout voids (`SCHEDULED` and due after the buyout date; interest forgiven, no penalty: same voiding rule as
  ADR 0017) + rent for days after the contract end (ADR 0016) when the buyout is later than the end. Issued, overdue
  and paid installments stay as they are and remain payable: they are the "unpaid invoices that are due" of the price
  and are not billed twice. Worked example: buyout on 2030-12-10 voids installment 48, invoice 7200.00 + 279.97 =
  7479.97. Due 14 days after issue, late fees like any invoice, 0.00 is paid at once.
- **No inspection**: no mileage reading, no damage lines, no excess-mileage charge.
- **Events** carry ids and a date only: `SellVehicle {contractId, vehicleId, buyoutDate}`, `VehicleSold`,
  `VehicleSaleRejected {reason}`, `ContractBoughtOut {contractId}`. No amounts. ADR 0022 records the saga.
- **UI.** Contracts: "Buy out vehicle" opens a confirmation dialog (ADR 0019); `BUYING_OUT` is polled; a closed
  buyout shows "Bought out on {date}" and a "Buyout invoice" link; before the window "A buyout is possible from
  {date}". Billing: "Buyout" in the list, a "Buyout" section on the detail. Fleet: a sold car shows "Sold on {date}
  (buyout)".
- Docs: ADR 0022, event catalog, `docs/domain.md` (contract and vehicle diagrams, scenario 5, glossary, out-of-scope
  wording), `docs/modules/{fleet,contracts,billing}.md`, `docs/architecture.md`, `docs/security.md`,
  `docs/accessibility.md`; the `CLAUDE.md` "Sagas" line (owner approved 2026-12-04). README and screenshots are
  refreshed once after development (owner's standing rule).

Out of scope: a buyout before the last month (that is an early termination), a price quote from Billing before the
request, negotiating the price, paying before the car is sold, resale to third parties, title transfer documents,
undoing a buyout, screenshots (owner decision).

## Capabilities

### New Capabilities

- `vehicle-buyout`: who may buy out, the window, the request, the `BUYING_OUT` state, the saga outcomes, the races and
  the contract's `buyout` block.
- `buyout-invoice`: the price, the voiding, the late-use rent, dates and status, the contract read and its checks,
  idempotency.

### Modified Capabilities

- `contracts`: status list, return and swap applied to a `BUYING_OUT` contract, closing on the closing invoice without
  a release after a buyout, events for Fleet and Billing, access by role.
- `fleet-vehicles`: `SellVehicle` and its replies, the sale stored on the vehicle, event fields, duplicate and
  malformed commands.
- `billing`: invoice kind `BUYOUT` in find results; the contract read accepts `BUYING_OUT`.
- `swap-invoice`: a swap of a `BUYING_OUT` contract is still billed.
- `contracts-ui`: status filter, buyout from the detail, closed-by-buyout view.
- `billing-ui`: buyout invoices in the list and detail.
- `fleet-ui`: a sold vehicle shows its sale.
- `accessibility`: the buyout states in Contracts, Billing and Fleet are audited.
- `local-environment`: the full stack runs a buyout.
- `observability`: the saga gauge counts `BUYING_OUT`.

## Dependencies

- **`tidy-followups` lands first.** It takes ADR 0021 and Fleet `V7` (`vehicle.lease_list_price`). This change uses
  ADR **0022** and Fleet **V8**, and the sale clears `lease_list_price` with the other lease columns. contract `V7`
  and billing `V10` are assumed free; re-check after `tidy-followups` merges and renumber if it took them. Rebase on
  `main` before group 2.

## Impact

- `services/fleet-service`: V8 (sale columns), `SellVehicle` handling, replies, `soldOn` on the vehicle response.
- `services/contract-service`: V7 (status `BUYING_OUT`, buyout columns), buyout endpoint and security matcher,
  replies, `ContractBoughtOut`, gauge.
- `services/billing-service`: V10 (kind `BUYOUT`, residual and buyout date, widened checks, one closing invoice per
  contract), contract read, handler, API.
- `frontend/remotes/{contracts,billing,fleet}`, `frontend/fixtures`, `frontend/stack-e2e`, `scripts/infra.test.sh`.
- No new topic, ACL, Keycloak client, gateway route or Compose change.
