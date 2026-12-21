# ADR 0019: Action forms in dialogs

Status: Accepted, 2026-12-01

## Context

Action forms on detail screens (record mileage, payment, waiver, credit note, cancel, decide) were inline panels that
pushed the page around, and three remotes each kept a private confirmation `<dialog>` with its own styles and focus
handling. The change `adopt-form-dialogs` replaces them with one shared `Dialog` in `@erp/ui`.

## Decision

- **Action forms on detail screens open in the shared `Dialog`** (native `<dialog>`, `showModal()`). **Create flows
  stay pages**: they are a whole screen of work, not an action on one.
- **Closing rules.** Escape, "Close" and "Cancel" close (except while a request runs) and discard typed values.
  A backdrop click closes only an untouched (not dirty) dialog. While a request runs nothing closes.
- **Confirmation is a step inside the same dialog**, not a nested one. Escape and "Back" step back to the fields.
- **Errors stay in the dialog**: one `role="alert"` paragraph above the buttons, always rendered. Field errors keep
  `aria-invalid` and `aria-describedby`.
- **The dialog follows its screen.** After a reload or poll, if the action is no longer offered the dialog closes and
  the message moves to the page alert. The title is frozen at open. After success the screen focuses its heading.
- **Button names are unique**: openers keep their names; inside the dialog the buttons are "Save", "Continue",
  "Confirm" and so on, so a role query never matches both an opener and a dialog button.
- **Styles live in `@erp/tokens/base.css`** (`.ui-dialog*`), with a permanent `scrollbar-gutter: stable` on `html`.
  `@erp/ui` depends on `@erp/icons` for the close button.
- **ADR 0007's token matrix grows** as in design D7: the dialog rows now also cover `accent-2`, `accent-hi` (links),
  `ink-disabled` on controls on the dialog surface, and the focus ring pair over `--color-paper-2`. ADR 0007 is
  accepted and is not edited.

## Consequences

- One behaviour on every screen; remotes drop `.fleet-dialog` and `.billing-dialog`.
- Escape can discard typed values; the backdrop is protected instead. A draft store is the answer if that hurts.
- Pages reserve the scrollbar gutter on systems with classic scrollbars.
- Chromium lets a second Escape through while a request runs; the request still completes and its outcome lands in
  the page.
- The CSS is checked in a real browser only once a remote adopts the dialog.
