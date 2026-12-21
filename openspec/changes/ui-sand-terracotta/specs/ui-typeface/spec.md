## MODIFIED Requirements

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
