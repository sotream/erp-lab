# Tasks

Each task is one Conventional Commit on branch `add-logo`, committed by the orchestrator with explicit paths only.
`[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit tester
files. Every implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use`, never read `.env`,
stop every server they start, and run the whole `pnpm -C frontend lint`. Only one agent at a time uses ports 3000-3003.

## 1. Mark

- [x] 1.1 [sonnet][tester] Vitest in `packages/icons/test` for `Logo` (64 grid, one path, `currentColor`, hidden
  without a title, image named by a title) and for "Copies stay in sync" and "README copy works on any theme". Verify:
  red
- [x] 1.2 [sonnet] Implement design D1 (`Logo` in `@erp/icons`) and D4 (`docs/images/logo.svg`); note the mark next to
  the icon set in `docs/architecture.md`. Verify: icons tests green except the favicon file check, lint, typecheck
- [x] 1.3 [sonnet][tester] Shell unit test for "Mark in the header" (name exactly "erp-lab", mark hidden) and shell
  e2e for "Mark in the header" (24px), "Mark uses the dusk colour" and "Favicon is linked and served". Verify: red
- [x] 1.4 [sonnet] Implement design D2 and D3 (header link, `.logo` rule in `shell.css`, `shell/public/favicon.svg`,
  `index.html`). Verify: icons and shell unit and e2e (shell audit included), lint, typecheck, sloplint
  `--scope app` 0 FAIL on `shell.css`; the icons favicon drift test is now green
- [x] 1.5 [haiku] Show `docs/images/logo.svg` at 64px above the README title. Verify: the image path resolves, lint

## 2. Screenshots and checks

- [x] 2.1 [haiku] Regenerate the screenshots once; verify the screenshots test passes and `shell-home.png` shows the mark
- [x] 2.2 [orchestrator] Run `scripts/test-affected.sh --full` and `pnpm -C frontend lint`; verify all pass

## Workflow follow-up

- Push `add-logo` and open a PR into `main`. The owner merges. Then archive.
