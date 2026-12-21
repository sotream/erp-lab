# fleet-ui Specification

## Purpose
The Fleet module's screens, loaded into the shell as a remote: find a vehicle, see where it stands, register a new
one and keep its status and mileage current.

## Requirements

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
the current status (none for `SOLD` and `LEASED`), and offer "Record mileage" (not for `SOLD`), which opens a dialog
"Record mileage" with the field "Mileage reading", "Cancel" and "Save". Each action SHALL send the version it read;
after success the detail SHALL show the returned vehicle. Controls disabled while an action runs keep 5:1 text and
look disabled by more than colour.

#### Scenario: Allowed moves only
- **WHEN** the vehicle is `IN_STOCK`
- **THEN** the actions offered are "Send to service", "Mark as sold" and "Record mileage", and nothing else

#### Scenario: Selling asks first
- **WHEN** the user clicks "Mark as sold"
- **THEN** the UI asks to confirm, says it cannot be undone, and sends the request only after confirmation

#### Scenario: Mileage recorded
- **WHEN** a fleet manager presses "Record mileage", enters a reading at or above the current mileage and at most
  2,000,000, and presses "Save"
- **THEN** one request is sent with the version read, the dialog closes, the detail shows the new mileage, and the
  status region says "Mileage recorded"

#### Scenario: Invalid mileage reading
- **WHEN** the user saves a reading that is empty, not a whole number, below the current mileage, or 2,000,001
- **THEN** no request is sent, the dialog stays open, and the field says why

#### Scenario: Mileage at the limits
- **WHEN** the vehicle has 12000 km and the user saves 12000, and on another try 2,000,000
- **THEN** each reading is accepted and sent

#### Scenario: Action fails or is clicked twice
- **WHEN** a status action or "Save" in the mileage dialog is clicked twice quickly, and then the API answers 5xx
- **THEN** one request is sent, the controls are disabled while it runs with their text still readable, and the
  detail (or the open dialog, for the mileage) shows that nothing changed

#### Scenario: Someone else changed it
- **WHEN** the API answers 409 for a stale version
- **THEN** the detail says the vehicle changed meanwhile (inside the mileage dialog when it is open), reloads it and
  shows the current values

#### Scenario: Unknown vehicle
- **WHEN** the API answers 404
- **THEN** the heading is "Vehicle not found" and a link leads back to the list

### Requirement: Write actions follow the user's roles
The Fleet screens SHALL show "Add vehicle", "Register a vehicle", the register form, status actions and the mileage
reading only to `fleet-manager` and `admin`. Other users SHALL see the same data read-only. If the API still answers
403, the screen SHALL say the user is not allowed to do that and change nothing.

#### Scenario: Read-only for sales
- **WHEN** a `sales` user opens `/fleet` and a vehicle detail
- **THEN** the list and detail show, with no add, status or mileage controls

#### Scenario: Register form forbidden
- **WHEN** a `sales` user opens `/fleet/new` directly
- **THEN** the screen says only fleet managers can register vehicles and shows no form

#### Scenario: API forbids anyway
- **WHEN** an action returns 403
- **THEN** the screen shows that the user is not allowed and the vehicle is unchanged

#### Scenario: Session expired during work
- **WHEN** an API call returns 401
- **THEN** the browser is sent to the login and, after signing in, lands back on the page it was on

### Requirement: Motion between the list and the detail

The Fleet remote SHALL animate the move between the vehicle list and a vehicle's detail so that the vehicle's row
and the detail card read as one element moving into place, in both directions. The motion SHALL NOT block clicks
while it runs.

#### Scenario: Opening a vehicle morphs its row

- **WHEN** a user in a browser with the View Transitions API opens a vehicle from the list
- **THEN** a view transition runs in which the clicked row and the detail card are paired as one element, and the
  detail shows the vehicle

#### Scenario: Going back morphs the card

- **WHEN** the user follows "Back to list" from a vehicle's detail opened from the list
- **THEN** a view transition runs in which the detail card and that vehicle's row are paired as one element, and the
  list shows the row

#### Scenario: Opened inside the shell

- **WHEN** the user opens a vehicle from the list inside the shell
- **THEN** the same transition runs

#### Scenario: Running standalone

- **WHEN** the Fleet remote runs on its own origin and the user opens a vehicle
- **THEN** the same transition runs, and the standalone routes (list, detail, register form, unknown paths) behave
  as before

