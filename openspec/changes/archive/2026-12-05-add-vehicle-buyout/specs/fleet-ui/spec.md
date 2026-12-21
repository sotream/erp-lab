## ADDED Requirements

### Requirement: A sold vehicle shows its sale

The vehicle detail of a car sold through a buyout SHALL show "Sold on {date} (buyout)" next to the status "Sold" and
offer no status change, mileage, return or swap action. A car set to sold by hand shows only "Sold". A return or swap
dialog open while the car is sold SHALL show the 409 inside the dialog and reload the vehicle, as for any conflict.

#### Scenario: Sold vehicle detail

- **WHEN** a fleet manager opens the vehicle sold on 2030-12-10
- **THEN** the detail shows "Sold" and "Sold on 2030-12-10 (buyout)" and no action buttons

#### Scenario: Return after the sale

- **WHEN** a fleet manager confirms a return in the dialog of a car that was sold meanwhile
- **THEN** the dialog shows the conflict, the vehicle is reloaded, and the dialog closes because the action is gone
