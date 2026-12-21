# Design

## Context

The ground is drawn in `frontend/shell/src/shell.css`: `--ledger-*` variables, `--ledger-margin-x`, a
`:root:has(nav > ul:empty)` override, the `body` background (margin rule, `repeating-linear-gradient`, gradient)
and a second copy for `max-width: 40rem`. Glass values live in `@erp/tokens` (`--glass` alpha 0.58,
`--glass-blur` 22px, `--glass-hi`, `--radius-card` 18px, `--radius-inner` 10px); `shell.css` overrides
`--glass`/`--glass-blur`. Fleet and Customers use `--glass` for `.…-panel`, `.…-table-wrap` (only this one blurs),
and for controls (`.…-control`, `.…-button`). Hallmark stamps in all three stylesheets mention the ledger. The
owner approved a prototype (eight muted radial fields, 40px blur, glass alpha 0.46, blur 24px, saturate 1.4, top
edge, outline, sheen). No icons exist; `@erp/auth` is the package template (exports `./src/index.ts`, MF shared
singleton).

## Goals / Non-Goals

**Goals:** the approved look through shared tokens; readable text; a tiny accessible SVG icon set.

**Non-Goals:** light theme, background motion, icon fonts or sprites, an icon picker.

## Decisions

### D1. Ground

- Remove every ledger rule from `shell.css` (variables, margin, `:has` override, both background copies incl. the
  `40rem` one). `body` keeps `linear-gradient(to bottom, var(--color-paper-3), var(--color-paper) 70%)`.
- `body::before`: `position: fixed; inset: -8vmax; z-index: -1; pointer-events: none;` nine `radial-gradient`
  fields centred at x ∈ {16%, 50%, 84%} × y ∈ {16%, 50%, 84%} of the viewport (positions inside the layer are
  converted for the inset), radii 7-9vmax, colours cycling `--field-a/-b/-c`, `filter: blur(40px)`, no animation.
  `#root { position: relative; z-index: 0; }` keeps the layer behind content.
- `--field-a` periwinkle `oklch(58% 0.07 274 / 0.5)`, `--field-b` apricot `oklch(64% 0.055 62 / 0.34)`,
  `--field-c` lilac `oklch(54% 0.05 300 / 0.42)` live in `@erp/tokens` (only the shell uses them today).
- Hallmark stamps in shell, Fleet and Customers CSS replace "ledger" with "fields"; the shell's `waive 47c` line
  is removed (no ruled ground any more); `dismissed 29` stays.

### D2. Glass and controls

- `@erp/tokens`: `--glass: oklch(26% 0.02 268 / 0.48)`, `--glass-blur: 24px`, `--glass-hi: inset 0 1px 0
  oklch(100% 0 0 / 0.16), inset 0 0 0 1px oklch(100% 0 0 / 0.09)`, `--glass-sheen: linear-gradient(180deg,
  oklch(100% 0 0 / 0.07), transparent 40%)`, new `--control: oklch(24% 0.018 268 / 0.86)`, `--radius-card: 12px`,
  `--radius-inner: 6px`. `shell.css` drops its own glass overrides.
- Glass rule (header, nav, `main > p`, `.fleet-panel`, `.fleet-table-wrap`, `.customers-panel`,
  `.customers-table-wrap`): `background: var(--glass-sheen), var(--glass); backdrop-filter: blur(var(--glass-blur))
  saturate(1.4); box-shadow: var(--glass-hi), var(--shadow-card); border-radius: var(--radius-card)`.
- Controls (`.fleet-control`, `.fleet-button`, customers equivalents, non-primary) use `background: var(--control)`
  and `--radius-inner`.
- Contrast: a Vitest check in `@erp/tokens` (`test/contrast.test.ts`) parses the token values, composites the
  brightest field over `--color-paper-3`, then the glass and the sheen top (OKLab alpha blend, then relative
  luminance), and asserts `--color-ink` and `--color-muted` reach 4.6:1 (4.5:1 plus a margin for the approximate blend; `saturate(1.4)` changes chroma, not lightness). It parses `tokens.css` as text and runs in node, without jsdom. If it fails, `--color-muted` is lightened
  (not the glass made opaque).

### D3. Icons

- `frontend/packages/icons` (`@erp/icons`, `exports: ./src/index.ts`): `Icon({ name?: string, title?: string })`
  renders `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round"
  stroke-linejoin="round" class="icon">` from a `paths` map, decorative (`aria-hidden`, `focusable="false"`) or,
  with a title, `role="img"` + `aria-label`. Unknown or missing names return `null`. Paths are drawn for this
  project.
- MF: listed in `shared` (`singleton: true`) in the shell, Fleet and Customers rspack configs, only to avoid
  duplicate copies; each consumer adds `"@erp/icons": "workspace:*"`.
- Shell: `RemoteEntry.icon?: string`; `loadManifest` keeps a string `icon`, drops any other type, never invalidates
  the entry. `remotes.json`: Fleet `car`, Customers `users`.
- Search field: the input sits in a wrapper with the `search` icon positioned inside; the input keeps its label.
- `.icon { width: 1.1em; height: 1.1em; flex: none }`; buttons and links that carry icons get `display:
  inline-flex; align-items: center; gap: var(--space-2xs)`. Focus styles from `base.css` stay untouched.

### D4. Tests

- Shell Playwright with `page.setViewportSize({ width: 1440, height: 900 })` (and 375×800 for "No ruled lines"),
  `remotes.json`, `/api/me` and the Fleet and Customers APIs stubbed, remotes served on 3001 and 3002:
  - computed `backgroundImage` of `body` and `body::before` (no `repeating-`); the nine `at X% Y%` positions parsed
    from `::before` and mapped to viewport cells;
  - animations: none whose target is `body`, and `::before` `animationName` is `none`;
  - glass: `backdropFilter` contains `blur(24px)`, alpha parsed from `backgroundColor` (`oklch(... / a)`, missing
    alpha = 1), `borderRadius` 12px; controls alpha ≥ 0.8 and 6px.
- Tokens contrast test per D2. Icons Vitest per `ui-icons`; shell and remote unit tests for icons and names.
- Screenshot tests run twice to confirm determinism with the blurred layer.

## Risks / Trade-offs

- [Blur cost] One fixed blurred layer and a few glass panels; acceptable for desktop.
- [Approximate contrast model] The OKLab blend is an approximation of the browser's sRGB blend; the 4.5:1 margin and
  the lighter muted colour cover it.
