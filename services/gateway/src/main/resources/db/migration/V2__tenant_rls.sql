-- ADR 0027: a transaction reaches only the tenant it names, also for the owner. gateway_app (created by
-- 02-app-roles.sh before the gateway starts) may read and update, never add or remove.
alter table tenant enable row level security;
alter table tenant force row level security;
create policy tenant_own on tenant
    using (id = nullif(current_setting('app.tenant_id', true), ''))
    with check (id = nullif(current_setting('app.tenant_id', true), ''));
grant select, update on tenant to gateway_app;
