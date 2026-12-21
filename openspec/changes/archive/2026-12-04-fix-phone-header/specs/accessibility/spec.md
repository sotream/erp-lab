## MODIFIED Requirements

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
