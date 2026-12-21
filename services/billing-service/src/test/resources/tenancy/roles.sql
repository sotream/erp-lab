-- Mirrors infra/postgres/init/02-app-roles.sh: billing_owner owns the schema and runs Flyway, billing_app is what the
-- service connects as. Neither is a superuser, so row-level security applies to both (the owner through FORCE).
create role billing_owner login password 'owner';
create role billing_app login password 'app';
alter schema public owner to billing_owner;
alter default privileges for role billing_owner in schema public
    grant select, insert, update, delete on tables to billing_app;
alter default privileges for role billing_owner in schema public
    grant usage, select on sequences to billing_app;
-- Cross-tenant reads for gauges (ADR 0025): owns nothing, no bypass privilege; policies and grants come with the migrations.
create role billing_sys login password 'sys';
