## Why

The UI uses Wix Madefor Text and Display from `@fontsource` packages, so the font files live in `node_modules`, not in
the repository. The family also fails what an ERP screen needs: its digits are proportional (amounts do not line up),
it has no U+02BC apostrophe, and `l` and `I` are the same bar, which makes VINs and contract numbers ambiguous. The
owner picked Inter 4.1 from a verified shortlist (phase 1 of this task).

## What Changes

- Vendor Inter 4.1 (`InterVariable.woff2`, upright, wght 100-900, opsz 14-32) and its `LICENSE.txt` (SIL OFL 1.1) into
  `frontend/packages/tokens/fonts/`, taken from the official release `rsms/inter` v4.1, with version, URL and SHA-256
  recorded next to the files.
- Replace the `@fontsource` imports in `fonts.css` with one local `@font-face` (variable weight range,
  `font-display: swap`).
- `--font-display` and `--font-body` both name Inter, with the system fallbacks kept. The body turns on `ss02` so
  0/O, 1/l/I are distinct everywhere (it also slashes every zero and gives I serifs in headings); tables keep
  `tabular-nums`.
- Remove both `@fontsource` dependencies and update the lockfile.
- Regenerate the screenshots.

Out of scope: italic (no italic in the UI today), a custom subset (the release ships no subsets), changes to the type
scale or colours.

## Capabilities

### New Capabilities

- `ui-typeface`: the vendored UI typeface, its features and how it loads.

## Impact

- `frontend/packages/tokens` (`fonts/`, `fonts.css`, `tokens.css`, `base.css`, `package.json`), `frontend/pnpm-lock.yaml`.
- `frontend/screenshots/capture.mjs` (waits for fonts), `docs/screenshots/*`, `docs/architecture.md` (new typeface
  paragraph; no doc names the typeface today).
- No change to the shell or remotes code: they already import `@erp/tokens/fonts.css`; inside the shell the remotes
  use the shell's fonts.
