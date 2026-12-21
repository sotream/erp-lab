# ui-dialog Specification

## Purpose

One modal dialog for every action that needs input or a confirmation on a detail screen, so each module opens, closes,
focuses and lays out its actions the same way on a phone and on a desktop.

## Requirements

### Requirement: A dialog is a named modal

An action dialog SHALL be modal: while it is open the rest of the page cannot be reached with the mouse, the keyboard
or a screen reader, and Tab and Shift+Tab move only between the dialog's controls. The dialog SHALL be named by its
visible level-2 heading (its title) and SHALL have a "Close" button in its header. No dialog opens another dialog.

#### Scenario: Named by its title

- **WHEN** a fleet manager presses "Record mileage" on a vehicle detail
- **THEN** a dialog named "Record mileage" is open, its heading "Record mileage" is visible, and it has a button named
  "Close"

#### Scenario: Focus stays inside

- **WHEN** a dialog is open and the user presses Tab and Shift+Tab repeatedly
- **THEN** focus only moves between the dialog's controls

#### Scenario: Page behind is out of reach

- **WHEN** a dialog is open
- **THEN** the element at the point of a link of the page behind is not that link, a click there leaves the address
  unchanged, and the screen reader does not reach the page behind

### Requirement: Focus moves in and back

On open, focus SHALL move to the dialog's first field, or its first button when it has none. When the dialog is
dismissed, focus SHALL return to the button that opened it, or to the screen's level-1 heading when that button is
gone or disabled. When the action succeeds, the dialog SHALL close, focus SHALL move to the level-1 heading, and the
screen's status region SHALL announce the result after the dialog is gone.

#### Scenario: First field

- **WHEN** an accountant presses "Record payment"
- **THEN** focus is on "Amount"

#### Scenario: Dialog without fields

- **WHEN** a fleet manager presses "Mark as sold"
- **THEN** focus is on "Cancel"

#### Scenario: Dismissed

- **WHEN** the user closes the "Record mileage" dialog with Escape, with "Close" or with "Cancel"
- **THEN** focus is on "Record mileage"

#### Scenario: Success after the opener is gone

- **WHEN** a fleet manager records a return in "Record return" and confirms it
- **THEN** "Record return" is no longer shown and focus is on the vehicle heading

#### Scenario: Action succeeded

- **WHEN** a fleet manager saves a valid mileage reading in the dialog and the server accepts it
- **THEN** the dialog is closed, focus is on the vehicle heading, and the status region says "Mileage recorded" once

### Requirement: Closing rules

Escape, "Close" and the dismiss button ("Cancel", or the name the screen gives it) SHALL close the dialog without
sending and discard what was typed; reopening starts from the initial values. A click on the backdrop SHALL close it
only while every field still holds its initial value. While the dialog's request runs nothing SHALL close it: Escape
and backdrop clicks are ignored, "Close" and the dismiss button are disabled.

#### Scenario: Escape discards

- **WHEN** a fleet manager types 13000 into "Mileage reading", presses Escape and opens "Record mileage" again
- **THEN** no request was sent and "Mileage reading" is empty

#### Scenario: Backdrop closes an untouched dialog

- **WHEN** a fleet manager opens "Mark as sold" and clicks the backdrop
- **THEN** the dialog closes, nothing is sent and focus is on "Mark as sold"

#### Scenario: Backdrop keeps a dialog with typed values

- **WHEN** a fleet manager types 13000 into "Mileage reading" and clicks the backdrop
- **THEN** the dialog stays open with 13000 in the field

#### Scenario: Prefilled values count as untouched

- **WHEN** an accountant opens "Record payment", whose "Amount" and "Payment date" are prefilled, and clicks the
  backdrop
- **THEN** the dialog closes

#### Scenario: Nothing closes it while sending

- **WHEN** the user saves a valid mileage reading, and while the request is held presses Escape once and clicks the
  backdrop, and then the request is released
- **THEN** the dialog stayed open until the answer, "Close" and "Cancel" were disabled meanwhile, and exactly one
  request was sent

### Requirement: Confirmation step

An action that cannot be undone SHALL confirm in a second step of the same dialog: a valid "Continue" shows the
confirmation text, "Back" and the confirming button under the same title, focus on the text. Only the confirming
button sends; the step stays, buttons disabled, while it runs. "Back" or Escape SHALL return to the fields with the
values kept and focus on "Continue". A failed request SHALL show the fields again with the values and the error.

#### Scenario: Confirm sends

- **WHEN** an accountant enters a valid reason in "Waive late fees", presses "Continue" and then "Waive fees"
- **THEN** exactly one request is sent and none was sent before "Waive fees"

#### Scenario: Back keeps the values

- **WHEN** an accountant reaches the confirmation step of "Waive late fees" and presses "Back", or Escape
- **THEN** the dialog shows "Reason" with the typed text, focus is on "Continue", and nothing was sent

#### Scenario: Confirmation stays while sending

