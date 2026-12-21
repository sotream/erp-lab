## Context

- contract-service orchestrates the signing (ADR 0009) and the return (ADR 0012): `VehicleEventListener` /
  `BillingEventListener` → `ReplyEventHandler` (dedupe by `processed_event`) → `ContractReplies`. Commands go to
  `fleet.vehicle-commands` (key vehicle id), contract events to `contract.contract-events` (key contract id). The
  contract stores `residualValue`, `monthlyPayment`, `termMonths`, `startDate` and the full schedule per row
  (`principal` included, ADR 0006). Statuses: `DRAFT, SIGNING, SIGNED, RETURNING, CLOSED, CANCELLED`
  (`contract_status_check`). Cancel works only before the start (and on drafts and `SIGNING`).
- Fleet already has `SOLD` (final; the status API reaches it only from `IN_STOCK`; no mileage on a sold car). Reserve
  and release live in `VehicleReservations` (JPA `@Version` on the vehicle); return and swap use
  `update … where version = ?`. A `LEASED` car has holder and lease columns tied to the status by named checks
  (`vehicle_holder_check`, `vehicle_lease_km_check`, `vehicle_lease_prior_km_check`; `tidy-followups` adds
  `lease_list_price` in V7).
- Billing's `ContractEventHandler.returned` already implements "void `SCHEDULED` installments due after a date, lock
  them `for update`, sum their stored principal" (ADR 0017 D5) and the late-return rent (ADR 0016) inside
  `FinalCharge.compute`. `CreditBalance.lock(contractId)` serialises the per-contract handlers. Invoice kinds:
  `INSTALLMENT, FINAL, SWAP`; `invoice_final_idx` allows one `FINAL` per contract.
- Latest migrations: fleet V6 (V7 taken by `tidy-followups`), contract V6, billing V9. ADRs up to 0020; 0021 is
  `tidy-followups`'s.
- Worked example (`frontend/fixtures/quote-worked-example.json`): 24000.00 car, 4800.00 down, 48 months, 30 %
  residual (7200.00), start 2027-01-01, monthly payment 316.67; row 47 due 2030-12-01; row 48 due 2031-01-01 with
  payment 316.75, interest 36.78, principal 279.97, balance 7200.00.

## Goals / Non-Goals

**Goals:** the owner's buyout as a saga in the existing style; one arbiter (Fleet) for buyout vs return vs swap; a
price that reuses the voiding and rent rules already in Billing; ids and dates only in events; no new topic, ACL,
Keycloak client or service call path.

**Non-Goals:** a price preview from Billing, withdrawing a buyout once requested, paying before the sale, title
documents, a buyout history screen in Fleet, backfilling anything.

## Decisions

### D1. Saga shape: contract-service orders the sale, Fleet decides, Billing bills, contract closes

```mermaid
sequenceDiagram
    actor S as Sales (contracts remote)
    participant C as contract-service
    participant K as Kafka
    participant F as fleet-service
    participant B as billing-service
    S->>C: POST /api/contracts/{id}/buyout {version}
    C->>C: SIGNED to BUYING_OUT, buyout date, outbox SellVehicle (one tx)
    C-->>S: 202
    C->>K: fleet.vehicle-commands SellVehicle {contractId, vehicleId, buyoutDate}
    K->>F: SellVehicle
    F->>F: LEASED and held, no open return: SOLD, holder cleared, sale stored, outbox VehicleSold
    F->>K: fleet.vehicle-events VehicleSold / VehicleSaleRejected {reason}
    K->>C: reply
    C->>C: VehicleSold: outbox ContractBoughtOut / rejected: back to SIGNED
    C->>K: contract.contract-events ContractBoughtOut {contractId}
    K->>B: ContractBoughtOut
    B->>C: GET /api/contracts/{id} (service token)
    B->>B: BUYOUT invoice, void later installments, outbox FinalInvoiceIssued (one tx)
    B->>K: billing.billing-events FinalInvoiceIssued {contractId, invoiceId}
    K->>C: FinalInvoiceIssued
    C->>C: BUYING_OUT to CLOSED (no ReleaseVehicle)
```

