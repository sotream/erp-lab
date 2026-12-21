## Why

At 390 px (`docs/screenshots/payment-sheet-phone.png`) the shell header is cramped: the signed-in user's name is cut
to "Account…" and the "Sign out" label wraps onto two lines next to the logo. The existing 320 px audit does not
catch it, because an ellipsis and a wrapped label cause no horizontal scroll. Separately, the Sagas line of
`CLAUDE.md` is out of date: a damaged return now ends in service, and the vehicle swap saga is missing (owner
approved the fix in chat on 2026-12-03).

## What Changes

- **Phone header.** At widths up to 640 px the header keeps the brand link and "Sign out" on its first row and puts
  the user's name on a row of its own, shown in full (a long name wraps, never an ellipsis). The "Sign out" label
  never wraps. The header scrolls with the page at these widths, as the "Modules" navigation already does, so a
  taller header cannot cover focus. Above 640 px nothing changes (a too-long name keeps its ellipsis).
- **Audit.** The shell's audited set gains the signed-in header at 390 px and at 320 px (contrast, axe, target size,
  no page scroll, no clipped text, focus visible on "Sign out").
- **Screenshots.** Regenerate the images that change (`payment-sheet-phone.png`); the 1440x900 images stay
  byte-identical.
- **Docs.** `docs/accessibility.md` (focus and the header on phones). `CLAUDE.md` Sagas line: the return ends with
  the vehicle in stock or in service when damaged, and the vehicle swap saga is listed.

Out of scope: a menu or disclosure for the user area, any change to the desktop header, the remotes' own layouts.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `frontend-shell`: a new requirement for the header at narrow widths (390 and 320 px) with an unchanged desktop
  row.
- `accessibility`: the shell's audited set includes the signed-in header at 390 and 320 px; "Focus not obscured"
  applies to a sticky header where there is one (static at 640 px and below).

## Impact

`frontend/shell/src/shell.css` (the existing `max-width: 40rem` block; no DOM change expected),
`frontend/shell/e2e/` (new header tests and audit entries), `docs/screenshots/payment-sheet-phone.png`,
`docs/accessibility.md`, `CLAUDE.md`. No backend, API, remote or token change.
