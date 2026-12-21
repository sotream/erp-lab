# Design

## Context

Shell, Fleet, Customers and Contracts already use labels, roles and live regions in many places; `base.css` has a
2px focus ring and a `.visually-hidden` utility; `contrast.test.ts` checks ink and muted on glass at 4.6 (OKLab
blend, brightest field only). Missing: skip link, focus management after navigation (Contracts Detail has its own h1
focus after cancel), document titles, captions on Fleet and Customers tables, a real label on the Customers search,
h1 on shell screens and on remote loading/error branches, an automated audit. Disabled controls use
`opacity: 0.55`. `scroll-padding-top` is a fixed 96px, not the header height.

## Goals / Non-Goals

**Goals:** WCAG 2.2 AA on every screen and state reached through the shell (the screens and states requirements in
the `accessibility` spec), plus a 5:1 floor for all text, stricter than 1.4.3, with no exemption for disabled-looking
text (ADR-0007).

**Non-Goals:** AAA beyond contrast, light theme, i18n, text-size settings beyond browser zoom. Remotes opened
standalone (3001-3003 without the shell) are not audited.

WCAG 2.2 AA items not worked on: 3.2.6 Consistent Help N/A (no help mechanism); 3.3.8 Accessible Authentication out
of scope (Keycloak's page); 1.4.13 Content on Hover or Focus N/A (no tooltips or hover content); 2.5.7 Dragging
Movements N/A (no dragging). 3.3.7 Redundant Entry: Apply asks each value once, Prepare shows term and down payment
from the application instead of asking again; a scenario guards it.

Test margins (for example 5.05 in the token test for a 5:1 rule) are test details; the specs state the rule.

## Decisions

### D1. Colour math and tokens

- One colour module in `@erp/a11y-testing`, exported as the `./color` subpath so the tokens Vitest does not load
  Playwright: parse `oklch()` and `rgb()`, convert to sRGB, alpha-composite in gamma-encoded sRGB (what browsers do;
  replaces the OKLab blend), WCAG relative luminance and ratio.
- Every ratio over glass is computed twice, against the brightest and the darkest field (field over paper-3, then
  glass, then sheen; darkest: paper-3 under glass, no field), and the lower ratio counts.
- `contrast.test.ts` asserts 5:1 for this matrix:

| Surface (both extremes) | Text tokens |
| --- | --- |
| glass over each field, with sheen | ink, ink-2, muted, accent, accent-hi, accent-2, dusk |
| `--control` over that glass | same as glass |
| header/nav glass over what can scroll under it (accent-hi fill, control, field, paper) | ink, ink-2, accent-hi, accent-2 |
| dialog surface over its `::backdrop` over each field | ink, ink-2, muted |
| well, card / day surface (fog) | well-ink, well-muted on well; day-ink, day-muted on fog |
| accent and accent-hi fills | accent-ink |
| disabled control fill | `--color-ink-disabled` |

- Status colours are not tokens of their own (statuses use accent, accent-2, ink-2); their rendered contrast is
  checked only by `expectTextContrast` on the screens.
- Focus: `--color-focus` ≥3:1 against glass (both extremes), paper, control and accent fill. If one pair fails, the
  ring becomes a double ring (2px focus outline plus a 2px paper-coloured `box-shadow` inside it).
- Disabled: drop `opacity`; disabled uses `--color-ink-disabled` on `--control` (≥5:1), a dashed border and
  `cursor: not-allowed`.
- Expected token changes: muted text lighter, glass or control darker. Screenshots are regenerated once at the end.

### D2. Rendered checks (`@erp/a11y-testing`)

New workspace package `frontend/packages/a11y-testing` (dev dependency of shell, the three remotes and tokens;
exports `.` and `./color`):

- `expectTextContrast(page, 5)`: split between page and Node.
  - The page script only extracts, per visible text element (text nodes' parents, plus `input`/`select`/`textarea`
    values and placeholders; skips `aria-hidden` and zero-size): the resolved text colour
    (`-webkit-text-fill-color` when set, else `color`), the opacity chain of it and its ancestors, the background
    layers up to the first opaque one (`background-color` and `background-image` gradients such as the sheen, with
    their stops), whether an ancestor uses `backdrop-filter`, and the box. Any CSS colour (`oklch`, `color-mix`,
    named) is resolved to sRGB in the page by painting it on a 1×1 canvas (`fillStyle` + `getImageData`).
  - Node does all compositing and luminance with `color.ts`: text alpha × opacity chain over the stacked layers;
    gradients count with their lightest and darkest stops; over glass or the shell background it composites the
    brightest and darkest field from the tokens and takes the minimum ratio.
  - Before reading, the page gets injected CSS that sets `animation: none !important; transition: none !important`.
  - Returns the measured elements so the axe wrapper can clear incompletes.
- Calibration test: a `setContent` page built from `frontend/packages/tokens/tokens.css`,
  `frontend/packages/tokens/base.css` and the glass rule from `frontend/shell/src/shell.css` (the `header, nav,
  main > p` block, read as text) renders a glass panel over each field colour; it screenshots each and asserts the
  brightest sampled pixel's luminance is ≤ the helper's computed brightest background. If it fails, the risk note
  "never looser than reality" is dropped and the gap documented.
- `expectNoA11yViolations(page)`: `@axe-core/playwright` (exact pin, plus `axe-core` pinned exactly to the version
  it bundles) with tags `wcag2a, wcag2aa, wcag21a, wcag21aa, wcag22aa` and the rule `label-content-name-mismatch`
  enabled (it is not in those tags). axe's `color-contrast` stays on at its 4.5 default as a sanity net (axe has no
  option for 5:1); its `incomplete` results fail unless `expectTextContrast` measured the element. The `wcag22aa`
  tag covers only target size, so 2.4.11 relies on `expectFocusNotObscured`.
