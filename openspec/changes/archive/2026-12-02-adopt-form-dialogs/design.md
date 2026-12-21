## Context

See proposal.md for the why and the list of forms that move. Current state the decisions build on:

- Three local confirmation dialogs exist: `ConfirmDialog` in `remotes/fleet/src/ReturnForm.tsx`,
  `remotes/billing/src/WaiverForm.tsx` and `remotes/billing/src/CreditNoteForm.tsx`, plus `SellDialog` in
  `remotes/fleet/src/Detail.tsx`. Each mounts a `<dialog>`, calls `showModal()` in an effect and reports `close`.
  Styles are `.fleet-dialog` and `.billing-dialog` (opaque `--color-paper-2`, `--color-rule` border,
  `--radius-card`, backdrop `--color-shade` at 60 %). The token contrast test already checks text on "the dialog
  surface over its backdrop".
- Inline action forms: Fleet mileage reading (`Detail.tsx`), Fleet `ReturnForm` (already behind a "Record return"
  button in `ReturnPanel.tsx`), Billing `PaymentForm`, `WaiverForm`, `CreditNoteForm` (rendered by `Detail.tsx`
  through the `form` prop of `Loaded`), Contracts `CancelForm` (`Detail.tsx`), Customers `DecisionForm`
  (`ApplicationDetail.tsx`). Customers `Detail.tsx` has no form.
- `@erp/ui` holds `useScreenTitle`, `useOverflow`, `TableRegion`, `Facts`; it has no CSS and no dependency on
  `@erp/icons`. Both packages are MF singletons in the shell and every remote. Global CSS is
  `@erp/tokens/base.css`, imported by `shell.css` and by each remote's standalone `bootstrap.tsx`; `@erp/ui`'s
  `TableRegion` already relies on its `.visually-hidden`.
- Every remote's Vitest setup already stubs `showModal`/`close` for jsdom. Playwright's role queries treat only the
  `inert` attribute as hidden, not the inertness a modal dialog gives the page, so an opener and a dialog button with
  the same name both match.
- Motion convention: keyframes with `--dur-short` and `--ease-out`, switched off under
  `@media (prefers-reduced-motion: reduce)`; `base.css` also shortens all animations under reduced motion.
- Narrow breakpoint in `base.css`: `max-width: 40rem` (640 px), which is also the 200 % zoom width of the audit.

## Goals / Non-Goals

**Goals:**

- One `Dialog` that every remote uses, including `add-vehicle-swap` next.
- Same behaviour on every screen: names, focus, closing, confirmation, errors.
- No new runtime dependency; the browser's `<dialog>` does the modality.

**Non-Goals:**

- A general-purpose overlay kit (drawers, popovers, toasts), exit animations, drag-to-dismiss, nested dialogs.
- Moving remote form and button CSS into `@erp/ui`. Fields inside a dialog keep their remote classes.
- Saving a draft across close and reopen.

## Decisions

### D1. `Dialog` in `@erp/ui`: native `<dialog>`, mounted means open, rendered by each form

```ts
Dialog(props: {
  title: string;                              // visible h2, names the dialog; frozen at mount (D6)
  onClose: () => void;                        // Escape, "Close", backdrop; the screen unmounts the form
  returnFocusTo: RefObject<HTMLElement | null>; // the opener, captured from the click (D4)
  focusFallback: () => void;                  // the screen's focusTitle, when the opener is gone or disabled
  busy?: boolean;                             // request running (React state, not a ref): nothing closes
  dirty?: boolean;                            // a field differs from its initial value: backdrop does not close
  onBack?: () => void;                        // set on a confirmation step: Escape calls it instead of onClose
  alert?: string;                             // the dialog's error message (D6), rendered in the action row
  actions: ReactNode;                         // the buttons of the action row
  children: ReactNode;                        // fields or confirmation text
})
```

