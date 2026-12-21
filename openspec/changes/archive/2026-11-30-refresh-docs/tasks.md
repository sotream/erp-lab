# Tasks

Each task is one Conventional Commit on branch `refresh-docs`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit
tester files; a test that looks wrong goes back to the tester. Every implementation task gets a `code-reviewer` pass
before commit. Agents run `nvm use`, never read or print the owner's `.env`, and stop every server they start. Only
one agent at a time uses ports 3000-3004; the owner's stack may hold port 3000, so any step that runs the capture
waits until the orchestrator frees it. Run `openspec validate refresh-docs --strict` after every edit of this change.

## 1. Billing screenshots

- [x] 1.1 [sonnet][tester] In `frontend/screenshots/test/screenshots.test.mjs`, a `ui-screenshots billing` block in
  the style of the contracts block: "Billing screenshots" (`billing-list.png`, `invoice-overdue.png`,
  `invoice-final.png` written after the start time, 1440x900, nothing on port 8080) and "Billing screenshots are
  repeatable" (two runs, `pixelmatch` 0 per file); "Billing remote port busy" (the test listens on 3004, runs
  without `SCREENSHOT_BASE_URL`, expects non-zero exit, "3004" in the output and the three Billing PNGs, seeded with
  sentinels, unchanged). The three Billing files join `allTargets`, so the existing "Signed-in header" test covers
  them with its current mechanism: it counts text pixels in the header band (y 24 to 68, x 310 to 1400) against the
  header background. Limitation, stated plainly: that proves some user name is drawn, not that it reads
  "Accountant"; the name is checked by eye in 3.1. "Payment date is checked before the shot" has no test of its own:
  the test cannot change the fixed clock from outside, so the check lives in the capture's ready function (design
  D2) and the green "Billing screenshots" run shows it passed. Back up and restore every PNG it touches, as the
  existing blocks do. Verify: red (no Billing PNGs are written; port 3004 is not checked)
- [x] 1.2 [sonnet] Design D1 to D3 in `frontend/screenshots/capture.mjs`: extract `settleScroll(p)` from the
  calculator's ready function (calculator behaviour unchanged); the Billing remote from
  `frontend/shell/public/remotes.json` in the manifest; `billing` on port 3004 in `startServers` (busy check
  included); a `**/api/billing/**` route (list from new `frontend/screenshots/fixtures/billing.json`, `kind: 'FINAL'`
  on the final row only; detail from `frontend/fixtures/invoice-overdue.json` and `invoice-final-late.json`; 404
  otherwise); new `frontend/screenshots/fixtures/accountant.json`; the three screens with the fixed clock
  (2031-01-12T09:00:00Z), the href ready marker for the list, the Payment date assertion and the D3 scroll targets.
  Docs: `docs/development.md` Screenshots section (every captured screen, shell plus four remotes, ports 3000 to
  3004); `docs/modules/billing.md` gets the three images under Screens, as `docs/modules/contracts.md` does. No PNG
  in this commit (1.3 regenerates them). Verify: `pnpm -C frontend --filter screenshots test:e2e` green (the test
  restores the PNGs it touches), `pnpm -C frontend lint` green, `git status` shows no change in `docs/screenshots/`
- [x] 1.3 [haiku] Regenerate all screenshots. In this order: `pnpm -C frontend --filter screenshots test:e2e`
  (green), then `pnpm -C frontend screenshots`, then commit only `docs/screenshots/` (seven refreshed, three new;
  `chore(docs): regenerate screenshots`). Verify: `ls docs/screenshots/*.png | wc -l` is 10, `git status --short`
  lists nothing outside `docs/screenshots/`, no `*.testbak`, `*.first` or `.*.tmp.png` left

## 2. README

- [x] 2.1 [sonnet] Rewrite `README.md` per design D4, under about 100 lines: what it is (training project, not
  production), the four modules (one line each: Fleet, Customers and credit, Contracts, Billing) and the two sagas,
  stack, architecture SVG and the four screenshots, quick start (`nvm use`, Java 25, Docker; `scripts/infra.sh up
  --app` creates `.env` with generated secrets via `scripts/init-env.sh` when `.env` is missing; shell on
  http://localhost:3000), read a password (`grep '^ERP_DEV_PASSWORD=' .env`), generate one by hand (`openssl rand
  -base64 48 | tr -dc A-Za-z0-9 | head -c 32`), upgrade an older `.env` (`scripts/init-env.sh --missing`, then
  `scripts/infra.sh stop` and `up`), dev users and roles (`sales`, `credit`, `fleet`, `accountant`, `admin`, one
  shared password, link to `docs/security.md`), observability (`scripts/infra.sh up --observability`, Grafana on
  http://localhost:3300, sign in with `GRAFANA_ADMIN_PASSWORD` from `.env`), stop and reset, tests
  (`scripts/test-affected.sh`), and links to every guide in `docs/` and the ADR folder. Remove the Status section
  and the `erp-dev-local` default. Check every command and URL against `scripts/infra.sh`, `scripts/init-env.sh`,
  `docker-compose.yml` and `docs/development.md` before committing. Verify: `git grep -n
  'erp-dev-local\|admin-local\|billing-secret-local\|gateway-secret-local' -- '*.md' ':!openspec'` lists only the
  `docs/development.md` and `docs/security.md` lines kept by the proposal; every relative link in `README.md` points
  to an existing file (`grep -o '](\([^)#]*\)' README.md | cut -c3- | grep -v '^http' | xargs ls`); `wc -l
  README.md`

## 3. Final checks

- [x] 3.1 [orchestrator] Check only, no commit. `pnpm -C frontend --filter screenshots test:e2e`,
  `pnpm -C frontend lint`, `openspec validate refresh-docs --strict`, `git status` clean (no stray `*.testbak`,
  `*.first` or `.*.tmp.png` in `docs/screenshots/`). Look at all ten PNGs once: no loading spinners, the user name
  in every header ("Accountant" on the three Billing ones), the waive button in `invoice-overdue.png`, "Late-return
  rent" in `invoice-final.png`, `calculator.png` the same as before 1.3 apart from UI drift. Verify: all green,
  results noted in the PR description

## Workflow follow-up

- Push `refresh-docs` and open a PR into `main`. The owner merges.
- Archive the change after merge.
