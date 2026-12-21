# Tasks

Each task is one Conventional Commit on branch `fix-phone-header`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit
tester files; a test that looks wrong goes back to the tester. The implementation task gets a `code-reviewer` pass
before commit. Agents run `nvm use`, never read or print the owner's `.env`, and stop every server they start. Only
one agent at a time uses ports 3000-3004; the owner's stack may hold port 3000, so any step that starts the shell
waits until the orchestrator frees it. Run `openspec validate fix-phone-header --strict` after every edit of this
change.

## 1. Phone header

- [x] 1.1 [sonnet][tester] `test(shell): pin the header layout on phones`. Write from the specs only, stubbed like
  `frontend/shell/e2e/audit.spec.ts` (`/api/me`, `remotes.json`, the Fleet API where a list is needed), querying by
  role and accessible name:
  - A new `frontend/shell/e2e/header-layout.spec.ts` with one test per `frontend-shell` scenario, named after it: "Header
    on a 390 px phone", "Header at 320 px", "Long name at 320 px", "Header scrolls with the page on a phone" and
    "Desktop header unchanged". Measures per design D5 (one line, no ellipsis, own row, more than one line, header
    `y` after `scrollBy(0, 150)` on the 20-row vehicle list: lower at 390, still 16 px at 1280; 60 px high and one
    row at 1280).
  - The modified "Focus not obscured" needs no new test: the existing 640x800 "Tab through a long list" covers it.
  - In `audit.spec.ts`, the `accessibility` scenario "Signed-in header on a phone" (tag `@audit`) at 390x844 and
    320x800 with the existing helpers, plus Tab to "Sign out" with a visible outline.

  Verify: `pnpm -C frontend --filter shell test:e2e` is red on the 390, 320, long-name and phone-scroll tests and on
  the audit's layout checks; "Desktop header unchanged" is green already. The report says whether
  `expectNoClippedText` catches `text-overflow: ellipsis` on the name today, and which audit checks of the new
  scenario are already green. `pnpm -C frontend lint` green.
- [x] 1.2 [sonnet] `fix(shell): fit the header on phones`. Implement design D1 to D4 in
  `frontend/shell/src/shell.css` only, tokens only, desktop rules untouched except `white-space: nowrap` on the
  "Sign out" button (D2). Docs: `docs/accessibility.md` line 55 says focus is never hidden under the sticky header or
  nav, and at 640 px and below both scroll with the page; one line in the 320 px reflow bullet that the header puts
  the user's name on its own row. Verify: `pnpm -C frontend --filter shell test:e2e` and `pnpm -C frontend --filter
  shell test` green, `pnpm -C frontend lint` green, `scripts/test-affected.sh` green.
- [x] 1.3 [orchestrator] `docs: regenerate the phone screenshot`. Once ports 3000 to 3004 are free, run
  `pnpm -C frontend screenshots`. Per design D6, `git status --short` lists only
  `docs/screenshots/payment-sheet-phone.png`; if any 1440x900 image changed, stop and send it back to 1.2. Look at
  the image: "Accountant" in full under the brand row, "Sign out" on one line, the sheet with "Payment date"
  2031-01-12. Then run `pnpm -C frontend --filter screenshots test:e2e` (green, the repeatability tests included).
  Commit only that PNG. Verify: as above, and no `*.testbak`, `*.first` or `.*.tmp.png` files are left.

## 2. Project instructions

- [x] 2.1 [orchestrator] `docs: update the sagas line in CLAUDE.md` (owner approved in chat, 2026-12-03). Change only
  the Sagas line of `CLAUDE.md` to the text below, wrapped at about 115 characters like the rest of the file:

  ```
  Sagas: contract signing (scoring, reserve vehicle, contract, schedule; rejection or cancel releases the vehicle),
  vehicle return (inspection, excess mileage, damages, final invoice, contract closed, vehicle back in stock, or in
  service when damaged), vehicle swap (old car freed, replacement leased on the same contract, swap invoice if
  charges).
  ```

  Facts from `docs/domain.md` sections 3 and 4. Verify: `git diff CLAUDE.md` touches only those lines.

## 3. Final checks

- [x] 3.1 [orchestrator] Check only, no commit. Run `scripts/test-affected.sh --full` (end of change),
  `pnpm -C frontend lint` and `openspec validate fix-phone-header --strict`, and confirm `git status` is clean. Verify: all green, results in the
  PR description.

## Workflow follow-up

- Push `fix-phone-header` and open a PR into `main`. The owner merges.
- Archive the change after merge.
