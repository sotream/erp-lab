## Context

`frontend/packages/tokens/fonts.css` imports `@fontsource/wix-madefor-display/500.css` and
`@fontsource/wix-madefor-text/{400,500}.css`. `tokens.css` defines `--font-display` and `--font-body`. The shell and
each remote's standalone `bootstrap.tsx` import `@erp/tokens/fonts.css`; inside the shell a remote renders with the
shell's fonts (remotes only load their own CSS). The UI uses weights 400 and 500, no italic, and `tabular-nums` in
tables. Phase 1 verified Inter 4.1 from its files: OFL 1.1, wght 100-900 and opsz 14-32 in one WOFF2 (344 KB), every
required codepoint (ä ö ü ß ẞ, і ї є ґ І Ї Є Ґ, U+2019, U+02BC, €, №), `tnum`, and `ss02` (slashed zero, serifed I,
tailed l).

## Decisions

### D1. Files and provenance

`frontend/packages/tokens/fonts/` holds `InterVariable.woff2` and `LICENSE.txt`, both extracted unchanged from the
asset `Inter-4.1.zip` of https://github.com/rsms/inter/releases/tag/v4.1 (zip paths `web/InterVariable.woff2` and
`LICENSE.txt`), plus `SOURCE.md` in this format: `key: value` lines, then one `sha256 <hex> <file name>` line per file
(space-separated):

```
version: 4.1
url: https://github.com/rsms/inter/releases/tag/v4.1
asset: Inter-4.1.zip
sha256 <hex> Inter-4.1.zip
sha256 <hex> InterVariable.woff2
sha256 <hex> LICENSE.txt
```

The zip is not committed; the implementer records its hash from the download and checks it against the digest GitHub
shows for the asset. GitHub shows no digest for this v4.1 asset, so two independent downloads were compared and
matched. A Vitest test (Node `crypto`) checks the two committed files against their `sha256` lines and
that `LICENSE.txt` contains "SIL OPEN FONT LICENSE Version 1.1".

### D2. One `@font-face`, emitted per app

```css
@font-face {
  font-family: 'Inter';
  src: url('./fonts/InterVariable.woff2') format('woff2');
  font-weight: 100 900;
  font-style: normal;
  font-display: swap;
}
```

No `unicode-range`: the release ships one file. Every app's `bootstrap.tsx` imports `@erp/tokens/fonts.css`, so
rspack emits the file into each app's output and the URL is that app's own origin (`shell/dist` already contains the
emitted Madefor files today). Inside the shell, remotes load only their own CSS, so every font request goes to the
shell's origin and Inter is fetched once. A remote opened on its own port fetches its own copy. No rspack change.

### D3. Tokens and features

`--font-display` and `--font-body` become `'Inter', ui-sans-serif, system-ui, sans-serif`. The `opsz` axis follows
the browser default (`font-optical-sizing: auto`, no CSS), so headings get the display cut without a second family;
the display weight (700) comes from the variable axis, and `font-synthesis: none` stays on headings.

`base.css` sets `font-feature-settings: 'ss02'` on `body`; form controls inherit it through the existing
`font: inherit` rule. Decision: global, not only on identifier cells. In this font `ss02` changes only `0` (slashed),
`I` and its accented forms, `l` and its accented forms, `ß`, and Cyrillic `І`/`Ї` (checked in the file's GSUB).
Identifiers also appear in prose (messages, headings, dialog text), so a scoped class would miss them. The visible
cost: every zero is slashed and every capital I has serifs, also in headings; reviewed on the regenerated screenshots.
Tables keep `font-variant-numeric: tabular-nums`; Inter's `tnum` makes it effective and combines with `ss02`.

### D4. Dependencies and docs

Remove `@fontsource/wix-madefor-display` and `@fontsource/wix-madefor-text` from `packages/tokens/package.json` in the
same commit as the new `fonts.css` (otherwise the build breaks in between); `pnpm install` updates
`frontend/pnpm-lock.yaml`. No doc names the typeface today, so the only doc change is a new paragraph in
`docs/architecture.md` next to the module federation notes: which font, where the files live, how they load.

### D5. Screenshots wait for fonts

`frontend/screenshots/capture.mjs` awaits `document.fonts.ready` before each capture, so `font-display: swap` cannot
capture the fallback face.

## Risks / Trade-offs

- 344 KB per origin (shell; a remote only when opened standalone). Accepted: a self-made subset would no longer be the
  official release file.
- Inter is wider than Madefor; widths shift. The audits (reflow, clipping, targets) rerun in 1.3; a failure is fixed in
  1.3, not in a new task.
- If the font fails to load, `swap` keeps the system fallback readable.
- Old build output in `*/dist` still holds Madefor files until a clean build (`output.clean: true`).
