# ADR 0009: Contract signing saga orchestration

Status: Accepted, 2026-11-27

## Context

Signing a contract must hold the vehicle, so two contracts cannot lease the same car. The vehicle belongs to
fleet-service and the contract to contract-service, so no single transaction covers both. Messaging follows
[ADR 0008](0008-transactional-outbox-and-idempotent-consumers.md).

## Decision

- contract-service orchestrates. The `contract` row is the saga log; there is no saga table.
- Fleet stays generic. It reserves or releases a vehicle for a holder id (the contract id) and knows nothing of
  contract states.
- Reserve at sign, not at draft. A draft is a quote that sales may abandon, and Fleet has no `RESERVED` status.
  Nothing is held before signing, so a scoring rejection has nothing to release.
- States: `DRAFT → SIGNING → SIGNED`, and `CANCELLED` from `DRAFT`, `SIGNING`, and `SIGNED` while the start date is
  after today.
- Release is guarded by the holder id. Fleet frees a vehicle only when it is `LEASED` and held by the command's
  contract. A late or duplicate release cannot free a car that another contract holds.
- A rejection cancels the contract automatically, by `system`, with the reason "The vehicle is no longer available".
- A cancel of `SIGNING` or `SIGNED` writes `ReleaseVehicle`. A late `VehicleReserved` for a `CANCELLED` contract also
  writes `ReleaseVehicle`, as compensation.

```mermaid
sequenceDiagram
    actor Sales
    participant C as contract-service
    participant K as Kafka
    participant F as fleet-service

    Sales->>C: POST /sign {version}
    C->>C: DRAFT to SIGNING, outbox ReserveVehicle
    C-->>Sales: 202 SIGNING
    C->>K: ReserveVehicle (key vehicleId)
    K->>F: ReserveVehicle
    alt vehicle IN_STOCK
        F->>F: LEASED, holder = contract
        F->>K: VehicleReserved (key contractId)
        K->>C: VehicleReserved
        C->>C: SIGNING to SIGNED
    else not available
        F->>K: VehicleReservationRejected
        K->>C: VehicleReservationRejected
        C->>C: SIGNING to CANCELLED by system
    end
    opt cancel of SIGNING, or SIGNED before start
        Sales->>C: cancel
        C->>K: ReleaseVehicle
        K->>F: ReleaseVehicle
        F->>F: IN_STOCK if holder matches
    end
```

Alternative rejected: choreography, where services react to each other's events with no coordinator. With two
participants it would look similar, but the explicit orchestrator is easier to read and prepares the vehicle-return
saga.

## Consequences

- A contract stays in `SIGNING` while Fleet is down. The relay keeps resending, and sales can cancel it. There is no
  timeout.
- Two approved applications for one car can still exist. The second signer is rejected and its contract is
  auto-cancelled.
- A reply that arrives after the start date still makes a `SIGNING` contract `SIGNED`.
- A `SIGNED` contract whose start date has come cannot be cancelled. Termination is out of scope.
- The vehicle-return saga can reuse the orchestrator pattern.
