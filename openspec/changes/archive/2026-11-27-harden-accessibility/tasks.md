# Tasks

Each task is one Conventional Commit on branch `harden-accessibility`, committed by the orchestrator with explicit
paths only. `[tester]` tasks are written from the specs and design only and must fail (red) when written, except
where a task names a regression guard; implementers never edit them (if one looks wrong, stop and escalate). Every
implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use`, never read `.env`, stop every
server they start, and run the whole `pnpm -C frontend lint`. Only one agent at a time uses ports 3000-3003.

Before 1.1 (no commit): the orchestrator runs a baseline axe pass over the screens and states requirements with a
scratch Playwright script and keeps the findings in the scratchpad for the PR description. They do not go into
`docs/`.

## 1. Test utilities

- [x] 1.1 [haiku] Add `frontend/packages/a11y-testing` (`@erp/a11y-testing`) after the pattern of `packages/icons`,
  with exports `.` and `./color` (design D1, D2), `package.json` (`test` and `test:e2e` scripts), `tsconfig.json`,
  `vitest.config.ts`, `playwright.config.ts` without `webServer`, Playwright dev dependency; pin `@axe-core/playwright` and `axe-core` exactly; add it as a dev dependency of shell, the three
  remotes and tokens; update the lockfile. Verify: `pnpm -C frontend install`, `pnpm -C frontend typecheck`, lint
- [x] 1.2 [haiku] Add the Chromium `motion` and `forced` Playwright projects to the shell, fleet, customers and
  contracts configs (design D2). Verify: `pnpm -C frontend/shell exec playwright test --list` shows the three projects
- [x] 1.3 [sonnet][tester] Self-tests for `@erp/a11y-testing`: Vitest for `color.ts` (white/black 21, #767676 on
  white about 4.54, translucent oklch over a solid, min over two extremes). Playwright fixtures via `setContent` for
  `expectTextContrast`: 4.6:1 fails naming the element, 5.2:1 passes, both on glass; input, select and textarea
  values and a placeholder; text faded by ancestor opacity; text over a gradient (sheen); `-webkit-text-fill-color`;
  a colour in a running transition is read at its end value. Calibration test from `packages/tokens/tokens.css`,
  `packages/tokens/base.css` and the glass rule in `shell/src/shell.css` (design D2). The axe wrapper (an
  unresolved contrast fails unless measured; `label-content-name-mismatch` is on), target size (a link alone in a
  table cell is checked, a link in a sentence is exempt), clipped text, obscured focus, interactive roles and
  `holdRoute`. Verify: red
- [x] 1.4 [sonnet] Implement `color.ts` and the helpers (design D2): the page script only extracts colours (canvas
  resolution), opacity chain, background layers and boxes; all compositing and luminance runs in Node via
  `color.ts`; the tokens package imports only `@erp/a11y-testing/color`. Verify: `pnpm -C frontend --filter
  @erp/a11y-testing test` and its `test:e2e` pass

## 2. Token contrast

- [x] 2.1 [sonnet][tester] Rewrite `packages/tokens/test/contrast.test.ts` on `@erp/a11y-testing/color` for the full
  matrix in design D1 (5:1 text at both extremes, 3:1 focus, disabled ink; no status tokens). Verify: red on the
  current tokens
- [x] 2.2 [sonnet] Adjust `tokens.css` (add `--color-ink-disabled`) and replace disabled `opacity` in the three remote
  stylesheets (design D1). Verify: `pnpm -C frontend --filter @erp/tokens test`

## 3. Shared hooks

- [x] 3.1 [haiku] Add `frontend/packages/ui` (`@erp/ui`) after the pattern of `packages/icons`, as a `workspace:*`
  dependency and MF shared singleton in the shell, fleet, customers and contracts rspack configs; lockfile. Verify:
  install, typecheck, the four builds
- [x] 3.2 [sonnet][tester] Vitest for `useScreenTitle` and `useOverflow` (design D4, D5): sets the title; first load
  does not focus; a pathname change focuses the h1, also when the h1 mounts later; a query-only change and a
  re-render on the same path do not focus; two hook instances on the same key focus once; React StrictMode's double
  effects focus once and do not count as a navigation; a second h1 for the same navigation takes focus while focus is
  on body or the previous h1; `focusTitle()` focuses; `useOverflow` flips with the element's width. Verify: red
- [x] 3.3 [sonnet] Implement `useScreenTitle` and `useOverflow`. Verify: `pnpm -C frontend --filter @erp/ui test`

## 4. Shell

- [x] 4.1 [sonnet][tester] Shell e2e for the shell screens and states only: audit (axe, text and non-text contrast,
  one main/banner/nav, one h1, titles), skip link, current page (nested path, home), the shell's own h1s and alerts,
  focus not obscured at 1280×800 and 640×800, pagers not sticky (the Fleet list pager scrolls with the page), reflow
  320, text spacing, target size, forced colours. Module loading
  and unavailable run against the unmodified Fleet remote (design D6). The page language test is a regression guard
  and is green on arrival. Verify: red except the language test
- [x] 4.2 [sonnet] Implement design D3 and use `useScreenTitle` on the shell screens (Boundary through a function
  component); scope the shell `header` and `nav` rules to `#root > header` and `#root > nav`. Verify: shell `test` and `test:e2e` pass

