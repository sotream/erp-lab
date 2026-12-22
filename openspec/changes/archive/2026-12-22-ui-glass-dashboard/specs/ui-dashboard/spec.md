## ADDED Requirements

### Requirement: Dashboard home

The shell home SHALL show one large glass card per module the user may see, with the module's icon, label,
description and, when the manifest entry names a `count`, the live `total` from that URL. A failed count request SHALL
leave the card without a number. The manifest SHALL accept `description` and `count` only in their typed form, and a
`count.url` SHALL be a same-origin `/api/` path.

#### Scenario: Cards with live counts

- **WHEN** an accountant opens the home and the count endpoints answer
- **THEN** the Customers, Contracts and Billing cards show their totals next to their labels

#### Scenario: Count fails

- **WHEN** a count endpoint answers 500
- **THEN** that card still links to its module and shows no number

#### Scenario: Foreign count URL

- **WHEN** a manifest entry has `count.url` `//evil.example/x`
- **THEN** the entry is dropped with a console warning

### Requirement: Shell chrome

The shell SHALL show a sidebar with an icon and a label per module, the active item as a gradient pill, a toggle that
collapses it to icons (label stays in the accessible name; the choice persists in `localStorage`), a breadcrumb
(`nav` labelled "Breadcrumb") and the signed-in user as an avatar, name and role chip.

#### Scenario: Collapse

- **WHEN** the user activates "Collapse menu"
- **THEN** the toggle reads "Expand menu" with `aria-expanded="false"`, every module link keeps its name, and a reload
  keeps the nav collapsed

#### Scenario: Breadcrumb

- **WHEN** the user is on `/fleet`
- **THEN** the breadcrumb lists Home and Fleet, and Fleet has `aria-current="page"`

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

### Requirement: Motion and fallbacks

Entrance, count-up, hover, shimmer, route and aurora motion SHALL animate transform and opacity (count-up changes text
only) and SHALL be disabled under `prefers-reduced-motion`. Under `prefers-reduced-transparency` panes SHALL lose
their blur and become opaque. Glass text SHALL keep 5:1 contrast, the gradient stops included.

#### Scenario: Gradient stops are readable

- **WHEN** the tokens tests run
- **THEN** `--color-accent-ink` reaches 5:1 on both gradient stops, and both stops and `--color-amber` reach 5:1 as
  text on glass

#### Scenario: Reduced motion

- **WHEN** the page is rendered with `prefers-reduced-motion: reduce`
- **THEN** KPI numbers show their final value at once