- `expectNonTextContrast(page, 3)`: borders of inputs, selects, radios, checkboxes vs the composited surface, same
  page/Node split.
- `expectTargetSize(page, 24)`: every button, input, select, radio, checkbox and link; a link is exempt only when its
  block parent has other non-whitespace text (a link alone in a table cell is checked).
- `expectNoClippedText(page)` (after injecting the 1.4.12 spacing style), `expectFocusNotObscured(page)` (Tab loop,
  compare the focused rect with header and sticky nav rects), `expectNoPageScroll(page)` (`scrollWidth <=
  innerWidth`), `expectInteractiveRoles(page)` (every `a` has `href`; no `onclick` attribute or `role="button"` on a
  non-button). Click handlers on non-interactive JSX elements are already caught by the `jsx-a11y` recommended rules
  in `eslint.config.mjs` (`no-static-element-interactions`, `click-events-have-key-events`, `anchor-is-valid`);
  React's delegated listeners are not visible to a runtime scan.
- `holdRoute(page, glob)`: returns `release()`; the route waits until released, giving a stable loading state.
- Stubs reuse `frontend/screenshots/fixtures/*.json` and `frontend/fixtures/quote-worked-example.json`.
- `@erp/a11y-testing` has its own `playwright.config.ts` (no `webServer`, pages via `setContent`) and a `test:e2e`
  script for its self-tests and the calibration test.
