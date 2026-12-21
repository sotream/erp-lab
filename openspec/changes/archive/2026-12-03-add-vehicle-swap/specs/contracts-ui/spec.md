## ADDED Requirements

### Requirement: Swap history on the contract detail

The contract detail SHALL show the current vehicle and, when the contract has swaps, a table captioned "Vehicle
swaps" with one row per swap, oldest first: date, from (old VIN), to (new VIN), odometer at swap and handover km of
the new vehicle. The vehicle's list price SHALL be labelled "Leased at list price". Dates are shown as Berlin dates
and km with the number formatter. A contract without swaps shows no table.

#### Scenario: Contract with one swap

- **WHEN** a user opens a contract with the swap of 2027-05-10 from V1 to V2 at 7512 km, handover 300
- **THEN** the vehicle block shows V2's VIN, make and model with "Leased at list price" 24000.00, and the "Vehicle
  swaps" table has one row 2027-05-10, V1's VIN, V2's VIN, 7,512 and 300

#### Scenario: Contract without swaps

- **WHEN** a user opens a contract whose `swaps` is empty
- **THEN** there is no "Vehicle swaps" table
