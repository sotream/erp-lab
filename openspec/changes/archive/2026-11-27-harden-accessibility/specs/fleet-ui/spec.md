## MODIFIED Requirements

### Requirement: Vehicle detail
`/fleet/{id}` SHALL show the vehicle's fields and its status, offer only the status moves the lifecycle allows from
the current status (none for `SOLD` and `LEASED`), and let the user record a new mileage reading (not for `SOLD`). Each action SHALL
send the version it read; after success the detail SHALL show the returned vehicle. Controls that are disabled while an
action runs keep text of at least 5:1 and look disabled by more than colour.

#### Scenario: Allowed moves only
- **WHEN** the vehicle is `IN_STOCK`
- **THEN** the actions offered are "Send to service" and "Mark as sold", and nothing else

#### Scenario: Selling asks first
- **WHEN** the user clicks "Mark as sold"
- **THEN** the UI asks to confirm, says it cannot be undone, and sends the request only after confirmation

#### Scenario: Invalid mileage reading
- **WHEN** the user records a reading that is empty, not a whole number, or below the current mileage
- **THEN** no request is sent and the field says why

#### Scenario: Action fails or is clicked twice
- **WHEN** a status or mileage action is clicked twice quickly, and then the API answers 5xx
- **THEN** one request is sent, the controls are disabled while it runs with their text still readable, and the
  detail shows that nothing changed

#### Scenario: Someone else changed it
- **WHEN** the API answers 409 for a stale version
- **THEN** the detail says the vehicle changed meanwhile, reloads it and shows the current values

#### Scenario: Unknown vehicle
- **WHEN** the API answers 404
- **THEN** the heading is "Vehicle not found" and a link leads back to the list

