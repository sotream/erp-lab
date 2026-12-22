# ui-home Specification

## Purpose

The dashboard home and the sidebar and top bar of the shell, built only from data the modules already serve.

## Requirements

### Requirement: Dashboard home

The shell home SHALL greet the signed-in user by first name and show, for the modules the user may open: the
outstanding receivables with a billed-versus-collected chart per month, the overdue amount, fleet utilisation, a
needs-attention list, the next unpaid installments and one tile per module with its live count.

#### Scenario: Accountant home

- **WHEN** an accountant opens the home and the invoice list holds one overdue invoice of 126.99 with 10.00 late fees
- **THEN** the overdue card shows €126.99 and "1 invoice, incl. €10.00 late fees", and the attention list names the
  customer with its days overdue

#### Scenario: Fleet manager home

- **WHEN** a fleet manager opens the home
- **THEN** no receivables, overdue or upcoming installments widget is shown and the fleet utilisation card is

#### Scenario: A request fails

- **WHEN** the vehicle list answers 500
- **THEN** the fleet utilisation card is absent and every other widget still renders

#### Scenario: Nothing to do

- **WHEN** no invoice is overdue, no vehicle is in service and no application is in review
- **THEN** the page says nothing needs attention

### Requirement: Dashboard data

Receivables SHALL sum the outstanding amounts of issued and overdue invoices; overdue SHALL come with its invoice
count and late fees; utilisation SHALL be the leased share; attention SHALL list overdue invoices, vehicles in service
and applications in review; installments SHALL be the next five unpaid by due date.

#### Scenario: Forbidden module

- **WHEN** a user cannot open a module
- **THEN** its widgets and tile are absent and every other widget still renders

### Requirement: Shell chrome

The shell SHALL show a warm ink sidebar with the brand link, an Overview link and one link per module (icon, label,
live count, active item as a pill with a marker), a month-end note, and a user card with name, role and "Sign out";
a collapse toggle SHALL reduce it to icons and remember the choice. A bar above the page SHALL hold the breadcrumb,
a customer search box (when the user may open Customers), a link to the attention list and the theme toggle.

#### Scenario: Search

- **WHEN** a user with Customers access types "Olena" in the bar search and submits
- **THEN** the customer list opens with "Olena" in its search field and filtered by it

#### Scenario: No Customers access

- **WHEN** a fleet manager opens the shell
- **THEN** the bar has no search box

#### Scenario: Collapse

- **WHEN** the user activates "Collapse menu"
- **THEN** the toggle reads "Expand menu" with `aria-expanded="false"`, every link keeps its accessible name, and a
  reload keeps the sidebar collapsed

#### Scenario: Phone width

- **WHEN** the viewport is 390px wide
- **THEN** the sidebar becomes a block above the page with the brand, Sign out, the user name and a scrolling row of
  module links, and the page does not scroll sideways

### Requirement: KPI strip on list screens

The Fleet, Customers, Contracts and Billing lists SHALL show a strip of figure cards between the filter bar and the
table once their data has loaded. Figures SHALL come from data the screen already holds and SHALL NOT cause a request.
A segment bar SHALL name and count every segment in text.

#### Scenario: Billing figures

- **WHEN** the invoice list loads one overdue invoice
- **THEN** the strip shows the outstanding sum, a chip "1 overdue", the overdue amount and a segment legend with
  "Overdue 1"

#### Scenario: No extra request

- **WHEN** any list loads
- **THEN** the only API request is the list request
