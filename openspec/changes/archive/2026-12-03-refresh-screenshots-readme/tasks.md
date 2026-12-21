# Tasks

Each task is one Conventional Commit on branch `refresh-screenshots-readme`, committed by the orchestrator with
explicit paths only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers
never edit tester files. A test that looks wrong goes back to the tester. Every implementation task gets a
`code-reviewer` pass before commit. Agents run `nvm use`, never read or print the owner's `.env`, and stop every
server they start. Only one agent at a time uses ports 3000-3004. The owner's stack may hold port 3000, so any step
that runs the capture waits until the orchestrator frees it. Run
`openspec validate refresh-screenshots-readme --strict` after every edit of this change.

## 1. New screenshots

- [x] 1.1 [sonnet][tester] In `frontend/screenshots/test/screenshots.test.mjs`, add a `ui-screenshots swap and phone`
  block in the style of the Billing block:
  - "Swap screenshots": `swap-dialog.png`, `contract-swaps.png` and `invoice-swap.png` are written after the start
    time at 1440x900, with nothing on port 8080.
  - "Phone sheet screenshot": `payment-sheet-phone.png` is written after the start time at exactly 390x844.
  - "Swap screenshots are repeatable" and "Phone sheet screenshot is repeatable", as one two-run test: `pixelmatch`
    0 for all four files.
  - "Re-run without changes" (modified determinism): covered by the two-run test above plus the existing ones.
  - "Swap invoice row matches its detail fixture": a plain Node assertion, no capture run. It checks that
    `frontend/screenshots/fixtures/billing.json` has exactly one `kind: 'SWAP'` row and that its id equals the id
    in `frontend/fixtures/invoice-swap.json`.
  - "Shared fixtures from another folder": run once normally and keep copies of `swap-dialog.png` and
    `invoice-swap.png`. Then copy `frontend/fixtures/` to a temp folder, run with `SCREENSHOT_SHARED_FIXTURES` set
    to it, and expect exit 0 and `pixelmatch` 0 for both files against the normal run.
  - "Replacement missing from the fixture": the same copy, with `newVehicleId` in `vehicle-swap.json` set to an id
    that is in no list. Seed `swap-dialog.png` with a sentinel, run, expect a non-zero exit and the sentinel
    unchanged.
  - Add the three new desktop files to `allTargets`, so "Signed-in header" covers them, `swap-dialog.png` included.
    `payment-sheet-phone.png` stays out, because a 390 px image has no x 310 to 1400 band.

  Back up and restore every PNG the block touches, as the existing blocks do, and delete the temp folders. Not
  tested automatically: "Payment date is checked on the phone" (the spec says the capture checks it itself) and
  "Swap dialog fits the viewport" (the capture's ready function checks it; 3.1 looks at it). Verify: red. No new
  PNGs are written, `SCREENSHOT_SHARED_FIXTURES` is ignored, and the SWAP row is missing.
- [x] 1.2 [sonnet] Implement design D1 to D3 in `frontend/screenshots/capture.mjs`:
  - One shared-fixture reader that honours `SCREENSHOT_SHARED_FIXTURES`, used for every file in
    `frontend/fixtures/`, `quote-worked-example.json` included.
  - A per-screen `viewport` with `page.setViewportSize` before `goto`.
  - Fleet routes: the overridden `vehicle-returning.json` detail, and the in-stock band list from
    `vehicle-in-stock-list.json` when `minListPrice` and `maxListPrice` are set, compared in cents. All other Fleet
    requests stay unchanged.
  - The contracts detail route for `contract-swapped.json`.
  - The billing detail lookup for `invoice-swap.json`, and one `kind: 'SWAP'` row in
    `frontend/screenshots/fixtures/billing.json`.
  - The four screens with the fixed clock and their ready functions, using the D2 locators, the wait for the
    option, the viewport-box check, and the D3 payment-date check with no scroll. Reuse `scrollUnderHeader` and
    `settleScroll`.

  No shared fixture in `frontend/fixtures/` changes. Docs: only the text of the `docs/development.md` Screenshots
  section (fourteen screens, the 390x844 phone sheet, the fixed clock on the new screens,
  `SCREENSHOT_SHARED_FIXTURES`). No image links and no PNG in this commit. Verify:
  `pnpm -C frontend --filter screenshots test:e2e` is green, including "Signed-in header" for `swap-dialog.png`
  (design D4), `pnpm -C frontend lint` is green, and `git status` shows no change in `docs/screenshots/` or
  `frontend/fixtures/`. If "Signed-in header" fails only on `swap-dialog.png` because of the backdrop, stop: the
  tester exempts it in a follow-up commit and the spec scenario is narrowed before archive.
- [x] 1.3 [orchestrator] Regenerate all screenshots and link them, once ports 3000 to 3004 are free. Run
  `pnpm -C frontend --filter screenshots test:e2e` (green), then `pnpm -C frontend screenshots`. In the same commit
  (`docs: regenerate screenshots and show the new screens`), add the image links to the module guides:
  - `docs/modules/fleet.md` Screens: `swap-dialog.png`.
  - `docs/modules/contracts.md` Screens: `contract-swaps.png`.
  - `docs/modules/billing.md` Screens: `invoice-swap.png`, and `payment-sheet-phone.png` captioned as the 390 px
    phone layout.

  Commit only `docs/screenshots/` and those three guides. This way no commit links an image that does not exist.
  Verify: `ls docs/screenshots/*.png | wc -l` is 14, `git status --short` lists nothing else, no `*.testbak`,
  `*.first` or `.*.tmp.png` files are left, and every `../screenshots/*.png` link in `docs/modules/*.md` exists.

## 2. README

- [x] 2.1 [sonnet] Update `README.md` per design D5, to about 150 lines:
  - Features list per module and the UI.
  - Gallery of six screenshots. The phone one's caption names the 390 px viewport.
  - Stack on Postgres 19.
  - Quick start with `scripts/infra.sh seed`, the `scripts/init-env.sh --missing` upgrade path, and the one-time
    `scripts/infra.sh reset` for a Postgres 17 volume. Remove the `pgdata` password line.
  - Docs links, including `docs/events/` and the ADRs 0001 to 0020 one line each, with titles taken from each
    ADR's heading.

  Check every command against `scripts/infra.sh` (usage line) and `scripts/init-env.sh`, and every fact against
  `docs/development.md` and the module guides. Move nothing else out of `docs/development.md`. Verify:
  - Every relative link resolves:
    `grep -o '](\([^)#]*\)' README.md | cut -c3- | grep -v '^http' | xargs ls`.
  - Every ADR is linked, and this prints nothing:
    `for f in docs/adr/0*.md; do grep -q "$f" README.md || echo missing $f; done`.
  - `git grep -n 'pgdata' README.md` is empty.
  - `wc -l README.md`.

## 3. Final checks

- [x] 3.1 [orchestrator] Check only, no commit. Run `pnpm -C frontend --filter screenshots test:e2e`,
  `pnpm -C frontend lint` and `openspec validate refresh-screenshots-readme --strict`, and confirm `git status` is
  clean (no stray `*.testbak`, `*.first` or `.*.tmp.png`). Look at all fourteen PNGs once:
  - No loading spinners and no inline action forms.
  - The user name in every 1440x900 header, `swap-dialog.png` included unless the D4 fallback exempted it.
  - The swap dialog fully inside the frame, with a replacement, odometer and damage line filled.
  - The "Vehicle swaps" table in `contract-swaps.png`.
  - The "Swap" section in `invoice-swap.png`.
  - A "Swap" row in `billing-list.png`.
  - The bottom sheet with "Payment date" 2031-01-12 in `payment-sheet-phone.png`, with the page behind it at the top.
  - The README gallery renders on the branch's GitHub page.

  Verify: all green, results noted in the PR description.

## Workflow follow-up

- Push `refresh-screenshots-readme` and open a PR into `main`. The owner merges.
- Archive the change after merge.
