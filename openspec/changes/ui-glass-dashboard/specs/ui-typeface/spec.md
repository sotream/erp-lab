## MODIFIED Requirements

### Requirement: Typeface tokens and features

`--font-body` SHALL name Inter first and `--font-display` Sora, then Inter, both keeping the system fallbacks. The body SHALL enable the
`ss02` feature so that 0 and O, and 1, l and I, are distinct in all text; form controls inherit it and table figures
stay tabular. If the font cannot load, text stays readable in the system fallback.

#### Scenario: Rendered with Inter

- **WHEN** the shell's home screen and a module screen are shown and `document.fonts.ready` resolves
- **THEN** `document.fonts` holds a face with family Inter and status `loaded`, and the computed font family of a
  table cell starts with Inter and of a heading with Sora

#### Scenario: Distinct look-alike characters

- **WHEN** the computed style of body text, a table cell, a text input, a select and a textarea is read
- **THEN** each has `ss02` in its font feature settings

#### Scenario: Fallback when the font is blocked

- **WHEN** the request for the font file is aborted (rspack emits it under a hashed name)
- **THEN** the heading and a table row stay visible, the Inter face in `document.fonts` has status `error`, and the
  computed font family still lists the system fallbacks

## ADDED Requirements

### Requirement: Display face

Headings, KPI numbers and module card labels SHALL use Sora (SIL OFL 1.1) from `frontend/packages/tokens/fonts/`:
a Latin subset of the variable font as WOFF2 with its licence text, version and SHA-256 recorded in `SOURCE.md`.
`--font-display` names Sora first, then Inter and the system fallbacks. Body text, tables and form controls stay Inter.
Money and mileage use tabular figures.

#### Scenario: Files match the record

- **WHEN** the tokens tests run
- **THEN** the SHA-256 of `SoraVariable.woff2` and `LICENSE-Sora.txt` equal their lines in `SOURCE.md` and the licence
  contains "SIL Open Font License, Version 1.1"

#### Scenario: Headings in Sora, cells in Inter

- **WHEN** a module screen is shown and `document.fonts.ready` resolves
- **THEN** the computed font family of `h1` starts with Sora, then Inter, and a table cell starts with Inter

#### Scenario: Two font files, own origin

- **WHEN** an app is opened on its own or inside the shell
- **THEN** exactly two font files are fetched (Inter and Sora), each once, from that app's origin
