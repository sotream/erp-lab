# accessibility Specification

## Purpose

The shell and every remote stay usable with a keyboard, a screen reader, forced colours, zoom and text spacing. All text
reaches 5:1 contrast, every screen has one heading and a title of its own, and every state is covered by the audit.

## Requirements

### Requirement: Screens and states of the shell

The audited set SHALL contain each shell screen and state in the scenarios below, reached through the shell with
stubbed responses. A shell screen's document title is `{heading} · erp-lab`; while loading it is prefixed `Loading: `.
"Loading" holds the request open and then releases it.

#### Scenario: Home

- **WHEN** a fleet manager and a sales user open `/` while the manifest loads, with no modules and with modules
- **THEN** the heading is "erp-lab" while loading, then "No modules installed" or "Select a module", each with its
  title

#### Scenario: Not found and sign-in failed

- **WHEN** a sales user opens `/nope`, and a user returns from a login that ends in 401
- **THEN** the headings are "Page not found" and "Sign-in failed", with titles "Page not found · erp-lab" and
  "Sign-in failed · erp-lab"

#### Scenario: Module loading and unavailable

- **WHEN** a fleet manager opens `/fleet` while the Fleet remote is held open, and again when it fails with 500
- **THEN** the headings are "Fleet" (title "Loading: Fleet · erp-lab") and "Module unavailable"

#### Scenario: Signed-in header on a phone

- **WHEN** "Sales Representative" is signed in on `/` with modules, at 390×844 and at 320×800
- **THEN** at each width every visible text reaches 5:1, non-text contrast reaches 3:1, axe reports no violation,
  every target is at least 24×24 px, the page has no horizontal scroll, the text spacing override clips nothing,
  the user's name is read as text inside the "erp-lab" banner, the "Sign out" button's accessible name is
  "Sign out", and "Sign out" shows the focus indicator when reached with Tab

### Requirement: Screens and states of Fleet

The audited set SHALL contain each Fleet screen and state in the scenarios below, as a fleet manager and as a sales
user. A module screen's title is `{heading} · {Module} · erp-lab`; loading prefixes `Loading: `, a failed load
prefixes `Error: `, and a 404 is its own state with its own heading and no prefix. A state with an open dialog is
audited at 1280×800 and at 320×800.

#### Scenario: Fleet list

- **WHEN** `/fleet` is shown loading, empty, with a filter that matches nothing, failing with 500, and with 20+ rows
  and a pager
- **THEN** the heading is "Vehicles" in every state and the title follows the state

#### Scenario: Fleet register

- **WHEN** `/fleet/new` is shown as a form, after an invalid submit, after 400, 409 and 403, and to a sales user
- **THEN** the heading is "Register a vehicle" in every state

#### Scenario: Fleet detail

- **WHEN** `/fleet/{id}` is shown loading, 404, 500, in stock, sold, with the sell dialog open, with the "Record
  mileage" dialog open, after an invalid reading and after 409 in that dialog, and after 403, 409 and 422 on a write
- **THEN** the heading is "Vehicle" while loading or failed, "Vehicle not found" for 404, and "{make} {model}"
  otherwise

#### Scenario: Fleet return

- **WHEN** `/fleet/{id}` is shown leased before the lease start, with the "Record return" dialog open with two damage
  lines and with 10 damage lines, after an invalid "Continue", on the confirmation step, after 422 on the return, and
  with a recorded return while waiting and after the wait ran out
- **THEN** the heading is "{make} {model}" in every state, and an open dialog is named "Record return"

### Requirement: Screens and states of Customers

The audited set SHALL contain each Customers screen and state in the scenarios below, with the titles defined for
module screens. A state with an open dialog is audited at 1280×800 and at 320×800.

#### Scenario: Customer list, registration and detail

- **WHEN** `/customers` (sales, accountant) is shown loading, empty, with no match, failing and full; `/customers/new`
  as a form, invalid, after 403 and 422; and `/customers/{id}` loading, 404, 500 and full
- **THEN** the headings are "Customers", "Register customer", and the customer's name or "Customer not found"

#### Scenario: Applications

- **WHEN** `/customers/applications` (sales, credit officer) is shown loading, empty, failing and full;
  `/customers/{id}/apply` loading, 500, as a form, invalid, after 409 and 422; and `/customers/applications/{id}`
  loading, 404, in review, with the "Decide application" dialog open, after a blank reason in it, approved, rejected
  and after 409 on a decision
