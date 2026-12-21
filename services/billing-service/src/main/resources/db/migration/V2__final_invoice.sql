-- V1 declared `check (amount > 0)` inline; Postgres named it invoice_amount_check. Every new constraint is named.
alter table invoice add column kind varchar(11) not null default 'INSTALLMENT';
alter table invoice add constraint invoice_kind_values_check check (kind in ('INSTALLMENT','FINAL'));
alter table invoice alter column installment drop not null, alter column installments drop not null;
alter table invoice add constraint invoice_final_shape_check
  check ((kind = 'FINAL') = (installment is null and installments is null));
alter table invoice drop constraint invoice_amount_check;
alter table invoice add constraint invoice_amount_positive_check check (amount > 0 or (kind = 'FINAL' and amount = 0));
alter table invoice add column return_id uuid, add column return_date date, add column months_of_use integer,
  add column km_per_year integer, add column km_allowance integer, add column km_driven integer,
  add column km_excess integer, add column excess_charge numeric(19,2);
create unique index invoice_final_idx on invoice (contract_id) where kind = 'FINAL';

create table invoice_damage (
  invoice_id uuid not null references invoice (id), position integer not null,
  description varchar(200) not null, amount numeric(19,2) not null,
  constraint invoice_damage_amount_check check (amount > 0 and amount <= 20000),
  primary key (invoice_id, position)
);

create table outbox (
    seq         bigserial    primary key,
    event_id    uuid         not null unique,
    topic       varchar(100) not null,
    message_key varchar(100) not null,
    payload     text         not null,
    created_at  timestamptz  not null,
    sent_at     timestamptz
);
create index outbox_unsent_idx on outbox (seq) where sent_at is null;
