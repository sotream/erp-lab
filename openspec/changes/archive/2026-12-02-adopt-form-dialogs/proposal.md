## Why

Every action form on a detail page is inline: it pushes the facts and tables down, sits open even when nobody wants to
act, and on a phone the form and its confirmation dialog fight for the same narrow column. Fleet and Billing also carry
three copies of the same hand-rolled confirmation `<dialog>`. The owner wants the forms in modals that work on a phone
and on a desktop. `add-vehicle-swap` lands next and needs the same dialog for its swap form.

## What Changes

- **One shared dialog in `@erp/ui`.** A modal dialog on the native `<dialog>` element: a title that names it, a
  "Close" button, Escape, a click on the backdrop, focus that moves in on open and back to the opener on close, a
  page that does not scroll underneath, and motion that respects reduced motion. Centred with a capped width on wide
  screens; a bottom sheet with a sticky action row and safe-area padding at 640 px and narrower. Tokens only.
- **Closing rules.** Escape, "Close" and "Cancel" always close and discard what was typed. A click on the backdrop
  closes only a dialog with nothing typed. Nothing closes a dialog while its request runs.
- **Confirmation as a step, not a second dialog.** Forms that confirm today (return, waiver, credit note) show the
  same confirmation text as a second step inside the same dialog, with "Back" and the confirming button. Escape on
  that step goes back to the form with the values kept.
- **Errors stay in the dialog.** Field errors and the alert for 403, 409 and 5xx show inside the open dialog, which
  keeps the typed values. When a reload or poll removes the action, the dialog closes and the page alert says why. A success closes the dialog, announces the result and moves focus to the screen heading.
- **Forms that move into dialogs** (each opened by a button with the name the action has today):

  | Screen | Opener | Dialog | Inside |
  | --- | --- | --- | --- |
  | Fleet vehicle detail | "Mark as sold" | "Mark this vehicle as sold?" | "Cancel", "Confirm"; already a dialog, now the shared one |
  | Fleet vehicle detail | "Record mileage" | "Record mileage" | "Mileage reading"; "Cancel", "Save" |
  | Fleet vehicle detail | "Record return" | "Record return" | odometer, damage lines, total; "Cancel", "Continue", then the confirmation with "Back", "Confirm" |
  | Billing invoice detail | "Record payment" | "Record payment" | "Amount", "Payment date"; "Cancel", "Save" |
  | Billing invoice detail | "Waive late fees" | "Waive late fees" | "Reason"; "Cancel", "Continue", then "Back", "Waive fees" |
  | Billing invoice detail | "Issue credit note" | "Issue credit note" | "Amount", "Reason"; "Cancel", "Continue", then "Back", "Issue" |
  | Contracts detail | "Cancel draft" / "Cancel contract" | same as the opener | "Reason"; "Keep contract", "Confirm" |
  | Customers application detail | "Decide" | "Decide application" | "Reason"; "Cancel", "Reject", "Approve" |

  Status moves ("Send to service", "Return to stock") and "Sign contract" stay single buttons: they have no fields.
  The local `ConfirmDialog` copies in Fleet `ReturnForm.tsx`, Billing `WaiverForm.tsx` and `CreditNoteForm.tsx`, and
  Fleet's `SellDialog`, are deleted with their `.fleet-dialog` and `.billing-dialog` styles.
- **BREAKING (tests only):** unit and e2e tests that fill an inline form now open its dialog first, and the submit
  buttons inside dialogs have new names ("Save", "Continue", "Confirm") so they never share a name with their opener.
- The screenshot command opens "Record payment" to check the payment date, then closes it before the shot.

## Non-goals

- Full-page create flows stay pages: Fleet "Register a vehicle", Customers "Register customer" and "New application",
  Contracts "Calculator" and "Prepare contract". They are the screen's whole purpose and already work at 320 px.
- No new screenshots and no README change (owner: refreshed once after development).
- No exit animation, no drag-to-dismiss on the sheet, no nested dialogs, no keeping a draft after a dialog closes.
- No `viewport-fit=cover` in the entry pages: the sheet pads for the safe area only where the browser reports one.

## Capabilities

### New Capabilities

- `ui-dialog`: the shared modal dialog: naming, opening and closing rules, focus, confirmation step, errors inside the
  dialog, wide and narrow layout, scroll lock and motion.

### Modified Capabilities

- `fleet-ui`: the mileage reading and the return form open in dialogs; the return confirmation becomes a step.
- `billing-ui`: payment, waiver and credit-note forms open in dialogs; the confirmations become steps.
- `contracts-ui`: cancelling a draft or contract happens in a dialog.
- `customers-ui`: the decision on an application happens in a dialog opened by "Decide".
- `accessibility`: dialog states join the audited Fleet, Customers, Contracts and Billing states; an open dialog shows
  errors of its action in its own alert region.
- `ui-icons`: "Decide" shows an icon; "Approve" and "Reject" keep theirs inside the dialog.
- `ui-screenshots`: the overdue invoice shows the action buttons, and the payment date is checked in the payment dialog.

## Impact

- `frontend/packages/ui`: new `Dialog`, export, tests, a dependency on `@erp/icons` (already an MF singleton).
- `frontend/packages/tokens/base.css`: the dialog styles (loaded by the shell and by every remote standalone).
- `frontend/remotes/fleet/src` (`Detail`, new `MileageDialog`, `ReturnPanel`, `ReturnForm`, `fleet.css`), `remotes/billing/src`
  (`Detail`, `PaymentForm`, `WaiverForm`, `CreditNoteForm`, `billing.css`), `remotes/contracts/src/Detail.tsx`,
  `remotes/customers/src/ApplicationDetail.tsx`, `frontend/screenshots/capture.mjs`.
- Tests: Vitest of the four remotes and `@erp/ui`, Playwright `e2e/` of the four remotes, `frontend/stack-e2e`.
- Docs: `docs/architecture.md`, `docs/accessibility.md`, `docs/modules/{fleet,billing,contracts,customers}.md`, new
  ADR 0019.
- `.claude/rules/frontend.md`: one line allowing a dialog its own alert region (owner-approved).
- `scrollbar-gutter: stable` on `html` for every page.
- No backend, API or gateway change.