- **THEN** the headings are "Applications", "New application" and "Application", and "Application not found" for
  the 404

### Requirement: Screens and states of Contracts

The audited set SHALL contain each Contracts screen and state in the scenarios below, as a sales user and, for the
list and detail, as an accountant, with the titles defined for module screens. A state with an open dialog is audited
at 1280×800 and at 320×800.

#### Scenario: Contract list and calculator

- **WHEN** `/contracts` is shown loading, empty, failing and full, and `/contracts/calculator` as a form, invalid,
  with a quote and after 500 on the quote
- **THEN** the headings are "Contracts" and "Calculator"

#### Scenario: Prepare and detail

- **WHEN** `/contracts/new?applicationId={id}` is shown loading, with the application missing, as a form, invalid and
  after 409; and `/contracts/{id}` loading, 404, 500, as a draft, with the "Cancel draft" dialog open, after a blank
  reason in it, cancelled and after 403, 409 and 422 on cancel
- **THEN** the headings are "Prepare contract" and "Contract", and "Contract not found" for the 404

#### Scenario: Returning and closed

- **WHEN** `/contracts/{id}` is shown as a returning and as a closed contract, and `/contracts` filtered by "Closed"
- **THEN** the headings are "Contract" and "Contracts"

### Requirement: Text contrast tokens reach 5:1

Every text colour token SHALL reach at least 5:1 against every surface it is drawn on, computed from the tokens
against both the brightest and the darkest background field under glass, taking the lower ratio. This is stricter
than WCAG 1.4.3 (4.5:1) and also applies to disabled-looking text and placeholders: no text is exempt.

#### Scenario: Text on glass and controls

- **WHEN** glass over each background field (with the sheen), a control over that glass and the dialog surface over
  its backdrop are computed
- **THEN** ink, ink-2, muted, accent, accent-hi, accent-2 and dusk reach at least 5:1 on each, at both extremes

#### Scenario: Text on light surfaces and fills

- **WHEN** the well, card and day surfaces and the accent and accent-hi fills are computed
- **THEN** well-ink and well-muted on well, day-ink and day-muted on the day surface, and accent-ink on accent and on
  accent-hi reach at least 5:1

#### Scenario: Sticky header and navigation

- **WHEN** the header and navigation glass is computed over the brightest and darkest surfaces that can scroll under
  it
- **THEN** every text colour used in the header and navigation reaches at least 5:1

#### Scenario: Disabled-looking text

- **WHEN** a disabled button or field is shown
- **THEN** its text reaches at least 5:1 against its background, and it is told apart from an enabled one by
  something other than colour

### Requirement: Rendered text contrast reaches 5:1

Every visible text on every audited screen and state SHALL reach at least 5:1 against its rendered background,
including field values, placeholders and status labels (status colours are checked only here, as rendered). Over glass
the ratio is taken against both the brightest and the darkest field. Text the general rules leave undecided fails
unless this check measured it.

#### Scenario: Every screen and state

- **WHEN** the contrast check runs on every screen and state of the screens and states requirements, with animations and transitions
  stopped
- **THEN** no visible text, field value or placeholder is below 5:1

#### Scenario: The check itself

- **WHEN** the contrast check runs on a fixture page with one text at 4.6:1 and one at 5.2:1 on glass, and on texts
  that are faded by an ancestor's opacity, drawn over a gradient, or coloured by a text fill colour
- **THEN** it fails naming the 4.6:1 text and the faded text, and measures each of the others with its real colours

#### Scenario: Calibration against real pixels

- **WHEN** glass over each background field is rendered and captured
- **THEN** the brightest captured pixel is no brighter than the background the check computes for that glass

#### Scenario: Unresolved contrast fails

- **WHEN** the general audit cannot decide the contrast of a text and the contrast check did not measure it
- **THEN** the audit fails and names that element

### Requirement: Non-text contrast reaches 3:1

The focus indicator SHALL reach at least 3:1 against glass, paper and every button fill it can sit next to. Field
borders, radio buttons, checkboxes and any colour cue that carries meaning SHALL reach at least 3:1 against their
adjacent colour as rendered. Status is never shown by colour alone.

#### Scenario: Focus indicator

- **WHEN** the focus colour is checked against glass, paper, control and the accent fill
- **THEN** it reaches at least 3:1 against each, or the indicator has a second ring that does

