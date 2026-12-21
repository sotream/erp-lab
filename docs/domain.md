# Domain

The company leases cars to customers. All money is in EUR.

## Modules

| Module | Owns | Service | Remote |
| --- | --- | --- | --- |
| Fleet | vehicles, VIN, status, mileage, return inspection | `fleet-service` | `fleet-mfe` |
| Customers + Credit | customers (person or company), lease application, mock scoring, decision | `customer-service` | `customer-mfe` |
| Contracts | calculator (term, down payment, residual value, km limit), contract, payment schedule, closing | `contract-service` | `contract-mfe` |
| Billing | monthly invoices, payments, overdue, late fees, final invoice | `billing-service` | `billing-mfe` |

Each service has its own database. Services talk through Kafka events, never through shared tables.

## Vehicle status

Fleet owns the vehicle status. The transitions below come from the signing and return scenarios. The API can never move a vehicle into or out of `leased`: only the contract saga does.

```mermaid
stateDiagram-v2
    state "in stock" as InStock
    state "leased" as Leased
    state "in service" as InService
    state "sold" as Sold

    [*] --> InStock
    InStock --> Leased: ReserveVehicle (contract signed)
    Leased --> Leased: return recorded (mileage updated, vehicle stays leased)
    Leased --> InStock: ReleaseVehicle (contract cancelled, or closed after an undamaged return)
    Leased --> InService: ReleaseVehicle (contract closed after a damaged return)
    InStock --> InService: service (defined in the change that implements it)
    Leased --> Sold: SellVehicle (buyout)
    InStock --> Sold: sold by hand (fleet manager)
```

A buyout moves a leased car straight to `sold`: the contract orders the sale, Fleet clears the holder and records the contract and the date of the sale. A car with an open return, or one the lease swapped out, is not sold. A recorded return does not change the status: the vehicle stays `leased`, with its holder, until the contract is closed. That keeps nobody from putting it back in stock by hand in the middle of the saga. When the contract closes, a car returned with damages goes to `in service` (one rule for every inspection) and a fleet manager moves it back to `in stock` by hand; an undamaged one goes straight to `in stock`.

## Customers and applications

A customer is a person or a company, identified by a unique email (and, for a company, a unique registration number). Sales registers customers. An application asks to lease one in-stock vehicle over a term, with a down payment and the customer's income and obligations.