- Titles: no two screens share a title; loading and failed loads use the `Loading: ` / `Error: ` prefixes; a 404 is
  its own state with its own heading ("Vehicle not found", "Customer not found", "Application not found", "Contract
  not found") and no prefix.
- App Playwright configs get two extra projects, both Chromium: `motion` (`reducedMotion: 'no-preference'`, grep
  `@audit`) and `forced` (`forcedColors: 'active'`, `reducedMotion: 'reduce'`, grep `@forced`). The default project
  keeps `reduce`.

### D3. Shell

- Skip link: `<a href="#main" class="skip-link">Skip to content</a>` first in `#root`, `position: absolute` so it
  is not a grid item and does not shift the layout; `onClick` prevents default and calls `main.focus()` +
  `scrollIntoView`, so the router sees no hash change. `main` gets `id="main"`, `tabIndex={-1}`, no outline on
  programmatic focus. Skip link CSS in `base.css` (visible on `:focus-visible`, ≥24px high, ink on paper).
- `header aria-label="erp-lab"`, `nav aria-label="Modules"`; `NavLink` gives `aria-current="page"` (prefix match is
  React Router's default without `end`); the home `Link` is not a `NavLink`. The shell's global `header` and `nav`
  rules are scoped to `#root > header` and `#root > nav`, so the remote pagers (`nav aria-label="Pages"`) are neither
  glass nor sticky. Remotes never render `<header>` or `<main>`; their only `nav` is the named pager.
- Shell screens render `<h1>` + text: "Select a module", "No modules installed", "Page not found", "Sign-in failed"
  (alert), loading ("erp-lab" h1 + status "Loading…"), remote Suspense fallback (module label h1 + status
  "Loading {label}…"). `Boundary` is a class, so its `render()` returns a small function component
  `<Unavailable label>` that calls `useScreenTitle` ("Module unavailable" h1 + alert "{label} could not be
  loaded").
- `scroll-padding-top: calc(var(--space-md) + var(--header-height) + var(--space-md))` on `html`; at ≤40rem the nav
  is static so the same value holds. The header must not wrap at 320px (user name truncates).
- Controls get `border: 1px solid transparent` so forced colours draws a boundary.

### D4. `@erp/ui` and `useScreenTitle`

- New package `frontend/packages/ui` (`@erp/ui`): hooks only, peer deps `react`, `react-router`. CSS stays in
  `base.css`. Added as MF shared singleton in the shell, fleet, customers and contracts `rspack.config.ts` and as a
  `workspace:*` dependency of each (frontend rules: new shared dependency noted here).
- `const { titleRef, focusTitle } = useScreenTitle(title)`: sets `document.title`; `titleRef` is a
  callback ref for the screen's `<h1>` (sets `tabIndex=-1`).
- Navigation detection: a module-level `last: { key, pathname } | null`, one instance because of the singleton. In
  an effect on `location.key`: same key as `last` does nothing (a second hook instance, or StrictMode's repeated
  effect); `last === null` means first load (record, no focus); a different `pathname` means a navigation (mark
  focus pending); same pathname with a new key (query change) records only.
- Pending focus is applied when an `<h1>` registers through `titleRef`, and again by any later h1 for the same key
  (shell fallback h1, then the remote's) as long as focus is on `body` or on a previous screen h1.
- Each screen renders one `<h1 ref={titleRef}>` outside its state branches so the element survives loading → full
  and keeps focus. When its text changes after load ("Vehicle" → "Golf"), the screen itself sets the new name as
  its status region text (the hook does not announce; a changed h1 name is not announced by screen readers).
- `focusTitle()` is used after Fleet "Mark as sold" confirm and Contracts cancel; the Contracts Detail `title` ref
  and its `done` effect are removed.

### D5. Remotes

- Tables: `<caption className="visually-hidden" id=…>` replaces `aria-label` (Customers List, Applications, Detail;
  Fleet list gets "Vehicles"); `scope="col"`. The wrapper gets `role="region" aria-labelledby={caption id}
  tabIndex={0}` only while it overflows: a small `useOverflow(ref)` in `@erp/ui` with a `ResizeObserver` comparing
  `scrollWidth > clientWidth`.
- Customers search: `<label class="visually-hidden" for>Search customers</label>`, no placeholder.
- Status cells keep their text label; colour only reinforces it.
- Field errors on every form (Fleet register, Customers register and Apply, Contracts Calculator and Prepare):
  `aria-invalid` and `aria-describedby` only while an error exists, pointing to the error text; focus to the first
  invalid field (already done in each; tests guard it).
- Status messages: one visually hidden `role="status"` per screen (Contracts pattern) for loading, success
  ("Mileage recorded", "Status changed to …", "Vehicle sold"), heading changes and counts ("{n} vehicles",
  "{n} customers"). Counts are set only after the request settles and 500 ms without new input (debounce in the
  screen). Errors go into the one `role="alert"`. No message is in two regions: Contracts Prepare's `aria-live`
  paragraph and the quote `<output>` are checked so the quote is announced once.
- Contrast fixes in the remote stylesheets (links, status, error colours) where the rendered check fails.
- Dialog: Fleet `SellDialog` only (`<dialog>` + `showModal()`, `aria-labelledby`); `onClose` returns focus to the
  opener via the browser; after Confirm `focusTitle()`.
- Radio/checkbox ≥24px via `width/height: 1.5rem; accent-color`; row links in tables get `display: inline-block;
  min-height: 24px; line-height: 24px`.

### D6. Tests

- Each app's e2e gets `audit.spec.ts` (tag `@audit`) that walks its screens and states through the shell on 3000 and
  runs axe, `expectTextContrast`, `expectNonTextContrast`, `expectInteractiveRoles`, heading/landmark/title checks;
  layout checks (target size, 320 and 640 reflow, text spacing, focus not obscured) run on the full state of each
  screen; `@forced` tests on Fleet detail and Customers register. Behaviour scenarios (skip link, dialog, keyboard,
  status messages, focus) are separate specs.
- The shell's own e2e covers the shell screens only; for module loading and unavailable it runs against the
  unmodified Fleet remote (held open, or `mf-manifest.json` answered with 500). Focus from the shell into Fleet's
  h1 is a Fleet test.
- CI: the audit adds roughly 70 screen-states × 2 motion projects. Measured at the end of the change and noted in the
  PR; if the full run exceeds the job's budget, the `motion` project runs only full states.

## Risks / Trade-offs

- [Composite approximation] Over glass the helper uses the token extremes, not the blurred pixels; the calibration
  test checks that this is never looser than the real pixels.
- [Singleton state] `useScreenTitle` relies on one module instance; a remote that bundles its own copy would focus on
  first load. The singleton entry in all four configs and the Fleet shell-to-remote focus test guard this.
- [Token changes] Lighter muted text flattens the hierarchy a little; screenshots show the result for review.
