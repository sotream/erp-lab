## Context

`frontend/screenshots/capture.mjs` starts the shell and the Fleet, Customers and Contracts remotes (ports 3000 to
3003), serves the remote manifest and every `/api` call from fixtures via Playwright routes, and captures one page per
entry in `screens` (name, fixture user, path, ready marker) at 1440x900. The Billing remote serves `/billing` and
`/billing/invoices/:id` on port 3004 and calls `/api/billing/invoices[...]`. `frontend/fixtures/invoice-overdue.json`
(OVERDUE, late fees 10.32, no waiver) and `invoice-final-late.json` (FINAL, ten days late, rent 105.56) are shared
with the Billing tests.

## Goals / Non-Goals

Goals: three Billing screenshots, all screenshots current, a README that is true and short.

Non-goals: new screenshots for other modules, a screenshot diff in CI, rewriting `docs/development.md` or
`docs/security.md` beyond the Screenshots section.

## Decisions

### D1. Billing screens reuse the Billing fixtures

| File | User | Path | Ready marker |
| --- | --- | --- | --- |
| `billing-list.png` | accountant | `/billing` | link with href `/billing/invoices/{invoice-overdue.id}` (names repeat, so not by name) |
| `invoice-overdue.png` | accountant | `/billing/invoices/{invoice-overdue.id}` | button "Waive late fees", then `getByLabel('Payment date')` has value `2031-01-12` (D2) |
| `invoice-final.png` | accountant | `/billing/invoices/{invoice-final-late.id}` | text "Late-return rent" |

Detail answers are read from `frontend/fixtures/invoice-overdue.json` and `invoice-final-late.json` as they are; the
capture never writes them. The list comes from a new `frontend/screenshots/fixtures/billing.json` with five or six
invoice summaries (no `payments`, `fees`, `final`) across Scheduled, Issued, Overdue, Paid and one final invoice,
using customer names from `customers.json`. Only the final row sets `kind: 'FINAL'`; the others leave `kind` out, as
the overdue fixture does. Its overdue and final rows carry the ids of the two detail fixtures, so
the links lead to them. The Billing remote entry of the manifest is read from `frontend/shell/public/remotes.json`,
as for Contracts. Unknown ids answer 404.

Why an accountant: it is the role that sees the payment and waive forms, which are the interesting part of Billing.
`accountant.json` matches the e2e stub (`{ "username": "accountant", "name": "Accountant", "roles": ["accountant"] }`).

### D2. Fixed clock for Billing pages

The payment form prefills Payment date with today (Europe/Berlin), so a Billing shot would change every day. Billing
pages run with `page.clock.setFixedTime` at `2031-01-12T09:00:00Z` (the day after the late return; the 2027 overdue
invoice stays overdue). Other screens keep the real clock; nothing on them shows today. The overdue screen's ready
function asserts that `getByLabel('Payment date')` has the value `2031-01-12`; a mismatch throws, so the capture
fails for that screen and keeps its old PNG.

### D3. Scroll to the point of the screen

The waive form and the Return section sit below the first 900 px. The calculator's ready function ends with an
inline scroll-settle wait; it moves into a `settleScroll(p)` helper (waits until `scrollTop` is unchanged for 10
animation frames) that the calculator and both Billing details call. `calculator.png` must not change.

- `invoice-overdue`: scroll the payment form (the `form` that contains `getByLabel('Payment date')`) to the top with
  `el.scrollIntoView({ block: 'start' })` then `window.scrollBy(0, -90)` (header height, as for the calculator). If
  the "Waive late fees" button's box then ends below the viewport (900 px), the two forms do not fit together: scroll
  the waive form (the `form` that contains that button) the same way instead, so the waive button stays in view.
  Then `settleScroll(p)`.
- `invoice-final`: scroll the heading "Return" (`getByRole('heading', { name: 'Return' })`) the same way, -90, then
  `settleScroll(p)`.

The viewport stays 1440x900; no full-page shots, so every PNG keeps one size.

### D4. README subset

The README shows the architecture SVG and four screenshots, one per module: `fleet-list`, `application-detail`,
`contract-detail`, `invoice-overdue`. Every screenshot appears in its module guide. Commands in the README are only
ones that exist in `scripts/infra.sh` (`up`, `up --app`, `up --observability`, `stop`, `reset`) and
`scripts/init-env.sh` (`--missing`), plus the `grep` and `openssl` lines already in `docs/development.md`. The
`bootRun` dev loop moves out of the README into a link to `docs/development.md`, which already covers it.

## Risks / Trade-offs

- The capture now needs ports 3000 to 3004 free; it already fails with a clear message when one is busy.
- Reusing shared Billing fixtures couples the screenshots to the Billing tests' data; a fixture change shows up as a
  changed PNG on the next run, which is the point.
- The README duplicates a few lines of `docs/development.md` (quick start, password); the README links there for the
  rest.

## Open Questions

- Overdue invoice with the waive form (chosen) or a waived invoice (`invoice-waived.json`)? The form shows an action;
  the waived one shows the result. Swapping is a fixture and marker change.
- Should the README keep the shell home screenshot? D4 drops it (it shows one menu entry for the fleet user).