Customers scores every submitted application at once with a fixed mock rule (burden = (obligations + monthly estimate) / income, compared with limits per customer type). The score gives one of three statuses. A burden in the middle band, or a down payment below 10 % of the list price, sends the application to a credit officer, who approves or rejects it with a reason. See the [Customers guide](modules/customers.md#scoring-rule) for the formulas.

```mermaid
stateDiagram-v2
    [*] --> Approved: score within the approval limit
    [*] --> InReview: middle band or low down payment
    [*] --> Rejected: burden above the review limit
    InReview --> Approved: credit officer approves
    InReview --> Rejected: credit officer rejects
```

`Approved` and `Rejected` are final. Approving does not reserve the car: that is the contract saga's job.

## Contracts

A sales user prepares a draft contract from an `Approved` application. Term, list price and down payment come from the application; sales adds the residual percent and the yearly km limit. The service prices the lease (see the [Contracts guide](modules/contracts.md)), stores the terms, a snapshot of the customer's display name and the vehicle, and the payment schedule. One application has at most one live contract. A draft can be cancelled with a reason, which frees the application for a new draft.

```mermaid
stateDiagram-v2
    [*] --> Draft: prepare from an approved application
    Draft --> Cancelled: cancel with a reason
    Draft --> Signing: sign (ReserveVehicle)
    Signing --> Signed: VehicleReserved
    Signing --> Cancelled: VehicleReservationRejected (by system)
    Signing --> Cancelled: cancel (ReleaseVehicle)
    Signed --> Cancelled: cancel before the start date (ReleaseVehicle)
    Signed --> BuyingOut: buyout from the last month of the term (SellVehicle)
    BuyingOut --> Signed: VehicleSaleRejected, or VehicleSwapped
    BuyingOut --> Returning: VehicleReturned (ContractReturned)
    BuyingOut --> Closed: FinalInvoiceIssued (no ReleaseVehicle)
    Signed --> Returning: VehicleReturned (ContractReturned)
    Returning --> Closed: FinalInvoiceIssued (ReleaseVehicle)
```

`Cancelled` and `Closed` are final. Signing needs a draft whose start date is not before today (Europe/Berlin). A `Signed` contract whose start date has come cannot be cancelled. A `Returning` contract waits for Billing's final invoice. A `BuyingOut` contract waits for Fleet's sale and then for Billing's buyout invoice; a closed contract with a `buyout` block was bought out. See the [Contracts guide](modules/contracts.md#vehicle-buyout).

## Scenarios

### 1. Contract signing (saga)

1. Customer applies for a specific vehicle, Customers runs mock scoring and records the decision. An approved application holds nothing: the vehicle stays `in stock`.
2. Sales prepares a draft in Contracts (terms and payment schedule) and, when the customer has signed, signs it. The contract becomes `Signing` and Contracts writes `ReserveVehicle` to its outbox.
3. Fleet reserves the vehicle (`in stock` to `leased`, holder = the contract) and replies `VehicleReserved`, or `VehicleReservationRejected` (`NOT_IN_STOCK`, `NOT_FOUND`).
4. Contracts marks the contract `Signed` (the schedule becomes binding) or cancels it as `system` with "The vehicle is no longer available".

```mermaid
sequenceDiagram
    participant S as Sales (contracts-mfe)
    participant C as contract-service
    participant K as Kafka
    participant F as fleet-service
    S->>C: POST /contracts/{id}/sign
    C->>C: Draft to Signing, outbox ReserveVehicle (one transaction)
    C-->>S: 202 Signing
    C->>K: fleet.vehicle-commands (relay)
    K->>F: ReserveVehicle
    F->>K: fleet.vehicle-events VehicleReserved / VehicleReservationRejected
    K->>C: reply
    C->>C: Signed, or Cancelled by system
```

customer-service is not involved after approval. A scoring rejection releases nothing, because nothing was held. Cancelling a `Signing` or a `Signed` contract before its start writes `ReleaseVehicle`; Fleet frees the car only for the contract that holds it. A `VehicleReserved` that arrives for an already cancelled contract is answered with `ReleaseVehicle`. See [ADR 0008](adr/0008-transactional-outbox-and-idempotent-consumers.md) and [ADR 0009](adr/0009-contract-signing-saga-orchestration.md).

### 2. Monthly billing

1. When a contract is signed, Billing creates one `SCHEDULED` invoice per schedule row. Cancelling the contract makes its `SCHEDULED` invoices `VOID`; issued ones stay.
2. A daily job issues an invoice 14 days before its due date (`ISSUED`).
3. Billing records the customer's payment. An invoice becomes `PAID` when the payment covers its amount and its late fees. An accountant can issue a credit note on a paid invoice (for example to refund paid late fees): the invoice stays `PAID` and the amount goes into the contract's credit balance, which pays the contract's open invoices oldest due first.
4. An invoice unpaid after its due date becomes `OVERDUE`. Billing charges a one-off fee, then a daily fee of 0.05 % of the unpaid amount, and caps all fees at 10 % of the invoice amount. Fees never earn fees. The exact rule and examples are in the [Billing guide](modules/billing.md).

### 3. Vehicle return (saga)

1. A fleet manager records the return inspection in Fleet on a `leased` vehicle: the odometer reading (not below the recorded mileage) and 0 to 10 damage lines. The return date is today in Europe/Berlin. A return before the lease start date is refused at once (409). The vehicle's mileage takes the reading and the vehicle stays `leased`. Fleet writes `VehicleReturned` to its outbox.
2. Contracts moves the `Signed` contract to `Returning` and publishes `ContractReturned` (ids only).
3. Billing reads the contract and the return, computes months of use, the km allowance, the excess mileage and its charge and, for a return after the contract end, the rent for the extra days (monthly payment / 30 per day), adds the damage lines and issues the final invoice. It voids the installments that are still `SCHEDULED` and due after the return date; when it voids any, that is an early termination and the final invoice also charges their remaining principal plus a 3 % penalty. It replies `FinalInvoiceIssued`.
4. Contracts closes the contract (`Closed`) and writes `ReleaseVehicle`.
5. Fleet clears the holder and completes the return. The vehicle goes to `in service` when the return had damage lines (a fleet manager then moves it back to `in stock`), else to `in stock`.

```mermaid
sequenceDiagram
    actor FM as Fleet manager (fleet-mfe)
    participant F as fleet-service
    participant K as Kafka
    participant C as contract-service
    participant B as billing-service
    FM->>F: POST /vehicles/{id}/return {version, odometerKm, damages}
    F->>F: return RECORDED, mileage, outbox VehicleReturned (one transaction)
    F-->>FM: 201 return
    F->>K: fleet.vehicle-events VehicleReturned
    K->>C: VehicleReturned
    C->>C: Signed to Returning, outbox ContractReturned
    C->>K: contract.contract-events ContractReturned {contractId, returnId}
    K->>B: ContractReturned
    B->>C: GET contract (service token)
    B->>F: GET return (service token)
    B->>B: final invoice, void later installments, outbox FinalInvoiceIssued
    B->>K: billing.billing-events FinalInvoiceIssued
    K->>C: FinalInvoiceIssued
    C->>C: Returning to Closed, outbox ReleaseVehicle
    C->>K: fleet.vehicle-commands ReleaseVehicle
    K->>F: ReleaseVehicle
    F->>F: in service (damaged) or in stock, holder cleared, return completed
```

The excess mileage is computed by Billing, which owns every amount: it reads the contract's km per year and start date and Fleet's raw facts (dates, km, damage lines). No amounts or damage texts travel in events. Nothing is undone after the inspection, because the car is back: a failure means waiting, and a `ContractReturned` that Billing must skip leaves the saga stuck (contract `Returning`, vehicle `leased`) with no automatic fix. The formula, the worked example and the voiding are in the [Billing guide](modules/billing.md#final-invoice). See [ADR 0012](adr/0012-vehicle-return-saga.md).

### 4. Vehicle swap

1. A fleet manager swaps the car of a `leased` vehicle for an `in stock` one in Fleet: the old car's odometer reading and 0 to 10 damage lines. The swap date is today in Europe/Berlin. One local transaction frees the old car (`in service` when there were damage lines, else `in stock`), leases the replacement for the same contract with the same lease start, and writes `VehicleSwapped`.
2. Contracts takes the new car into the `Signed` contract, adds a history row and publishes `ContractVehicleSwapped` (ids only). The terms, the monthly payment and the schedule do not change.
3. Billing reads the contract and the swap and, when the excess mileage over the whole lease (minus what earlier swap invoices billed) and the damage lines come to more than 0.00, issues a separate `SWAP` invoice due 14 days later. It voids no installment and replies nothing.

```mermaid
sequenceDiagram
    actor FM as Fleet manager (fleet-mfe)
    participant F as fleet-service
    participant K as Kafka
    participant C as contract-service
    participant B as billing-service
    FM->>F: POST /vehicles/{id}/swap {version, replacementId, odometerKm, damages}
    F->>F: both cars, swap record, outbox VehicleSwapped (one transaction)
    F-->>FM: 201 swap
    F->>K: fleet.vehicle-events VehicleSwapped
    K->>C: VehicleSwapped
    C->>C: new car on the contract, history row, outbox ContractVehicleSwapped
    C->>K: contract.contract-events ContractVehicleSwapped {contractId, swapId}
    K->>B: ContractVehicleSwapped
    B->>C: GET contract (service token)
    B->>F: GET swap (service token)
    B->>B: SWAP invoice when above 0.00, under the contract's balance lock
```

Nothing is undone: the swap is already done when Billing hears of it, and a skipped event only means a missing invoice. Km already billed at a swap are never billed again and never refunded. The formula and the lock are in the [Billing guide](modules/billing.md#swap-invoice). See [ADR 0020](adr/0020-vehicle-swap.md) and, for the price band on the lease price, [ADR 0021](adr/0021-swap-price-band-on-lease-price.md).

### 5. Vehicle buyout

1. From the last month of the term, and also after the contract end while the car is not returned, sales or an admin starts the buyout of a `Signed` contract. The contract becomes `Buying out` and orders `SellVehicle` from Fleet.
2. Fleet moves the car `leased` to `sold` (final, clears the holder) and replies `VehicleSold`, or `VehicleSaleRejected` when the car is not sold (an open return, a swapped-out car); then the contract is `Signed` again.
3. On `VehicleSold` the contract publishes `ContractBoughtOut`. Billing voids the later `Scheduled` installments and issues one `BUYOUT` invoice: the residual value plus the principal of the voided installments (interest forgiven, no penalty) plus rent for days after the contract end. It replies `FinalInvoiceIssued` and the contract is `Closed` with a `buyout` block.

```mermaid
sequenceDiagram
    actor S as Sales (contract-mfe)
    participant C as contract-service
    participant K as Kafka
    participant F as fleet-service
    participant B as billing-service
    S->>C: POST /contracts/{id}/buyout {version}
    C->>C: BUYING_OUT, outbox SellVehicle
    C-->>S: 202
    C->>K: fleet.vehicle-commands SellVehicle
    K->>F: SellVehicle
    F->>F: leased to sold, outbox VehicleSold (or VehicleSaleRejected)
    F->>K: fleet.vehicle-events VehicleSold
    K->>C: VehicleSold
    C->>K: contract.contract-events ContractBoughtOut
    K->>B: ContractBoughtOut
    B->>C: GET contract (service token)
    B->>B: void later installments, BUYOUT invoice, under the balance lock
    B->>K: billing.billing-events FinalInvoiceIssued
    K->>C: FinalInvoiceIssued
    C->>C: CLOSED with the buyout block
```

Unpaid earlier invoices stay payable as they are; the buyout invoice is not a roll-up. A return never closes a bought-out contract. The price, the table of dates and the races are in the [Billing guide](modules/billing.md#buyout-invoice); see [ADR 0022](adr/0022-vehicle-buyout.md).

## Glossary

| Term | Meaning |
| --- | --- |
| Residual value | Expected value of the vehicle at the end of the lease. The contract sets it. |
| Down payment | Amount the customer pays up front. It reduces the financed amount. |
| Km limit | Kilometers a year the customer may drive without extra charge. The allowance at the return is the km limit times the months of use divided by 12. |
| Excess mileage | Kilometers driven above the allowance (km limit x months of use / 12, every started month counts in full), 0.15 EUR each. It is counted over the whole lease (the km of earlier cars included, minus what earlier swap invoices billed) and charged on a swap invoice or the final invoice. |
| Vehicle swap | Replacing the car of a running lease with an in-stock one, same contract and terms. The old car is inspected like at a return and Billing issues a `SWAP` invoice for its excess mileage and damages. |
| Buyout | The lessee buys the leased car from the lessor, from the last month of the term until the car is returned. The car becomes `sold` and Billing issues one `BUYOUT` invoice: residual value plus the principal of the voided installments plus rent after the contract end. |
| Late fee | Charge on an overdue payment. |
| Credit note | A charge reduction on a paid invoice, up to the cash paid on it, refunded into the contract's credit balance. The invoice stays paid. It cannot be undone. |
| Credit balance | Per contract, the sum of its credit notes minus what was allocated to open invoices. It pays the oldest open invoices at once and in the daily job, is never paid out and never below 0.00. |
| Early termination | A return before the contract end whose final invoice voids at least one installment. The customer pays the remaining principal of the voided installments (interest forgiven) plus a 3 % penalty on it. |
| Final invoice | The one invoice Billing issues at the return: excess-mileage charge plus the damage lines plus the rent for days after the contract end plus, for an early termination, the remaining principal and its penalty, due 14 days after it is issued. It is 0.00 and paid at once when there is nothing to charge. |

## Out of scope

- Multiple currencies
- Taxes and double-entry accounting
- Real credit scoring (scoring is a mock)
- Insurance
- Resale of vehicles after the lease, and resale to third parties (the only sale is the buyout by the lessee)
- BI reports
- HR
