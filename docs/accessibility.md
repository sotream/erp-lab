# Accessibility

Every screen and state meets WCAG 2.2 AA, and all text reaches 5:1 contrast. Tests check this on every screen, through
the shell. The rules below hold for the shell and every remote. The reasons for the contrast floor, the screen titles
and the focus rings are in [ADR 0007](adr/0007-contrast-floor-screen-titles-focus.md).

## Rules

**Contrast**

- All text reaches 5:1 against its real background, placeholders and disabled-looking text included. WCAG asks for 4.5:1
  and exempts inactive controls; this project does not.
- Over glass, the ratio holds against the brightest and the darkest backdrop.
- Borders of fields and the focus ring reach 3:1.
- Status is text. Colour only reinforces it.
- Disabled controls use `--color-ink-disabled`, a dashed border and `cursor: not-allowed`, not `opacity`.

**Semantics**

- One `main`, one named `header` ("erp-lab") and one named `nav` ("Modules"), all from the shell. A remote renders none
  of them. Its only `nav` is the pager, named "Pages".
- The skip link "Skip to content" is the first control on the page.
- One `h1` per screen and per state: loading, empty, error and 404 each have their own.
- Buttons act, links navigate. Every `a` has an `href`.
- Tables have a visually hidden `caption` and `th scope="col"`. A table that overflows its wrapper becomes a focusable
  region named by its caption.
- Every field has a visible or visually hidden `label`, never a placeholder alone. Radios are grouped in a `fieldset`
  with a `legend`.
- Decorative icons are `aria-hidden`. A control's accessible name contains its visible text.
- Statuses use the shared `Badge` (`@erp/ui`): the status text is the content, a shape marker backs up the colour
  (dot, diamond, square, triangle, ring), and text over the tint reaches 5:1 (`contrast.test.ts`). Row edges and card
  hues only decorate.
- Gradient fills (primary buttons, the active nav pill, the avatar) keep a solid `--color-grad-a` on the element and
  paint the gradient on a `::before` layer, so axe can measure the text. `--color-accent-ink` is tested at 5:1 on
  both gradient stops.
- KPI strips are a `dl`: the label is the term, the number the definition. The count-up number is one text node that
  reaches its final value within 600 ms (no live region, no hidden duplicate: axe cannot measure text under one). A segment bar names and counts every segment in text; the sparkline is
  decoration.
- Motion animates transform and opacity and stops under `prefers-reduced-motion`. Under
  `prefers-reduced-transparency` panes are opaque and unblurred.

**Screen readers**

- The navigation marks the current page with `aria-current="page"`.
- The document title names the screen: `{heading} · {Module} · erp-lab`. Loading prefixes `Loading: `, a failed load
  prefixes `Error: `. A 404 has its own heading and no prefix. A screen calls `useScreenTitle` from `@erp/ui`.
- After a navigation, focus moves to the new `h1`. The first load and a filter change keep focus where it is.
- Each screen has one visually hidden `role="status"` for loading, success, heading changes and result counts, and one
  `role="alert"` for errors. A message goes into one region only. Counts are set after the request settles and 500 ms
  without new input.
- A field error sets `aria-invalid` and `aria-describedby` on the field while the error exists, and focus goes to the
  first invalid field.
