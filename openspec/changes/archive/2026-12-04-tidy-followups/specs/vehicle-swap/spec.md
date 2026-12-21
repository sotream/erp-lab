## MODIFIED Requirements

### Requirement: The replacement is like for like

The replacement SHALL be another existing vehicle in `IN_STOCK` whose `listPrice` differs from the leased vehicle's
`leaseListPrice` by at most 10 % of that price, both bounds included, compared exactly.
The band is stated in cents: the lower bound rounded up, the upper bound rounded down. An unknown
replacement, the leased vehicle itself, or a price outside the band SHALL be 422 on `replacementVehicleId`; the price
detail SHALL name the band. A replacement that is not `IN_STOCK` SHALL be 409.

#### Scenario: Band edges

- **WHEN** the leased vehicle's list price is 24000.00 and replacements cost 21600.00, 26400.00, 21599.99 and
  26400.01
- **THEN** the first two swaps are accepted and the last two get 422 with the detail "The replacement's list price
  must be between 21600.00 and 26400.00"

#### Scenario: Band of a price with cents

- **WHEN** the leased vehicle's list price is 24000.05 and replacements cost 21600.05, 26400.05, 21600.04 and 26400.06
- **THEN** the first two are accepted and the last two get 422 with the detail "The replacement's list price must be
  between 21600.05 and 26400.05"

#### Scenario: Replacement not in stock

- **WHEN** the replacement is `LEASED` for another contract, `IN_SERVICE` or `SOLD`
- **THEN** the answer is 409 with the detail "The replacement vehicle is not in stock" and nothing changes

#### Scenario: Unknown or same vehicle

- **WHEN** `replacementVehicleId` names no vehicle, or names the leased vehicle itself
- **THEN** the answer is 422 on `replacementVehicleId` and nothing changes

#### Scenario: Band after an earlier swap

- **WHEN** a lease calculated on 24000.00 was swapped to a vehicle with list price 26400.00, and that vehicle is
  swapped again for replacements costing 21600.00, 26400.00, 26400.01 and 29000.00
- **THEN** the first two are accepted and the last two get 422 with the detail "The replacement's list price must be
  between 21600.00 and 26400.00", although 29000.00 is within 10 % of 26400.00

## ADDED Requirements

### Requirement: The replacement inherits the lease list price

A swap SHALL give the replacement the old vehicle's `leaseListPrice` (the price the lease was calculated on), not
its own list price, and SHALL clear it on the old vehicle, in the swap's transaction.

#### Scenario: Replacement takes over the lease list price

- **WHEN** the scenario "Swap with one damage" succeeds (leased vehicle with list price and `leaseListPrice` 24000.00,
  replacement with list price 25500.00)
- **THEN** the replacement shows `leaseListPrice` "24000.00" and the old vehicle shows `leaseListPrice` null
