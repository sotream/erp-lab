## ADDED Requirements

### Requirement: Swap a vehicle from the detail

For `fleet-manager` and `admin`, the detail of a `LEASED` vehicle without an open return SHALL offer "Swap vehicle"
from the lease start date (Berlin) on. It SHALL open a modal dialog "Swap vehicle" with a "Replacement vehicle"
choice of the in-stock vehicles within the price band, "Odometer (km)" and damage lines that behave like the return
form's. "Continue" SHALL show a confirmation step in the same dialog with "Back" and "Confirm"; errors stay in it. Other users SHALL see no "Swap vehicle".

#### Scenario: Swap a vehicle

- **WHEN** user `fleet` opens a leased vehicle (list price 24000.00) whose lease has started, presses "Swap vehicle",
  picks the replacement with list price 25500.00, enters 7512 km and one damage of 420.00, presses "Continue" and
  then "Confirm"
- **THEN** one request is sent with the version read and the replacement's id, the dialog closes, and the detail says
  "Vehicle swapped. The contract now uses {VIN of the replacement}." with a link to the replacement and the swap
  facts (swap date, odometer, km driven, damages total)

#### Scenario: Only cars in the band are offered

- **WHEN** the in-stock vehicles cost 21600.00, 26400.00, 21599.99 and 26400.01 and the leased one 24000.00
- **THEN** the in-stock list is requested with `minListPrice=21600.00` and `maxListPrice=26400.00`, every page of it
  is loaded, and only the first two are offered

#### Scenario: Band of a price with cents

- **WHEN** the leased vehicle costs 24000.05
- **THEN** the form states the band "21600.05 to 26400.05" (the lower bound rounded up and the upper bound rounded
  down to a cent) and requests the list with these bounds

#### Scenario: More than one page in the band

- **WHEN** 150 in-stock vehicles are within the band
- **THEN** all 150 are offered

#### Scenario: Nothing to swap to

- **WHEN** no in-stock vehicle is within the band
- **THEN** the form says "No vehicle in stock between 21600.00 and 26400.00" and cannot be sent

#### Scenario: Confirmation text

- **WHEN** the user presses "Continue" on a valid form with one damage line
- **THEN** the dialog has no second button named "Swap vehicle", and the confirmation step says "Swap the vehicle? The contract continues with {VIN}. The old vehicle goes to In
  service, and excess km and damages are billed on a separate invoice. This cannot be undone."; without damage lines
  it says "In stock" instead of "In service"

#### Scenario: Cancel keeps the input

- **WHEN** the user fills the form, presses "Continue" and then "Back"
- **THEN** nothing is sent and the form step shows the typed values and the chosen replacement

#### Scenario: Server rejects the swap

- **WHEN** the API answers 422 on `replacementVehicleId` or `odometerKm`, 400 on a damage field, or 409
- **THEN** the dialog stays open; a 422 or 400 returns to the form step and marks and focuses the field it names; a
  409 says in the dialog that the vehicle or the replacement changed meanwhile and reloads the vehicle and the choice
  of replacements

#### Scenario: Lease not started

- **WHEN** user `fleet` opens a leased vehicle whose lease starts 2027-01-01 and today in Berlin is 2026-12-31
- **THEN** the detail says "A return is possible from 2027-01-01" and offers no "Swap vehicle"

#### Scenario: Read-only users and open returns

- **WHEN** user `sales` opens a leased vehicle, or user `fleet` opens a vehicle with an open return
- **THEN** there is no "Swap vehicle"

## MODIFIED Requirements

### Requirement: Follow a return to "back in stock"

While a vehicle has an open return, its detail SHALL show the return to users who may read it and "Return recorded.
Waiting for the final invoice and the contract to close." It SHALL check the vehicle every second for at most 30
seconds, then offer "Refresh". When the vehicle leaves `LEASED`, the status region SHALL announce once "Vehicle back
in stock" (`IN_STOCK`) or "Vehicle sent to service" (`IN_SERVICE`). Tests use fake or mocked timers.

#### Scenario: Saga completes

- **WHEN** a return with two damages was recorded and the vehicle becomes `IN_SERVICE` within 30 seconds
- **THEN** the detail shows "In service" with mileage 11262 and the status region announces "Vehicle sent to service"

#### Scenario: Saga completes after a return without damages

- **WHEN** a return without damages was recorded and the vehicle becomes `IN_STOCK` within 30 seconds
- **THEN** the detail shows "In stock" and the status region announces "Vehicle back in stock"

#### Scenario: Still waiting

- **WHEN** the vehicle stays `LEASED` with its open return for 30 seconds
- **THEN** the detail stops checking and offers "Refresh"

#### Scenario: Open a vehicle that is being returned

- **WHEN** user `fleet` or `accountant` opens a vehicle with an open return
- **THEN** the return (return date, odometer, km driven, a table captioned "Damages" or "No damages recorded", the
  damages total) and the waiting text are shown, and no "Record return" is offered

#### Scenario: Users who may not read the return

- **WHEN** user `sales` opens a vehicle with an open return
- **THEN** only the waiting text is shown, the return is not requested, and no "Record return" is offered
