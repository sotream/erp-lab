-- Tenant isolation (ADR 0024): every tenant-owned row carries tenant_id, and row-level security shows a transaction
-- only the rows of the tenant it set with set_config('app.tenant_id', ..., true).
-- Rows from before this change belong to the default tenant 'acme' (ADR 0023).
-- Events carry tenantId (change tenant-events); rows from before belong to the default tenant.

alter table outbox add column tenant_id varchar(63);
alter table processed_event add column tenant_id varchar(63);

update outbox set tenant_id = 'acme';
update processed_event set tenant_id = 'acme';

-- The default is the transaction's tenant, so an insert that names no tenant gets its own and never a constant.
-- Outside a transaction that set a tenant it is NULL or '', and the NOT NULL and the format check refuse the row.
do $$
declare t text;
begin
  foreach t in array array['outbox', 'processed_event'] loop
    execute format('alter table %I alter column tenant_id set default nullif(current_setting(''app.tenant_id'', true), '''')', t);
    execute format('alter table %I alter column tenant_id set not null', t);
    execute format('alter table %I add constraint %I check (tenant_id ~ ''^[a-z0-9][a-z0-9-]{0,62}$'')', t, t || '_tenant_check');
    execute format('alter table %I enable row level security', t);
    execute format('alter table %I force row level security', t);
    execute format('create policy tenant_isolation on %I using (tenant_id = nullif(current_setting(''app.tenant_id'', true), ''''))', t);
  end loop;
end $$;

-- The outbox relay (ADR 0025) serves every tenant through contract_sys: it reads unsent rows and marks them sent.
-- Nothing else: no insert, no delete, no other column, no other table.
grant select, update (sent_at) on outbox to contract_sys;
create policy sys_relay_read on outbox for select to contract_sys using (true);
create policy sys_relay_mark on outbox for update to contract_sys using (true) with check (true);
