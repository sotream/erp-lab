## MODIFIED Requirements

### Requirement: Favicon

The shell SHALL serve the mark as an SVG favicon at `/favicon.svg`, linked from its HTML page, drawn in a dark
colour by default and in a light one when the browser prefers a dark scheme. The README copy of the mark has the
same path and colours. Neither copy drifts from `Logo`.

#### Scenario: Favicon is linked and served

- **WHEN** the shell on port 3000 loads
- **THEN** the page links an `image/svg+xml` icon at `/favicon.svg`, and `GET /favicon.svg` returns `image/svg+xml`
  with the mark's path and a `prefers-color-scheme: dark` rule

#### Scenario: Copies stay in sync

- **WHEN** the path in `Logo` differs from the path in `shell/public/favicon.svg` or `docs/images/logo.svg`
- **THEN** a unit test fails naming that file

#### Scenario: README copy works on any theme

- **WHEN** `docs/images/logo.svg` is read
- **THEN** it contains no `currentColor` and has a `prefers-color-scheme: dark` rule

## ADDED Requirements

### Requirement: Brand mark on its tile

The shared icon set SHALL export the erp-lab mark as `Logo`: one solid SVG path on a 64 grid drawn in `currentColor`,
decorative unless given a title. The shell header's home link SHALL show the mark before the text "erp-lab", white on
an accent-coloured tile (the tile shows the tenant's initials instead when it has them); the link's accessible name
stays "erp-lab", and the header keeps its label.

#### Scenario: Mark in the header

- **WHEN** a signed-in user opens the shell
- **THEN** the header's home link contains the mark, its accessible name is exactly "erp-lab", the mark is hidden
  from assistive technology, and the link is at least 24px high

#### Scenario: Mark is white on the brand tile

- **WHEN** the mark in the header is rendered for a tenant without initials
- **THEN** its fill is white and its tile has the accent gradient

#### Scenario: Mark with a title

- **WHEN** `Logo` is rendered with the title "erp-lab"
- **THEN** it is an image named "erp-lab"

## REMOVED Requirements

### Requirement: Brand mark

**Reason**: it described glass surfaces and the dusk colour, which no longer exist.

**Migration**: "Brand mark on its tile".
