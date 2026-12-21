# Tasks

Each task is one Conventional Commit on branch `adopt-form-dialogs`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written; implementers never edit tester
files, and a test that looks wrong goes back to the tester. Every implementation task gets a `code-reviewer` pass
before commit. Agents run `nvm use` (Node 26) first, stop every dev server they start, and only one agent at a time
uses ports 3000-3004; the owner's stack may hold port 3000, so a Verify step that needs it waits until the
orchestrator frees it. No README or screenshot tasks (owner decision): anything that rewrites `docs/screenshots/*.png`
is restored with `git checkout -- docs/screenshots` before commit. Docs that describe behaviour change in the same
task. Tests query by role and name and use `{ exact: true }` wherever an opener and a dialog button share a prefix
(design D10). Run `openspec validate adopt-form-dialogs --strict` after every edit of this change.

## 1. Shared Dialog

- [x] 1.1 [orchestrator] Rule change, owner approved in chat 2026-12-01: in `.claude/rules/frontend.md`, Accessibility, after the "Live
  regions" line add "An open dialog may have its own visible alert region for its errors; the page keeps one region."
  Verify: `git diff .claude/rules/frontend.md` shows only that line
- [x] 1.2 [sonnet][tester] `frontend/packages/ui/test/dialog.test.tsx` against design D1, D2, D4 and D6 (title),
  importing `Dialog` from `../src/index.ts`. `packages/ui/test/setup.ts` gets the jsdom `showModal`/`close` stub the
  remotes use. Cases: named by its `h2` title, a "Close" button, `actions` and `alert` rendered in the action row
  with the alert before the buttons; `showModal` called once on mount, also inside `<StrictMode>`; focus on the first
  field, or the first button when there is no field; a cancelable `cancel` event calls `onClose`, calls `onBack`
  instead when given, and does nothing while `busy` (each checks `defaultPrevented`); a `close` event calls
  `onClose`; a click whose target is the dialog element calls `onClose` only when neither `dirty` nor `busy`, a click
  inside the frame never does; "Close" calls `onClose` and is disabled while `busy`; unmount focuses
  `returnFocusTo.current`, and calls `focusFallback` instead when that element was removed or is disabled; a new
  `title` prop after mount does not change the heading; `focusFallback` is not called when the
  fallback target (a stub title element) is no longer connected; Enter in the first field submits through the
  `type="submit"` button in `actions` that points at the form with `form={id}`, and no other button in the action row
  is a submit button; the alert element exists while empty (not `display: none`). In `frontend/packages/tokens/test/contrast.test.ts` (design
  D7): text on "dialog surface over its backdrop" also checks `accent-2` and `accent-hi` (the colour of
  `.fleet-link`, `.customers-link`, `.contracts-link`, `.billing-link`);
  a new surface "control over the dialog surface" checks `ink`, `ink-2`, `muted`, `accent-2` and `ink-disabled`; the
  inner focus ring pair `--color-focus` over `--color-paper-2` reaches 3:1. Scenarios: `ui-dialog` "Named by its title", "First field",
  "Dialog without fields", "Dismissed", "Title does not change" (unit level); `accessibility` "Text contrast tokens
  reach 5:1". Verify: red under `pnpm -C frontend --filter @erp/ui test`; the tokens test is green or red as the
  colours decide (red goes to the owner before 1.3)
