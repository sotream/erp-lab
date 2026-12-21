# Proposal

## Why

The Fleet screens jump: a click on a vehicle swaps the table for the detail page with no link between them, and a
status move changes one word without any sign that it happened. A short, quiet motion makes both easier to follow
and gives the Dusk glass theme the feel the owner asked for, without slowing anyone down.

## What Changes

- Opening a vehicle from the list morphs its row into the detail card; going back morphs the card into the row.
  Browsers without the View Transitions API, and users who ask for reduced motion, get the instant swap they have
  today. To make the morph real, the detail shows the row's data at once and refreshes it, and the list keeps its
  last page while it reloads.
- The standalone Fleet app moves to React Router's data router (needed for view transitions); its routes behave as
  before.
- After a successful status move the status on the detail page animates in once, so the change is visible. It does
  not animate on first load, and not with reduced motion.
- Our own keyframes only change `transform` and `opacity`; motion uses the theme's motion tokens and keeps
  `sloplint --scope app` at 0 FAIL.
- Not in scope: motion in the shell (navigation between modules, sign-in), the register form, page-load reveals,
  any animation library.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `fleet-ui`: motion between the list and the detail, and on a status change, with a reduced-motion fallback.

## Impact

- Changed: Fleet remote (`List.tsx`, `Detail.tsx`, `bootstrap.tsx`, `fleet.css`, `playwright.config.ts`), its unit
  and e2e tests, shell `playwright.config.ts`, `docs/modules/fleet.md`.
- No backend, shell source, API or dependency changes. Screenshots are captured with reduced motion already, so they do
  not change.
