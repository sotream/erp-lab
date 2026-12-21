alter table contract drop constraint contract_status_check;
alter table contract add constraint contract_status_check
    check (status in ('DRAFT','SIGNING','SIGNED','RETURNING','CLOSED','CANCELLED'));
alter table contract add column return_id uuid, add column returned_at timestamptz,
    add column closed_at timestamptz, add column final_invoice_id uuid;
