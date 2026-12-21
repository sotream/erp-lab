# ADR 0012: Vehicle return saga

Status: Accepted, 2026-11-28

## Context

A signed contract needs an end: the car comes back, excess mileage and damages are charged, the contract closes and
the car can be leased again. The inspection happens in Fleet, the money is Billing's and the contract state is
Contracts'. No single transaction covers all three. Messaging follows
[ADR 0008](0008-transactional-outbox-and-idempotent-consumers.md), orchestration follows
[ADR 0009](0009-contract-signing-saga-orchestration.md) and Billing's reads follow
[ADR 0011](0011-service-to-service-calls-with-client-credentials.md).

## Decision

- **contract-service orchestrates again.** `VehicleReturned` from Fleet moves a `SIGNED` contract to the new status
  `RETURNING` and publishes `ContractReturned`. `FinalInvoiceIssued` from Billing moves it to the final status
  `CLOSED` and publishes `ReleaseVehicle`. Fleet and Billing never consume each other's events. The `contract` row
  is the saga log.
- **The inspection lives in Fleet.** A fleet manager records it where the car is, and `fleet-manager` gets no access
  to Contracts. The "no return before the lease start" check must answer synchronously, so `ReserveVehicle` gains
  `startDate` (an ISO date). Fleet stores it with the mileage at handover when it reserves the car and decides the
  409 alone. Consumers ignore unknown fields, and Fleet accepts a command without `startDate`.
- **Rejected: a Fleet service account that reads the contract.** It works, but costs a Keycloak client, a secret,
  compose wiring and a 503 path for a single date. Rejected: the return endpoint in contract-service, which would
  give `fleet-manager` access to Contracts and move the inspection away from its owner.
- **The vehicle stays `LEASED` until the close.** `LEASED` is locked against API moves, so nobody can put the car
  back in stock by hand mid-saga, and the holder check of `ReleaseVehicle` keeps working. `ReleaseVehicle` also
  completes the open return of that holder.
- **Billing computes the money and reads the return over REST.** It already reads the contract. Fleet adds one
  detail-only matcher `GET /api/fleet/returns/*` for the `billing-service` role. Amounts, km and damage
  descriptions never travel in events: descriptions are free text and may hold personal data, and the broker is
  unauthenticated.
- **Started months and whole km.** Every started month counts in full for the allowance: km per year × months of use
  / 12, rounded to whole km, 0.15 EUR per km over it, no tolerance. A late return earns a larger allowance and no
  extra rent.
- **An early return voids later installments.** `SCHEDULED` installments due after the return date become `VOID`,
  issued ones stay as debt. The started month still counts in full for the allowance, so the customer pays no
  early-return penalty and loses no kilometers.
- **No compensation after the inspection.** The car is back, so nothing is undone. A failure means waiting: the
  relays resend, the consumers retry.

```mermaid
sequenceDiagram
    actor FM as Fleet manager
    participant F as fleet-service
    participant K as Kafka
    participant C as contract-service
    participant B as billing-service

    FM->>F: POST /return {version, odometerKm, damages}
    F->>F: return RECORDED, outbox VehicleReturned
    F->>K: VehicleReturned
    K->>C: VehicleReturned
    C->>C: SIGNED to RETURNING, outbox ContractReturned
    C->>K: ContractReturned
    K->>B: ContractReturned
    B->>C: GET contract (service token)
    B->>F: GET return (service token)
    B->>B: final invoice, void later installments, outbox FinalInvoiceIssued
    B->>K: FinalInvoiceIssued
    K->>C: FinalInvoiceIssued
    C->>C: RETURNING to CLOSED, outbox ReleaseVehicle
    C->>K: ReleaseVehicle
    K->>F: ReleaseVehicle
    F->>F: IN_STOCK, holder cleared, return COMPLETED
```

## Consequences

- A `ContractReturned` that Billing must skip (contract or return not found, or a failed check) leaves the contract
  `RETURNING` and the vehicle `LEASED` with an open return. This stuck saga has no automatic fix and no timeout. The
  owner accepted the limit. Billing logs it at ERROR, and `docs/modules/contracts.md` describes it.
- Kafka has no ACLs, so a forged `VehicleReturned` or `FinalInvoiceIssued` can move a contract. Recorded in
  `docs/security.md` as a known limit, with the same upgrade path as the contract events.
- Deploy Fleet, Contracts and Billing together: an old consumer skips the new event types without retry.
- A lease from before this change has no recorded start date, so it can be returned before its contract start. Billing
  then counts one month of use.

## Related decisions

[ADR 0011](0011-service-to-service-calls-with-client-credentials.md) set the trigger for the shared messaging
module: a third service that needs the outbox relay. Billing's final invoice reply is that third relay, so the
trigger is reached. The owner approved deferring the extraction to its own change, right after this one, so this
change does not refactor three services on the way. Billing gets a third copy of the outbox and relay meanwhile.
Accepted ADRs are not edited, so this ADR records it.
