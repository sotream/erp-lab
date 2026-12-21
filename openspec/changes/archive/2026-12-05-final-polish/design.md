## Context

`frontend/screenshots/capture.mjs` starts the shell and the four remotes (ports 3000 to 3004), answers `/api/**` from
fixtures through context routes and captures each entry of `screens`. Clock screens run at `2031-01-12T09:00:00Z`.
Each shot must be byte-stable over consecutive frames (`stableShot`). The tests in
`frontend/screenshots/test/screenshots.test.mjs` cover dimensions, repeatability (`pixelmatch` 0 over two runs),
failure without overwrite, and the signed-in header (the `allTargets` list).

Buyout fixtures already exist and the remotes' tests use them:

| Fixture (`frontend/fixtures/`) | What it is |
| --- | --- |
| `contract-bought-out.json` | contract `0f8e6a4c…`, `CLOSED` by a buyout, `buyoutFrom` 2030-12-01, start 2027-01-01, 48 months |
| `invoice-buyout.json` | `BUYOUT` invoice `e4a7c1d8…`, ISSUED, residual 7200.00 + principal 279.97 |

`contract-swapped.json` uses the same contract id `0f8e6a4c…`, and the context route `contractsApi` already answers
that id with it.

## Goals / Non-Goals

Goals: every screenshot current and the buyout visible; a README that is true; no stale generated fixture; no
placeholder Purpose; the two flaky checks either fixed at the cause or failing with a reason.

Non-goals: new UI behaviour, screenshots of one-line states (closed by buyout, sold vehicle), retries.

## Decisions

### D1. Two buyout screens

| File | User | Path | Ready |
| --- | --- | --- | --- |
| `contract-buyout-dialog.png` | sales | `/contracts/0f8e6a4c…` | button "Buy out vehicle" visible, click, `getByRole('dialog', { name: 'Buy out vehicle' })`, viewport-box check as in `swap-dialog`, return the dialog |
| `invoice-buyout.png` | accountant | `/billing/invoices/{invoice-buyout.id}` | heading "Buyout" (exact), `scrollUnderHeader`, `settleScroll` |

Both use `clock: true`. On 2031-01-12 the contract has ended but the car is not returned, so `todayBerlin() >=
buyoutFrom` holds and the dialog is offered, as the spec allows after the end.

The contract is the signed-in-window shape the contracts e2e builds: `contract-bought-out.json` with `status:
'SIGNED'`, `version: 3`, and no `buyout`, `closedAt` or `finalInvoiceId`. Its id is the one `contract-swapped.json`
uses, so the context route cannot tell them apart. A screen gets an optional `stub(page)` that runs before `goto`, and
the buyout dialog screen uses it for a page route on `**/api/contracts/<id>` that answers the signed contract. Page
routes take precedence over context routes, and the route lives on that one screen's page, which is closed after
its shot. The swap screen's page never has it, so it still gets `contract-swapped.json`. No test pins this: the
isolation follows from the per-page route, and a test for it could not fail first. Alternative
considered: change the id in a copy. Rejected, because the shared fixtures stay as generated and the id appears in the
vehicle and invoice fixtures too.

Billing: `billingApi`'s detail lookup also finds `invoice-buyout.json`. The Billing list fixture does not change, so
`billing-list.png` gets no new row.

The viewport-box check is moved into one helper shared by the swap and buyout dialogs (`insideViewport(p, dialog,
name)`), since there are two callers now.

Signed-in header: `contract-buyout-dialog.png` gets the same treatment as `swap-dialog.png`, which is in the test's
`allTargets` and passes behind the backdrop of the same `@erp/ui` dialog. Both new files join `allTargets`, and no
exemption is planned.

### D2. README

Same structure and length as now (about 150 lines). Changes:

- Modules table: Fleet "… vehicle swap, sale on buyout", Contracts "… closing, buyout", Billing "… swap and buyout
  invoices, credit notes".
- Sagas paragraph: four sagas, the fourth being "vehicle buyout (the car is sold to the lessee, a buyout invoice for
  the residual value and the voided principal, contract closed)". Wording follows ADR 0022 and `docs/domain.md`
  scenario 5.