#### Scenario: Vehicle not on the list page

- **WHEN** the user opens a vehicle's detail by direct URL
- **THEN** the detail shows without error

#### Scenario: Focus after navigation

- **WHEN** the user activates a vehicle link with Enter, and later "Back to list" with Enter
- **THEN** after each navigation the focused element is the document body

#### Scenario: Clicks during the transition

- **WHEN** the user clicks a control on the new page while the transition still runs
- **THEN** the click reaches that control

### Requirement: Navigation without motion

Where the browser has no View Transitions API, or the user prefers reduced motion, navigation between the list and
the detail SHALL happen without animation; everything else, including the data shown at once, SHALL be the same as
with motion.

#### Scenario: Reduced motion

- **WHEN** the user prefers reduced motion and opens a vehicle, then follows "Back to list"
- **THEN** no view transition starts either way, the detail shows the vehicle and the list shows its rows

#### Scenario: No View Transitions API

- **WHEN** the browser has no View Transitions API
- **THEN** opening a vehicle and going back work as before, with no error

### Requirement: Known data shows at once

When the user opens a vehicle from the list, the detail SHALL show that row's data at once and replace it with
fresh data from the service; status moves and mileage readings SHALL stay disabled until the fresh data arrives.
When the user returns to a list page already seen in this session, the list SHALL show those rows at once and then
refresh them. This applies with and without motion.

#### Scenario: Detail shows the row at once

- **WHEN** a user opens a vehicle from the list and the service has not answered yet
- **THEN** the detail shows the row's make, model, VIN and status, and its write actions are disabled

#### Scenario: Detail refreshes

- **WHEN** the service answers with newer data for that vehicle
- **THEN** the detail shows the newer data and its write actions are enabled for writers

#### Scenario: List shows the last page at once

- **WHEN** the user returns to a list page seen before and the service has not answered yet
- **THEN** the list shows the rows it showed before, then the fresh rows when the service answers

#### Scenario: Refresh fails

- **WHEN** the service fails while the list shows rows from before
- **THEN** the list shows its usual error with a retry action, as on a first load

### Requirement: A status change is visible

After a successful status move to a different status, the detail page SHALL animate the new status in once by
fading and scaling it. Nothing else SHALL trigger that animation.

#### Scenario: Status animates after a move

- **WHEN** a fleet manager moves a vehicle from "In stock" to "In service" and the move succeeds
- **THEN** the detail shows "In service" and the status fades and scales in once

#### Scenario: No animation on load

- **WHEN** the detail page first shows a vehicle
- **THEN** the status shows without animating

#### Scenario: No animation after a mileage reading

- **WHEN** a fleet manager records a mileage reading and it succeeds
- **THEN** the status does not animate

#### Scenario: No animation after a failed move

- **WHEN** a status move fails (for example 403, or 409 that reloads the vehicle)
- **THEN** the status shows the server's value and does not animate

#### Scenario: Reduced motion for the status

- **WHEN** the user prefers reduced motion and a status move succeeds
- **THEN** the new status shows with no animation running

### Requirement: Record a return from the detail

For `fleet-manager` and `admin`, the detail of a `LEASED` vehicle without an open return SHALL offer "Record return"
from the lease start date (Berlin) on, and before it say "A return is possible from {date}". It opens a dialog
"Record return" with "Odometer (km)", 0 to 10 damage lines ("Description", "Amount (EUR)") and a live damages total.
"Continue" checks the API's rules and shows the confirmation step; only "Confirm" sends. Other users SHALL see no
return form.

#### Scenario: Record a return

- **WHEN** user `fleet` opens a leased vehicle whose lease has started, presses "Record return", enters 11262 km and
  two damages of 350.00 and 420.55, presses "Continue" and then "Confirm"
- **THEN** the dialog shows the damages total 770.55 before sending, one request is sent with the version read, the
  dialog closes, focus is on the vehicle heading, and the detail then shows the recorded return

#### Scenario: Damage lines

- **WHEN** the user presses "Add damage" until there are 10 lines, then "Remove" on one
- **THEN** "Add damage" is disabled at 10 lines with the text "Up to 10 damages", and enabled again at 9

#### Scenario: Damage rows have their own names