- [x] 1.3 [sonnet] Design D1, D2, D4, D7, D8: `packages/ui/src/Dialog.tsx`, `export { Dialog } from
  './Dialog.tsx';` in `src/index.ts`, `"@erp/icons": "workspace:*"` in `packages/ui/package.json` and
  `pnpm-lock.yaml`, and in `packages/tokens/base.css` the `.ui-dialog*` rules, `scrollbar-gutter: stable` on `html`,
  the `:has()` scroll lock and the keyframes. Docs: new `docs/adr/0019-action-forms-in-dialogs.md` with Status
  "Proposed" (Context, Decision, Consequences: action forms on detail screens open in the shared `Dialog`, create
  flows stay pages, closing rules, confirmation as a step, errors in the dialog, the dialog follows its screen, unique
  button names, and that the dialog rows of ADR 0007's token matrix grow as in design D7, without editing ADR 0007),
  a "Dialogs" paragraph in the frontend part of `docs/architecture.md`, and in `docs/accessibility.md` the dialog
  bullet under "Screen readers", the "Limits" sentence of the contrast helpers (the token matrix covers the dialog
  surface, controls on it, `accent-2`, links and focus) and manual check 7 rewritten for the shared dialog (focus in,
  Close, Escape, backdrop when untouched, focus back to the opener, heading after success, Back on the confirmation
  step). Verify: `pnpm -C frontend --filter @erp/ui test` and `--filter @erp/tokens test` green,
  `pnpm -C frontend typecheck`, `pnpm -C frontend lint`, `pnpm -C frontend install --frozen-lockfile` succeeds, and
  `docker build -f infra/docker/frontend-app.Dockerfile --build-arg APP=shell .` and the same with
  `APP=billing --build-arg APP_DIR=remotes/billing` build (the Dockerfile runs `pnpm install --frozen-lockfile`). The CSS is not checked in a browser until group 2
  (design D7)

## 2. Fleet

- [x] 2.1 [sonnet][tester] From the `fleet-ui`, `ui-dialog` and `accessibility` deltas. Vitest in
  `remotes/fleet/test/`: `detail.test.tsx` (allowed moves incl. "Record mileage"; mileage dialog: save, the limits
  12000 = current and 2,000,000 accepted, 2,000,001 and below current rejected, double click, 5xx and 409 in the
  dialog, a fresh dialog after Escape, focus on the heading and "Mileage recorded" after save), `return.test.tsx`
  (dialog "Record return", "Continue", confirmation text, the confirmation stays with disabled buttons while the
  request is pending and returns to the fields on failure, "Back" and Escape keep values and focus "Continue",
  422/400 on the form step with focus on the named field, 403 and 5xx with focus on "Continue", 409 in the dialog,
  focus on the heading after success when "Record return" is gone), and in `detail.test.tsx` the same 5xx twice in a
  row in the mileage dialog empties the dialog alert while the second request runs and shows the message again,
  `motion.test.tsx`, `roles.test.tsx`, `status-cue.test.tsx`, `return-follow.test.tsx` and `helpers.tsx` where they
  fill the inline forms. Playwright in `remotes/fleet/e2e/`: `fleet.spec.ts` (return flows open the dialog and press
  "Continue"/"Confirm"), `status-cue.spec.ts` and `motion.spec.ts` where they record mileage, `audit.spec.ts` (new
  states: "Record mileage" open, invalid, 409; "Record return" with two and 10 lines, invalid, confirmation step,
  422; each dialog state at 1280×800 and 320×800; the sell dialog keeps its tests), new `dialog.spec.ts` per design
  D10 (`ui-dialog` "Focus stays inside", "Page behind is out of reach" with `elementFromPoint` and an unchanged URL,
  "Escape discards", "Backdrop closes an untouched dialog", "Backdrop keeps a dialog with typed values", "Nothing
  closes it while sending" with a held route, one Escape press, then release, "Success after the opener is gone",
  "Desktop", "Long content", "Error visible in long content" (also: the bottom edge of the action row is inside
  the 320×800 viewport with 10 damage lines), "No layout shift" with `--hide-scrollbars` removed from
  the launch args, on a page with and one without a scrollbar, "Reduced motion", "Motion allowed").
  `frontend/stack-e2e/e2e/stack.spec.ts`: the return step presses "Record return", fills the dialog, "Continue",
  "Confirm". Verify: red under `pnpm -C frontend --filter fleet test` and, with port 3000 free,
  `pnpm -C frontend --filter fleet test:e2e`
- [x] 2.2 [sonnet] Design D3, D4, D5, D6, D9 (Fleet): sell dialog, new `MileageDialog.tsx`, `ReturnForm` with its own
  `Dialog` and the step; screen message routing and the offered check; delete `SellDialog`, `ReturnForm`'s
  `ConfirmDialog`, the inline `fleet-reading` form and `.fleet-dialog*` rules in `fleet.css`. Docs:
  `docs/modules/fleet.md` (detail row of the screens table, "Return form" paragraph with "Continue", the
  confirmation step and "Back", accessibility bullets: dialog focus, errors in the dialog), in `docs/accessibility.md`
  the sentence "Layout checks … run on the full state of each screen" also names each open-dialog state at 1280 and
  320 px (it has no per-state list; this is the only line to change), and ADR 0019 Status set to "Accepted, {date}"
  once this group's e2e is green (the first real-browser check of the CSS). Verify: `scripts/test-affected.sh`
  (fleet and `@erp/ui` green, no test file edited), `pnpm -C frontend lint`, `pnpm -C frontend typecheck`, with port
  3000 free `pnpm -C frontend --filter fleet test:e2e` green and
  `git grep -n "ConfirmDialog\|SellDialog\|fleet-dialog" frontend/remotes/fleet` empty

## 3. Billing

- [x] 3.1 [sonnet][tester] From the `billing-ui`, `ui-dialog`, `accessibility` and `ui-screenshots` deltas, all name
  queries `{ exact: true }` where names share a prefix ("Issue" and "Issue credit note", "Cancel"). Vitest in
  `remotes/billing/test/`: `payment.test.tsx`, `waiver.test.tsx`, `credit-note.test.tsx`, `final.test.tsx`,
  `detail.test.tsx` and `helpers.tsx` (openers, "Save"/"Continue"/"Back", the confirmation staying while sending and
  falling back to the fields on failure, errors inside the dialog, 409 still offered vs. no longer offered, the
  untouched "Amount" following the reload, a retyped original following it too, an edited one staying, focus on
  "Continue"/"Save" after 403 and 5xx and on the field after 422, focus on the heading and the status text after
  success, "Record payment" reopening with the new outstanding). Playwright in `remotes/billing/e2e/`:
  `billing.spec.ts`, `support.ts`, `audit.spec.ts` (payment dialog open and after 403/409/422; waiver and credit-note
  dialogs on the form step, after blank or wrong fields, on the confirmation step, after 403/409/422; each dialog
  state at 1280×800 and 320×800), new `dialog.spec.ts` (`ui-dialog` "First field", "Prefilled values count as
  untouched", "Phone" at 390×844 and 320×800, "Scrolling over the backdrop", "Not allowed", "Changed meanwhile, still
  offered", "Changed meanwhile, no longer offered", "Confirm sends", "Back keeps the values", "Confirmation stays while
  sending", "Invalid input never reaches the confirmation"). Verify: red under
  `pnpm -C frontend --filter billing test` and, with port 3000 free, `pnpm -C frontend --filter billing test:e2e`
- [x] 3.2 [sonnet] Design D3, D4, D5, D6, D9 (Billing): payment, waiver and credit-note forms with their own
  `Dialog`; message routing and the offered check in `InvoiceView`; delete both `ConfirmDialog`s and
  `.billing-dialog*` rules in `billing.css`; `frontend/screenshots/capture.mjs` opens "Record payment", checks
  "Payment date", closes it before the `invoice-overdue` shot (`ui-screenshots` delta). Docs:
  `docs/modules/billing.md` (detail row, the payment, waiver and credit-note paragraphs: openers, dialog buttons,
  confirmation step, errors in the dialog, focus after success, the untouched amount after a 409) and the billing
  sentence of the dialog bullet in `docs/accessibility.md`; the audited-states wording from 2.2 needs no change.
  Verify: `scripts/test-affected.sh` (billing green, no test file edited), `pnpm -C frontend lint`,
  `pnpm -C frontend typecheck`, with port 3000 free `pnpm -C frontend --filter billing test:e2e` green,
  `pnpm -C frontend screenshots` exits 0 (then `git checkout -- docs/screenshots`), and
  `git grep -n "ConfirmDialog\|billing-dialog" frontend/remotes/billing` empty

## 4. Contracts

- [x] 4.1 [sonnet][tester] From the `contracts-ui`, `ui-dialog` and `accessibility` deltas. Vitest in
  `remotes/contracts/test/`: `detail.test.tsx`, `sign.test.tsx`, `return.test.tsx` and `helpers.tsx` where they cancel
  (opener, "Reason", "Confirm", "Keep contract" and Escape, blank reason, 403 and 422 inside the dialog, 409 still
  offered and no longer offered, the signing poll cancelling the contract while the "Cancel contract" dialog is open
  ("Action gone after a poll"), the title staying "Cancel draft" after a reload ("Title does not change"), focus and
  "Contract cancelled" after success, Enter in "Reason" sends nothing ("Enter does not cancel")). The tester checks
  that no existing contracts test or `stack.spec.ts` step presses Enter to submit a cancel, and changes any that do to
  "Confirm". Playwright: `remotes/contracts/e2e/contracts.spec.ts` and `audit.spec.ts`
  ("Cancel draft" dialog open, after a blank reason, after 403/409/422; at 1280×800 and 320×800).
  `frontend/stack-e2e/e2e/stack.spec.ts`: both cancel steps press "Cancel draft" or "Cancel contract", fill
  "Reason" and press "Confirm". Verify: red under `pnpm -C frontend --filter contracts test` and, with port 3000
  free, `pnpm -C frontend --filter contracts test:e2e`
- [x] 4.2 [sonnet] Design D4, D5, D6, D9 (Contracts): `CancelForm` with its own `Dialog`, message routing and the
  offered check after every load and poll. Docs: `docs/modules/contracts.md` (detail row: cancel opens a dialog with
  Reason, "Keep contract", "Confirm"; Enter in Reason no longer cancels, only "Confirm" does; it closes when a poll
  removes the action). Verify:
  `scripts/test-affected.sh` (contracts green, no test file edited), `pnpm -C frontend lint`,
  `pnpm -C frontend typecheck`, with port 3000 free `pnpm -C frontend --filter contracts test:e2e` green

## 5. Customers

- [x] 5.1 [sonnet][tester] From the `customers-ui`, `ui-icons`, `ui-dialog` and `accessibility` deltas. Vitest in
  `remotes/customers/test/`: `applications.test.tsx`, `detail.test.tsx` and `icons.test.tsx` ("Decide" with `check`,
  dialog "Decide application", "Approve" and "Reject" with their icons, blank reason, 409 still in review vs. decided,
  focus on the heading after a decision, no "Decide" for `sales`). Playwright:
  `remotes/customers/e2e/applications.spec.ts` and `audit.spec.ts` (dialog open, after a blank reason, after 409; at
  1280×800 and 320×800). `frontend/stack-e2e/e2e/stack.spec.ts`: both approve steps become "Decide", then "Reason"
  in the dialog, then "Approve" in the dialog. Verify: red under `pnpm -C frontend --filter customers test` and, with
  port 3000 free, `pnpm -C frontend --filter customers test:e2e`
- [x] 5.2 [sonnet] Design D4, D5, D6, D9 (Customers): "Decide" opener and `DecisionForm` with its own `Dialog`,
  message routing and the offered check. Docs: `docs/modules/customers.md` (application detail: "Decide" opens the
  decision dialog). Verify: `scripts/test-affected.sh` (customers green, no test file edited),
  `pnpm -C frontend lint`, `pnpm -C frontend typecheck`, with port 3000 free `pnpm -C frontend --filter customers
  test:e2e` green

## 6. Checks

- [ ] 6.1 [orchestrator] Final checks: `scripts/test-affected.sh --full`, `pnpm -C frontend lint`,
  `pnpm -C frontend typecheck`, `pnpm -C frontend test:e2e` (every `audit.spec.ts`, both `dialog.spec.ts`,
  `shell/e2e/backdrop.spec.ts` and the screenshot test green; then `git checkout -- docs/screenshots`),
  `scripts/infra.test.sh --app` (stack e2e through the dialogs, the app images built with the new lockfile),
  `openspec validate adopt-form-dialogs --strict`, and
  `git grep -n "ConfirmDialog\|SellDialog\|fleet-dialog\|billing-dialog" frontend/remotes` empty. By hand at 390 px
  in Chromium device mode: open each of the eight dialogs once and check the sheet, the sticky action row and the
  keyboard path (no iOS device check, design Risks). Verify: all green, results noted under this task
  Results 2026-12-02: `test-affected --full` rc 0 (all e2e incl. every audit and dialog spec), `infra.test.sh --app` rc 0
  (67 PASS, stack e2e through the dialogs), lint and typecheck rc 0, validate valid, the grep is empty. Security review
  OK (alerts show mapped copy or the services' problem detail, as before). Pending: the manual 390 px pass (owner, at
  the end).

## Workflow follow-up

- `add-vehicle-swap` builds its swap form on `Dialog` from `@erp/ui` and follows ADR 0019.
- Screenshots and README refresh after development (owner's deferred task); `invoice-overdue.png` changes.
- Push `adopt-form-dialogs` and open a PR into `main`. The owner merges.
- Archive the change after merge.
