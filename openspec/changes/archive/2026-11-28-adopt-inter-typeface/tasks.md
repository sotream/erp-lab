# Tasks

Each task is one Conventional Commit on branch `adopt-inter-typeface`, committed by the orchestrator with explicit
paths only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit
tester files. Every implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use`, never read
`.env`, stop every server they start, and run the whole `pnpm -C frontend lint`. Only one agent at a time uses ports
3000-3003.

## 1. Typeface

- [x] 1.1 [sonnet][tester] Vitest in `packages/tokens/test` for "Files match the recorded release" (parse the
  `SOURCE.md` format of design D1) and "No font package"; shell e2e `frontend/shell/e2e/typeface.spec.ts` for
  "Rendered with Inter", "Distinct look-alike characters", "Fallback when the font is blocked" and "Inside the shell";
  an e2e per remote (or one spec driving each remote's own dev port, ports read from config) for "Remote on its own".
  Host checks use `page.on('request')` for every request, not only fonts. Verify: red
- [x] 1.2 [sonnet] Design D1: download `Inter-4.1.zip` from the official release, check its digest against GitHub's,
  extract `InterVariable.woff2` and `LICENSE.txt` into `packages/tokens/fonts/`, write `SOURCE.md`. Verify: the
  tokens "Files match" test is green, lint
- [x] 1.3 [sonnet] Design D2-D5: local `@font-face`, tokens, `ss02` in `base.css`, remove the `@fontsource`
  dependencies and update the lockfile in the same commit, `document.fonts.ready` in `capture.mjs`, the
  `docs/architecture.md` paragraph. Fix any audit the wider font breaks. Verify: tokens tests, shell and remote unit
  and e2e with all audits, lint, typecheck, `scripts/test-affected.sh`

## 2. Screenshots and checks

- [x] 2.1 [haiku] Regenerate the screenshots once. Verify: the capture exits 0, the screenshots test passes, `git
  status` shows only `docs/screenshots/*.png` changed; the orchestrator reviews `fleet-list.png` (VIN table with
  slashed zeros)
- [x] 2.2 [orchestrator] Run `scripts/test-affected.sh --full` and `pnpm -C frontend lint`; verify all pass

## Workflow follow-up

- Push `adopt-inter-typeface` and open a PR into `main` after `add-logo` (#9) is merged (this branch starts from it).
  The owner merges. Then archive.