- **WHEN** the form has three damage lines
- **THEN** their fields are labelled "Damage 1 description", "Damage 1 amount (EUR)" up to "Damage 3 …", each row has
  a button "Remove damage {n}", and the damages total is plain text, not a live region

#### Scenario: Focus after adding and removing

- **WHEN** the user presses "Add damage", then "Remove damage 1" while two lines exist, then removes the last line
- **THEN** focus goes to the new row's description, then to the next row's description, then to "Add damage"

#### Scenario: Confirmation text

- **WHEN** the user presses "Continue" on a valid form
- **THEN** the confirmation step says "Record the return? The contract will be closed and this cannot be undone. A
  return before the contract end can be an early termination: the final invoice then adds the remaining principal of
  the installments not yet issued and a 3 % penalty."

#### Scenario: Invalid input is caught before sending

- **WHEN** the user enters a reading below the current mileage, a blank damage description or an amount of 20000.01
- **THEN** no request is sent, the confirmation step does not appear, and each field says why

#### Scenario: Lease not started

- **WHEN** user `fleet` opens a leased vehicle whose lease starts 2027-01-01 and today in Berlin is 2026-12-31
- **THEN** the detail says "A return is possible from 2027-01-01" and offers no "Record return"

#### Scenario: Cancel the confirmation

- **WHEN** the user fills the form, presses "Continue", and then "Back" or Escape
- **THEN** nothing is sent, the dialog shows the form with the typed values and damage lines, and focus is on
  "Continue"

#### Scenario: Server rejects the return

- **WHEN** the API answers 422 for the reading, 400 for a damage field, or 409
- **THEN** a 422 or 400 shows the form step again and marks and focuses the field it names; a 409 says inside the
  dialog that the vehicle changed meanwhile and reloads it

#### Scenario: Read-only users

- **WHEN** user `sales` opens a leased vehicle
- **THEN** there is no "Record return" and no return form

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

### Requirement: Swap a vehicle from the detail

For `fleet-manager` and `admin`, the detail of a `LEASED` vehicle without an open return SHALL offer "Swap vehicle"
from the lease start date (Berlin) on. It SHALL open a modal dialog "Swap vehicle" with a "Replacement vehicle" choice of
the in-stock vehicles in the band of the `leaseListPrice`, "Odometer (km)" and damage lines like the return form's.
"Continue" SHALL show a confirmation step in the dialog with "Back" and "Confirm"; errors stay in it. Other users
SHALL see no "Swap vehicle".

#### Scenario: Swap a vehicle

- **WHEN** user `fleet` opens a leased vehicle (list price and `leaseListPrice` 24000.00) whose lease has started, presses "Swap vehicle",
  picks the replacement with list price 25500.00, enters 7512 km and one damage of 420.00, presses "Continue" and
  then "Confirm"
- **THEN** one request is sent with the version read and the replacement's id, the dialog closes, and the detail says
  "Vehicle swapped. The contract now uses {VIN of the replacement}." with a link to the replacement and the swap
  facts (swap date, odometer, km driven, damages total)

#### Scenario: Only cars in the band are offered

- **WHEN** the in-stock vehicles cost 21600.00, 26400.00, 21599.99 and 26400.01 and the leased one has list price and `leaseListPrice`
  24000.00
- **THEN** the in-stock list is requested with `minListPrice=21600.00` and `maxListPrice=26400.00`, every page of it
  is loaded, and only the first two are offered

#### Scenario: Band of a price with cents

- **WHEN** the leased vehicle's list price and `leaseListPrice` are both 24000.05
- **THEN** the form says "Price band: 21600.05 to 26400.05 EUR, from the leased price 24000.05" (the lower bound
  rounded up and the upper bound rounded down to a cent) and requests the list with these bounds

#### Scenario: Band after an earlier swap

- **WHEN** user `fleet` opens "Swap vehicle" on a leased vehicle with list price 26400.00 and `leaseListPrice`
  24000.00
- **THEN** the dialog says "Price band: 21600.00 to 26400.00 EUR, from the leased price 24000.00" and requests the
  in-stock list with `minListPrice=21600.00` and `maxListPrice=26400.00`

#### Scenario: Lease list price missing

- **WHEN** the vehicle response of a leased vehicle has no `leaseListPrice`
- **THEN** the dialog says "The replacement vehicles could not be loaded.", requests no list and cannot be sent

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
