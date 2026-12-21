# ADR 0018: Credit notes and the contract credit balance

Status: Accepted, 2026-12-01

## Context

The fee waiver (archived `add-billing-adjustments`) refuses fees that are already paid, because nothing could give
money back ("that would need a refund"). A customer who paid an invoice with a wrong charge, or fees that were later
found unjust, has no remedy. The owner wants a credit note. This ADR supersedes nothing: waivers, payments and the
late-fee rules stand, and the refund the waiver lacked is now served by a credit note.

## Decision

- **A credit note is a charge reduction on a settled invoice, refunded into the contract balance.** Only a `PAID`
  invoice can be credited, and only up to the cash users recorded on it. `invoice.credited += amount` and
  `credit_balance.balance += amount`. The invoice's paid, outstanding and status do not change: it stays `PAID`, the
  daily job never sees it again, and the balance never flows back into it. Owner decision (2026-12-01).
- **Creditable amount = cash minus credited, only on a `PAID` invoice.** `cash(i) = paid(i) - allocated(i)` is the sum
  of the `PAYMENT` entries of the invoice; allocations are never cash, so credit cannot be credited again. Any other
  status has creditable 0.00 and an amount above it is a 422 on `amount`.
- **The balance is stored, one row per contract, and it is the lock.** `credit_balance(contract_id, balance)` with
  `balance >= 0`. Every writer first inserts the row if absent and selects it `for update`, so credit notes and job
  passes of one contract are serialized; lock order is always balance row, then invoice rows.
- **Identity per contract:** `sum of paid + balance = sum of cash + sum of credited`, equivalently
  `balance = sum of credit notes - sum of CREDIT entries`. The tests assert both.
- **Allocation to open invoices, oldest due first.** `CreditBalance.apply` pays `ISSUED` and `OVERDUE` invoices of the
  contract ordered by due date, then id, each by `min(balance, outstanding)`, until the balance is 0.00. `SCHEDULED`,
  `VOID` and `PAID` invoices are never touched. An overdue invoice is older debt and keeps earning fees, so it goes
  first.
- **An allocation is a payment row with source `CREDIT`.** It is an `invoice_payment` row (`source = 'CREDIT'`,
  `paid_on` = the day applied, `recorded_by = 'system'`), added to `invoice.paid` and tracked in `invoice.allocated`.
  Outstanding, `invoice_paid_check`, the overdue test, `LateFees` and the waiver need no change. Dated the day
  applied, so that day's fee keeps the old base and the next day uses the new one.
- **When it runs:** in the credit-note transaction after the credit is booked, and in the daily job after its other
  steps (issue, mark overdue, charge fees), one `REQUIRES_NEW` transaction per contract with a balance above 0.00. A
  final invoice created between runs waits for the next run.
- **No payout, no event.** A leftover balance (for example on a closed or cancelled contract) stays and is shown; no
  transfer, no payout, no undo. Billing keeps it internal, so no outbox row and `FinalInvoiceIssued` is unchanged.
- **Worked numbers** (installments 316.67, installment 1 due 2027-02-01, installment 2 issued 2027-02-15, due
  2027-03-01):
  - Refund paid fees: installment 1 `PAID` by 326.99 cash (316.67 + fees 10.32); credit note 10.32 on 2027-02-05
    gives `credited` 10.32, `creditable` 316.67, balance 10.32. The run of 2027-02-15 issues installment 2 and applies
    10.32: paid 10.32, outstanding 306.35, balance 0.00.
  - Balance pays an overdue invoice: installment 2 `OVERDUE` with fees 10.16, nothing paid; credit note 200.00 on
    installment 1 on 2027-03-03 gives installment 2 paid 200.00, outstanding 126.83, still `OVERDUE`; the fee for
    03-03 is 316.67 x 0.0005 = 0.16 and for 03-04 116.67 x 0.0005 = 0.06.
  - Several open: outstanding 126.99 (overdue) and 316.67 (issued), credit 300.00: first +126.99 `PAID`, second
    +173.01, outstanding 143.66, balance 0.00.
  - Cap: cash 326.99 and credited 10.32 allow 316.67 (201) and refuse 316.68 (422).
  - Paid by the balance only: creditable 0.00, so 0.01 is a 422. Partly by the balance (10.32 `CREDIT` + 306.35
    cash): 306.35 is 201, 306.36 is 422.
  - Early termination: balance 50.00, final invoice 11691.66 ([ADR 0017](0017-early-termination-payoff.md)); the run
    of 2027-08-16 applies 50.00 and leaves outstanding 11641.66.

## Consequences

- A credit note cannot be undone; a mistake needs a manual database fix. The UI asks for confirmation.
- A credit note and a waiver may relieve the same fees; both are accountant decisions with a stored reason.
- The balance is spent on the oldest due open invoice, not on a chosen one.
- The job visits every contract with a leftover balance each night and does nothing for it.
- The reason is free text, shown only to `accountant` and `admin` and never logged.
- Related: [ADR 0008](0008-transactional-outbox-and-idempotent-consumers.md) (no event here),
  [ADR 0016](0016-rent-for-a-late-return.md) (final invoice).