#### Scenario: Controls as rendered

- **WHEN** a form with text fields, a select and radio buttons is shown
- **THEN** each control's boundary reaches at least 3:1 against the surface around it

#### Scenario: Status as text

- **WHEN** the vehicle list, the applications list and the contract list show items in different statuses
- **THEN** each status is written as text in the row, not shown by colour alone

### Requirement: Landmarks

Every screen SHALL have exactly one main landmark, one banner named "erp-lab" and one navigation named "Modules".
Remotes render inside the shell's main and never add their own main, banner or "Modules" navigation.

#### Scenario: One main on every screen

- **WHEN** any screen of the screens and states requirements is shown in any state
- **THEN** there is exactly one main landmark, one banner and one "Modules" navigation

### Requirement: Skip link

The first focusable element of every screen SHALL be a "Skip to content" link. It is hidden until focused, then
visible, at least 24×24 px and at 5:1 text contrast, and it does not shift the layout. Activating it moves focus to
the main landmark without changing the URL and without moving focus to the screen heading.

#### Scenario: Skip to content

- **WHEN** a keyboard user loads the vehicle list and presses Tab
- **THEN** "Skip to content" is focused and visible, and Enter moves focus to the main landmark with the URL
  unchanged

### Requirement: One heading per screen

Every screen SHALL show exactly one level-1 heading in every state, with no skipped heading level. The heading element
stays the same while the state changes. This includes the shell screens "Select a module", "No modules installed",
"Page not found", "Sign-in failed", module loading and "Module unavailable".

#### Scenario: Heading in every state

- **WHEN** each screen of the screens and states requirements is shown in each of its states
- **THEN** it has exactly one level-1 heading, the one the table names, and no skipped levels

#### Scenario: Shell screens

- **WHEN** the shell shows an unknown path, a failed sign-in and a remote that fails to load
- **THEN** the level-1 headings read "Page not found", "Sign-in failed" and "Module unavailable", and the failures are
  in an alert region

### Requirement: Tables

Every data table SHALL have a caption (visually hidden when the heading already says it) as its accessible name and
column headers scoped to their columns. A table wider than its container scrolls inside a region named by the caption
and reachable by keyboard; a table that fits is not wrapped in an extra region or tab stop.

#### Scenario: Captions and headers

- **WHEN** the vehicle list, the customer list, the applications list, a customer's applications and a contract
  schedule are shown
- **THEN** each table is named by its caption and every column header is scoped to its column

#### Scenario: Overflowing table

- **WHEN** the vehicle list is shown at 320×800 and at 1280×800
- **THEN** at 320 the table's region is named "Vehicles" and focusable, and at 1280 it is neither a region nor a tab
  stop

### Requirement: Labels and groups

Every form field SHALL have a label as its accessible name; a placeholder is never the only name. Radio groups are in
a group with a legend.

#### Scenario: Search field

- **WHEN** the customer list is shown
- **THEN** the search field is named "Search customers" by its label, and the name does not come from a placeholder

#### Scenario: Radio group

- **WHEN** the customer registration form is shown
- **THEN** the person/company radios are in a group named "Kind"

### Requirement: Names, icons and roles

Every control's accessible name SHALL contain its visible text. Decorative icons are hidden from assistive technology.
Actions are buttons and navigation is links: no clickable element without an interactive role, and every link has a
destination.

#### Scenario: Decorative icons

- **WHEN** the navigation, "Add vehicle", "Sign out" and the customer search are shown
- **THEN** every icon is hidden from assistive technology and each name is its text

#### Scenario: Visible text in the name

- **WHEN** any screen of the screens and states requirements is shown
- **THEN** every button and link whose visible text is set has an accessible name that contains that text

#### Scenario: Click handlers in the source

- **WHEN** the frontend lint runs
- **THEN** no non-interactive element has a click handler without an interactive role and keyboard handling

#### Scenario: Links and roles as rendered

- **WHEN** any screen of the screens and states requirements is shown
- **THEN** every link has a destination, and no element that is not a button carries the button role or an inline
  click attribute

### Requirement: Error identification

When a submit fails validation, each invalid field SHALL be marked invalid and described by a text that names the
problem and how to fix it; colour is never the only cue. Focus moves to the first invalid field. Server errors on a
write (403, 404, 409) are shown as text in an alert region.

#### Scenario: Every form

