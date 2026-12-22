## Why

A tenant wants its brand colour, not one of five presets.

## What Changes

- Tenant settings offers "Custom colour": any hex, adjusted per theme to stay readable, with the result shown.
- The API and database accept `#rrggbb` next to the preset slugs.

## Capabilities

### New Capabilities

### Modified Capabilities

- `frontend-shell`: tenant branding and the settings screen.
- `tenant-settings`: a custom accent is stored and validated.

## Impact

Shell (`accent.ts`, Settings), gateway validation and migration `V3`. ADR 0028.
