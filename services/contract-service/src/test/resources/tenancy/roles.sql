-- Mirrors infra/postgres/init/02-app-roles.sh: contract_owner owns the schema and runs Flyway, contract_app is what the
-- service connects as. Neither is a superuser, so row-level security applies to both (the owner through FORCE).
create role contract_owner login password 'owner';
create role contract_app login password 'app';
alter schema public owner to contract_owner;
alter default privileges for role contract_owner in schema public
    grant select, insert, update, delete on tables to contract_app;
alter default privileges for role contract_owner in schema public
    grant usage, select on sequences to contract_app;
-- Cross-tenant reads for gauges (ADR 0025): owns nothing, no bypass privilege; policies and grants come with the migrations.
create role contract_sys login password 'sys';
