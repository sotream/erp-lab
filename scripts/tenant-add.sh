#!/usr/bin/env bash
# Onboard a tenant on the running stack (ADR 0027): a row in the gateway's tenant table and a first admin user in
# Keycloak with the tenant_id attribute and the role admin. Safe to rerun for the row; refuses an existing user.
# usage: scripts/tenant-add.sh <tenant-id> "<Tenant name>" <admin-username> [initials]
set -euo pipefail
USAGE='usage: scripts/tenant-add.sh <tenant-id> "<Tenant name>" <admin-username> [initials]'
cd "$(dirname "${BASH_SOURCE[0]}")/.."

id="${1:-}"; name="${2:-}"; admin="${3:-}"
[[ $# -ge 3 && $# -le 4 ]] || { echo "$USAGE" >&2; exit 1; }
[[ $id =~ ^[a-z][a-z0-9-]{1,31}$ ]] || { echo "tenant-id must be a lowercase slug (2-32 of a-z, 0-9, -)" >&2; echo "$USAGE" >&2; exit 1; }
name="$(printf '%s' "$name" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//')"
(( ${#name} >= 1 && ${#name} <= 60 )) || { echo "name must be 1-60 characters" >&2; echo "$USAGE" >&2; exit 1; }
[[ $admin =~ ^[a-z0-9][a-z0-9._-]{1,63}$ ]] || { echo "admin-username must be lowercase letters, digits, . _ -" >&2; echo "$USAGE" >&2; exit 1; }
initials="$(printf '%s' "${4:-${id:0:2}}" | tr a-z A-Z)"
[[ $initials =~ ^[A-Z0-9]{1,3}$ ]] || { echo "initials must be 1-3 letters or digits" >&2; echo "$USAGE" >&2; exit 1; }

[[ -n "$(docker compose ps --status running -q postgres keycloak | head -1)" ]] \
  || { echo "start the stack first (scripts/infra.sh up --app)" >&2; exit 1; }

# the admin's first password: random, temporary (Keycloak asks for a new one at the first sign-in)
password="$(openssl rand -base64 24 | tr -dc A-Za-z0-9 | head -c 20)"

# 1. Keycloak first: a refused user must not leave a tenant behind that nobody can sign in to.
docker compose exec -T -e T_ADMIN="$admin" -e T_ID="$id" -e T_PW="$password" keycloak bash -c '
  set -euo pipefail
  K=/opt/keycloak/bin/kcadm.sh
  $K config credentials --server http://localhost:8080/auth --realm master \
    --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null
  if [[ -n "$($K get users -r erp-lab -q exact=true -q "username=$T_ADMIN" --fields id --format csv --noquotes)" ]]; then
    echo "user $T_ADMIN already exists" >&2; exit 3
  fi
  $K create users -r erp-lab -s "username=$T_ADMIN" -s enabled=true -s "attributes.tenant_id=$T_ID" >/dev/null
  $K set-password -r erp-lab --username "$T_ADMIN" --new-password "$T_PW" --temporary
  $K add-roles -r erp-lab --uusername "$T_ADMIN" --rolename admin' \
  || { echo "tenant-add: Keycloak user not created, nothing else changed" >&2; exit 1; }

# 2. The tenant row. psql variables keep the name out of the SQL text.
docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -q -U postgres -d gateway \
  -v id="$id" -v name="$name" -v initials="$initials" <<'SQL'
insert into tenant (id, name, initials) values (:'id', :'name', :'initials') on conflict (id) do nothing;
SQL

echo "tenant $id ($name) ready. Sign in as $admin with the one-time password below, then choose a new one."
echo "password: $password"
