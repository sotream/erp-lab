-- Tenant isolation (ADR 0024): every tenant-owned row carries tenant_id, and row-level security shows a transaction
-- only the rows of the tenant it set with set_config('app.tenant_id', ..., true).
-- Rows from before this change belong to the default tenant 'acme' (ADR 0023). outbox and processed_event hold ids
-- only and are read by the relay for all tenants, so they stay outside RLS until the event envelope carries the tenant.

alter table vehicle              add column tenant_id varchar(63);
alter table vehicle_return       add column tenant_id varchar(63);
alter table vehicle_return_damage add column tenant_id varchar(63);
alter table vehicle_swap         add column tenant_id varchar(63);
alter table vehicle_swap_damage  add column tenant_id varchar(63);

update vehicle               set tenant_id = 'acme';
update vehicle_return        set tenant_id = 'acme';
update vehicle_return_damage set tenant_id = 'acme';
update vehicle_swap          set tenant_id = 'acme';
update vehicle_swap_damage   set tenant_id = 'acme';

-- The default is the transaction's tenant, so an insert that names no tenant gets its own and never a constant.
-- Outside a transaction that set a tenant it is NULL or '', and the NOT NULL and the format check refuse the row.
do $$
declare t text;
begin
  foreach t in array array['vehicle', 'vehicle_return', 'vehicle_return_damage', 'vehicle_swap', 'vehicle_swap_damage'] loop
    execute format('alter table %I alter column tenant_id set default nullif(current_setting(''app.tenant_id'', true), '''')', t);
    execute format('alter table %I alter column tenant_id set not null', t);
    execute format('alter table %I add constraint %I check (tenant_id ~ ''^[a-z0-9][a-z0-9-]{0,62}$'')', t, t || '_tenant_check');
    execute format('alter table %I enable row level security', t);
    execute format('alter table %I force row level security', t);
    execute format('create policy tenant_isolation on %I using (tenant_id = nullif(current_setting(''app.tenant_id'', true), ''''))', t);
  end loop;
end $$;

-- A VIN is unique per tenant: two companies can own cars the other has never heard of, and a clash must not tell
-- one tenant that another holds a VIN.
alter table vehicle drop constraint vehicle_vin_key;
alter table vehicle add constraint vehicle_tenant_vin_key unique (tenant_id, vin);
