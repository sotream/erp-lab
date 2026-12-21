alter table contract drop constraint contract_status_check;
alter table contract add constraint contract_status_check
    check (status in ('DRAFT','SIGNING','SIGNED','BUYING_OUT','RETURNING','CLOSED','CANCELLED'));
alter table contract add column buyout_date date, add column buyout_requested_by varchar(255),
    add column buyout_requested_at timestamptz;
alter table contract add constraint contract_buyout_shape_check check (
    ((buyout_date is null) = (buyout_requested_by is null))
    and ((buyout_date is null) = (buyout_requested_at is null))
    and (status <> 'BUYING_OUT' or buyout_date is not null)
    and (buyout_date is null or (status in ('BUYING_OUT', 'CLOSED') and return_id is null)));