- **WHEN** an invalid submit is made on the vehicle, customer, application, calculator and prepare-contract forms
- **THEN** on each, every invalid field is marked invalid, its description is its error text, and focus is on the
  first invalid field

#### Scenario: Write rejected

- **WHEN** saving a vehicle status gets 409 from the server
- **THEN** an alert region says the vehicle changed meanwhile and the current values are shown

### Requirement: No redundant entry

Information the user already gave in the same process SHALL be shown, not asked again (WCAG 3.3.7).

#### Scenario: Prepare from an application

- **WHEN** a sales user prepares a contract from an approved application
- **THEN** the term and down payment from the application are shown and are not form fields

### Requirement: Current page

Exactly one link in the "Modules" navigation SHALL be marked as the current page: the module whose route is a prefix
of the current path. The "erp-lab" home link is never marked, and on the home screen no link is.

#### Scenario: Nested path

- **WHEN** a sales user opens a customer's detail at /customers/{id}
- **THEN** only the "Customers" navigation link is marked as the current page

#### Scenario: Home

- **WHEN** a user opens /
- **THEN** no navigation link is marked as the current page

### Requirement: Document title

The document title SHALL name the current screen as the screens and states requirements define, and no two screens
share a title. Loading and failed loads use the `Loading: ` and `Error: ` prefixes; a 404 is its own state with its
own heading and no prefix.

#### Scenario: Title follows the screen

- **WHEN** a user opens the vehicle list, then a vehicle, then an unknown vehicle id
- **THEN** the titles are "Vehicles · Fleet · erp-lab", "{make} {model} · Fleet · erp-lab" and
  "Vehicle not found · Fleet · erp-lab"

#### Scenario: Loading and failed load

- **WHEN** a vehicle is loading, and then its load fails with 500
- **THEN** the titles are "Loading: Vehicle · Fleet · erp-lab" and "Error: Vehicle · Fleet · erp-lab"

### Requirement: Focus after navigation

After a navigation to another path inside the app, focus SHALL move to the new screen's level-1 heading once it is
shown, also when the screen first shows its loading state. The first page load, a change of only the query (filter,
search, page) and a re-render on the same path do not move focus.

#### Scenario: Link to a detail

- **WHEN** a user follows a vehicle link from the vehicle list
- **THEN** focus is on the vehicle's level-1 heading

#### Scenario: From the shell into a module

- **WHEN** a user on the home screen follows the "Fleet" navigation link
- **THEN** focus ends on the "Vehicles" heading, also after the module loading heading was shown first

#### Scenario: Filter keeps focus

- **WHEN** a user changes the vehicle status filter with the keyboard
- **THEN** focus stays on the filter

#### Scenario: First load

- **WHEN** a user loads /fleet directly
- **THEN** focus is not moved to the heading

### Requirement: Status messages

Loading, success, result counts and a heading that changes after loading SHALL be announced in a polite status
region, errors in an alert region, without moving focus. Each message is in exactly one live region. While a dialog is
open, an error of the dialog's action is shown in the dialog's own alert region and not in the screen's; a success
closes the dialog and is announced in the screen's status region.

#### Scenario: Loading then failure

- **WHEN** the vehicle list is loading and then fails with 500
- **THEN** a status region says it is loading, and then one alert region holds the error text

#### Scenario: Success after save

- **WHEN** a fleet manager records a mileage reading in the "Record mileage" dialog and it is saved
- **THEN** the dialog is closed and one status region says the mileage was recorded

#### Scenario: Error inside a dialog

- **WHEN** the service answers 403 to a payment in the "Record payment" dialog
- **THEN** the dialog's alert region holds the message and the screen's alert region is empty

#### Scenario: Result count after it settles

- **WHEN** a user types in the customer search, or changes the vehicle filter
- **THEN** the number of results is announced in one status region only after the response arrives and 500 ms have
  passed without further input, and not while typing

#### Scenario: Heading changes after loading

- **WHEN** a user opens a vehicle and its heading changes from "Vehicle" to "{make} {model}"
- **THEN** the status region announces "{make} {model}"

### Requirement: Confirmation dialog

The "Mark as sold" confirmation in Fleet SHALL be a modal dialog named by its heading. Focus is inside it while open
and Tab cycles within it; Escape and Cancel close it and return focus to the "Mark as sold" button. After Confirm the
button is gone, so focus moves to the screen heading and a status region announces the new status.

#### Scenario: Escape

