# Spec Delta

## Purpose

Keeps documentation screenshots accurate by generating them from the running UI with fixed data instead of taking
them by hand.

## ADDED Requirements

### Requirement: One command regenerates screenshots
`pnpm -C frontend screenshots` SHALL start the UI it needs, capture every configured screen, and write
PNG files to `docs/screenshots/`, overwriting older versions.

#### Scenario: Regenerate shell screenshot
- **WHEN** a developer runs `pnpm -C frontend screenshots`
- **THEN** `docs/screenshots/shell-home.png` is written and shows the shell home page

### Requirement: Screenshots are deterministic
Screenshots SHALL be taken with a fixed viewport (1440x900), a fixed light color scheme, animations disabled and
seeded data, so that re-running the command without UI changes produces visually identical images.

#### Scenario: Re-run without changes
- **WHEN** the command runs twice with no UI change in between
- **THEN** both runs produce images with the same dimensions and no visible differences

### Requirement: A failed capture fails the command
If a configured screen cannot be opened or its ready marker does not appear, the command SHALL exit non-zero and
SHALL NOT overwrite that screen's existing PNG. Setting `SCREENSHOT_BASE_URL` SHALL make the command use that URL
instead of starting the UI.

#### Scenario: Screen fails to load
- **WHEN** the command runs with `SCREENSHOT_BASE_URL` pointing at a port where nothing listens
- **THEN** the command exits non-zero and the previous PNG for that screen is unchanged