## 5. Fleet

- [x] 5.1 [sonnet][tester] Fleet e2e: audit of the Fleet screens and states in both motion projects; focus from the
  shell's "Fleet" link to "Vehicles" and from a row to the vehicle h1; "Mark as sold" dialog (Escape, focus inside,
  confirm → heading + status); error identification on register; 409 alert; status messages (mileage recorded, filter
  count after settle and 500 ms, loading then 500, heading change announced); titles with `Loading: `/`Error: ` and
  the 404 heading; filter keeps focus; table region only
  when overflowing; row link target size; status as text; forced colours on detail. Verify: red
- [x] 5.2 [sonnet] Implement design D4/D5 in Fleet: persistent h1 with `useScreenTitle` on list, register, detail;
  table caption and overflow region; status region; dialog focus after confirm; remote-CSS contrast and target-size
  fixes; update `docs/modules/fleet.md` for the changed screens. Verify: fleet `test` and `test:e2e` pass

## 6. Customers

- [x] 6.1 [sonnet][tester] Customers e2e: audit of the Customers screens and states per role ("Customer not found"
  and "Application not found" headings); search label; Kind
  group; keyboard-only registration; error identification on Register and Apply (aria-invalid, aria-describedby to the
  error text, focus to the first invalid field); search count after settle and 500 ms; status as text on
  applications; row link target size. Verify: red
- [x] 6.2 [sonnet] Implement design D4/D5 in Customers: persistent h1s, captions replacing `aria-label`, search
  label, status region, error wiring, remote-CSS contrast fixes; update `docs/modules/customers.md`. Verify:
  customers `test` and `test:e2e` pass

## 7. Contracts

- [x] 7.1 [sonnet][tester] Contracts e2e: audit of the Contracts screens and states (draft, cancelled, 403/409/422
  on cancel, "Contract not found" heading and title); schedule caption; error identification on Calculator and Prepare (aria-invalid, aria-describedby, focus
  to the first invalid field); Prepare shows term and down payment without asking again; the quote is announced once;
  focus to the heading after cancel; status as text; row link target size. Verify: red
- [x] 7.2 [sonnet] Implement design D4/D5 in Contracts; replace Detail's own h1 focus with `focusTitle()`; remove the
  double announcement between Prepare's `aria-live` paragraph and the quote `<output>`; remote-CSS contrast fixes;
  update `docs/modules/contracts.md`. Verify: contracts `test` and `test:e2e` pass
- [x] 7.3 [haiku] Regenerate screenshots once (`pnpm -C frontend screenshots`). Verify: the screenshots test passes

## 8. Docs

- [x] 8.1 [sonnet] ADR-0007 "Contrast floor, screen titles and focus": 5:1 for all text (stricter than WCAG), both
  extremes, token matrix plus rendered helper with its calibration, `useScreenTitle` as MF singleton. Verify: lint
- [x] 8.2 [sonnet] `docs/accessibility.md`: the rules, the helpers and what each checks, the WCAG items marked N/A
  and why, how to run the audit (`test:e2e`, projects, one app), a VoiceOver checklist (rotor landmarks/headings,
  skip link, nav current page, form errors, dialog, status messages); link it from `docs/development.md`. Verify:
  links resolve, lint
- [x] 8.3 [haiku] `.claude/rules/frontend.md`: landmarks (no `header`/`nav`/`main` in remotes except the named pager),
  one h1 per screen with `useScreenTitle`, 5:1 text, labels not placeholders, live regions once, `@erp/ui` singleton.
  Verify: lint

## 9. Integration checks

- [ ] 9.1 [orchestrator] Run `scripts/test-affected.sh --full`, `pnpm -C frontend lint`, the screenshots test and a
  manual VoiceOver pass with the checklist from 8.2; record the Playwright run time and the baseline findings in the
  PR description. Verify: all pass

## Workflow follow-up

- Push `harden-accessibility` and open a PR into `main`. The owner merges. Then archive.
- Follow-up (next change): move the three table wrappers (Fleet `Table`, Customers and Contracts `TableRegion`) into one
  `TableRegion` in `@erp/ui` that takes `className` and a caption.
