## Why

The shell shows "erp-lab" as plain text and the browser tab has no icon, so the app has no mark of its own. The owner
picked a mark: a lowercase "e" whose bar runs out into a key blade (the "e" of erp-lab, and the car key handed over in
a lease), with the tail of the "e" cut at 45°.

## What Changes

- Add a `Logo` mark to `@erp/icons`: one solid path on a 64 grid, `currentColor`, decorative by default.
- Show the mark before "erp-lab" in the shell header's home link, drawn in `--color-dusk`. The link's name stays
  "erp-lab".
- Serve the mark as the shell's SVG favicon, legible on light and dark browser chrome.
- Put the mark at the top of the README (`docs/images/logo.svg`, legible on GitHub's light and dark themes) and
  regenerate the screenshots.

Out of scope: a wordmark typeface, an animated mark, favicons for the remotes' standalone dev pages, PNG/ICO
fallbacks and app manifests.

## Capabilities

### Modified Capabilities

- `frontend-shell`: brand mark in the header and the favicon.

## Impact

- `frontend/packages/icons` (new export), `frontend/shell` (header, `index.html`, `public/favicon.svg`, CSS),
  `README.md`, `docs/images/logo.svg`, `docs/architecture.md`, `docs/screenshots/*`.
- No API, service or token changes.
