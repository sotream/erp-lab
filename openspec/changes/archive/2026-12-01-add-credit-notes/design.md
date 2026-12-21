## Context

Billing keeps each invoice as one row with `amount`, `late_fees`, `fees_waived` and `paid` (sums of their lines) and a
`version` that every writer bumps with `update ... where version = ?`: payments and waivers (`InvoiceService`), the
daily `BillingJob` (per invoice, own transaction, three retries on a version clash) and the contract-event handlers.
Outstanding = `amount + late_fees - fees_waived - paid`, computed in the row mapper and the job;
`invoice_paid_check` backs `paid <= amount + late_fees - fees_waived`. `LateFees.newLines` takes every
`invoice_payment` row as a payment dated `paid_on`. The fee waiver (archived `add-billing-adjustments`, D1 to D5)
refuses fees already paid because nothing can give money back. `SecurityConfig` has a `WAIVER` authorization rule
(role `accountant` or `admin` plus a `preferred_username` of 1 to 255 characters) so 401 and 403 come before the body.
Migrations V1 to V7 exist.

## Goals / Non-Goals

**Goals:** the rules in `specs/`, with the fewest moving parts: no event, no new endpoint besides the POST, no change
to how outstanding, status, late fees or waivers are computed.

**Non-Goals:** payouts, transfers between contracts, undoing a credit note, credit notes on unsettled invoices, a
choice of target invoice, credit-note numbering or documents, a separate contract-balance API.

## Decisions

### D1. A credit note reduces the charge of a settled invoice and refunds it into the contract balance

Owner decision (2026-12-01, not open): only a `PAID` invoice can be credited, and only up to the cash users recorded
on it. A credit note is a charge reduction on that settled invoice; the cash it no longer needs is refunded into the
contract's credit balance, and the invoice stays `PAID`: `invoice.credited += amount`,
`credit_balance.balance += amount`. The credited invoice's paid, outstanding and status do not change, so it stays
`PAID`, the job never sees it again, and, because allocations only go to `ISSUED`/`OVERDUE` invoices (D3), the balance
never flows back into it.

```
cash(i)       = paid(i) - allocated(i)            = sum of PAYMENT entries of i
creditable(i) = status(i) = PAID ? cash(i) - credited(i) : 0.00
balance(c)    = sum of credited(i) - sum of allocated(i)   over the invoices i of contract c
              = sum of credit notes of c - sum of CREDIT entries of c

identity per contract:  sum of paid(i) + balance(c) = sum of cash(i) + sum of credited(i)
```

Allocations are excluded from `cash`, so credit can never be credited again: the total ever credited on a contract is
bounded by the cash its customer paid. That closes the loop where a credit applied to an invoice could be re-credited
and re-applied.

Any status other than `PAID` gives 422 on `amount` ("must not exceed the creditable amount"), because its creditable
amount is 0.00. One rule, one message; a 409 would read as "changed meanwhile" in the UI, which it is not.

Rejected: lowering `amount` or `late_fees` (breaks the fee cap base, `invoice_paid_check` and the fee record);
lowering `paid` (reopens a `PAID` invoice and the job would charge fees again); credit on open invoices (the owner
ruled it out; a wrong charge still open is waived or paid first).

### D2. The balance is stored, one row per contract, locked while it changes

```sql
create table credit_balance (contract_id uuid primary key, balance numeric(19,2) not null,
  updated_at timestamptz not null, constraint credit_balance_not_negative_check check (balance >= 0));
```

Stored, not derived, because it is the lock: every writer of a contract's balance first runs
`insert into credit_balance ... on conflict do nothing` and `select balance ... for update`, which serializes credit
notes and job passes of one contract. The check makes an overspend fail in the database even if code is wrong. The
two identities of D1 are the invariants the tests assert.

Rejected: derived only (two allocators read the same sum and spend it twice; a lock would still need a row);
`pg_advisory_xact_lock` (no constraint, invisible in the schema).

### D3. Allocation rule: open invoices, oldest due first, at issue time and in the job

`CreditBalance.apply(contractId, date)` (package `invoice`, one class with two callers):

1. lock the balance row (D2); stop if 0.00;
2. `select ... from invoice where contract_id = ? and status in ('ISSUED','OVERDUE') order by due_date, id for update`
   (so `SCHEDULED`, `VOID` and `PAID`, the credited invoice included, are never touched);
3. for each: `a = min(balance, outstanding)`; `update invoice set paid = paid + a, allocated = allocated + a,
   status = (PAID if covered), version = version + 1 where id = ?`; insert `invoice_payment` (`source = 'CREDIT'`,
   `paid_on = date`, `recorded_by = 'system'`); `balance -= a`; stop at 0.00;
