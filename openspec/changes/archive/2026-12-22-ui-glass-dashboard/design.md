## Decisions

**D1. Gradient fills keep a solid colour on the element.** axe cannot measure text on a gradient and reports it as
unresolved, which the audits treat as a failure. Buttons, the active nav pill and the avatar set
`background: var(--color-grad-a)` and paint `--grad-accent` on a `::before` layer behind the text. The dark
`--color-accent-ink` is contrast-tested on both stops. KPI numbers are solid `--color-grad-b` with a soft glow: axe cannot
measure `background-clip: text` either, so gradient-filled numbers are out.

**D2. The glass contrast matrix does not move.** `--glass`, the fields and the sheen keep their roles, so the existing
5:1 matrix still covers every text token. The aurora only moves the field layer (`transform`); one field changed hue
toward cyan and the matrix covers it. Reduced transparency swaps `--glass` for an opaque colour, which is darker than
the worst blend.

**D3. KPIs describe the page on screen.** Lists are paged (20 rows). A strip computes from `data.items` and says "on
this page" where a number covers the page only; the counts that come from `total` say so by their label. No endpoint
is added and no remote calls another.

**D4. Home counts through the manifest.** `remotes.json` entries may carry `description` and `count: {url, label}`.
`url` must be same-origin `/api/...`. The shell fetches `total` for visible entries; a failure shows no count. The
shell still knows remotes only through the manifest.

**D5. Sticky headers need a scroll container.** Table wrappers get `max-height` and scroll in both axes; `useOverflow`
now checks height too, so the wrapper becomes a focusable named region when it scrolls.

**D6. Second font.** Sora variable, subset to Latin plus EUR and punctuation, 29 KB. Recorded in `SOURCE.md` with
SHA-256, licence text beside it. Headings, KPI numbers and card labels use it; body and tables stay Inter.

No new shared dependency: everything is CSS and React already in the workspace.
