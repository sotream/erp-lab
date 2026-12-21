#!/usr/bin/env bash
# The login a service runs as, apart from the owner that runs its migrations (ADR 0024). The app role owns nothing, so
# row-level security (FORCE on the tenant tables) always applies to it. Idempotent: runs once on an empty data dir
# and again on every `scripts/infra.sh up`, which also covers a data dir created before this script existed.
# Only fleet so far; the other services join when their tables get tenant_id.
set -euo pipefail
: "${FLEET_APP_DB_PASSWORD:?FLEET_APP_DB_PASSWORD is not set}"
su="${POSTGRES_USER:-postgres}"

psql -v ON_ERROR_STOP=1 -q -U "$su" -d postgres -v pw="$FLEET_APP_DB_PASSWORD" <<'SQL'
select format('create role fleet_app login password %L', :'pw')
  where not exists (select from pg_roles where rolname = 'fleet_app') \gexec
select format('alter role fleet_app password %L', :'pw') \gexec
grant connect on database fleet to fleet_app;
SQL

psql -v ON_ERROR_STOP=1 -q -U "$su" -d fleet <<'SQL'
grant usage on schema public to fleet_app;
grant select, insert, update, delete on all tables in schema public to fleet_app;
grant usage, select on all sequences in schema public to fleet_app;
alter default privileges for role fleet in schema public grant select, insert, update, delete on tables to fleet_app;
alter default privileges for role fleet in schema public grant usage, select on sequences to fleet_app;
SQL