```html
<dialog class="ui-dialog" aria-labelledby="{id}">
  <div class="ui-dialog-frame">                  <!-- the scroll container, carries padding and border -->
    <header class="ui-dialog-head"><h2 id="{id}">{title}</h2><button class="ui-dialog-close">…Close</button></header>
    <div class="ui-dialog-body">{children}</div>
    <div class="ui-dialog-actions">              <!-- sticky; alert sits directly above the buttons -->
      <p role="alert" class="ui-dialog-alert">{alert}</p>{actions}
    </div>
  </div>
</dialog>
```

Each action form renders its own `<Dialog>` and owns `busy` (a `useState` flag set around its request; the existing
`useRef` guards against double submits stay next to it), `dirty`, `onBack` and `alert`. A screen renders
`{open && <PaymentForm … onClose={close} returnFocusTo={opener} focusFallback={focusTitle} />}`, so a form's state
dies with the dialog and reopening starts fresh. The fields sit in a `<form id={useId()} noValidate>` passed as
`children`; the one submit button in `actions` ("Save" or "Continue") is `type="submit"` and points at it with
`form={id}`, so Enter in a field submits and the action row can live outside the form in the sticky footer. Every
other button ("Cancel", "Keep contract", "Back", "Confirm", "Waive fees", "Issue", "Approve", "Reject", "Close") is
`type="button"`, so Enter never confirms an irreversible step or picks a decision; dialogs without a "Save" or
"Continue" (sell, cancel contract, decide) have no submit button.

Mount: a layout effect calls `showModal()` guarded by `if (!dialog.open)`, so React StrictMode's second effect run
does not throw. One close path: the screen unmounts the form.

- `cancel` event (Escape): `preventDefault()`, then nothing if `busy`, `onBack()` if set, else `onClose()`.
- `close` event (the browser closed it anyway, see Risks): `onClose()`.
- Click with `event.target === dialog`: the dialog has no padding and the frame fills it, so only a backdrop click
  targets the dialog element. Closes when neither `busy` nor `dirty`.
- "Close": `onClose()`, disabled while `busy`. The dismiss button in `actions` ("Cancel", "Keep contract") calls the
  same `onClose` and is disabled while `busy`; "Back" calls `onBack`.

Alternatives: the `closedby` attribute (light dismiss natively, but not in Safari yet, and it cannot express
"dirty"); a portal with a focus-trap library (a dependency for what `<dialog>` does); a controlled `open` prop
(two sources of truth, and a closed dialog would keep its form state); the screen rendering `Dialog` around the form
(the screen would need the form's `busy`, `dirty` and step lifted up).

### D2. Closing rules: explicit gestures always close, the backdrop only when clean, nothing while sending

Escape, "Close" and "Cancel" are deliberate: they close and discard, even with typed values, because a dialog the
user cannot leave with Escape is worse than retyping one field. A backdrop click is the gesture most often made by
accident (a tap just above a bottom sheet, a click meant for the page), so it closes only an untouched dialog, where
nothing is lost. While the request runs nothing closes, because the answer (field errors on 422, the alert on
403/409) needs the dialog to land in. One definition for every form: `dirty = fields.some(f => f.value !== f.currentInitial)`, where `currentInitial` is
the value the field would show if the dialog opened now (empty, or the prefill from the current props). A prefilled
payment dialog is clean until edited, and retyping the original value makes it clean again.

Alternatives: block Escape when dirty too (traps keyboard users, and Chromium lets a second Escape through anyway);
always allow the backdrop (loses ten typed damage lines on a stray tap); ask "Discard changes?" (a nested dialog,
which the proposal rules out).

### D3. Confirmation is a step inside the same dialog

Return, waiver and credit note keep their confirmation text, but as a second step: the form holds a `confirming`
flag; when set it renders the text (a `<p tabIndex={-1}>` that receives focus) and the action row "Back" + the
confirming button, and passes `onBack` to `Dialog` so Escape steps back. "Back" restores the fields and focuses
"Continue". `confirming` stays true while the confirmed request runs (the step shows with its buttons disabled
through `busy`) and drops to false only when it fails, so the error lands on the fields. Today's `ReturnForm`,
`WaiverForm` and `CreditNoteForm` reset it before sending; that changes. After any failure focus moves to the first
invalid field on a field error, otherwise to the form's primary button ("Continue" or "Save"; in a dialog without one,
the button that sent), so focus never drops to the body when the confirmation step unmounts. Fleet "Mark as sold" has no
fields, so it stays a one-step dialog ("Cancel", "Confirm").

