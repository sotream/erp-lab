alter table contract drop constraint contract_status_check;
alter table contract add constraint contract_status_check
    check (status in ('DRAFT','SIGNING','SIGNED','CANCELLED'));
alter table contract add column signed_by varchar(255);
alter table contract add column signed_at timestamptz;
