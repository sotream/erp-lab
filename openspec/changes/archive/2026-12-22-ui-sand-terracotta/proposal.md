## Why

The owner picked design concept A6a (sand and terracotta) from the round 3 mockups and wants it in the real
application in place of the dark glass "Dusk" look from the previous round. A6a keeps the A2 structure (ink sidebar,
breadcrumb bar, dashboard home) with a warm sand palette, one terracotta accent and sans-serif type only.

## What Changes

- **Tokens.** `@erp/tokens` holds the A6a palette as CSS variables: sand neutrals, terracotta accent, warm near-black
  ink sidebar, semantic status tones, radii, elevation. Light is the default; a dark twin sits under
  `html[data-theme='dark']`. The old glass, field, gradient and glow tokens go.
- **Theme toggle.** A button in the shell bar switches themes. The choice is saved in `localStorage`; without one the
  system `prefers-color-scheme` decides.
- **Type.** Inter only (already vendored), bold tight tabular numerals, no serif. The Sora display face, its font
  file and licence are removed.
- **Shell.** Ink sidebar (brand, Overview and module links with counts, active pill, month-end note, user card with
  Sign out) and a breadcrumb bar (search, attention link, theme toggle).
- **Home.** Greeting, receivables card with a billed-versus-collected chart, overdue card, fleet utilisation ring,
  needs-attention list, upcoming installments and the module tiles, all from list endpoints the modules already serve.
- **Remotes.** Fleet, Customers, Contracts and Billing, their dialogs, forms, KPI strips, badges, empty and loading
  states use the new tokens. Behaviour, roles, test ids and accessible names are unchanged.
- **Tests, screenshots, docs.** Contrast matrix rewritten for both themes; specs, e2e and docs updated;
  `docs/screenshots` and the README hero regenerated (light, plus a dark home).

Out of scope: new backend endpoints, mockup sample data the app cannot supply (see design), responsive redesign
beyond the existing phone layout, a command palette.

## Capabilities

### New Capabilities

- `ui-theme`: the A6a palette, light and dark themes, the toggle, motion and focus rules.
- `ui-home`: the dashboard home, the sidebar and the bar of the shell.

### Modified Capabilities

- `frontend-shell`: calm background, glass surfaces and readable text on glass are removed.
- `accessibility`: the text contrast token matrix covers both themes and the new surfaces.
- `ui-typeface`: `--font-display` is Inter.