Why not a nested dialog: two dialogs would share the title the audit spec names ("Waive late fees"), two stacked
sheets on a phone hide the form the user is confirming, and nested modals need a second focus return. Keeping the
step in one dialog also keeps a single `busy` state.

### D4. Focus

- In: after `showModal()` the component focuses the first `input, select, textarea` in the body, else the first
  enabled button in the body or the action row ("Cancel" in the sell dialog). "Close" is never the first stop, though
  Shift+Tab reaches it.
- Opener: the screen stores `event.currentTarget` of the opener's click in a ref and passes it as `returnFocusTo`.
  `document.activeElement` is not used: Safari does not focus a clicked button, so it would be `body`. The ref is
  written in the click handler only, so StrictMode's double effects cannot overwrite it.
- Back after a dismissal: `Dialog`'s unmount cleanup focuses `returnFocusTo.current` if it is connected and not
  disabled, else calls `focusFallback()` (the screen's `focusTitle`). `focusFallback` does nothing when the screen's
  title ref is no longer connected (the whole screen unmounted, e.g. a navigation), so a leaving screen never steals
  focus from the next one.
- After success the screen calls `focusTitle()` itself, from an effect keyed on a success counter (the pattern of
  Billing's `tick`), for all eight dialogs. This matters where the opener disappears with the success ("Record
  return" becomes the return panel, "Waive late fees", "Cancel draft", "Decide" and a settled "Record payment" are
  no longer offered): there the cleanup already falls back to the heading. Where the opener stays ("Record mileage",
  a partial payment), the cleanup focuses the opener first and the success effect then moves focus to the heading;
  React flushes passive unmount cleanups before the passive effects of the same commit, and the Vitest cases of each
  remote assert the heading has focus after success.
- Status text after success is set no earlier than the commit that removes the dialog (in that commit or in the
  success effect after it), so screen readers that ignore live regions behind a modal still announce it. Billing sets
  it in the removing commit, which keeps its tests free of effect timing.

### D5. Button names never repeat between opener and dialog

Openers keep the names the actions have today ("Record payment", "Waive late fees", "Issue credit note", "Record
return", "Cancel draft", "Cancel contract", "Mark as sold") plus the new "Record mileage" and "Decide". Inside a
dialog the commit buttons are "Save" (one-step forms), "Continue" (forms with a confirmation step), the existing
confirming names ("Confirm", "Waive fees", "Issue"), and "Approve"/"Reject". The Contracts dismiss reads "Keep
contract" so it does not sit as "Cancel" next to a destructive "Confirm" in a dialog titled "Cancel draft". Openers
keep their current icons; "Decide" shows `check`.

### D6. Errors stay in the dialog; the dialog follows the screen

The dialog has one `role="alert"` paragraph, `.ui-dialog-alert`, inside the sticky action row directly above the
buttons, so it is visible even when the content is scrolled to the top. It is always rendered, so the live region
exists before the message arrives and is announced; it is never `display: none`. Empty, it has no border, padding or
margin (`.ui-dialog-alert:not(:empty)` gets them), so it takes no space. Field errors
keep `aria-invalid`/`aria-describedby` on the fields. It has no glass: an opaque border box in `--color-accent-2`
like the forms' error boxes today, on the dialog surface.

Each screen keeps one message state for errors of the open dialog and routes every existing path to it while a dialog
is open: Fleet `fail()` (today `setNotice`), Billing `onAlert` and `onStale`, Contracts `onStale` and the
`CancelForm` alert, Customers `onStale` and the `DecisionForm` alert. The form reads it as its `alert` prop. Every form, `MileageDialog` included, clears this message at the start of each
request, so a second identical error empties and refills the region and is announced again.

Offered or not: each screen already has the condition that renders an opener (`offered(view)`, e.g. Billing
`hasRole && ['ISSUED','OVERDUE'].includes(status)`). After any reload or poll, not only a 409 (Contracts' signing
poll, Fleet's return poll, a 409 reload), the screen checks in render or an effect: `dialog && !offered(view)` closes
the dialog and moves the message state to the page alert (the screen's stale text when there is none). If still
offered, the dialog stays; its next request reads the reloaded version from props.

The title is frozen at open: `Dialog` keeps the first `title` it received (Contracts' label can switch from "Cancel
draft" to "Cancel contract" when a poll changes the status while the action is still offered).

Payment after a 409: while "Amount" is not dirty (D2 definition) it follows the reloaded outstanding amount; once
dirty it keeps the typed value. Retyping the original outstanding makes it clean again, so it then follows the next
reload (`billing-ui` "Untouched amount follows the reload").

404: the screen switches to its not-found view, which unmounts the form and its dialog; the cleanup falls back to the
heading.

### D7. Styles in `base.css`, one set for all remotes

`.ui-dialog`, `.ui-dialog-frame`, `.ui-dialog-head`, `.ui-dialog-close`, `.ui-dialog-body`, `.ui-dialog-actions` and
`.ui-dialog-alert` go into `@erp/tokens/base.css`, which the shell and every standalone remote already load. A
per-remote `prefix` (as `TableRegion` has) would copy the sheet and the animation four times for identical rules.

- `.ui-dialog` resets the UA box: `padding: 0; border: 0; overflow: hidden; background: transparent;
  max-width: none; max-height: none` (the UA caps both at `100% - 2em - 6px`, which would leave a gap under the
  sheet), so the backdrop-click test in D1 holds and nothing scrolls but the frame. `::backdrop` is `--color-shade` at 60 %.
- `.ui-dialog-frame` is the surface and the scroll container: `--color-paper-2`, `1px solid --color-rule`,
  `--radius-card`, `overflow: auto`, `max-height` as below, padding `--space-lg` on top and sides and none at the
  bottom, so no strip shows under the sticky row.
- Wide (> 40rem): dialog centred by the UA's `margin: auto`, `width: min(36rem, 100% - 2 * var(--space-lg))`; frame
  `max-height: calc(100dvh - 2 * var(--space-xl))`.
- Narrow (≤ 40rem): dialog `inset: 0; margin: auto 0 0; width: 100%`; frame `max-height: 100dvh`, top corners
  rounded, no bottom border or radius.
- Action row: `position: sticky; bottom: 0`, background `--color-paper-2`, padding `--space-sm` top and
  `max(var(--space-lg), env(safe-area-inset-bottom))` bottom (narrow; `--space-lg` wide), buttons in a wrapping flex
  row aligned to the end, growing to share the row when narrow. Buttons keep the remote classes. The row is capped
  at `max-height: 50dvh` with its own `overflow: auto`, so on a viewport only 320 px tall a long alert plus wrapped
  buttons cannot push the fields out of reach. Because `overflow: auto` clips, the row gets inline and top padding
  of at least 6px (2px outline plus 4px focus shadow) with a matching negative inline margin, so focus rings on its
  buttons stay fully visible. No
  `viewport-fit=cover`: without it the browser reports a zero inset and keeps content clear of the home bar.
- Scroll lock: `:root:has(.ui-dialog[open]) { overflow: hidden; }`, plus `scrollbar-gutter: stable` on `html`
  permanently, so the page never shifts sideways when the scrollbar goes away or comes back. On systems with classic
  scrollbars every page now reserves the gutter, even without a scrollbar; overlay scrollbars (macOS default) are
  unaffected.
- Close button: 2.5rem square (target size), transparent, `--color-ink`, focus ring from `:focus-visible`.
- Motion: `.ui-dialog[open] { animation: ui-dialog-in var(--dur-short) var(--ease-out); }` (opacity 0 and
  `translateY(var(--space-xs))` to rest); narrow uses `ui-sheet-in` (`translateY(100%)` to rest);
  `@media (prefers-reduced-motion: reduce) { .ui-dialog[open] { animation: none; } }`. No exit animation.
- Forced colours: the frame's 1px border is painted by the system.

The remotes drop `.fleet-dialog` and `.billing-dialog`. A form inside a dialog drops its `*-panel` class and its
`*-error-box` glass (glass inside an opaque dialog adds nothing and is not in the contrast matrix).

Contrast at token level: the token test gains the dialog surface and "control over the dialog surface" for every
text token used inside a dialog: `ink`, `ink-2`, `muted`, `accent-2` (error text and box), `accent-hi` (the
`.fleet-link`, `.customers-link`, `.contracts-link` and `.billing-link` colour; hover is `ink`), and `ink-disabled` on
the control; the inner focus ring pair `--color-focus` over `--color-paper-2` (3:1); `accent-ink` on the
primary (accent) fill is already checked and independent of the surface. ADR 0007 and `docs/accessibility.md` say
the rendered helper does not see the `::backdrop` and "the token matrix covers the dialog"; that stays true and now
names these rows. ADR 0007 is accepted, so it is not edited (docs rule): ADR 0019 records that its dialog row grows,
and `docs/accessibility.md` gets the updated sentence.

The CSS is verified in a real browser only from group 2 on (Fleet's `dialog.spec.ts` and audit states); group 1
checks the component in jsdom.

### D8. `@erp/ui` depends on `@erp/icons`

The close button uses `Icon name="x"`. `@erp/icons` becomes a `workspace:*` dependency (peer-style use, same as the
remotes). Both are already MF singletons everywhere, so no `rspack.config.ts` changes and no new shared module.

### D9. Per screen

- Fleet `Detail.tsx`: `SellDialog` becomes `<Dialog title="Mark this vehicle as sold?">` (no fields, "Cancel" and
  "Confirm"). New `MileageDialog.tsx` owns the reading, its error and `busy`; "Record mileage" in the actions row
  (disabled while `locked`) opens it; "Save" runs the existing rule and `recordMileage` through the screen's
  `guarded` path, success closes it. The inline `fleet-reading` form and the `reading` state in `DetailView` go.
  `ReturnArea` renders "Record return" and, when open, `ReturnForm`, which renders its own `Dialog`, loses
  `ConfirmDialog`, gains the step (D3) and `dirty` (odometer typed or any row present). Return success calls
  `focusTitle()` (new) and sets "Return recorded" after the dialog is gone.
- Billing `Detail.tsx`: `Loaded` gets opener buttons instead of the `form` node; `InvoiceView` keeps
  `dialog: 'payment' | 'waiver' | 'credit' | null`, the opener ref and the dialog message (D6). The three forms render
  their own `Dialog`; `WaiverForm` and `CreditNoteForm` lose `ConfirmDialog` and gain the step. Every success
  closes the dialog and focuses the heading (new for payments).
- Contracts `Detail.tsx`: `CancelForm` renders its `Dialog` with the label frozen at open; submit "Confirm",
  dismiss "Keep contract". The signing poll closes it when the cancel is no longer offered (D6).
- Customers `ApplicationDetail.tsx`: "Decide" opens `DecisionForm`, which renders `Dialog` "Decide application";
  `onDone` closes it and the screen focuses the heading.
- `frontend/screenshots/capture.mjs` (`invoice-overdue`): click "Record payment", check "Payment date", press Escape,
  wait for the dialog to be gone, then scroll the "Waive late fees" button into view.

### D10. Where the tests live

- `packages/ui/test/dialog.test.tsx` (Vitest, jsdom): naming, "Close", Escape via a dispatched cancelable `cancel`
  event, `busy`, `dirty`, `onBack`, backdrop click on the dialog element, focus in, focus back to `returnFocusTo`,
  fallback when it is gone or disabled, `showModal` called once under StrictMode, title frozen.
- Layout, scroll lock and motion need a real browser: `remotes/fleet/e2e/dialog.spec.ts` (mileage, sell and return
  dialogs) and `remotes/billing/e2e/dialog.spec.ts` (payment dialog at 390×844 and 320×800, prefilled backdrop close,
  scroll lock on a long invoice, 403 inside the dialog). Both run through the shell like the other e2e.
- Layout shift: headless Chromium hides scrollbars, so the shift test is meaningless by default. Fleet's
  `dialog.spec.ts` sets `test.use({ launchOptions: { ignoreDefaultArgs: ['--hide-scrollbars'] } })` and compares the
  `h1`'s `getBoundingClientRect().x` before, during and after, on the vehicle list (scrollbar) and on a short vehicle
  detail (no scrollbar).
- "Page behind is out of reach": `document.elementFromPoint` at the centre of a page link returns something other than
  that link, and a click there leaves `page.url()` unchanged.
- "Nothing closes it while sending": the route is held with `holdRoute`, Escape is pressed once (a second press is
  allowed through by Chromium, see Risks), then the route is released.
- Name queries use `{ exact: true }` where an opener and a dialog button share a prefix ("Cancel" vs "Cancel draft",
  "Issue" vs "Issue credit note").
- Every dialog state named in the `accessibility` delta gets an entry in that remote's `e2e/audit.spec.ts` at
  1280×800 and 320×800.
- `frontend/stack-e2e/e2e/stack.spec.ts`: the approve ("Decide", then "Approve" in the dialog), cancel and return
  steps open their dialogs first.

## Risks / Trade-offs

- [Chromium lets a second Escape close a dialog whose `cancel` was prevented without user activation in between] →
  the `close` handler calls `onClose`, the request keeps running and its outcome lands in the page (status, or the
  page alert since no dialog is open). Field errors of that answer are lost. Accepted; a double Escape during a
  sub-second request is rare.
- [Escape discards typed values, e.g. ten damage lines] → explicit gesture only; the backdrop is protected. Revisit
  with a draft store if users complain.
- [Permanent `scrollbar-gutter: stable` reserves an empty gutter on pages without a scrollbar on systems with classic
  scrollbars] → a few pixels on the right; the alternative (gutter only while open) still shifts pages that had no
  scrollbar.
- [The top-layer dialog cannot use the reserved gutter] → with classic scrollbars the sheet is narrower and the centred
  modal sits half a gutter left of centre, leaving an undimmed strip; owner accepted this (2026-12-02). Tests measure
  against the containing width (a `position: fixed; inset: 0` probe), not `documentElement.clientWidth`.
- [The e2e and Vitest suites change in many places at once] → one tester task per remote, red before its
  implementation; implementers do not edit them.
- [Screenshots in `docs/screenshots` will differ after this change] → owner deferred the refresh. Running
  `pnpm -C frontend screenshots` or `test:e2e` rewrites them locally; restore with `git checkout -- docs/screenshots`
  before committing.
- iOS Safari is not checked on a device in this change; the e2e emulate phone sizes in Chromium only. Known
  unknowns, accepted:
  - [`env(safe-area-inset-bottom)` is 0 without `viewport-fit=cover`] → the browser keeps the page clear of the home
    bar itself; the `max()` keeps at least `--space-lg`.
  - [`overflow: hidden` on the root does not stop the rubber-band bounce of the backdrop in every iOS version] → the
    page keeps its position; the bounce is cosmetic.
  - [`100dvh` and the on-screen keyboard: a focused field near the bottom of a tall sheet may sit under the keyboard]
    → the frame scrolls, and the browser scrolls the focused field into view.

## Migration Plan

Frontend only. One remote per task group, each green on its own. Rollback is a revert of the group's commits; the
shared `Dialog` and its CSS are unused until a remote adopts them.
