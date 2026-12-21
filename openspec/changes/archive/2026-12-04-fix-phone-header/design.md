## Context

See proposal.md for the why. The header is `<header aria-label="erp-lab">` with the home link and a `div.user-menu`
(a `span` with the name, the "Sign out" `button`). `shell.css` gives the header `display: flex`, `min-height:
var(--header-height)` (60px), `padding: 0 var(--space-lg)` and `position: sticky`; `.user-menu span` truncates with an
ellipsis. The phone layout lives in `@media (max-width: 40rem)` (640 px included), which already makes the nav static
and horizontal. Width budget at 320 px: 320 − 2×16 (`#root` padding) − 2×24 (header padding) = 240 px, against
about 236 px for the brand link, a 16 px gap and the "Sign out" button. Fixture names: "Accountant" (phone
screenshot) and "Sales Representative" (longest).

## Goals / Non-Goals

**Goals:** CSS-only fix inside the existing media block, tokens only; desktop pixels unchanged.

**Non-Goals:** a user menu disclosure, icon-only buttons, new tokens, changes to remotes.

## Decisions

**D1. The name gets its own row at ≤ 640 px.** Row 1: brand link left, "Sign out" right. Row 2: the name, full width,
`white-space: normal` and `overflow-wrap: anywhere`, no ellipsis. Alternatives: an icon-only "Sign out" (loses the
visible label, and the label-in-name rule wants visible text); keeping the ellipsis with a `title` (not readable on
touch or by keyboard); a disclosure menu (DOM, focus management and new tests for one name). Suggested CSS: on the
header `flex-wrap: wrap`, `column-gap: var(--space-md)`, `row-gap: var(--space-2xs)`,
`padding: var(--space-xs) var(--space-md)`; `.user-menu { display: contents }` (a `div` with no role, so no
semantics are lost and its `color` still inherits); the span `order: 1; flex-basis: 100%`; the button
`margin-left: auto`. A `grid-template-areas` on the header is an equal alternative; the implementer picks one.
The `.user-menu` rules sit after the media block in `shell.css`, so the phone overrides either go in a second
`@media (max-width: 40rem)` block placed after them or use higher specificity (for example `#root > header
.user-menu`); otherwise the later base rules win. Above 640 px the name keeps its ellipsis.
The header padding drops to `--space-md` so row 1 fits at 320 px with margin (256 px available).

**D2. "Sign out" never wraps.** `white-space: nowrap` on `.user-menu button` at every width. It does not wrap on
desktop today, so desktop pixels stay the same.

**D3. The header is static at ≤ 640 px.** A two-row sticky header would cover about an eighth of an 844 px viewport,
and `scroll-padding-top` is computed from the 60 px `--header-height`, so focus could land under it. The nav is
already static there. Inside the media block `html { scroll-padding-top: var(--space-md) }` replaces the
header-sized padding, since nothing sticky sits above the content. The skip link was checked: it is
`position: absolute` from `#root` with its own z-index, so it still shows over the static header. Alternative: keep it sticky and set `--header-height` to the measured two-row height (fragile:
the height depends on the name's length). The "Focus not obscured" check at 640×800 keeps passing because nothing is
sticky at that width.

**D4. Contrast and focus.** The name keeps `--color-ink-2` on the header bar glass and the button keeps its control
fill, both already in the ADR 0007 matrix. Focus keeps the global `:focus-visible` ring. No token changes.

**D5. Tests.** Layout is not measurable in jsdom, so the new tests are Playwright in `frontend/shell/e2e/header-layout.spec.ts`, stubbed
like `audit.spec.ts` (`/api/me`, `remotes.json`, the Fleet API for the scroll scenario). Suggested measures: one
line = the label's text `Range.getClientRects()` has one line (or the button is 40 px high); no ellipsis = the name
element's `scrollWidth <= clientWidth` and every text rect inside the header box; own row = the name's top is below
the button's bottom; wrapped long name = more than one line rect; static = after `scrollBy(0, 150)` on the 20-row vehicle list the header's `y` is lower than
before at 390, and stays 16 px (its sticky `top`) at 1280. The existing Vitest "Header shows the user" stays as it is. The audit entry adds 390×844 and 320×800 runs
of the existing helpers (`expectTextContrast`, `expectNonTextContrast`, `expectNoA11yViolations`,
`expectTargetSize`, `expectNoPageScroll`, `expectNoClippedText`) plus a Tab to "Sign out" with a visible outline.

**D6. Screenshots.** Only `payment-sheet-phone.png` is 390 px wide, so it is the only image expected to change. The
`ui-screenshots` spec stays as it is: the phone image is still outside the 1440 px header band check. After
`pnpm -C frontend screenshots`, `git status --short docs/screenshots` must list that file only; the two-run
repeatability tests guard determinism.

## Risks / Trade-offs

- [Scroll padding sized for a sticky header leaves a gap on phones] → reset to `--space-md` in the media block
  (D3).
- [The header no longer stays on screen on phones] → the nav already behaves so; the brand and "Sign out" are one
  scroll away. Reversible by D3's alternative.
- [`display: contents` on `.user-menu`] → safe for a role-less `div`; the audit's axe and role checks would flag a
  lost name.
- [A desktop image changes by accident] → D6's `git status` check; any 1440 image in the diff blocks the commit.