- Action forms open in the shared `Dialog`, a `<dialog>` opened with `showModal()` and named by its `h2` title. Focus
  enters the first field (or the first button), stays inside, and returns to the opener, or to the screen heading when
  the opener is gone. Escape and "Close" close it; a backdrop click closes it only when nothing was typed. Errors
  appear in the dialog's own alert above the buttons. After success focus moves to the screen heading. A confirmation
  step ("Continue", then "Back" and the confirming button) lives in the same dialog. Fleet's "Swap vehicle" dialog
  does the same: its buttons never repeat the opener's name ("Cancel", "Continue", then "Back" and "Confirm"), the
  confirmation text takes focus, and a server error returns to the form step and focuses the field it names (the
  "Replacement vehicle" choice, "Odometer (km)" or a damage field) or shows in the dialog's alert (409). After a
  swap the status region says "Vehicle swapped"; when a returned vehicle leaves `LEASED` it says "Vehicle back in
  stock" or, for a damaged return, "Vehicle sent to service". Contracts' "Buy out vehicle" dialog has no field:
  focus enters the first button, its buttons are "Close", "Keep lease" and "Confirm", and a 409 shows in the dialog's
  alert while the buyout is still offered, else the dialog closes and the page alert says the contract changed. After
  "Confirm" focus moves to the heading and the page shows "Buying out"; the poll then announces "Contract bought out"
  in the status region, or a page alert ("The buyout did not go through. Check the vehicle and try again." or "...:
  the vehicle was returned.") when the contract is `SIGNED` or `RETURNING` again.

**Keyboard, layout and motion**

- Every control works from the keyboard. Focus is never hidden under the sticky header or nav (2.4.11); at 640 px and below both scroll with the page.
- Targets are at least 24x24 px (2.5.8). A link inside a sentence is exempt.
- No horizontal page scroll at 320 px (1.4.10). Text spacing overrides clip nothing (1.4.12). On phones the header puts the user's name on its own row so it wraps instead of truncating.
- The page language is set (3.1.1).
- Forced colours stay usable: controls keep a transparent 1px border that forced colours paints.
- Animation respects `prefers-reduced-motion`. The audit runs with motion on and off.
- Redundant entry (3.3.7): a form asks each value once and reuses what an earlier step collected.

## Login page

The sign-in page is Keycloak's page with the `erp-lab` theme, and it is audited like a screen: the stack e2e runs the
helpers below on it at 1280 and 320 px, before and after a wrong password. It has one `h1`, visible labels, one
`role="alert"` for an error, `aria-invalid` and `aria-describedby` on the field, and focus on the first invalid
field. Accessible authentication (3.3.8): the username and password fields carry `autocomplete="username"` and
`"current-password"` and accept paste, so a password manager works, and there is no cognitive test. The failed
sign-in screen of the shell (`/?login=failed`) is audited in the shell's `e2e/audit.spec.ts`. Keycloak's own error and
logout-confirm pages are not audited.

## Helpers

`@erp/a11y-testing` (`frontend/packages/a11y-testing`) holds the checks. Each throws and names the failing elements.

| Helper                           | Checks                                                                                                                                                |
| -------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------- |
| `expectTextContrast(page, 5)`    | Every visible text, field value and placeholder reaches 5:1. Includes opacity, gradients and glass, both extremes. Visually hidden text is skipped.   |
| `expectNonTextContrast(page, 3)` | Borders of inputs, selects and textareas reach 3:1 against their surface.                                                                             |
| `expectNoA11yViolations(page)`   | axe-core for WCAG 2.0 to 2.2 A and AA, plus `label-content-name-mismatch`. Unresolved `color-contrast` fails unless `expectTextContrast` measured it. |
| `expectTargetSize(page, 24)`     | Buttons, inputs, selects, textareas and links are at least 24x24 px. A link in a sentence is exempt.                                                  |
| `expectNoClippedText(page)`      | No text is cut by an `overflow: hidden` container under the 1.4.12 text spacing. Visually hidden text is skipped.                                     |
| `expectFocusNotObscured(page)`   | Tabs through the page. Every focused element keeps a visible point.                                                                                   |
| `expectNoPageScroll(page)`       | `scrollWidth` does not exceed the viewport width (reflow).                                                                                            |
| `expectInteractiveRoles(page)`   | No `a` without `href`, no `role="button"` or `onclick` on a non-button.                                                                               |
| `holdRoute(page, glob)`          | Holds matching requests until `release()`, for a stable loading state.                                                                                |

How the contrast helpers work:

- The page only extracts: resolved colours (any CSS colour, through a canvas), the opacity chain, background layers and
  boxes. Node does all compositing and luminance with `./color`, which also serves the token test.
- Over glass or the shell background, the helper uses the brightest and darkest field from the tokens and keeps the
  lower ratio. A gradient counts with its lightest and darkest stop.
- Animations and transitions are switched off before reading, so a colour is read at its end value.
- It does not model the blur or the saturation of `backdrop-filter`. The calibration test renders real glass over each
  field and fails if any pixel is brighter than the computed background, so the helper is never looser than the pixels.
- Limits: it does not see a `<dialog>` `::backdrop` (the token matrix covers the dialog surface, controls on it,
  `accent-2`, links and focus), skips `display: contents` wrappers, and throws on a `url()` background under text.

Layout checks (target size, 320 px and 640 px reflow, text spacing, focus not obscured) run on the full state of each
screen and on each open-dialog state at 1280 and 320 px. Contrast, axe and roles run on every state.

## WCAG 2.2 AA items not tested

| Item                                             | Status       | Why                                              |
| ------------------------------------------------ | ------------ | ------------------------------------------------ |
| 1.2.x Time-based Media                           | N/A          | No audio, video or live media.                   |
| 2.2.1 Timing Adjustable, 2.2.2 Pause, Stop, Hide | N/A          | No time limits, auto-updating or moving content. |
| 1.4.13 Content on Hover or Focus                 | N/A          | No tooltips or hover content.                    |
| 2.5.7 Dragging Movements                         | N/A          | Nothing is dragged.                              |
| 3.2.6 Consistent Help                            | N/A          | There is no help mechanism.                      |
| Remotes opened alone (ports 3001 to 3003)        | Out of scope | Only the shell with its remotes is audited.      |

Also out of scope: a light theme, text-size settings beyond browser zoom, translations.

## Run the audit

Each app has `e2e/audit.spec.ts`. Install the browser once (see [development](development.md#frontend)), then run one app:

```bash
pnpm -C frontend --filter fleet exec playwright test e2e/audit.spec.ts
```

`--filter` takes the package name: `shell`, `fleet`, `customers` or `contracts`. Each app keeps its audit in
`e2e/audit.spec.ts`. Playwright starts the shell and the remote dev servers itself and reuses running ones, so ports 3000
to 3003 must be free or already serving this repo. Only one run at a time can use them.

The command runs three Chromium projects. Pick one with `--project`:

| Project    | Setting                                  | Runs tests tagged                                       |
| ---------- | ---------------------------------------- | ------------------------------------------------------- |
| `chromium` | `reducedMotion: 'reduce'` (the default)  | All of them                                             |
| `motion`   | `reducedMotion: 'no-preference'`         | `@audit`: the same checks with animation running        |
| `forced`   | `forcedColors: 'active'`, reduced motion | `@forced`: the screens that must survive forced colours |

```bash
pnpm -C frontend --filter fleet exec playwright test e2e/audit.spec.ts --project=motion
```

The helpers have their own tests, including the calibration:

```bash
pnpm -C frontend --filter @erp/a11y-testing test        # colour maths (Vitest)
pnpm -C frontend --filter @erp/a11y-testing run test:e2e # helpers and calibration (Playwright)
```

The token matrix runs with `pnpm -C frontend --filter @erp/tokens test`. `scripts/test-affected.sh` picks these up for you.

## VoiceOver checklist

Run it on macOS with Safari and VoiceOver (`Cmd+F5`) after a UI change. Open the rotor with `Ctrl+Option+U`.

1. **Landmarks.** The rotor lists banner "erp-lab", navigation "Modules" and one main. A table pager adds navigation
   "Pages".
2. **Headings.** The rotor lists one level 1 heading, the screen name. Check loading, empty, error and 404 states.
3. **Skip link.** Press Tab once on a fresh page. VoiceOver reads "Skip to content". Activate it: focus lands in main.
4. **Navigation.** VoiceOver reads the current module's link as "current page". Follow a link: VoiceOver reads the new
   heading and the tab title matches.
5. **Tables.** Each table has a name from its caption and column headers. VoiceOver reads the header with each cell.
6. **Forms.** Every field reads its label and, for radios, the group name. Submit an invalid form: focus goes to the
   first invalid field, which reads "invalid data" and its error text.
7. **Dialog.** Open "Record mileage": focus enters the first field and VoiceOver reads the dialog name. Tab stays
   inside. "Close" and Escape close it and focus returns to the opener. A backdrop click closes it only when untouched.
   Save: focus moves to the heading and the status is announced. In "Record return", "Continue" shows the
   confirmation; "Back" returns to the fields. The same holds for Fleet's "Swap vehicle" ("Continue", "Back",
   "Confirm") and for Billing's "Record payment", "Waive late fees" and
   "Issue credit note".
8. **Status messages.** Save, filter and fail a request. Each result is announced once, without moving focus: "Mileage
   recorded", "{n} vehicles", "Vehicle swapped", "Vehicle sent to service", the error alert.
9. **Zoom and keyboard.** At 200% zoom nothing is cut off. Tab reaches every control and no focus ring hides under the
   header.
