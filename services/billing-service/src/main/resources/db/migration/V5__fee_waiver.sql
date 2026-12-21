-- Fee waiver (design D1): the waived amount and its record live on the invoice row. Every constraint is named.
-- A CHECK passes on NULL, so each "all set" branch says `is not null`.
alter table invoice add column fees_waived numeric(19,2) not null default 0,
  add column waiver_reason varchar(500), add column waived_by varchar(255), add column waived_at timestamptz;
alter table invoice add constraint invoice_waiver_shape_check check (
  (fees_waived = 0 and waived_at is null and waived_by is null and waiver_reason is null)
  or (fees_waived > 0 and waived_at is not null and waived_by is not null and waiver_reason is not null));
alter table invoice add constraint invoice_fees_waived_check check (fees_waived <= late_fees);
-- V1's unnamed multi-column check on paid, named invoice_check by Postgres.
alter table invoice drop constraint invoice_check;
alter table invoice add constraint invoice_paid_check check (paid >= 0 and paid <= amount + late_fees - fees_waived);