4. write the balance.

Called (a) in the credit-note transaction after the credit is booked, with today in Berlin, and (b) by `BillingJob.run`
after its per-invoice loop: one pass over `select contract_id from credit_balance where balance > 0`, each contract in
its own `REQUIRES_NEW` transaction, with the business date.

(b) covers installments the run just issued and final invoices. The `ContractReturned` handler is not touched, so the
return saga and `FinalInvoiceIssued` do not change; a final invoice created during the day waits for the next run
(00:05 Berlin, or the start-up run). It is due 14 days after issue, so it never earns a fee meanwhile.

The pass runs after the per-invoice steps, not before the fee step. In a normal run an invoice is issued 14 days
before its due date, so it is paid before it can be overdue. Only a catch-up run (a late `ContractSigned`) can issue an
invoice already past due; that one gets its one-off fee first and the balance then pays amount and fee. Accepted:
moving the pass into the per-invoice step would mix the balance lock into the job's version-retry loop.

"Next invoices" (owner wording) is read as "open invoices, oldest due first": an overdue invoice is older debt than
the next one and keeps earning fees, so it goes first. Recorded as an open question.

### D4. An allocation is a payment row with a source, tracked in `allocated`

V8 adds `invoice_payment.source varchar(7) not null default 'PAYMENT'` (`invoice_payment_source_check`: `PAYMENT`,
`CREDIT`) and `invoice.allocated numeric(19,2) not null default 0` (`invoice_allocated_check`: `allocated >= 0 and
allocated <= paid`), bumped with `paid` by every allocation. Allocations go into `paid` and `invoice_payment` like
payments, so the outstanding formula, `invoice_paid_check`, the job's overdue test, `LateFees.newLines` (all
`invoice_payment` rows), the waiver (`min(late_fees, outstanding)`) and the payment's 422 on amount need no change.
`allocated` on the row makes `cash = paid - allocated` a column expression the database can check (D5) instead of a
sum. The allocation is dated the day it is applied, so the daily fee for that day still uses the old base and the next
day the new one. `recorded_by = 'system'` keeps the column not null; the UI shows "Credit balance" by `source`.

Rejected: a separate allocation table (every outstanding computation and `LateFees` would need a union); computing
cash from `PAYMENT` rows only (no database check could then bound `credited`).

### D5. Credit notes table and invoice column

```sql
create table credit_note (id uuid primary key, invoice_id uuid not null references invoice (id),
  contract_id uuid not null, amount numeric(19,2) not null, reason varchar(500) not null,
  issued_by varchar(255) not null, issued_at timestamptz not null,
  constraint credit_note_amount_check check (amount > 0),
  constraint credit_note_reason_check check (reason !~ '^\s*$'));
create index credit_note_invoice_idx on credit_note (invoice_id, issued_at, id);
-- in this order: allocated (D4, with invoice_allocated_check) first, because invoice_credited_check reads it
alter table invoice add column allocated numeric(19,2) not null default 0,
  add constraint invoice_allocated_check check (allocated >= 0 and allocated <= paid);
alter table invoice add column credited numeric(19,2) not null default 0,
  add constraint invoice_credited_check check (credited >= 0 and credited <= paid - allocated);
```

V8 adds `allocated` before `invoice_credited_check`, in this order, since the check references it.
`reason !~ '^\s*$'` also refuses tabs and newlines only, which `btrim` (spaces only) would let through.
`contract_id` is copied from the invoice in the same insert (`insert ... select contract_id from invoice where id = ?`),
so it cannot disagree. All new columns default, existing rows satisfy every check; no backfill.

### D6. Endpoint, check order and the service transaction

`POST /api/billing/invoices/{id}/credit-notes`, body `{amount, reason, version}`, 201 with `Location`
`/api/billing/invoices/{id}` and the detail (a new document, like a payment). `CreditNoteRequest(@NotNull
@DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 2) BigDecimal amount, @NotBlank
@Size(max = 500) @Pattern(no NUL) String reason, @NotNull Long version)`, reason stripped null-safely in the compact
constructor as in `WaiverRequest`. `SecurityConfig` matches the path with the existing `WAIVER` rule (same roles, same
username rule; `issued_by` is `varchar(255)`). `ApiExceptionHandler` already gives 400 malformed / 422 unknown field or
wrong type. Order: 401, 403, 400, 422 fields, 404, 409 stale version, 422 `amount` above creditable (field names
only, no values).

`InvoiceService.credit` in one transaction:

