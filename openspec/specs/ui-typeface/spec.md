# ui-typeface Specification

## Purpose

The UI typeface is vendored in the repository, loads only from the app's own origin, and keeps numbers and
look-alike characters readable in dense tables.

## Requirements

### Requirement: Vendored typeface

The UI SHALL use Inter 4.1 from files committed in `frontend/packages/tokens/fonts/`: the official variable WOFF2 and
its SIL OFL 1.1 licence, with the release version, URL and SHA-256 recorded in `SOURCE.md` beside them. No
`@fontsource` package and no CDN provides fonts.

#### Scenario: Files match the recorded release

- **WHEN** the tokens tests run
- **THEN** the SHA-256 of `InterVariable.woff2` and of `LICENSE.txt` equal their `sha256` lines in `SOURCE.md`,
  `SOURCE.md` names version 4.1 and the rsms/inter release URL, and `LICENSE.txt` contains
  "SIL OPEN FONT LICENSE Version 1.1"

#### Scenario: No font package

- **WHEN** `frontend/packages/tokens/package.json` and `frontend/pnpm-lock.yaml` are read
- **THEN** neither contains `@fontsource`

### Requirement: Typeface tokens and features

`--font-body` and `--font-display` SHALL name Inter first and keep the system sans-serif fallbacks; no serif face is
named. The body SHALL enable the `ss02` feature so that 0 and O, and 1, l and I, are distinct in all text; form
controls inherit it and table figures stay tabular. If the font cannot load, text stays readable in the system
fallback.

#### Scenario: Rendered with Inter

- **WHEN** the shell's home screen and a module screen are shown and `document.fonts.ready` resolves
- **THEN** `document.fonts` holds a face with family Inter and status `loaded`, and the computed font family of a
  heading and of a table cell starts with Inter

#### Scenario: Distinct look-alike characters

- **WHEN** the computed style of body text, a table cell, a text input, a select and a textarea is read
- **THEN** each has `ss02` in its font feature settings

#### Scenario: Fallback when the font is blocked

- **WHEN** the request for the font file is aborted (rspack emits it under a hashed name)
- **THEN** the heading and a table row stay visible, the Inter face in `document.fonts` has status `error`, and the
  computed font family still lists the system fallbacks

### Requirement: Fonts load from the app's own origin

The shell and each remote SHALL load the typeface from their own origin, with no request to another host.

#### Scenario: Inside the shell

- **WHEN** the shell loads and Fleet, Customers and Contracts are opened in it
- **THEN** every font request goes to the shell's origin, Inter is fetched once, and every request of any type goes
  to `localhost` on one of the configured app ports

#### Scenario: Remote on its own

- **WHEN** each remote is opened on its own dev port
- **THEN** it fetches the Inter font file from its own origin, and every request goes to `localhost` on one of
  the configured app ports
