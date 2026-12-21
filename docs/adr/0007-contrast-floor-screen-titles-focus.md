# ADR 0007: Contrast floor, screen titles and focus

Status: Accepted, 2026-11-27

## Context

The ERP targets WCAG 2.2 AA and screen reader users. Three choices shape every screen and need one rule each:

- How much text contrast is enough, when most surfaces are translucent glass over blurred colour fields.
- How a screen names itself (document title, `h1`) and where focus goes after a navigation, when screens come from
  different Module Federation remotes.
- How focus looks on every surface.

WCAG 1.4.3 asks for 4.5:1 and exempts inactive controls. A real check also needs the background, and under glass the
background depends on what scrolls or sits behind it.

## Decision

### Contrast floor: 5:1 for all text

- Every text, including placeholders and disabled-looking text, reaches 5:1. This is stricter than WCAG 1.4.3 (4.5:1,
  inactive controls exempt). Disabled controls drop `opacity` and use `--color-ink-disabled` on `--control`, a dashed
  border and `cursor: not-allowed`. Non-text cues (focus, control borders) reach 3:1.
- Over glass, a ratio is computed twice, against the brightest and the darkest backdrop, and the lower one counts.
  Brightest: the lightest field over `--color-paper-3`, then `--glass`, then the top of the sheen. Darkest:
  `--color-paper-3` under glass, no field.
- Two checks hold the rule:
  - `frontend/packages/tokens/test/contrast.test.ts` asserts 5:1 (5.05 in the test, a small margin) for a matrix of
    text tokens on each surface: glass, control over glass, header and nav glass over what scrolls under it, the
    dialog surface over its backdrop, well, card, day surface, accent fills and the disabled fill. Focus rings
    reach 3:1. Status colours are not tokens, so only the rendered check sees them.
  - `expectTextContrast` in `@erp/a11y-testing` measures every visible text on every audited screen. The page only
    extracts colours, opacity, background layers and boxes. Node composites them with `./color` (gamma-encoded sRGB,
    as browsers do) and takes the minimum ratio over the shell backdrops, with gradient stops at their lightest and
    darkest. axe's own `color-contrast` stays on at 4.5 as a sanity net; its incomplete results fail unless our
    helper measured the element.
- The glass maths ignores the blur and `saturate(1.4)` of `backdrop-filter`. A calibration test
  (`packages/a11y-testing/e2e/calibration.spec.ts`) renders glass from the real `tokens.css`, `base.css` and the
  glass rule of `shell.css` over each field, screenshots it and asserts that no pixel is brighter than the computed
  brightest background. The helper is therefore never looser than the pixels. If the calibration fails, the claim
  goes and the gap is documented.

### Screen titles as a Module Federation singleton

- `@erp/ui` exports `useScreenTitle(title)` and is a shared singleton in the shell and the three remotes. One module
  instance means one navigation state.
- Title format: `{heading} · erp-lab` for shell screens, `{heading} · {Module} · erp-lab` for module screens. Loading
  prefixes `Loading: `, a failed load prefixes `Error: `. A 404 is its own state with its own `h1` ("Vehicle not
  found") and no prefix. No two screens share a title.
- Each screen renders one `<h1>` through the `titleRef` callback ref, outside its state branches, so the element
  survives loading and keeps focus.
- After a navigation to a different pathname, focus moves to the new `h1`. The hook compares `location.key` and
  `pathname` against a module-level record: the first load, a query-only change, a re-render and StrictMode's
  repeated effects do not move focus. A pending focus applies when an `h1` registers, and again for a later `h1` of
  the same navigation (shell fallback, then the remote's) while focus is on `body`, on the link that was clicked or
  on the previous screen `h1`. That never steals focus from something the user chose.
- `focusTitle()` serves actions that change the screen without navigating (Fleet "Mark as sold", Contracts cancel).
- The hook does not announce a heading that changes after load ("Vehicle" to "Golf"). The screen writes the new name
  into its status region.

### Focus indicator

- Two rings, so one pair of colours reads on every surface: a 2px `--color-focus` outline (light) with a 4px
  `--color-focus-outer` ring (dark) around it. Inner reaches 3:1 on glass at both extremes, paper and control; outer
  reaches 3:1 on the accent fills; inner against outer reaches 3:1.
- The sticky header and nav must not hide focus (2.4.11). `scroll-padding-top` equals the header height plus the
  gaps, and `expectFocusNotObscured` tabs through each screen to prove it.

### Bar glass and panel glass

- The shell has two glass surfaces. Panel glass (`--glass`, alpha 0.48) covers `main` content and sits over the fixed
  colour fields only. Bar glass (`--glass-bar`, alpha 0.88) covers the sticky header and nav, which also sit over
  scrolling content (the accent-hi fill, controls, paper), so it is nearly opaque.
- Both are scoped to the shell's own `#root > header` and `#root > nav`. The remote pagers (`nav aria-label="Pages"`)
  are neither glass nor sticky. Remotes never render `header` or `main`.
- The token matrix tests each surface against its own set of backdrops.

Alternatives rejected: 4.5:1 with the WCAG exemption for disabled text (the owner wants 5:1 for all text); an `h1`
per remote that manages its own focus (several copies would race); one glass for bar and panels (it would need the
panel glass to be as dark as the bar, or the bar to fail over scrolling content).

## Consequences

- Muted text is lighter and glass or control fills darker than before, which flattens the hierarchy a little.
- Adding a surface or text token means adding it to the contrast matrix. A new screen needs an `h1` with
  `useScreenTitle` and an entry in its module's audit.
- A remote that bundles its own `@erp/ui` copy would focus on first load. The singleton entry in the four
  `rspack.config.ts` files and the Fleet shell-to-remote focus test guard this.
- Over glass the check uses token extremes, not blurred pixels. Calibration shows it is not looser today; a change
  to the glass rule or to `backdrop-filter` needs a calibration run.
- Contrast of text over images, or over a `<dialog>` `::backdrop`, is not measured by the rendered helper (the token
  matrix covers the dialog). A `url()` background under text makes the helper throw.
