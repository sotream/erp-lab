## Context

Follow-ups of `add-vehicle-swap` (design Risks, tasks "Possible follow-up", reviews). Four independent items, one
group each; see proposal.md for why.

- Fleet's only price is `vehicle.list_price`. No endpoint changes it after registration (register, status, mileage,
  return and swap are the only writes), so a car's list price never changes. A car enters `LEASED` only by reserve or
  as a swap replacement and leaves it only by release or as the swapped-out car (fleet `V3`, `V6`, ADR 0020).
- `VehicleSwaps.record` checks `|new − old| × 10 ≤ old` with `old` = the old car's `list_price`; the remote's
  `priceBand(listPrice)` in `vehicle-rules.ts` computes the cent band from the price `Detail.tsx` passes.
- `VehicleService.notFound(id)` answers "No vehicle {id}". `VehicleReturns` and `VehicleSwaps` already say "Vehicle
  not found", "Return not found", "Swap not found". With `instance` null, Spring fills it with the raw request path
  (`AbstractMessageConverterMethodProcessor`), so every Fleet 404 body still carries the id there.
- `OutboxWriter.append` rejects null names and values only. Callers: the `Outbox` facades of fleet, contract and
  billing. They pass `String` values, plus two `int`s in fleet's `VehicleSwapped` (`odometerKm`, `newStartKm`).
  `customer-service` writes no events.
- `ContractSigningTests.assertLogsPosition` checks the topic, then `\b{partition}\b` and `\b{offset}\b` anywhere on
  the line. The swap and return tests match `Pattern.quote(topic + "-" + partition + "@" + offset) + "(?!\d)"`.

## Goals / Non-Goals

**Goals:** the band never drifts from the leased price; no 404 echoes an id; event values have a known JSON shape;
one log-position matcher in contract-service.

**Non-Goals:** a contract-side price (the contract keeps its own `list_price`, untouched), a list price edit,
changing the 401/403 bodies, a Flyway bump (no release newer than 13.13.0, see proposal).

## Decisions

### D1. `lease_list_price` on the vehicle, in its lifecycle

- Column `vehicle.lease_list_price numeric(19,2)`, entity field `leaseListPrice` (`BigDecimal`). Not null exactly
  while `LEASED`.
- Reserve (an `IN_STOCK` car) sets it to the car's `list_price`, next to `lease_prior_km = 0`. A repeated reserve by
  the holder changes nothing.
- Swap: the old-car update adds `lease_list_price = null`; the replacement update adds `lease_list_price = ?` with the
  old car's `lease_list_price` (not the replacement's own price). Release sets `v.leaseListPrice = null` next to
  `v.leasePriorKm = null`.
- Band: `|new − lease| × 10 ≤ lease`, `lease` = the old car's `lease_list_price`, same exact `BigDecimal` rule, same
  cent band (`× 0.9` `CEILING`, `× 1.1` `FLOOR`) and same 422 detail. The list filters are unchanged; the remote
  passes the band it computes.
- Rejected: reading the price from contract-service (no read path from Fleet, ADR 0020 rejected the service account
  for the reverse direction), and a `lease` table (one column on the row that already holds the other lease fields).

### D2. Migration V7 and the backfill

```sql
-- Lease list price (design D1). Explicit "is not null" branches: a CHECK passes on NULL.
alter table vehicle add column lease_list_price numeric(19,2);
update vehicle v set lease_list_price = coalesce(
    (select o.list_price from vehicle_swap s join vehicle o on o.id = s.old_vehicle_id
      where s.contract_id = v.contract_id order by s.recorded_at, s.id limit 1),
    v.list_price)
  where v.status = 'LEASED';
alter table vehicle add constraint vehicle_lease_list_price_check
    check ((status = 'LEASED' and lease_list_price is not null and lease_list_price > 0)
        or (status <> 'LEASED' and lease_list_price is null));
```

- A never-swapped lease (also one with an open return) gets its car's `list_price`, which is exact: list prices
  never change. A lease swapped
  before V7 gets the list price of the old car of its first swap, the car the lease was calculated on, also exact
  for the same reason. Owner's brief said "from current list_price, state the limitation for swapped leases"; the
  subquery removes that limitation at the cost of one `coalesce`. If the owner prefers the plain backfill, drop the
  subquery and the "Swapped lease" migration scenario; the limitation then is that such a lease keeps the band of its
  current car.
- `numeric(19,2)` like `list_price` (backend rule). The `> 0` holds because registration requires a price above 0.

### D3. Vehicle response

`VehicleResponse` gains `leaseListPrice` after `leaseStartDate`: a two-decimal string (`@JsonFormat(STRING)`, scale
2), null when not leased. `of(v)` maps it null-safely (`v.leaseListPrice == null ? null : v.leaseListPrice.setScale(2)`),
since most vehicles have none. Additive; list prices are readable by every Fleet reader already (ADR 0020).

### D4. Fleet remote

- `api.ts`: `Vehicle.leaseListPrice?: string | null`. `isVehicle` is unchanged (optional field).
- `Detail.tsx` passes `leaseListPrice={v.leaseListPrice ?? ''}` to `SwapForm`; the prop `listPrice` is renamed
  `leaseListPrice`. An empty value gives `priceBand` null, so the form shows its existing "The replacement vehicles could
  not be loaded." state and cannot be sent (no Fleet after V7 returns a `LEASED` car without it).