- **WHEN** a fleet manager opens "Mark as sold" with the keyboard and presses Escape
- **THEN** the dialog closes, the vehicle is unchanged and focus is on "Mark as sold"

#### Scenario: Focus stays inside

- **WHEN** the dialog is open and the user presses Tab and Shift+Tab repeatedly
- **THEN** focus only moves between the dialog's controls

#### Scenario: Confirm

- **WHEN** the user presses Confirm and the sale is saved
- **THEN** focus is on the vehicle heading and a status region says the vehicle is sold

### Requirement: Keyboard use

Every action SHALL be usable with the keyboard alone, in visual order, with no keyboard trap and a visible focus
indicator on every focused element.

#### Scenario: Register a customer with the keyboard

- **WHEN** a sales user registers a customer using only Tab, Shift+Tab, arrow keys, Space and Enter
- **THEN** the customer is registered and every focused element showed a focus indicator

### Requirement: Focus not obscured

A focused element SHALL never be under the sticky header or navigation, where there is one (WCAG 2.4.11, applied
strictly: not even partly covered). Scrolling to a focused element leaves room for the header at every width. At
640 px and below the header and the navigation are static, so nothing sticky can cover focus there.

#### Scenario: Tab through a long list

- **WHEN** a user tabs forward and then backward through a vehicle list of 20 rows at 1280×800 and at 640×800
- **THEN** no focused element's box overlaps the header or the sticky navigation

#### Scenario: Pagers scroll with the page

- **WHEN** the vehicle list with a pager is scrolled at 1280×800
- **THEN** the pager navigation moves with the content; only the shell header and "Modules" navigation stay fixed

### Requirement: Target size

Every pointer target SHALL be at least 24×24 CSS px (WCAG 2.5.8). Only a link inside a sentence or block with other
text is exempt; a link that is the only content of a table cell is not.

#### Scenario: Targets on every screen

- **WHEN** the target check runs on every screen of the screens and states requirements
- **THEN** every button, field, select, radio, checkbox and standalone link is at least 24×24 px

#### Scenario: Table row links

- **WHEN** the vehicle list, the customer list and the contract list are shown
- **THEN** the link in each row is at least 24×24 px

### Requirement: Reflow and zoom

At 200 % zoom (640×800) and at 320 px wide (WCAG 1.4.10) the page SHALL not scroll sideways and every action stays
reachable. A table may scroll sideways only inside its named, keyboard-reachable region.

#### Scenario: 320 px wide

- **WHEN** each screen of the screens and states requirements is shown at 320×800
- **THEN** the page is no wider than the viewport and every action can be reached

### Requirement: Text spacing

With line height 1.5, paragraph spacing 2em, letter spacing 0.12em and word spacing 0.16em applied by the user (WCAG
1.4.12), no text SHALL be clipped or overlap other text.

#### Scenario: Spacing override

- **WHEN** the spacing override is applied on each screen of the screens and states requirements at 1280×800
- **THEN** no text box is clipped by its container and no two text boxes overlap

### Requirement: Page language

Every HTML entry page of the shell and of each remote SHALL declare English as its language.

#### Scenario: Language set

- **WHEN** the shell is open
- **THEN** the document's language is "en"

### Requirement: Forced colours and motion

In forced-colours mode every control SHALL keep a visible boundary and focus SHALL stay visible. The audit SHALL pass
both with reduced motion and without it.

#### Scenario: Forced colours

- **WHEN** the vehicle detail and the customer registration form are shown with forced colours
- **THEN** every button and field has a visible border and the focused element has a visible outline

#### Scenario: Motion on and off

- **WHEN** the audit runs with reduced motion and again with motion allowed
- **THEN** both runs report zero violations

### Requirement: Automated accessibility audit

The end-to-end tests SHALL audit every screen and state of the screens and states requirements through the shell on its own origin
with the WCAG 2.0, 2.1 and 2.2 A and AA rules, and fail on any violation. Remotes opened standalone, without the
shell, are not audited.

#### Scenario: No violations

- **WHEN** the audit runs over all screens and states
- **THEN** it reports zero violations

### Requirement: Screens and states of the login page
The audited set SHALL contain the themed login page, before and after a wrong password, with the same checks and
thresholds as the app screens in this capability (text contrast, non-text contrast, axe, focus not obscured, target
size, reflow and text spacing at 320 px). Both fields have visible labels; on error the message is an alert, both fields
are invalid and described by it, and focus is on the first invalid field.