1. validate (422); load the invoice (404); compare version (409); check `amount <= creditable` (422);
2. lock the contract's balance row (D2), so the lock order is always balance, then invoices;
3. `update invoice set credited = credited + ?, version = version + 1 where id = ? and version = ? and
   status = 'PAID' and credited + ? <= paid - allocated`; 0 rows is 409;
4. insert `credit_note`; `balance += amount`; `CreditBalance.apply(contractId, today)`;
5. return the detail.

Payments, waivers and the job's per-invoice step lock one invoice row only, so no lock cycle is possible. The job's
balance pass takes the balance lock first, like the credit note.

### D7. Concurrency and idempotency

- The credited invoice is `PAID`, so no payment, waiver or job step writes it; only a second credit note can race it,
  and the version guard makes one of them 409.
- The invoices an allocation pays are `ISSUED`/`OVERDUE`: the allocation's `for update` read sees the latest
  committed row and bumps its version by one, so a payment or waiver holding the older version gets 409 (the UI
  reloads) and the job retries on fresh state. If a payment commits first and settles the invoice, the allocation
  skips it and the balance stays.
- Two credit notes or a credit note and the job pass on one contract: serialized by the balance row; the check
  `balance >= 0` is the last guard.
- Idempotency: a resent request carries a stale version and gets 409; the job pass is idempotent because a spent
  balance is 0.00. No idempotency key.

### D8. Detail response and privacy

