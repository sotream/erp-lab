# Spec Delta

## Purpose

The Fleet module's screens, loaded into the shell as a remote: find a vehicle, see where it stands, register a new
one and keep its status and mileage current.

## ADDED Requirements

### Requirement: Fleet is a remote of the shell
The Fleet UI SHALL be a separately built remote named `fleet` that exposes `./App` and is listed in the shell's
`remotes.json` with route `/fleet` and label `Fleet`. It SHALL own every path below `/fleet` and call the API on its
own origin under `/api/fleet`.

#### Scenario: Opened from the shell
- **WHEN** the shell loads with the Fleet entry and the user clicks `Fleet`
- **THEN** the vehicle list renders inside the shell's content area at `/fleet`

#### Scenario: Remote runs on its own
- **WHEN** a developer starts only the Fleet remote's dev server
- **THEN** its screens work standalone on their own port

### Requirement: Vehicle list
`/fleet` SHALL show a table of vehicles (VIN, make and model, year, mileage, list price, status), newest first, with
a status filter (all, in stock, leased, in service, sold) kept in the URL query `status`, and pages of 20 with next
and previous controls. Each row SHALL link to the vehicle's detail. Prices SHALL be formatted as EUR and mileage with a
thousands separator and `km`, both in the `en-IE` locale.

#### Scenario: List with data
- **WHEN** the API returns two vehicles
- **THEN** the table shows two rows with their VINs, and a price `28990.00` reads `€28,990.00`

#### Scenario: Filter in the URL
- **WHEN** the user picks `In service`
- **THEN** the URL becomes `/fleet?status=IN_SERVICE`, the list reloads with that filter, and reloading the page
  keeps the filter

#### Scenario: Empty register
- **WHEN** the API returns no vehicles and no filter is set
- **THEN** the list shows "No vehicles yet" and a "Register a vehicle" action

#### Scenario: Empty filter result
- **WHEN** a filter returns no vehicles
- **THEN** the list says no vehicles match and offers to clear the filter

#### Scenario: Page beyond the last
- **WHEN** the URL asks for a page past the last one
- **THEN** the list says no vehicles match and links to the first page

#### Scenario: Loading and error
- **WHEN** the API is slow, then fails
- **THEN** the list first shows a loading state shaped like the table, then an error message with a retry action

### Requirement: Register form
`/fleet/new` SHALL offer a form for VIN, make, model, year, list price and mileage. It SHALL check the same rules as
the API before sending, show each error next to its field, show the API's field errors and a duplicate-VIN conflict
the same way, and on success open the new vehicle's detail.

#### Scenario: Client-side validation
- **WHEN** the user submits with a 10-character VIN and an empty model
- **THEN** no request is sent and both fields show an error

#### Scenario: Duplicate VIN from the API
- **WHEN** the API answers 409 for the VIN
- **THEN** the VIN field shows that the VIN is already registered and the other values stay filled

#### Scenario: Success
- **WHEN** the API answers 201
- **THEN** the browser is at `/fleet/<id>` and the detail shows the new vehicle

#### Scenario: Server error or no network
- **WHEN** the API answers 5xx, or the request fails without a response
- **THEN** the form keeps every value and shows that the vehicle was not registered, with the submit enabled again

#### Scenario: No double submit
- **WHEN** the user clicks submit twice quickly
- **THEN** exactly one request is sent and the button is disabled while it runs

### Requirement: Vehicle detail
`/fleet/{id}` SHALL show the vehicle's fields and its status, offer only the status moves the lifecycle allows from
the current status (none for `SOLD` and `LEASED`), and let the user record a new mileage reading (not for `SOLD`). Each action SHALL
send the version it read; after success the detail SHALL show the returned vehicle.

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
- **THEN** one request is sent, the controls are disabled while it runs, and the detail shows that nothing changed

#### Scenario: Someone else changed it
- **WHEN** the API answers 409 for a stale version
- **THEN** the detail says the vehicle changed meanwhile, reloads it and shows the current values

#### Scenario: Unknown vehicle
- **WHEN** the API answers 404
- **THEN** the detail says the vehicle was not found and links back to the list
