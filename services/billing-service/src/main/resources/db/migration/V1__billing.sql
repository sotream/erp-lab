create table invoice (
  id uuid primary key, contract_id uuid not null, customer_id uuid not null, customer_name varchar(250) not null,
  installment integer not null, installments integer not null, issue_date date not null, due_date date not null,
  amount numeric(19,2) not null check (amount > 0),
  late_fees numeric(19,2) not null default 0, paid numeric(19,2) not null default 0,
  status varchar(10) not null check (status in ('SCHEDULED','ISSUED','OVERDUE','PAID','VOID')),
  issued_on date, created_at timestamptz not null, version bigint not null,
  unique (contract_id, installment), check (paid >= 0 and paid <= amount + late_fees)
);
create index invoice_due_idx on invoice (due_date, id);
create index invoice_open_idx on invoice (status, issue_date) where status in ('SCHEDULED','ISSUED','OVERDUE');
create table invoice_payment (
  id uuid primary key, invoice_id uuid not null references invoice (id), amount numeric(19,2) not null check (amount > 0),
  paid_on date not null, recorded_by varchar(255) not null, recorded_at timestamptz not null
);
create table late_fee (
  invoice_id uuid not null references invoice (id), fee_date date not null,
  kind varchar(8) not null check (kind in ('ONE_OFF','DAILY')), amount numeric(19,2) not null check (amount > 0),
  primary key (invoice_id, fee_date, kind)
);
create table processed_event (event_id uuid primary key, processed_at timestamptz not null);
