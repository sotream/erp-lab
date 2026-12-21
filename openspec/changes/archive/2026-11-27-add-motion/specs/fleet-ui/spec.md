## ADDED Requirements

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