- **WHEN** the accountant presses "Waive fees" and the request is held
- **THEN** the confirmation text stays with "Back" and "Waive fees" disabled until the answer

#### Scenario: Invalid input never reaches the confirmation

- **WHEN** the user presses "Continue" with an invalid field
- **THEN** the confirmation step does not appear, the field is marked invalid and focused, and nothing is sent

### Requirement: Errors stay in the dialog

A field error SHALL mark and focus the field inside the open dialog. Any other error of the dialog's action (403,
409, 5xx) SHALL show once in the dialog's alert region, visible just above its action row, with the typed values
kept. After a 409 the screen reloads and the dialog stays if the action is still offered; its next request sends the
new version. After a 404 the screen shows its not-found state and the dialog is gone.

#### Scenario: Focus after a failure

- **WHEN** the service answers 403 to a confirmed waiver, and on another try 422 on `reason`
- **THEN** after the 403 focus is on "Continue"; after the 422 focus is on "Reason"

#### Scenario: Not allowed

- **WHEN** the service answers 403 to a payment in the "Record payment" dialog
- **THEN** the dialog stays open with the typed amount and date, its alert region holds one message, and the screen's
  alert region is empty

#### Scenario: Changed meanwhile, still offered

- **WHEN** the service answers 409 to a waiver and the reloaded invoice still offers "Waive late fees"
- **THEN** the dialog shows that the invoice was changed by someone else, keeps the reason, and the next request sends
  the reloaded version

#### Scenario: Changed meanwhile, no longer offered

- **WHEN** the service answers 409 to a payment and the reloaded invoice is paid
- **THEN** the dialog is closed and the screen's alert region says the invoice was changed by someone else

### Requirement: A dialog follows its screen

Whenever the screen behind reloads or polls (after a 409, or while a saga runs) and the dialog's action is no longer
offered, the dialog SHALL close and the screen's alert region SHALL say the item was changed. The title SHALL stay
the one the dialog opened with while it is open.

#### Scenario: Action gone after a poll

- **WHEN** a sales user has the "Cancel contract" dialog open on a signing contract and the next check shows it
  cancelled by the system
- **THEN** the dialog is closed and the screen's alert region says the contract was changed

#### Scenario: Title does not change

- **WHEN** the "Cancel draft" dialog is open and a reload changes the contract so that its action reads "Cancel
  contract"
- **THEN** the open dialog is still named "Cancel draft"

### Requirement: Wide and narrow layout

Wider than 640 px the dialog SHALL be centred, at most 576 px wide and no taller than the viewport, its content
scrolling inside. At 640 px or narrower it SHALL be a sheet as wide as the viewport, resting on the bottom edge,
growing with its content up to the viewport height, with bottom padding for the device's safe area. The action row
SHALL stay visible while the content scrolls. Only design tokens are used; forced colours keep a visible border.

#### Scenario: Desktop

- **WHEN** the "Record return" dialog is open at 1280×800
- **THEN** it is horizontally centred, at most 576 px wide, and fully inside the viewport

#### Scenario: Phone

- **WHEN** the "Record payment" dialog is open at 390×844 and at 320×800
- **THEN** it is as wide as the viewport (less a reserved scrollbar gutter, if the system shows classic scrollbars), its bottom edge is the viewport's bottom edge, and the page does not scroll
  sideways

#### Scenario: Long content

- **WHEN** the "Record return" dialog has 10 damage lines at 320×800 and the user scrolls inside it
- **THEN** the dialog is no taller than the viewport and "Cancel" and "Continue" stay visible

#### Scenario: Error visible in long content

- **WHEN** the "Record return" dialog has 10 damage lines at 320×800, is scrolled to the top, and the service answers
  409
- **THEN** the dialog's alert message is visible just above "Cancel" and "Continue" without scrolling, and the bottom
  edge of the action row is inside the viewport

### Requirement: Page does not scroll underneath

While a dialog is open the page behind SHALL not scroll, and the page SHALL not shift sideways when a dialog opens or
closes.

#### Scenario: Scrolling over the backdrop

- **WHEN** a dialog is open on a long invoice and the user scrolls the wheel over the backdrop
- **THEN** the page's scroll position is unchanged

#### Scenario: No layout shift

- **WHEN** a dialog opens and closes on a page with a visible vertical scrollbar, and on a page without one
- **THEN** in both, the page content is at the same horizontal position before, during and after

### Requirement: Motion

Opening SHALL animate with the existing short duration and ease-out tokens (fade and a small rise on wide screens, a
slide up from the bottom edge for the sheet). With reduced motion the dialog SHALL appear without movement.

#### Scenario: Reduced motion

- **WHEN** the user prefers reduced motion and opens a dialog
- **THEN** the dialog is in its final position at once, with no transform animation

#### Scenario: Motion allowed

- **WHEN** motion is allowed and a dialog opens
- **THEN** it animates for no longer than the short duration token and ends in the same position as with reduced
  motion
