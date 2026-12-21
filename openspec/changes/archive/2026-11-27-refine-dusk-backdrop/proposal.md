# Proposal

## Why

The owner finds the ruled "ledger" background busy and the glass hard to see: the panels are nearly opaque over a
nearly flat ground, so nothing shows through. Corners are also rounder than an ERP needs. The UI has no icons at
all, so navigation and actions are text only.

## What Changes

- The shell background becomes nine soft, muted colour fields, one in each third of the viewport's width and height, (periwinkle,
  warm apricot, muted lilac), blurred and static. No lines.
- Glass surfaces (header, navigation, content panels in every remote) become visibly translucent: less opaque
  fill, a 24px backdrop blur, a light top edge, a thin outline and a faint sheen, so the background shows through
  frosted.
- Corner radii shrink: cards 12px, inner elements 6px, via the shared tokens, so Fleet and Customers follow.
- New shared package `@erp/icons`: a small set of inline SVG icons (stroke, `currentColor`, decorative by default).
  The shell shows a module icon next to each navigation link (an optional `icon` in `remotes.json`) and next to
  "Sign out"; Fleet and Customers show icons on their primary actions.
- Screenshots are regenerated; the Hallmark stamps and the docs describe the new ground.
- Not in scope: light theme, animated backgrounds, an icon font, icons in tables.

## Capabilities

### New Capabilities

- `ui-icons`: the shared icon set and how screens use it.

### Modified Capabilities

- `frontend-shell`: calm background, glass surfaces, radii, module icons in the manifest and navigation.

## Impact

- New: `frontend/packages/icons`.
- Changed: `frontend/packages/tokens`, `frontend/shell` (CSS, nav, header, manifest type, `remotes.json`), Fleet and
  Customers primary actions and CSS, screenshots, `docs/architecture.md` (frontend packages), Hallmark stamps.
- No backend change, no new third-party dependency.
