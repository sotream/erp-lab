-- A waived invoice must carry a non-blank reason (design D1).
alter table invoice drop constraint invoice_waiver_shape_check;
alter table invoice add constraint invoice_waiver_shape_check check (
  (fees_waived = 0 and waived_at is null and waived_by is null and waiver_reason is null)
  or (fees_waived > 0 and waived_at is not null and waived_by is not null and waiver_reason is not null
      and length(btrim(waiver_reason)) > 0));