- Like signing, the user acts in Contracts and Fleet answers a command; like the return, Billing's invoice closes the
  contract. contract-service stays the only orchestrator; Fleet and Billing never consume each other's events.
- **Sell before billing.** The sale is the one step that can be refused (the car was returned or swapped meanwhile);
  doing it first means nothing is billed for a buyout that cannot happen and nothing is ever compensated. After
  `VehicleSold` the remaining steps cannot be refused, only delayed (or skipped on corrupt data, D9).
- **Reply reuse.** Billing answers with the existing `FinalInvoiceIssued` ("the contract's closing invoice is
  issued"); contract-service branches on its own status (`RETURNING` → close and release, `BUYING_OUT` → close). No
  new reply type, no listener change in contract-service for Billing.
- Rejected: Billing first (invoice, then sale): a rejected sale would leave an issued invoice to void and a credit to
  explain. Rejected: a "sale pending" state in Fleet resolved at the close: a second Fleet state and command for the
  same guarantee the version check already gives. Rejected: choreography, for ADR 0012 D1's reasons.

### D2. The window: from the last month of the term, until the car is returned

- `windowStart = startDate.plusMonths(termMonths − 1)` (Java clamps like the schedule; it is the due date of
  installment n−1). "Last month of the term" is the month whose end is the contract end (ADR 0016: the due date of the
  last row). Today in Europe/Berlin (injected clock) must be ≥ `windowStart`. Worked example: 2030-12-01.
  contract-service serves it as `buyoutFrom` on the detail (not the list) so the remote does no date maths.
- **After the contract end it stays allowed while the contract is `SIGNED`** (the owner's "until the car is
  returned"). Reason: a lessee who keeps the car past the end is exactly the one who wants to buy it, and refusing
  would only force a return-and-resell that the system does not model. To keep this from undercutting a late return,
  the buyout after the end pays the same rent per day as a late return (D3). A recorded return ends the window: the
  contract is `RETURNING` (409), and Fleet rejects an in-flight sale with `RETURNED`.
- Cancel and buyout never overlap: cancel needs a date before the start, the window starts at least 11 months after
  it (term ≥ 12). `BUYING_OUT` is simply not cancellable.

### D3. The price

```
voided             = installments SCHEDULED and due after buyoutDate (locked for update)   ADR 0017 rule
remainingPrincipal = Σ stored principal of the voided rows                                 exact
contractEnd        = due date of the last schedule row
daysLate           = max(0, days from contractEnd to buyoutDate)                           Berlin dates
rent               = monthlyPayment × daysLate / 30, half-even, once (only daysLate > 0)  ADR 0016 rule
amount             = residualValue + remainingPrincipal + rent
```

- **Future installments are voided, their principal is charged, their interest forgiven, no penalty.** This is the
  early-termination rule of ADR 0017 minus the 3 % penalty: the buyout in the window is the contractual end, not a
  breach. Charging the residual alone after voiding would let the customer skip the last month's principal; leaving
  the installment `SCHEDULED` would have Billing issue an invoice for a closed contract. Equivalently, the amount in
  the window is the schedule balance after the last installment not voided.
- **"Unpaid invoices that are due" stay their own invoices.** `ISSUED`, `OVERDUE` and `PAID` installments, swap
  invoices and their late fees are not touched and not repeated in the buyout invoice: they are already billed, keep
  their due dates and fees, and the credit balance pays them oldest first. Rolling them into one invoice would need a
  "transferred" state for every invoice kind; the customer still owes exactly the same total.
- **Rent after the end (owner confirmed 2026-12-04):** without it, keeping the car 6
  months past the end and then buying it costs the same as buying on time, while returning it late costs rent. ADR
  0017 closed the same kind of loophole.

| Buyout date (worked example) | Installment 47 (due 2030-12-01) | Installment 48 (due 2031-01-01) | Buyout invoice |
| --- | --- | --- | --- |
| 2030-11-30 | | | 409, before the window |
| 2030-12-01 | issued, stays payable | `SCHEDULED` → `VOID`, principal 279.97 | 7200.00 + 279.97 = **7479.97** |
| 2030-12-10, 47 unpaid | `OVERDUE` 316.67 + fees, stays payable | `VOID` | 7479.97; the customer owes 7479.97 + 316.67 + fees |
| 2030-12-20 | paid | issued 2030-12-18, stays payable 316.75 | **7200.00** (7516.75 with 48: 36.78 of interest more than on 12-10, as in ADR 0017 D2) |
| 2031-01-01 (end) | paid | issued | 7200.00 |
| 2031-01-11 | paid | issued | 7200.00 + 105.56 (316.67 × 10 / 30 = 105.5567) = **7305.56** |
| residual 0 %, after 48 issued | | | 0.00, `PAID` at once |

- **Rent uses the contract's `monthlyPayment` (316.67)**, the same input the late return uses (ADR 0016), never the
  last row's 316.75.
- **Status at handling decides the voiding (intended, ADR 0017 D5).** The buyout date fixes which due dates count
  and the days of rent; an installment that the job issued before Billing handled the event stays payable in full.
  A buyout dated 2030-12-10 but handled on 2030-12-19 (after 48 was issued on 12-18) gives 7200.00 plus the issued
  316.75: 36.78 (48's interest) more than if handled on 12-10. Same for row 47 on the window start while the job is
  down: it is due on, not after, the buyout date, so it is never voided and is issued later; and row 48 on a buyout
  dated 2031-01-01 is due on that day, so it stays payable and the invoice is 7200.00 with no rent.
- The late-fee cap is 10 % of the buyout amount (7479.97 → 748.00), like any invoice. Money is `BigDecimal`, scale 2;
  the rent is the only rounding (half-even), as in Billing today.

### D4. Status naming: transient `BUYING_OUT`, final `CLOSED` with a `buyout` block

- `BUYING_OUT` mirrors `SIGNING` and `RETURNING`: it blocks a second request and a cancel, is polled by the remote and
  counted by the saga gauge. The final state stays `CLOSED`, because everything downstream (list filter, Billing's
  status checks, the closed view, reports) means "the lease is over" by it; the `buyout` block (date, requestedBy,
  requestedAt) says how. A closed contract with `buyout` was bought out; one with `returnId` was returned; the DB
  check makes them exclusive.
- Rejected: a final `BOUGHT_OUT` status (every reader of `CLOSED` would need a second value). Rejected: a separate
  `closure` column (it would only duplicate "buyout block present").
- A rejection, or a swap applied while `BUYING_OUT`, puts the contract back to `SIGNED` and clears the block; the remote sees the change through its poll.
  No rejection reason is stored (the contract is `RETURNING` after a return, or shows the new car after a swap; the
  reason is in the INFO log line with ids).

### D5. Races and idempotency (Fleet is the arbiter)

| Situation | Result |
| --- | --- |
| Buyout vs return, return recorded first | Fleet sees the open return: `VehicleSaleRejected RETURNED`. Same key and topic: contract sees `VehicleReturned` first (`BUYING_OUT` → `RETURNING`, block cleared), the rejection then changes nothing. Return saga runs unchanged |
| Buyout vs return, sale first | car `SOLD`, version bumped: the return's `update … where version = ?` and status check give 409 |
| Return and sale commit at the same time | the return's guarded update and the consumer's JPA `@Version` update meet on the vehicle row; one wins, the consumer retries on fresh state and answers `RETURNED` |
| Buyout vs swap, swap first | `VehicleSwapped` reaches the `BUYING_OUT` contract first: new car, `ContractVehicleSwapped`, and back to `SIGNED` with the buyout block cleared (the old car's sale cannot succeed). The later `NOT_HELD` for the old car is filtered out by vehicle id and changes nothing, even if sales has meanwhile requested a second buyout of the new car |
| Buyout vs swap, sale first | old car `SOLD`: the swap's version update fails (409); the replacement stays `IN_STOCK` (rollback) |
| Buyout vs cancel | exclusive by date (D2); `BUYING_OUT` is 409 to cancel; two requests with one version: JPA `@Version`, one 202 and one 409 |
| Repeated `SellVehicle` (new eventId) | car already `SOLD` to that contract: `VehicleSold` again |
| Duplicate event (same eventId) | `processed_event` in every consumer |
| `VehicleSold` again with a new eventId while `BUYING_OUT` | a second `ContractBoughtOut`; Billing finds the `BUYOUT` invoice and replies again (no second invoice) |
| `FinalInvoiceIssued` again for `CLOSED` | no change |
| Two `ContractBoughtOut` in parallel | `CreditBalance.lock` serialises them; the second finds the row locked, then the `BUYOUT` invoice (`invoice_closing_idx`) and replies with its id |
| Job issues installment 48 while the buyout invoice is stored | as ADR 0017 D5: rows locked `for update` and voided with a version bump; the job retries and skips `VOID`; or the job wins and 48 stays issued and is not in the amount |
| Fleet down | contract stays `BUYING_OUT`; the relay resends; no timeout (like `SIGNING`) |
| Billing skips (404, failed check, row mismatch) | stuck buyout: contract `BUYING_OUT`, car `SOLD`, one ERROR line with ids; no automatic fix, the manual remedy of D12 re-publishes `ContractBoughtOut` |

### D6. Contract data and API (V7)

```sql
alter table contract drop constraint contract_status_check;
alter table contract add constraint contract_status_check
  check (status in ('DRAFT','SIGNING','SIGNED','BUYING_OUT','RETURNING','CLOSED','CANCELLED'));
alter table contract add column buyout_date date, add column buyout_requested_by varchar(255),
  add column buyout_requested_at timestamptz;
alter table contract add constraint contract_buyout_shape_check check (
  ((buyout_date is null) = (buyout_requested_by is null))
  and ((buyout_date is null) = (buyout_requested_at is null))
  and (status <> 'BUYING_OUT' or buyout_date is not null)
  and (buyout_date is null or (status in ('BUYING_OUT', 'CLOSED') and return_id is null)));
```

- `POST /api/contracts/{id}/buyout`, `BuyoutRequest {Long version}` (`@NotNull`). `ContractService.buyout` follows
  `sign`: validate, 404, then 409 if the version is stale, the status is not `SIGNED` or `today(Berlin)` is before
  `startDate.plusMonths(termMonths - 1)`; set `BUYING_OUT` and the three fields, `saveAndFlush` (optimistic lock →
  409), `outbox.sell(id, vehicleId, buyoutDate)`. `requestedBy` is `preferred_username`. Security: add
  `/api/contracts/*/buyout` to the existing `POST` matcher for `sales`, `admin`.
- `ContractResponse` gains `buyoutFrom` (detail only, `startDate.plusMonths(termMonths - 1)`) and `buyout {date,
  requestedBy, requestedAt}` when set. The `billing-service` role reads it on the detail.
- `VehicleEventListener` accepts `VehicleSold` and `VehicleSaleRejected` (`reason` in `NOT_FOUND`, `NOT_HELD`,
  `RETURNED`). `ContractReplies`: `sold` (`BUYING_OUT` and same vehicle → `outbox.event("ContractBoughtOut", id)`),
  `saleRejected` (`BUYING_OUT` and same vehicle → `SIGNED`, fields cleared, INFO line with ids and reason);
  `returned` accepts `BUYING_OUT` (`RETURNING`, fields cleared); `swapped` accepts `BUYING_OUT` and sets `SIGNED` with
  the fields cleared, so the reply filter by vehicle id makes the old car's late rejection a no-op; `finalInvoiced` closes `BUYING_OUT` without
  `ReleaseVehicle`. `Outbox.sell` writes `buyoutDate`.
- `SagaGauges` adds `BUYING_OUT`. Tests write `frontend/fixtures/contract-buying-out.json` and
  `contract-bought-out.json` when `ERP_WRITE_FIXTURES=1`.

### D7. Fleet data and command (V8)

```sql
alter table vehicle add column sold_contract_id uuid, add column sold_on date;
alter table vehicle add constraint vehicle_sale_shape_check check (
  ((sold_contract_id is null) = (sold_on is null))
  and (sold_contract_id is null or status = 'SOLD'));
```

- `VehicleCommandListener` accepts `SellVehicle` with a required ISO `buyoutDate` (year 1970 to 2200);
  `VehicleCommand` gains `buyoutDate`. `CommandDispatcher` calls `VehicleReservations.sell(contractId, vehicleId,
  date)` → `SOLD | NOT_FOUND | NOT_HELD | RETURNED` and replies through `Outbox.reply` (key contract id).
- `sell`: unknown → `NOT_FOUND`; `SOLD` with `sold_contract_id` = contract → `SOLD` (repeat); not `LEASED` or another
  holder → `NOT_HELD`; open return (`vehicle_return` `RECORDED` for the contract) → `RETURNED`; else status `SOLD`,
  holder and every lease column null (`lease_list_price` from `tidy-followups` V7 included), sale columns set,
  `saveAndFlush` (JPA `@Version`; a lost race throws and the record is retried). Mileage untouched.
- `VehicleResponse` gains `soldOn`. The status API and mileage already refuse a `SOLD` car; return and swap already
  require `LEASED`. A test writes `frontend/fixtures/vehicle-sold.json` when `ERP_WRITE_FIXTURES=1`.

### D8. Billing data and handler (V10)

```sql
alter table invoice drop constraint invoice_kind_values_check;
alter table invoice add constraint invoice_kind_values_check
  check (kind in ('INSTALLMENT','FINAL','SWAP','BUYOUT'));
alter table invoice drop constraint invoice_amount_positive_check;
alter table invoice add constraint invoice_amount_positive_check
  check (amount > 0 or (kind in ('FINAL','BUYOUT') and amount = 0));
alter table invoice drop constraint invoice_late_return_shape_check;
alter table invoice add constraint invoice_late_return_shape_check check (
  (contract_end is null and days_late is null and monthly_payment is null and late_return_charge is null)
  or (kind in ('FINAL','BUYOUT') and contract_end is not null and days_late is not null
      and monthly_payment is not null and late_return_charge is not null and days_late > 0
      and monthly_payment > 0 and late_return_charge >= 0));
alter table invoice drop constraint invoice_early_termination_shape_check;
alter table invoice add constraint invoice_early_termination_shape_check check (
  (installments_voided is null and remaining_principal is null and termination_penalty is null)
  or (kind = 'FINAL' and installments_voided is not null and remaining_principal is not null
      and termination_penalty is not null and installments_voided > 0 and remaining_principal >= 0
      and termination_penalty >= 0 and amount >= remaining_principal + termination_penalty)
  or (kind = 'BUYOUT' and installments_voided is not null and remaining_principal is not null
      and termination_penalty is null and installments_voided > 0 and remaining_principal >= 0
      and amount >= remaining_principal));
alter table invoice add column buyout_date date, add column residual_value numeric(19,2);
alter table invoice add constraint invoice_buyout_shape_check check (
  (kind = 'BUYOUT' and buyout_date is not null and residual_value is not null and residual_value >= 0
     and amount >= residual_value and return_id is null and swap_id is null and months_of_use is null
     and km_per_year is null and km_allowance is null and km_driven is null and km_excess is null
     and km_excess_billed is null and excess_charge is null)
  or (kind <> 'BUYOUT' and buyout_date is null and residual_value is null));
create unique index invoice_closing_idx on invoice (contract_id) where kind in ('FINAL', 'BUYOUT');
```

- `invoice_final_idx` stays (no drop): it is redundant with `invoice_closing_idx` but harmless, and the V2 migration
  test and the existing `on conflict` paths keep working.

- `ContractClient`: `STATUSES` gains `BUYING_OUT`; `ContractData` gains `residualValue` (plain decimal, 0.00 to the
  contract's `vehicle.listPrice`, the price the lease was calculated on, else null), `listPrice` and `buyoutDate` (ISO, 1970 to 2200, else null).
  `signed()` also stores installments for `BUYING_OUT`; the swap check accepts `BUYING_OUT`.
- `ContractEventListener` accepts `ContractBoughtOut`. `boughtOutKnown` (processed, or a `BUYOUT` invoice exists →
  dedupe row and `FinalInvoiceIssued` again), then the read outside the transaction (`UpstreamReader`: 404 → skip,
  other failures retry), then the D9 checks of the spec, then `boughtOut(e, contract)` in one transaction: dedupe,
  `CreditBalance.lock`, lock the `SCHEDULED` rows due after `buyoutDate` `for update`, match them to schedule rows
  (count mismatch → skip, as ADR 0017 D5), rent via a small `FinalCharge.rent(contractEnd, date, monthlyPayment)`
  extracted from `compute` (which then calls it, so the final invoice keeps its numbers), insert `on conflict do
  nothing`, void exactly the locked rows with a version bump, `outbox.event("FinalInvoiceIssued", …)`. Lost insert →
  reply with the existing `BUYOUT` id. Issue date today (Berlin), due +14, `PAID` when 0.00.
- `InvoiceResponse`: kind `BUYOUT` and `buyout {buyoutDate, residualValue, installmentsVoided, remainingPrincipal,
  contractEnd, daysLate, monthlyPayment, lateUseCharge}` with the optional parts omitted when null. Tests write
  `frontend/fixtures/invoice-buyout.json` (7479.97) and `invoice-buyout-late.json` (7305.56).
- **A return never closes a bought-out contract.** `returnedKnown` also checks for a `BUYOUT` invoice: if one exists
  it writes the dedupe row, logs one ERROR (topic, partition, offset, contract id) and publishes nothing; a reply would
  close a `RETURNING` contract with the buyout invoice. Unreachable while Fleet refuses the return of a sold car, but
  cheap. Both handlers' lost-insert paths look up `kind in ('FINAL','BUYOUT')`; they reply only with an invoice of
  their own kind, otherwise the same ERROR and no reply, nothing voided.
- **Retry or skip.** Transient failures throw and the record is retried: connection errors, timeouts, 5xx and token
  failures on the contract read (`UpstreamReader`, as today), and a lost lock or version race. Permanent failures skip
  with the ERROR line: a 404, a failed check, and a schedule/locked-row count mismatch. The mismatch cannot be
  transient: installments come from `ContractSigned`, which shares topic and key with `ContractBoughtOut` and is
  therefore handled first, and schedule rows never change after signing; if `ContractSigned` was skipped there are no
  installments, the lock finds none and nothing mismatches.

### D9. Events and security

- `SellVehicle` (`fleet.vehicle-commands`, key vehicle id): `eventId, type, occurredAt, contractId, vehicleId,
  buyoutDate`. `VehicleSold` (`fleet.vehicle-events`, key contract id): `eventId, type, occurredAt, contractId,
  vehicleId`. `VehicleSaleRejected`: the same plus `reason`. `ContractBoughtOut` (`contract.contract-events`):
  `eventId, type, occurredAt, contractId`. No amount, residual, name or VIN; Billing reads the residual over REST.
  Catalog examples in `docs/events/`. Topics and ACLs are unchanged (each producer already writes its topic).
- Roles: buyout `sales`, `admin` (401/403 before validation). Accountants and admins see buyout invoices in Billing;
  fleet managers and admins see `soldOn` in Fleet; fleet managers still have no Contracts or Billing access.
  `docs/security.md` gets the roles row and the event fields; Known limits: a forged `SellVehicle` needs the
  `contract` principal, a forged `VehicleSold` the `fleet` principal (ADR 0015).

### D10. UI

- **Contracts** (`Detail.tsx`, `api.ts`): for `sales`/`admin` on a `SIGNED` contract, "Buy out vehicle" when today
  (Berlin, the helper the cancel already uses) ≥ `buyoutFrom`, else "A buyout is possible from {buyoutFrom}." The
  shared `Dialog` (ADR 0019) titled "Buy out vehicle": no fields, the facts and the sentence of the spec, buttons
  "Keep lease" / "Confirm" (no Continue step: nothing to enter). 202 closes it, focuses the heading and starts the
  1 s × 30 poll used for `SIGNING`; the poll stops on any status other than `BUYING_OUT` (`CLOSED`, `SIGNED`,
  `RETURNING`, each with its message from the spec; the `SIGNED` alert "The buyout did not go through. Check the vehicle
  and try again." names no reason, so it fits `NOT_HELD`, `NOT_FOUND` and a swap alike). A 409 reloads the contract: the dialog stays open with the message while the buyout is still
  offered, else it closes and the message goes to the page alert (ADR 0019 "the dialog follows its screen"). Status filter "Buying out"; status label "Buying out".
  Closed with `buyout`: "Bought out on {date}" and link "Buyout invoice".
- **Billing** (`List.tsx`, `Detail.tsx`): "Buyout" in the installment column, "Buyout invoice", the Buyout section
  (fixed labels), "Unpaid invoices of this contract stay payable.".
- **Fleet** (`Detail.tsx`): "Sold on {soldOn} (buyout)" when `soldOn` is set.
- `@audit` entries for every state of the accessibility delta; `docs/accessibility.md` lists the dialog and messages.

### D11. Full stack

- `scripts/infra.test.sh --app`: `vehicle_buyout_through_the_shell`. It signs a 36-month contract starting today
  (`signed_contract` with `berlin_date 0`), then moves it 35 months back with `psql_su` in the test project only:
  `contract.start_date`, `contract_schedule_row.due_date`, Billing `invoice.issue_date`/`due_date` and Fleet
  `vehicle.lease_start_date`, each `- interval '35 months'` (subtracting then re-adding months never lands after
  today, so it works on any day). Then `sales` buys out, the test waits up to 60 s for `CLOSED`, checks `SOLD` with
  `soldOn` today and the `BUYOUT` invoice's `residualValue`; plus the 409 outside the window, the 403 for `fleet`, and
  the 409 for a return of the sold car.
- `frontend/stack-e2e` has no database access, so the browser test only checks the pre-window sentence on a fresh
  contract; the dialog flow is covered by the contracts remote's Playwright tests with fixtures.

### D12. Docs, ADR 0022, CLAUDE.md

- `docs/adr/0022-vehicle-buyout.md`: D1 (saga, sell first, reply reuse), D2 (window, after the end), D3 (price,
  voiding without penalty, rent, open invoices stay), D4 (status naming), Fleet as arbiter. Not editing ADR 0009,
  0012, 0016, 0017.
- `docs/domain.md`: contract state diagram (`Signed → BuyingOut`, `BuyingOut → Signed` on rejection, `BuyingOut →
  Returning`, `BuyingOut → Closed`), vehicle diagram (`Leased → Sold: SellVehicle (buyout)`), scenario 5 with the
  sequence diagram, glossary "Buyout", out of scope "Resale of vehicles after the lease" becomes "Resale to third
  parties". Modules: `fleet.md`, `contracts.md` (incl. "Stuck buyout"), `billing.md` (buyout invoice, formula, table),
  `architecture.md` (event list), `security.md`, `accessibility.md`.
- `docs/modules/contracts.md` "Stuck buyout" gives the remedy, in this order:
  1. Act only after Billing logged the skip ERROR line for this contract id. No ERROR line means Fleet has not
     answered yet (or Billing is still retrying): do nothing.
  2. Check Fleet: in database `fleet`, `select status, sold_on from vehicle where sold_contract_id = '<contractId>';`
     must return exactly one row with status `SOLD`. Anything else: stop, it is not a stuck buyout.
  3. Fix the cause (the contract data that failed Billing's check, or deploy the fix).
  4. Publish a new `ContractBoughtOut` through contract-service's own outbox (the relay sends it; Billing treats it as
     a new event):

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

  One row inserted means the event is queued; 0 means the contract is not `BUYING_OUT`. The task that writes it runs
  the command once with `COMPOSE_PROJECT_NAME=erp-lab-test` to check it, never against the dev project.
- `CLAUDE.md` "Sagas" line gains "vehicle buyout (sell vehicle, buyout invoice, contract closed; a return or swap
  first rejects it)". Owner approval in chat; the orchestrator edits it.

### D13. Testing

- fleet: `VehicleSaleTests` (every outcome, repeat, races with a return and a swap from two threads, event fields
  against the catalog, rollback by a failing outbox insert, malformed commands), V7-to-V8 migration test (named check
  in `pg_constraint`, rejected shapes).
- contract: `ContractBuyoutTests` (window edges with the settable clock incl. Berlin midnight and a clamped month end,
  check order, roles, parallel requests, every reply, return and swap during `BUYING_OUT`, swap then a second buyout then the late old-car rejection, close without
  release,
  duplicates, malformed replies, event fields, gauge), V6-to-V7 migration test.
- billing: `BuyoutInvoiceTests` through Kafka with the contract stub (every row of the D3 table, 47 overdue, zero
  residual, half-even rent, handled late, 47 or 48 still `SCHEDULED` on their own due date, handled after the
  issue of 48, job race with a latch, a return after a buyout invoice, a lost insert against the other kind, the
  row-count mismatch skipped and a 503 retried, parallel events, read failures and skips, API),
  `FinalChargeTest` for the extracted `rent`, V9-to-V10 migration test. All migration tests use the Postgres image
  pinned by the shared Testcontainers configuration.

## Risks / Trade-offs

- [The car is `SOLD` before the invoice is paid] → same as a return: the contract closes on issue, not payment;
  overdue handling and late fees apply. Title transfer is out of scope.
- [Stuck buyout on a Billing skip] → only on permanent data faults (D8); ERROR line and a documented manual remedy
  (D12).
- [Price shown in the dialog is only the residual value] → the dialog says what Billing adds; a preview would duplicate
  Billing's rules in Contracts.
- [No withdrawal of a requested buyout] → the window between request and sale is seconds; withdrawing after
  `VehicleSold` would need un-selling.

## Migration Plan

Fleet V8, contract V7 and billing V10 only add columns and widen checks; no row changes. Deploy the three services
together (an old Fleet skips `SellVehicle` as unknown and the contract would stay `BUYING_OUT`). Rollback: hide the
button; contracts already `BUYING_OUT` finish once the new services are back. Renumber the migrations if
`tidy-followups` takes contract V7 or billing V10.

## Owner Decisions

- Given: window from the last month until the car is returned; price residual + unpaid due invoices; sales initiates;
  `BUYOUT` invoice; contract closes; car `SOLD` without inspection.
- Confirmed by the owner in chat (2026-12-04): rent per day after the contract end is charged (monthly payment ×
  days / 30, as for a late return) (D3); an unissued last installment is handled like an early termination without
  the 3 % penalty: voided, principal charged, interest forgiven (D3); the `CLAUDE.md` "Sagas" line edit is approved
  (D12, task 7.3).
- Planner decisions that stand: `BUYING_OUT` + `CLOSED` with a `buyout` block (D4); sale before billing (D1); open
  invoices stay separate (D3).
