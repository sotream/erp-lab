-- Swap invoices (design D8 of add-vehicle-swap). Every constraint is named; existing rows keep all new columns null.
alter table invoice drop constraint invoice_kind_values_check;
alter table invoice add constraint invoice_kind_values_check check (kind in ('INSTALLMENT','FINAL','SWAP'));
alter table invoice drop constraint invoice_final_shape_check;
alter table invoice add constraint invoice_installment_shape_check
  check ((kind = 'INSTALLMENT') = (installment is not null and installments is not null)
    and (kind = 'INSTALLMENT' or (installment is null and installments is null)));
alter table invoice add column swap_id uuid, add column swap_date date, add column km_excess_billed integer;
alter table invoice add constraint invoice_swap_shape_check check (
  (kind = 'SWAP' and swap_id is not null and swap_date is not null and return_id is null
     and months_of_use is not null and km_per_year is not null and km_allowance is not null and km_driven is not null
     and km_excess is not null and km_excess_billed is not null and excess_charge is not null and amount > 0)
  or (kind <> 'SWAP' and swap_id is null and swap_date is null));
alter table invoice add constraint invoice_km_excess_billed_check check (
  (km_excess_billed is null or km_excess_billed >= 0) and (kind <> 'INSTALLMENT' or km_excess_billed is null));
create unique index invoice_swap_idx on invoice (swap_id) where kind = 'SWAP';
