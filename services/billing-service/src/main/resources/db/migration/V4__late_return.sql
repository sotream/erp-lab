-- Rent for a late return (design D8): all null unless the return was after the contract end. Every constraint is named.
alter table invoice add column contract_end date, add column days_late integer,
  add column monthly_payment numeric(19,2), add column late_return_charge numeric(19,2);
alter table invoice add constraint invoice_late_return_shape_check check (
  (contract_end is null and days_late is null and monthly_payment is null and late_return_charge is null)
  or (kind = 'FINAL' and contract_end is not null and days_late is not null and monthly_payment is not null
      and late_return_charge is not null and days_late > 0 and monthly_payment > 0 and late_return_charge >= 0));
