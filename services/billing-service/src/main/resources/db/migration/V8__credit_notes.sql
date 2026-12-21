-- Credit notes and the contract credit balance (design D2, D4, D5). Every constraint is named; all columns default,
-- so existing rows satisfy every check.
create table credit_balance (
  contract_id uuid primary key, balance numeric(19,2) not null, updated_at timestamptz not null,
  constraint credit_balance_not_negative_check check (balance >= 0));
create table credit_note (
  id uuid primary key, invoice_id uuid not null references invoice (id), contract_id uuid not null,
  amount numeric(19,2) not null, reason varchar(500) not null, issued_by varchar(255) not null,
  issued_at timestamptz not null,
  constraint credit_note_amount_check check (amount > 0),
  constraint credit_note_reason_check check (reason !~ '^\s*$'));
create index credit_note_invoice_idx on credit_note (invoice_id, issued_at, id);
alter table invoice_payment add column source varchar(7) not null default 'PAYMENT',
  add constraint invoice_payment_source_check check (source in ('PAYMENT', 'CREDIT'));
-- allocated first: invoice_credited_check reads it
alter table invoice add column allocated numeric(19,2) not null default 0,
  add constraint invoice_allocated_check check (allocated >= 0 and allocated <= paid);
alter table invoice add column credited numeric(19,2) not null default 0,
  add constraint invoice_credited_check check (credited >= 0 and credited <= paid - allocated),
  add constraint invoice_credited_paid_check check (credited = 0 or status = 'PAID');