#### Scenario: Login and wrong password
- **WHEN** the login page is shown, and again after a wrong password, at 1280 px and at 320 px
- **THEN** each state passes the audit, and after the wrong password the error has `role="alert"`, both fields have
  `aria-invalid` and `aria-describedby` pointing at it, and the username field has focus

### Requirement: Screens and states of Billing

The audited set SHALL contain each Billing screen and state in the scenarios below, as an accountant and, for the
list and an issued invoice, as a sales user, with the titles defined for module screens. A state with an open dialog
is audited at 1280×800 and at 320×800.

#### Scenario: Invoice list

- **WHEN** `/billing` is shown loading, empty, failing, full with the pager, filtered with no match, and with a final
  invoice
- **THEN** the heading is "Invoices"

#### Scenario: Invoice detail and payment form

- **WHEN** `/billing/invoices/{id}` is shown loading, 404, 500, issued with "Record payment", with the "Record
  payment" dialog open, overdue with payments and fees, paid, and after 403, 409 and 422 on a payment
- **THEN** the heading is "Invoice", and "Invoice not found" for the 404, and an open dialog is named "Record payment"

#### Scenario: Final invoice

- **WHEN** `/billing/invoices/{id}` is shown as a final invoice with damages and "Record payment", as a final invoice
  of 0.00 without damages, as a final invoice with a late return, and as a final invoice with an early termination
- **THEN** the heading is "Invoice"

#### Scenario: Fee waiver

- **WHEN** `/billing/invoices/{id}` is shown overdue with the "Waive late fees" dialog open, after a blank reason, on
  its confirmation step, after 403, 409 and 422 on a waiver, and as a waived invoice
- **THEN** the heading is "Invoice" in every state, and the open dialog is named by its heading "Waive late fees"

#### Scenario: Credit note

- **WHEN** `/billing/invoices/{id}` is shown paid with the "Issue credit note" dialog open, after empty fields, on its
  confirmation step, after 403, 409 and 422 on a credit note, as a credited invoice with a balance (as an accountant
  and as a sales user), and as an invoice paid from the balance
- **THEN** the heading is "Invoice" in every state, and the open dialog is named by its heading "Issue credit note"

### Requirement: Screens and states of the vehicle swap

The audited set SHALL contain the swap states of Fleet, Contracts and Billing in the scenarios below, with the
titles defined for module screens.

#### Scenario: Fleet swap

- **WHEN** `/fleet/{id}` is shown leased with the swap dialog open (with replacements and with none in the band),
  with one damage line, after an invalid submit, at the confirmation step, after 409 and 422 on the swap, and after a
  successful swap, as a fleet manager; leased as a sales user; and after a damaged return announced "Vehicle sent to
  service"
- **THEN** the heading is "{make} {model}" in every state and the open dialog is named by its heading "Swap vehicle"

#### Scenario: Contract with swaps

- **WHEN** `/contracts/{id}` is shown for a contract with two swaps
- **THEN** the heading is the contract heading and the "Vehicle swaps" table has a caption and column headers

#### Scenario: Swap invoice

- **WHEN** `/billing/invoices/{id}` is shown as a swap invoice with damages and the payment form, and as a final
  invoice with excess km billed at swaps
- **THEN** the heading is "Invoice"

### Requirement: Screens and states of the vehicle buyout

The audited set SHALL contain the buyout states of Contracts, Billing and Fleet in the scenarios below, with the
titles defined for module screens. A state with an open dialog is audited at 1280×800 and at 320×800.

#### Scenario: Contract buyout

- **WHEN** `/contracts/{id}` is shown signed before the window, signed in the window with the "Buy out vehicle" dialog
  open, after 409 in it, buying out, after a rejected buyout, and closed by a buyout, as a sales user; and closed by a
  buyout as an accountant; and `/contracts` filtered by "Buying out"
- **THEN** the headings are "Contract" and "Contracts", and the open dialog is named by its heading "Buy out vehicle"

#### Scenario: Buyout invoice

- **WHEN** `/billing/invoices/{id}` is shown as a buyout invoice in the window, after the contract end, and of 0.00
- **THEN** the heading is "Invoice"

#### Scenario: Sold vehicle

- **WHEN** `/fleet/{id}` is shown for a vehicle sold through a buyout
- **THEN** the heading is "{make} {model}"
