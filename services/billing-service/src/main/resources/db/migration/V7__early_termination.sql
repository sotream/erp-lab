-- Early-termination payoff (design D7): all three null, or all set on a FINAL invoice. Every constraint is named.
alter table invoice add column installments_voided integer, add column remaining_principal numeric(19,2),
  add column termination_penalty numeric(19,2);
alter table invoice add constraint invoice_early_termination_shape_check check (
  (installments_voided is null and remaining_principal is null and termination_penalty is null)
  or (kind = 'FINAL' and installments_voided is not null and remaining_principal is not null
      and termination_penalty is not null and installments_voided > 0 and remaining_principal >= 0
      and termination_penalty >= 0 and amount >= remaining_principal + termination_penalty));
