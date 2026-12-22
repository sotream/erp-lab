# ADR 0028: A tenant may pick its own accent colour

Status: Accepted, 2026-12-22. Supersedes the "accent is a palette slug" decision of [ADR 0027](0027-tenant-registry.md).

## Context

Five preset accents do not cover a tenant's brand colour. ADR 0027 rejected a free colour because the strict CSP forbids
injected styles and any colour must stay readable.

## Decision

- `tenant.accent` holds a preset slug or `#rrggbb`. The API lower-cases a hex and rejects anything else with 400; a
  database `CHECK` (`V3__tenant_custom_accent.sql`) says the same.
- The shell derives the accent tokens per theme (`shell/src/accent.ts`): the hex is mixed towards black (light theme) or
  white (dark theme) only as far as it needs to read at 5.1:1 on the hardest surface. Every derived token follows from
  those two shades, so any hex passes. `shell/test/accent.test.ts` runs the preset contrast matrix over the colour cube.
- The settings screen shows both adjusted shades before the admin saves.
- The tokens are set with `style.setProperty` on a rule of a constructed stylesheet (`light-dark()` for the two themes).
  The CSP does not restrict CSSOM, and no element gets a `style` attribute.
- The server checks the format only. Contrast is not a property of the stored value: the client adjusts every hex.

Alternatives rejected: storing the derived shades (stale as soon as a surface token changes); rejecting low-contrast
colours (the admin would have to guess a passing one); `setProperty` on `<html>` itself (writes a `style` attribute).

## Consequences

- Surface tokens changed in `tokens.css` must be copied to the two constants in `accent.ts`; the test fails otherwise.
- A client other than the shell must do its own contrast adjustment.
