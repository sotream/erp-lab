-- Mirrors infra/postgres/init/02-app-roles.sh: fleet_owner owns the schema and runs Flyway, fleet_app is what the
-- service connects as. Neither is a superuser, so row-level security applies to both (the owner through FORCE).
create role fleet_owner login password 'owner';
create role fleet_app login password 'app';
alter schema public owner to fleet_owner;
alter default privileges for role fleet_owner in schema public
    grant select, insert, update, delete on tables to fleet_app;
alter default privileges for role fleet_owner in schema public
    grant usage, select on sequences to fleet_app;
-- Cross-tenant outbox relay (ADR 0025): owns nothing, no bypass privilege; policies and grants come with the migrations.
create role fleet_sys login password 'sys';
