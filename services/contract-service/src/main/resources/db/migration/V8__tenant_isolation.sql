-- Tenant isolation (ADR 0024): every tenant-owned row carries tenant_id, and row-level security shows a transaction
-- only the rows of the tenant it set with set_config('app.tenant_id', ..., true).
-- Rows from before this change belong to the default tenant 'acme' (ADR 0023).

alter table contract add column tenant_id varchar(63);
alter table contract_schedule_row add column tenant_id varchar(63);
alter table contract_vehicle_swap add column tenant_id varchar(63);

update contract set tenant_id = 'acme';
update contract_schedule_row set tenant_id = 'acme';
update contract_vehicle_swap set tenant_id = 'acme';

-- The default is the transaction's tenant, so an insert that names no tenant gets its own and never a constant.
-- Outside a transaction that set a tenant it is NULL or '', and the NOT NULL and the format check refuse the row.
do $$
declare t text;
begin
  foreach t in array array['contract', 'contract_schedule_row', 'contract_vehicle_swap'] loop
    execute format('alter table %I alter column tenant_id set default nullif(current_setting(''app.tenant_id'', true), '''')', t);
    execute format('alter table %I alter column tenant_id set not null', t);
    execute format('alter table %I add constraint %I check (tenant_id ~ ''^[a-z0-9][a-z0-9-]{0,62}$'')', t, t || '_tenant_check');
    execute format('alter table %I enable row level security', t);
    execute format('alter table %I force row level security', t);
    execute format('create policy tenant_isolation on %I using (tenant_id = nullif(current_setting(''app.tenant_id'', true), ''''))', t);
  end loop;
end $$;

-- The system login (ADR 0025) counts contracts of all tenants for the saga gauges. Nothing else: no write, no other table.
grant select on contract to contract_sys;
create policy sys_read on contract for select to contract_sys using (true);
