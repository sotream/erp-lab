---
paths:
  - "frontend/**"
---

# Frontend rules

- The shell knows remotes only through `remotes.json` at runtime. Never hard-code a remote in the Rspack config.
- `react`, `react-dom` and `react-router` are MF shared singletons. Adding a shared dependency needs a note in the
  change's `design.md`.
- A remote must render inside the shell's error boundary and must not assume another remote is loaded.
- Cross-remote communication uses typed events from the shared contracts package, not imports between remotes.
- TypeScript strict mode. No `any` without a comment saying why.
- `test` runs Vitest (unit and component). `test:e2e` runs Playwright. Affected runs use only `test`.
- Query elements in tests by role and accessible name, not by CSS class.
- Use pnpm only. Commit `pnpm-lock.yaml`. Pin `@module-federation/*` versions exactly.
- UI changes regenerate screenshots: `pnpm -C frontend screenshots`.

## Accessibility

- Landmarks: remotes never render `header` or `main`. Their only `nav` is the pager, labelled `aria-label="Pages"`.
- One `h1` per screen, set with `titleRef` from `useScreenTitle` (`@erp/ui`), outside the loading and error branches.
- Document title is `{heading} · {Module}`; the hook appends ` · erp-lab`. Loading uses the `Loading: ` prefix,
  failed loads the `Error: ` prefix. A 404 is its own heading with no prefix ("Vehicle not found").
- No two screens share a title.
- Text contrast is at least 5:1 in the light and the dark theme (stricter than WCAG 1.4.3). Use only the text tokens
  the matrix in `packages/tokens/test/contrast.test.ts` checks for that surface (`ink`, `ink-2`, `muted`,
  `accent-text`, `link`, `danger`, `amber`, `success` on the page and card surfaces; the `ink-*` set on the sidebar).
- Disabled controls keep 5:1 too: `--color-ink-disabled` on their surface, no `opacity`.
- Theme tokens only: no hard-coded colours in module CSS. Both themes come from `html[data-theme]`.
- Every form field has a visible `label`. Placeholders are never labels. No `aria-label` in place of a visible label.
- Field errors: `aria-invalid` and `aria-describedby` only while the error exists.
- Live regions: one `role="status"` and one `role="alert"` per screen, visually hidden. Each message goes into one
  region and is announced once.
- An open dialog may have its own visible alert region for its errors; the page keeps one region.
- Table captions and sr-only text use `.visually-hidden`. Tables use `<caption>`, not `aria-label`.
- `@erp/ui` is a singleton (`'@erp/ui': { singleton: true }`) in the `rspack.config.ts` of the shell and every remote.
- Every new screen or state gets an entry in that app's `e2e/audit.spec.ts` (tag `@audit`).
