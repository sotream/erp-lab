## Context

`@erp/icons` holds the shared stroke icons on a 24 grid (`Icon`), shared as an MF singleton. The shell header renders
`<header aria-label="erp-lab">` with a home `Link` reading "erp-lab". `frontend/shell/index.html` has no favicon. The
owner chose the mark drawn in `logo-reference.svg` (this folder).

## Decisions

### D1. The mark lives in `@erp/icons` as `Logo`

`Logo({ title?: string })` returns one `<svg viewBox="0 0 64 64" class="logo">` with a single filled path
(`fill="currentColor"`, `fill-rule="evenodd"`) copied from `logo-reference.svg`. Without `title` it is
`aria-hidden="true"` and `focusable="false"`; with `title` it is `role="img"` with that name, the same contract as
`Icon`. No other new export.

Alternative: a separate `@erp/brand` package. Rejected: one export does not justify a package and its MF wiring.

### D2. Header: mark plus text, one link

The home link becomes `<Link to="/"><Logo /> erp-lab</Link>`. The mark is decorative, so the link's accessible name
stays "erp-lab"; the header keeps its `aria-label`, its bar glass and its layout. A separate `.logo` rule in
`shell.css` sizes it (1.5rem, on the text baseline) and colours it `--color-dusk`; the `.icon` stroke rules never
apply to it. The link stays at least 24px high.

Contrast: a logo is exempt from WCAG 1.4.11, and the accessibility capability's 3:1 non-text floor is met with margin
because `--color-dusk` is already checked at 5:1 on panel glass and on the header and nav bar glass in
`packages/tokens/test/contrast.test.ts`. The test therefore asserts the mark's computed fill is the dusk token; no new
helper is needed.

### D3. Favicon

`frontend/shell/public/favicon.svg` is the same path with an inner `<style>`: the paper token value
(`oklch(17.5% 0.014 268)`) by default and the dusk value (`oklch(78% 0.11 330)`) under
`@media (prefers-color-scheme: dark)`. Browsers that support SVG favicons support `oklch()`, so there is no hex
fallback. `index.html` links it with `<link rel="icon" type="image/svg+xml" href="/favicon.svg">`. rspack already
copies `shell/public` (dev server on 3000 and `dist`), and nginx serves it in the container; a real file wins over the
SPA `try_files` fallback.

### D4. README copy and drift

`docs/images/logo.svg` is the favicon file's content (same path, same `prefers-color-scheme` style) so it stays
visible on GitHub's light and dark themes; it has no `currentColor`, which an `<img>` cannot inherit. Both files are
committed by hand. One unit test in `@erp/icons` renders `Logo`, reads its `d`, and fails naming the file when either
copy has a different path. The README shows the mark above the title at 64px; this is a key README image, which the
docs rules allow as hand-made SVG.

## Risks / Trade-offs

- The key teeth merge into one bar at 16px; the silhouette still reads as "e" with a blade. Accepted by the owner.
- `prefers-color-scheme` follows the OS or browser theme, not the tab strip's own colour, so a dark OS with a
  light-themed browser shows the light mark on light chrome. Accepted.
