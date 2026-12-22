#!/usr/bin/env bash
# The gateway's own database and owner login (ADR 0027). Idempotent: 01 creates it on an empty data dir, and
# `scripts/infra.sh up` reruns this so a data volume made before the gateway had a database gets one too.
set -euo pipefail
su="${POSTGRES_USER:-postgres}"
pw="${GATEWAY_DB_PASSWORD:?GATEWAY_DB_PASSWORD is not set}"
psql -v ON_ERROR_STOP=1 -q -U "$su" -d postgres -v pw="$pw" <<'SQL'
select format('create role gateway login password %L', :'pw')
  where not exists (select from pg_roles where rolname = 'gateway') \gexec
select format('alter role gateway password %L', :'pw') \gexec
select 'create database gateway owner gateway'
  where not exists (select from pg_database where datname = 'gateway') \gexec
revoke connect on database gateway from public;
SQL
