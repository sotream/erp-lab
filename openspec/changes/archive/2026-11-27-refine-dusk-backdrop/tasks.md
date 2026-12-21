# Tasks

Each task is one Conventional Commit on branch `refine-dusk-backdrop`, committed by the orchestrator with explicit
paths only. `[tester]` tasks are written from the specs only and must fail (red) when written; tests that import a
module that does not exist yet count as red. Implementers never edit tester files. Every implementation task gets a
`code-reviewer` pass before commit. Agents run `nvm use`, never read `.env`, stop every server they start, and run
the whole `pnpm -C frontend lint`. Only one agent at a time uses ports 3000-3002.

## 1. Ground and glass

- [x] 1.1 [sonnet][tester] Write shell Playwright tests for "Calm background" and "Glass surfaces" and the tokens contrast test for "Readable text on glass" per design D4 (with the `@erp/tokens` test scaffolding: `test` script, vitest devDependency, config, lockfile); verify they fail
- [x] 1.2 [sonnet] Implement design D1 and the token part of D2 (tokens, `shell.css` ground and glass, shell Hallmark stamp); describe the ground and glass tokens in `docs/architecture.md`; verify the shell tests and the contrast test, lint, typecheck, sloplint `--scope app` 0 FAIL on `shell.css`
- [x] 1.3 [sonnet] Apply the glass and control rules of design D2 to Fleet and Customers CSS and update their stamps; verify the remote-panel and control tests, Fleet and Customers unit and e2e, lint, sloplint 0 FAIL on both stylesheets

## 2. Icons

- [x] 2.1 [sonnet][tester] Write Vitest tests for "Shared icon set" in `frontend/packages/icons/test` (package scaffolding only: `package.json`, vitest config, lockfile) and shell, Fleet and Customers tests for "Module icons in the navigation" and "Icons on primary actions"; verify they fail
- [x] 2.2 [sonnet] Implement `@erp/icons` per design D3; add it to `docs/architecture.md`; verify its Vitest tests and lint
- [x] 2.3 [sonnet] Wire the icons per design D3 (MF shared config in three apps, workspace deps, manifest `icon`, nav, Sign out, `remotes.json`, remote actions, search wrapper); verify shell, Fleet and Customers unit and e2e, lint, typecheck, sloplint 0 FAIL

## 3. Screenshots

- [x] 3.1 [sonnet] Regenerate the screenshots; verify the screenshot tests pass twice in a row and open `shell-home.png`, `fleet-list.png` and `application-detail.png` to confirm the fields, the glass and the icons

## 4. Integration checks

- [x] 4.1 [orchestrator] Run `scripts/test-affected.sh --full` and `pnpm -C frontend lint`; verify all pass and nothing is left running

## Workflow follow-up

- Push `refine-dusk-backdrop` and open a PR into `main`. The owner merges. Then archive.
