#!/usr/bin/env bash
# The login a service runs as, apart from the owner that runs its migrations (ADR 0024). The app role owns nothing, so
# row-level security (FORCE on the tenant tables) always applies to it. Idempotent: runs once on an empty data dir
# and again on every `scripts/infra.sh up`, which also covers a data dir created before this script existed.
set -euo pipefail
su="${POSTGRES_USER:-postgres}"

for svc in fleet customer contract billing; do
  var="$(echo "$svc" | tr a-z A-Z)_APP_DB_PASSWORD"
  pw="${!var:?$var is not set}"
  role="${svc}_app"

  psql -v ON_ERROR_STOP=1 -q -U "$su" -d postgres -v pw="$pw" -v role="$role" -v db="$svc" <<'SQL'
select format('create role %I login password %L', :'role', :'pw')
  where not exists (select from pg_roles where rolname = :'role') \gexec
select format('alter role %I password %L', :'role', :'pw') \gexec
select format('grant connect on database %I to %I', :'db', :'role') \gexec
SQL

  psql -v ON_ERROR_STOP=1 -q -U "$su" -d "$svc" -v role="$role" -v owner="$svc" <<'SQL'
select format('grant usage on schema public to %I', :'role') \gexec
select format('grant select, insert, update, delete on all tables in schema public to %I', :'role') \gexec
select format('grant usage, select on all sequences in schema public to %I', :'role') \gexec
select format('alter default privileges for role %I in schema public grant select, insert, update, delete on tables to %I', :'owner', :'role') \gexec
select format('alter default privileges for role %I in schema public grant usage, select on sequences to %I', :'owner', :'role') \gexec
SQL

  # ADR 0025: a cross-tenant login for gauges and the outbox relay. It owns nothing and gets no default privileges:
  # the service's migrations grant it what it may read or change, and add the row-level-security policies for it.
  sysvar="$(echo "$svc" | tr a-z A-Z)_SYS_DB_PASSWORD"
  if [[ -n "${!sysvar:-}" ]]; then
    psql -v ON_ERROR_STOP=1 -q -U "$su" -d postgres -v pw="${!sysvar}" -v role="${svc}_sys" -v db="$svc" <<'SQL'
select format('create role %I login password %L', :'role', :'pw')
  where not exists (select from pg_roles where rolname = :'role') \gexec
select format('alter role %I password %L', :'role', :'pw') \gexec
select format('grant connect on database %I to %I', :'db', :'role') \gexec
SQL
    psql -v ON_ERROR_STOP=1 -q -U "$su" -d "$svc" -v role="${svc}_sys" <<'SQL'
select format('grant usage on schema public to %I', :'role') \gexec
SQL
  fi
done

# The gateway (ADR 0027). No default privileges: its migrations grant gateway_app what it needs on each table.
pw="${GATEWAY_APP_DB_PASSWORD:?GATEWAY_APP_DB_PASSWORD is not set}"
psql -v ON_ERROR_STOP=1 -q -U "$su" -d postgres -v pw="$pw" <<'SQL'
select format('create role gateway_app login password %L', :'pw')
  where not exists (select from pg_roles where rolname = 'gateway_app') \gexec
select format('alter role gateway_app password %L', :'pw') \gexec
grant connect on database gateway to gateway_app;
SQL
psql -v ON_ERROR_STOP=1 -q -U "$su" -d gateway -c 'grant usage on schema public to gateway_app'
