# Tasks

Each task is one Conventional Commit on branch `final-polish`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written, unless the task says
otherwise. Implementers never edit tester files. A test that looks wrong goes back to the tester. Every
implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use` and Java 25, never read or print
`.env`, stop every server and container they start, and never run `scripts/infra.sh reset` or `docker compose down -v`
on the dev project. Only one agent at a time uses ports 3000-3004, 8080-8084 or Docker. **Any step that runs the
screenshot capture or the stack needs ports 3000-3004 free: the orchestrator stops the owner's stack
(`scripts/infra.sh stop`, no reset) and any leftover rspack dev server before it.** Run
`openspec validate final-polish --strict` after every edit of this change.

## 1. Generated fixture

- [x] 1.1 [sonnet] `chore(fixtures): regenerate the vehicle return with priorKm`. Per design D3: run the fleet
  `WriteFixtureTest` with `ERP_WRITE_FIXTURES=1` (Docker for Testcontainers), then `pnpm -C frontend format`.
  Commit only `frontend/fixtures/vehicle-return.json` and `vehicle-returning.json`. Verify: `git diff` shows exactly
  `"priorKm": 0` added to the first file and `"soldOn": null` added to the second, nothing else (otherwise stop and
  report). `pnpm -C frontend --filter fleet test` and `pnpm -C frontend --filter fleet test:e2e` are green.

## 2. Buyout screenshots

- [x] 2.1 [sonnet][tester] `test(screenshots): capture the buyout dialog and invoice`. In
  `frontend/screenshots/test/screenshots.test.mjs`, add a `ui-screenshots buyout` block in the style of the swap
  block, from the `ui-screenshots` requirement "Vehicle buyout screens are captured":
  - "Buyout screenshots": `contract-buyout-dialog.png` and `invoice-buyout.png` are written after the start time at
    1440x900, with nothing on port 8080.
  - "Buyout screenshots are repeatable": a two-run test with `pixelmatch` 0 for both files.
  - "Buyout screens show the signed-in user": add both files to `allTargets`, the dialog one included, as
    `swap-dialog.png` is (design D1).

  Back up and restore every PNG the block touches, as the other blocks do. Not tested automatically: "Buyout dialog
  fits the viewport" (the capture checks it itself). No test for the swap screen's isolation from the buyout
  contract (design D1: the route is per page, and such a test could not fail first). Verify: red, because the two PNGs are not written.
- [x] 2.2 [sonnet] `feat(screenshots): capture the buyout dialog and invoice`. Implement design D1 in
  `frontend/screenshots/capture.mjs`: the optional per-screen `stub(page)` before `goto`, the signed-in-window
  contract from `contract-bought-out.json`, `invoice-buyout.json` in the billing detail lookup, the two screens, and
  `insideViewport` shared by the swap and buyout dialogs. No shared fixture changes. Docs: only the text of the
  `docs/development.md` Screenshots section: "fourteen screens" becomes "sixteen screens", the buyout dialog and
  buyout invoice join the list, and "the four new screens" becomes a phrase that names every fixed-clock screen
  (Billing, swap, phone and buyout). No
  PNG and no image link in this commit. Verify: `pnpm -C frontend --filter screenshots test:e2e` green (ports free,
  see header). It re-runs every screen, `swap-dialog` and `contract-swaps` included, so the shared viewport helper
  and the per-page route are covered. `pnpm -C frontend lint` green, `git status` shows no change in
  `docs/screenshots/` or `frontend/fixtures/`.
- [x] 2.3 [orchestrator] `docs: regenerate screenshots and show the buyout`. After task 1.1, with ports 3000-3004 free:
  run `pnpm -C frontend screenshots`, then add `contract-buyout-dialog.png` to the Screens section of
  `docs/modules/contracts.md` and `invoice-buyout.png` to that of `docs/modules/billing.md`. Commit only
  `docs/screenshots/` and those two guides. Verify: `ls docs/screenshots/*.png | wc -l` is 16, no `*.testbak`,
  `*.first` or `.*.tmp.png` is left, every `../screenshots/*.png` link in `docs/modules/*.md` exists, and the two new
  images show the open dialog and the "Buyout" section.

## 3. README

- [x] 3.1 [sonnet] `docs: describe the finished system in the README`. Per design D2. Check every claim against the code
  and the guides: the saga list against `docs/domain.md` and ADRs 0009, 0012, 0020 and 0022, commands against the
  `scripts/infra.sh` usage line and `scripts/init-env.sh`, ports against `docker-compose.yml`, users against the realm
  export. Verify:
  - Every relative link resolves:
    `grep -o '](\([^)#]*\)' README.md | cut -c3- | grep -v '^http' | xargs ls`.
  - This prints nothing: `for f in docs/adr/0*.md; do grep -q "$f" README.md || echo missing $f; done`.
  - Every image source resolves, the two new gallery images included:
    `grep -o 'src="[^"]*"' README.md | cut -d'"' -f2 | xargs ls`.
  - `grep -n 'Three sagas' README.md` is empty, and both buyout images appear in the gallery.

## 4. Spec purposes

- [x] 4.1 [sonnet] `docs(openspec): write the purpose of twelve main specs`. Owner approved in chat 2026-12-05 as an
  exception to "do not edit `openspec/specs/` by hand", Purpose sections only; the PR description must note the
  approval. Per design D4, replace the placeholder
  `## Purpose` body of `contracts`, `contracts-ui`, `credit-applications`, `credit-notes`, `customers`,
  `customers-ui`, `early-termination`, `fee-waiver`, `lease-calculator`, `swap-invoice`, `ui-icons` and
  `vehicle-swap` in `openspec/specs/`. Touch nothing else in those files. Verify: `npx -y @fission-ai/openspec
  validate --specs` passes with no Purpose warning, and `git diff --stat openspec/specs` lists exactly those twelve
  files, each with a diff inside `## Purpose` only.

## 5. Flaky checks

- [x] 5.1 [sonnet][tester] `test(infra): show the infra.sh output when it fails`. Per design D5, change the `infra`
  helper and the `INFRA` default in `scripts/infra.test.sh`. Not red-first, since this is diagnostics in the harness
  itself. Verify:
  - With `INFRA` set to a stub in the scratchpad that prints a marker line, `ERP_DB_PASSWORD=hunter2`,
    `client_secret=abc` and `KEY=x`, then exits 1, the run's `clean_start` output contains the header line with the
    failing command (`… reset`), the marker and the "exited non-zero" line, and none of the three secret lines.
  - A failing real `up`: with a free port taken as `POSTGRES_PORT` by a listener, `POSTGRES_PORT=<it>
    scripts/infra.test.sh` shows the compose error under the `… up` header, with no line matching
    `(PASSWORD|SECRET|TOKEN|KEY)=` (case-insensitive). No `erp-lab-test` containers remain.
  - `bash -n scripts/infra.test.sh` and `shellcheck scripts/infra.test.sh` report nothing new.
  - A passing run prints no extra lines.
- [x] 5.2 [sonnet][tester] `test(stack): read the shell policy from the signed-in document`. Per design D6, change
  only "Full stack in containers" in `frontend/stack-e2e/e2e/headers.spec.ts`: await the response and read
  `headersArray()` right after "Sign out" is visible, before the navigation loop, and assert at the end. The
  document after sign-out is no longer checked (design D6). Not red-first: it removes a race and
  must stay green. Verify: with the stack up in the `erp-lab-test` project (`scripts/infra.test.sh --app` runs it
  through `stack_browser_flows`, or `COMPOSE_PROJECT_NAME=erp-lab-test scripts/infra.sh up --app` and then
  `pnpm -C frontend --filter stack-e2e test:stack`), the test passes three times in a row. A temporary local edit
  that drops the CSP line from `infra/docker/security-headers.conf` (not committed; `up --app` rebuilds the image)
  makes it fail on the policy assertion. No
  `erp-lab-test` containers remain.

## 6. Checks

- [x] 6.1 [orchestrator] Check only, no commit. With the owner's stack stopped and ports 3000-3004 and 8080-8084 free,
  run `./gradlew test --rerun-tasks`, `scripts/test-affected.sh --full`, `pnpm -C frontend lint`,
  `pnpm -C frontend typecheck`, `POSTGRES_PORT=5433 scripts/infra.test.sh --app` and
  `npx -y @fission-ai/openspec validate final-polish --strict`. Save each run's full output to the scratchpad. If a
  contracts `@audit` test fails, copy its `test-results/` folder and the error text before any rerun, and put the
  failing rule and nodes in the PR description. Look at all sixteen PNGs once. Verify: all pass, `git status` is
  clean, nothing is left running, results go into the PR description.

## Workflow follow-up

- Push `final-polish` and open a PR into `main`. The owner merges. Then archive.
