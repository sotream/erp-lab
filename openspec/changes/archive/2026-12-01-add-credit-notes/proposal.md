## Why

Billing can add money to an invoice and waive open late fees, but it cannot give money back. Fees a customer already
paid cannot be waived ("that would need a refund", `fee-waiver`), and a wrong charge that was paid stays paid. The
owner wants a correction document for both cases, without real payouts.

## What Changes

- **Credit note.** An `accountant` or `admin` refunds cash paid on a settled (`PAID`) invoice into the contract's
  credit balance on `POST /api/billing/invoices/{id}/credit-notes` with `amount`, a mandatory `reason` and the
  invoice's `version`. The amount is above 0.00 and at most the invoice's creditable amount: the cash users recorded
  on it (payments of source `PAYMENT`, not allocations from a balance) minus earlier credit notes on it. Any other
  status has a creditable amount of 0.00, so every amount is refused (422). The credited invoice stays `PAID` with
  the same paid and outstanding amounts; it shows the credit note and its `credited` total. Owner decision
  (2026-12-01).
- **Contract credit balance.** The credited amount goes to a credit balance of the invoice's contract. Nothing is paid
  out. The balance pays the contract's open (`ISSUED`, `OVERDUE`) invoices, oldest due date first, as
  payment-like allocations: at once when a credit note is issued, and by the daily job after its other steps (a
  final invoice waits for the next run). `SCHEDULED`, `VOID` and `PAID` invoices never receive an allocation.
  An allocation is a payment entry of source `CREDIT`, dated the day it is applied, so outstanding, `PAID`, the daily
  fee base, the waiver amount and the payment checks treat it like a payment. Each allocation is the smaller of the
  balance and the invoice's outstanding amount. A balance left on a closed or cancelled contract stays and is shown.
- **Detail.** The invoice detail gains `credited`, the server-computed `creditable`, `creditNotes[{amount, reason,
  issuedBy, issuedAt}]` and the contract's `creditBalance`; payment entries gain `source` (`PAYMENT` or `CREDIT`).
  The reason is free text, so only accountant and admin see it, like the waiver reason.
- **Concurrency.** One balance row per contract, locked while it is changed, with a database check that it never
  goes below 0.00. The credit note is a versioned update of the invoice, so it races payments, waivers and the job
  like they race each other (409 for the loser).
- **UI.** On an invoice whose `creditable` is above 0.00, accountant and admin get an "Issue credit note" form
  (Amount, Reason) with a confirmation dialog. The detail shows a "Credit notes" table, a "Credited" fact, the
  contract credit balance, and payment entries from the balance as "Credit balance".
- No event: the balance and the allocations are internal to Billing.
- Docs: `docs/modules/billing.md`, `docs/domain.md`, `docs/security.md`, `docs/accessibility.md`, new ADR 0018.

Out of scope: payouts or bank refunds, moving a balance to another contract or customer, undoing or editing a credit
note, credit notes on invoices that are not `PAID` or above the cash paid (an open wrong charge is waived or paid
first), choosing which invoice takes the balance, a credit-note number or printable document, README and screenshots
(deferred by the owner).

## Capabilities

### New Capabilities

- `credit-notes`: who may issue a credit note, the checks and their order, the creditable amount, the contract credit
  balance, how and when the balance is applied to invoices and how that affects outstanding, status and late fees,
  the detail fields and their privacy, and concurrency with payments, waivers and the job.

### Modified Capabilities

- `billing-ui`: the credit-note form and dialog, the credit notes and balance on the invoice detail, payments from
  the balance.
- `accessibility`: the new Billing states are audited.
- `fee-waiver`: a reason made only of invisible characters (U+00A0, U+200B, U+FEFF, other separators) is refused
  with 422, as for credit notes (review fix).

## Impact

- `services/billing-service`: Flyway V8 (`credit_note`, `credit_balance`, `invoice.credited`, `invoice.allocated`,
  `invoice_payment.source`, named checks), a credit-note endpoint and the balance allocation in the invoice package,
  a balance pass in `BillingJob`, the security rule for the new path, the invoice response.
- `frontend/remotes/billing`: credit-note form and dialog, detail sections; Vitest and Playwright (audit).
- Docs: `docs/modules/billing.md`, `docs/domain.md`, `docs/security.md`, `docs/accessibility.md`,
  `docs/adr/0018-credit-notes-and-contract-balance.md`.
- `frontend/fixtures`: `invoice-credited.json`.
- No change to events, other services, the gateway, Keycloak or Compose.