- The band line becomes "Price band: {lower} to {upper} EUR, from the leased price {leaseListPrice}". The picker and
  the "No vehicle in stock between {lower} and {upper}" line use the same band. No `vehicle-rules.ts` change.

### D5. ADR 0021, superseding in part

Accepted ADRs are not edited (docs rule), so a short ADR 0021 "Swap price band on the lease price" (Status
Accepted) records: the band uses `lease_list_price`, set at reserve, inherited on swap, cleared on release, backfilled
by V7 from the first car of the lease; it supersedes in part ADR 0020's bullet "Price band on the current car" and its
consequence "Chained swaps can drift beyond 10 % of the leased price", and the rest of ADR 0020 stands. It also
records that `services/messaging` may have plain unit tests without a Spring context (D7), which narrows ADR 0013's
"Library tests" point; that ADR is not edited either. Precedent: ADR 0016 (one sentence of 0012) and ADR 0020 (the
end state of 0012). `docs/domain.md` (the vehicle swap section, next to its ADR 0020 link) links ADR 0021.

### D6. Fleet 404s without the id

- One package-private helper in `VehicleService`: `static ErrorResponseException notFound(String detail, String
  collection)`, a 404 `ProblemDetail` with that detail and `instance` = `URI.create(collection)`. Callers:
  `VehicleService.get` ("Vehicle not found", `/api/fleet/vehicles`, also behind status and mileage),
  `VehicleReturns.record` and `VehicleSwaps.record` (same), `VehicleReturns.get` ("Return not found",
  `/api/fleet/returns`), `VehicleSwaps.get` ("Swap not found", `/api/fleet/swaps`). The old `notFound(id)` goes.
- Setting `instance` keeps Spring from filling it with the request path. Rejected: dropping `instance` from all
  problems (a global serializer change for four call sites).
- The texts "Return not found" and "Swap not found" are unchanged (Billing matches "Swap not found").
- Nothing in the repo matches on "No vehicle {id}"; the fleet remote shows its own "No vehicle has this id." on any
  404.

### D7. Outbox field values

- In `OutboxWriter.append`'s field loop, after the null check: a value that is not a `String`, `Number` or
  `Boolean` throws `IllegalArgumentException("field value of " + name + " must be a String, Number or Boolean, was "
  + value.getClass().getName())`. The message names the type, never the value. The check runs before the insert, so
  nothing is written and the caller's transaction sees the exception.
- A null value is refused as today (`NullPointerException` naming the field), also before the insert.
- In a Kafka listener path (fleet's command handling, contract-service's event handling) a refused value throws inside
  the consumer transaction, which rolls back, and the error handler retries without limit (ADR 0013). That is the
  right outcome for a programming error: the offset does not advance and the ERROR shows the field and the type.
- `Number` includes `BigDecimal`; the "no amounts in events" rule stays a review rule (ADR 0008, ADR 0020), not a type
  check. Javadoc of `append` states the allowed types and the exception.
- Test: `services/messaging/src/test/java/lab/erp/messaging/OutboxWriterTest.java`, plain JUnit with Mockito (both
  from `erp.java-library`'s `spring-boot-starter-test`), no Spring context: a mock `JdbcTemplate`, a real
  `JsonMapper`, a fixed `Clock`, a mock `Tracer` (no current span) and `Propagator`, `append` called directly; refused
  cases assert `verifyNoInteractions(jdbc)`. ADR 0013 said the library has no own tests; ADR 0021 records that a
  plain unit test without a Spring context is allowed there (D5). `scripts/test-affected.sh` already runs `:services:messaging:buildDependents`
  for a change there.

### D8. Log position matcher

`ContractSigningTests.assertLogsPosition` takes the body of `ContractSwapTests.assertLogsPosition` verbatim. It stays
green (the listener logs `{topic}-{partition}@{offset}`); the change only tightens it. A test-only task, done by the
tester role since the file is a tester file.

## Risks / Trade-offs

- [A Fleet without V7 behind a new remote] → `leaseListPrice` missing, the swap form shows its failed state; deploy
  fleet-service and the remote together (the gateway serves both).
- [Backfill subquery picks the wrong first swap] → swaps of one contract are ordered by `recorded_at`; each swap is
  its own request and transaction, so two swaps of one contract never share it in practice (`s.id` only makes the
  order deterministic, it does not pick the earlier swap). The migration test gives each swap a distinct explicit
  `recorded_at` and pins a lease swapped once, twice, and back to its first car.
- [A caller later needs a date or nested object in an event] → it formats it to a string first, as every caller does
  today; the exception says which field.
- [Spring changes how it fills `instance`] → the 404 tests check the whole body for the id, so a change shows up red.

## Migration Plan

Fleet V7 adds a nullable column, backfills `LEASED` rows, then adds the check. Deploy fleet-service and the fleet
remote together. Rollback: V7 stays (an old fleet-service would fail the check on reserve, so roll back only together
with a manual `alter table vehicle drop constraint vehicle_lease_list_price_check`). Swaps and leases already done are
unaffected.