- "What it does": the buyout in the Fleet, Contracts and Billing bullets.
- Gallery: four rows of two, the six current images plus `contract-buyout-dialog` and `invoice-buyout`.
- ADR list: 0021 and 0022, with titles taken from each ADR's heading.
- Quick start keeps `scripts/infra.sh seed`. Every command must exist in the `scripts/infra.sh` usage line or in
  `scripts/init-env.sh`.

### D3. Fixture regeneration

Run `ERP_WRITE_FIXTURES=1 ./gradlew :services:fleet-service:test --tests 'lab.erp.fleet.vehicle.WriteFixtureTest'`, then
`pnpm -C frontend format`. Expected diff: `vehicle-return.json` gains `"priorKm": 0`, `vehicle-returning.json` gains
`"soldOn": null`. Any other diff means the writer or the API drifted. Stop and report it instead of committing it.
Consumers: fleet `test/return.test.tsx`, `test/return-follow.test.tsx`, `test/swap.test.tsx`, `e2e/fleet.spec.ts`,
`e2e/dialog.spec.ts`, `e2e/swap.spec.ts`, `e2e/audit.spec.ts`, and `screenshots/capture.mjs` (`vehicle-returning.json`,
overridden fields). None of them reads `priorKm` or `soldOn`, so they need no change.

### D4. Spec Purposes

Each of the twelve specs gets one or two sentences in the style of `fleet-ui` and `vehicle-buyout`: what the
capability covers, for whom, and the main boundary. They are written from the spec's own requirements, with no new
claims. Only the `## Purpose` body changes. `openspec validate --specs` must show no Purpose warning afterwards. This is
a planned exception to "do not edit `openspec/specs/` by hand". The tool offers no delta path for a Purpose (see
proposal), and the archive commits of `add-fleet` and `add-vehicle-buyout` already wrote Purposes directly. The owner
approved it in chat on 2026-12-05 as a separate task limited to Purpose sections. The PR description must note that
approval.

### D5. Infra harness diagnostics

`infra()` in `scripts/infra.test.sh` writes the output of `scripts/infra.sh` to a temp file. On a non-zero exit it
prints a header line naming the failing command with its arguments (`clean_start` runs `reset` and then `up`, so the
line shows which one failed), then the last 40 lines of the output, each prefixed so they are easy to find. After
that it calls `fail` as today. On success it prints nothing, so passing runs look the same. The temp file is removed
in both cases.

Secrets: the tail comes from `docker compose up --build` output, and build steps or a failing container can echo
environment lines. Every line matching `(PASSWORD|SECRET|TOKEN|KEY)=` (case-insensitive) is dropped before printing.
All callers go through this one helper, so no call site changes.

`INFRA` becomes `INFRA="${INFRA:-scripts/infra.sh}"`, so a check can point the harness at a stub without copying it.
The default is unchanged.

### D6. Shell CSP in the full-stack headers test

The cause: the only shell response at exactly `${shell}/` is the post-logout redirect. The signed-out shell calls
`login()` at once, so the page leaves for Keycloak while the async listener is still waiting on `headersArray()`.
The final `expect` can run before the push, or the read can reject without a trace once the document is gone. The
post-login document is `/?login=ok`, which the exact-URL match skips.

The fix: before submitting the correct password, register
`page.waitForResponse((r) => r.request().isNavigationRequest() && new URL(r.url()).origin === shell &&
new URL(r.url()).pathname === '/')`. Right after "Sign out" is visible, before the module navigation loop, await it
and read `headersArray()` while that document is still live. Keep the value and assert at the end, where the old
assertion was, that it holds exactly one `content-security-policy`. The listener and `shellCsp` go. The test still
proves "the shell sent a policy", which is what the guard comment asks for. Every other step is unchanged.

Trade-off: the shell document loaded after sign-out is no longer checked for its policy. It is the same nginx
location and header include as the document after sign-in, and `shell_security_headers` in `scripts/infra.test.sh`
still requests `GET /` directly and checks its policy.

## Risks / Trade-offs

- [The buyout dialog's backdrop dims the header] → `swap-dialog.png` passes the same check behind the same backdrop
  (D1), so the spec includes the buyout dialog without an exemption.
- [`clean_start` may stay flaky] → the next failure shows `infra.sh`'s own error, and a follow-up can fix the cause.
  No retry is added.
- [Purpose text drifts from the requirements] → each one is written from its spec and reviewed with the task.
