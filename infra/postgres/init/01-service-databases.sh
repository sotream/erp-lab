#!/usr/bin/env bash
# Runs once on an empty data dir: one login + one database per service, connectable only by its owner.
set -euo pipefail

for svc in fleet customer contract billing gateway; do
  pw_var="$(echo "$svc" | tr a-z A-Z)_DB_PASSWORD"
  psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres \
    -v svc="$svc" -v pw="${!pw_var}" <<'SQL'
CREATE ROLE :"svc" LOGIN PASSWORD :'pw';
CREATE DATABASE :"svc" OWNER :"svc";
REVOKE CONNECT ON DATABASE :"svc" FROM PUBLIC;
SQL
done