`InvoiceResponse` gains `credited` (detail and list, a column like `paid`), and for the detail only `creditable`
(D1 formula, computed by the service so the UI never re-implements it), `creditNotes[{amount, reason, issuedBy,
issuedAt}]` (order by `issued_at, id`) and `creditBalance` (the contract's balance, 0.00 without a row); `Payment`
gains `source`, and payments are ordered by `paid_on, recorded_at, id` so equal timestamps sort the same every time.
`allocated` is not exposed. `reason` is null (absent) unless the caller has `accountant` or `admin`, the same
`seesReason` flag the waiver uses. No contract-balance endpoint. Log lines carry invoice and contract ids only.

### D9. No event

The balance and allocations are internal to Billing; Contracts closes on `FinalInvoiceIssued` and does not care about
payments. No outbox row.

### D10. UI

`CreditNoteForm.tsx` copies `WaiverForm.tsx` (dialog, busy flag, generation check, 409/404/422/403 handling) with
two fields. `Detail.tsx`: the form is offered to `accountant` (and so `admin`, via `hasRole`) when the server's
`creditable` is above 0.00, after the payment and waiver forms; the hint "Up to {creditable}" and the client amount
check use the same field. `Loaded` adds the "Credited" and "Contract credit balance" facts, the "Credit notes" table
through `Lines` (heads with "Reason" only when any note has one; amount last so it is right-aligned), and "Credit
balance" in the payments table for `source === 'CREDIT'`. After 201 the form is remounted by key (`credited`), the
status region says "Credit note issued" and focus moves to the `h1` as after a waiver. `api.ts` gains
`issueCreditNote` and the types. No new shared dependency.

### D11. ADR

ADR 0018 records D1 to D4 as finally specified (a charge reduction on a settled invoice, refunded into a stored,
locked contract balance, the invoice stays `PAID`, and the identity of D1; allocation as payment rows, oldest due
first, at issue time and in the job; allocations never creditable;
no payout; leftover balance stays).

### D12. Review fixes (group 6)

Minors from code and security review, fixed before the PR:

- **Second submit while busy.** `CreditNoteForm` opened the dialog again when the form was submitted while a request
  was pending, and `send` then returned early, leaving it open. The form's submit handler returns at once while
  `busy` is set, and "Issue" is `disabled` while busy (still `--color-ink-disabled` on `--control`, no opacity), so
  one request goes out and no dialog stays open.
- **Credited only on PAID, in the database.** V8 gets `invoice_credited_paid_check check (credited = 0 or status =
  'PAID')`, added after `invoice_credited_check`. A credited invoice is `PAID` and nothing moves a `PAID` invoice to
  another status, so existing writers are unaffected. V8 is edited in place: it is not on `main`, so no shared
  database has applied it. A local dev database that already ran this branch's V8 fails Flyway validation and is
  recreated by the owner; tests use fresh containers.
- **Invisible reasons.** `strip()` and `@NotBlank` only remove `Character.isWhitespace` / ASCII spaces, so a reason
  of U+00A0, U+200B or U+FEFF passed and stored an invisible text. `CreditNoteRequest.reason` and
  `WaiverRequest.reason` get `@Pattern(regexp = "(?s).*[^\s\p{Z}\u200B\uFEFF].*", message = "must not be
  blank")` next to the NUL pattern (both in `@Pattern.List`), so the field needs one visible character; 422 names
  `reason`. The database checks (`credit_note_reason_check`, `invoice_waiver_shape_check`) stay as they are, a
  backstop for ASCII whitespace only; the API is the one writer (`ponytail:` note on the pattern).
- **"Nothing to pay".** The detail showed it for any `FINAL` invoice with outstanding 0.00, so a final invoice paid
  by cash said "Nothing to pay". Per the `billing-ui` spec it is shown only when the final invoice's amount is 0.00;
  a paid one simply has no payment form. `docs/modules/billing.md` (Screens, detail row) says "A final invoice of
  0.00 says "Nothing to pay"; an invoice with nothing outstanding has no payment form".
- **Redundant lock.** `BillingJob`'s balance pass called `balances.lock(contractId)` before `balances.apply`, which
  locks the row itself. The extra call goes; behaviour is unchanged, so no new test.

## Worked numbers

Contracts worked example, installments 316.67, installment 1 due 2027-02-01, installment 2 issued 2027-02-15 and due
2027-03-01.

| Case | Before | Credit note | After |
| --- | --- | --- | --- |
| Refund paid fees | inst. 1 `PAID` by 326.99 cash (316.67 + fees 10.32), inst. 2 `SCHEDULED` | 10.32 on inst. 1, 2027-02-05 | inst. 1 unchanged, `credited` 10.32, `creditable` 316.67; balance 10.32. Run 2027-02-15 issues inst. 2 and applies 10.32: paid 10.32, outstanding 306.35, balance 0.00 |
| Balance pays an overdue invoice | inst. 2 `OVERDUE`, fees 10.16 (10.00 + 0.16) after the run 2027-03-03, nothing paid | 200.00 on inst. 1, 2027-03-03 | inst. 2 paid 200.00, outstanding 126.83, `OVERDUE`. Fee for 03-03: 316.67 x 0.0005 = 0.158335 -> 0.16; for 03-04: 116.67 x 0.0005 = 0.058335 -> 0.06 |
| Several open | outstanding 126.99 (overdue) and 316.67 (issued) | 300.00 | first +126.99 `PAID`, second +173.01, outstanding 143.66, balance 0.00 |
| Cap | inst. 1 cash 326.99, credited 10.32 | 316.68 / 316.67 | 422 / 201 |
| Paid by the balance | inst. 2 `PAID` by 316.67 `CREDIT` | 0.01 | 422, `creditable` 0.00 |
| Partly by the balance | inst. 2 `PAID` by 10.32 `CREDIT` + 306.35 cash | 306.36 / 306.35 | 422 / 201 |
| Early termination | balance 50.00; return 2027-08-15, final invoice 11691.66 | – | run 2027-08-16: final +50.00, outstanding 11641.66 |

All amounts are already in cents; `min` and subtraction are exact, so no rounding happens anywhere in this change.

## Risks / Trade-offs

- [A credit note and a waiver can both relieve the same fees] → possible when fees were waived on one invoice and its
  cash is later credited; both are accountant decisions with a stored reason, not blocked. Open question.
- [A credit note cannot be undone] → confirmation dialog naming the amount; a mistake needs a manual database fix.
- [Leftover balance on a closed or cancelled contract is never used] → shown on every invoice of the contract;
  payout or transfer is out of scope. Open question.
- [The reason is free text with no retention rule] → shown only to accountant and admin, never logged; added to the
  Known limits in `docs/security.md` next to the waiver reason.
- [The job pass scans `credit_balance where balance > 0` daily] → rows stay small; a contract with a leftover balance
  is visited every night and does nothing (`ponytail:` note on the query).

## Migration Plan

One additive Flyway migration, V8, deployed with the code. New columns default (`credited` 0, `allocated` 0, `source`
`PAYMENT`), new tables start empty, existing rows satisfy every check. Rollback: deploy the previous build. It ignores
the new tables and columns; payments it records get the default source `PAYMENT` and leave `allocated` alone, so
`cash` stays right. `paid` already includes allocations, so outstanding stays right, while credit notes and the
balance vanish from the detail until the build returns.

## Open Questions (owner)

1. Should the balance also pay invoices that are already open or overdue, or only invoices issued after the credit
   note? Default: open invoices, oldest due first.
2. What happens to a balance left on a closed or cancelled contract? Default: it stays and is shown; no payout, no
   transfer.
3. May a credit note and a waiver relieve the same fees? Default: yes, not blocked.
4. Should a credit note be reversible? Default: no.
5. Is an allocation dated the day it is applied (lowers the daily fee from the next day) acceptable, rather than
   backdated? Default: dated the day applied.
