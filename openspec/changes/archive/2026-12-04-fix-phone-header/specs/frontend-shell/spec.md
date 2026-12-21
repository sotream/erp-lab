## ADDED Requirements

### Requirement: Header fits narrow screens
At every width from 320 px up, the header SHALL keep the "Sign out" label on one line, without horizontal page
scroll. At 640 px and below, the user's name SHALL be shown in full on a row of its own below the brand link and
"Sign out", wrapping rather than being cut off, and the header SHALL scroll with the page. Above 640 px the header
SHALL stay one row and sticky, and a name too long for it keeps the existing ellipsis.

#### Scenario: Header on a 390 px phone
- **WHEN** "Accountant" is signed in and opens `/` at 390×844
- **THEN** the header shows "Accountant" in full with no ellipsis, the "Sign out" label is on one line, the brand
  link and "Sign out" are on one row with the name below them, and the page has no horizontal scroll

#### Scenario: Header at 320 px
- **WHEN** "Sales Representative" is signed in and opens `/` at 320×800
- **THEN** the header shows "Sales Representative" in full with no ellipsis on its own row, the "Sign out" label is
  on one line on the brand link's row, and the page has no horizontal scroll

#### Scenario: Long name at 320 px
- **WHEN** a user named "Maximiliane Theodora Hohenzollern-Sigmaringen" is signed in and opens `/` at 320×800
- **THEN** the whole name is visible, wrapped onto more than one line inside the header, the "Sign out" label is on
  one line, and the page has no horizontal scroll

#### Scenario: Header scrolls with the page on a phone
- **WHEN** the vehicle list with 20 rows is scrolled down by at least 150 px at 390×844, and again at 1280×800
- **THEN** at 390 the header's top edge is higher in the viewport than before the scroll, and at 1280 it stays at
  16 px from the top of the viewport, the same as before the scroll

#### Scenario: Desktop header unchanged
- **WHEN** "Sales Representative" is signed in and opens `/` at 1280×800
- **THEN** the brand link, the name and "Sign out" are on one row and the header is 60 px high, as before this change
