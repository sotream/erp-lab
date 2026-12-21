-- Buyout invoices (design D8 of add-vehicle-buyout). Renamed checks keep their names; existing rows keep the new columns null.
alter table invoice drop constraint invoice_kind_values_check;
alter table invoice add constraint invoice_kind_values_check check (kind in ('INSTALLMENT','FINAL','SWAP','BUYOUT'));
alter table invoice drop constraint invoice_amount_positive_check;
alter table invoice add constraint invoice_amount_positive_check check (amount > 0 or (kind in ('FINAL','BUYOUT') and amount = 0));
alter table invoice drop constraint invoice_late_return_shape_check;
alter table invoice add constraint invoice_late_return_shape_check check (
  (contract_end is null and days_late is null and monthly_payment is null and late_return_charge is null)
  or (kind in ('FINAL','BUYOUT') and contract_end is not null and days_late is not null
      and monthly_payment is not null and late_return_charge is not null and days_late > 0
      and monthly_payment > 0 and late_return_charge >= 0));
alter table invoice drop constraint invoice_early_termination_shape_check;
alter table invoice add constraint invoice_early_termination_shape_check check (
  (installments_voided is null and remaining_principal is null and termination_penalty is null)
  or (kind = 'FINAL' and installments_voided is not null and remaining_principal is not null
      and termination_penalty is not null and installments_voided > 0 and remaining_principal >= 0
      and termination_penalty >= 0 and amount >= remaining_principal + termination_penalty)
  or (kind = 'BUYOUT' and installments_voided is not null and remaining_principal is not null
      and termination_penalty is null and installments_voided > 0 and remaining_principal >= 0
      and amount >= remaining_principal));
alter table invoice add column buyout_date date, add column residual_value numeric(19,2);
alter table invoice add constraint invoice_buyout_shape_check check (
  (kind = 'BUYOUT' and buyout_date is not null and residual_value is not null and residual_value >= 0
     and amount >= residual_value and return_id is null and swap_id is null and months_of_use is null
     and km_per_year is null and km_allowance is null and km_driven is null and km_excess is null
     and km_excess_billed is null and excess_charge is null)
  or (kind <> 'BUYOUT' and buyout_date is null and residual_value is null));
create unique index invoice_closing_idx on invoice (contract_id) where kind in ('FINAL', 'BUYOUT');
