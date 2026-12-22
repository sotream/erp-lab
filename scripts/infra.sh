#!/usr/bin/env bash
# Local infrastructure: scripts/infra.sh up [--app | --observability] | stop | reset | seed
# stop removes containers and networks but keeps data volumes; reset also removes volumes.
# seed inserts demo vehicles and customers (idempotent; needs the stack up and the services started once).
set -euo pipefail
USAGE="usage: scripts/infra.sh up [--app | --observability] | stop | reset | seed"
cd "$(dirname "${BASH_SOURCE[0]}")/.."

[[ -f .env ]] || scripts/init-env.sh

case "${1:-}" in
  up)
    # Check the arguments first: a usage error must not touch docker.
    case "${2:-}:${3:-}" in :|--app:|--observability:) ;; *) echo "$USAGE" >&2; exit 1 ;; esac
    # app database roles (ADR 0024): also for a data volume made before they existed, so before any service starts
    docker compose up -d --wait postgres
    docker compose exec -T postgres bash /docker-entrypoint-initdb.d/02-app-roles.sh
    docker compose exec -T postgres bash /docker-entrypoint-initdb.d/03-gateway-database.sh
    if [[ "${2:-}" == "--app" && -z "${3:-}" ]]; then docker compose --profile app up -d --build --wait
    elif [[ "${2:-}" == "--observability" && -z "${3:-}" ]]; then
      ERP_TRACING_EXPORT=true docker compose --profile app --profile observability up -d --build --wait
    elif [[ -z "${2:-}" ]]; then docker compose up -d --wait
    else echo "$USAGE" >&2; exit 1; fi
    # master realm frontendUrl (design D2): the admin console stays on the Keycloak port. Idempotent; Keycloak
    # keeps no data volume, so it is re-applied on every up. Done here, not in a compose one-shot, so `up --wait` never sees an exited service.
    docker compose exec -T keycloak bash -c '
      set -e
      K=/opt/keycloak/bin/kcadm.sh
      $K config credentials --server http://localhost:8080/auth --realm master \
        --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null
      $K update realms/master -s "attributes.frontendUrl=$ERP_MASTER_FRONTEND_URL"' \
      || { echo "master frontendUrl not set (admin password changed?)" >&2; exit 1; } ;;
  stop) docker compose --profile app --profile observability down --remove-orphans ;;
  reset) docker compose --profile app --profile observability down -v --remove-orphans ;;
  seed)
    [[ -z "${2:-}" ]] || { echo "$USAGE" >&2; exit 1; }
    [[ -n "$(docker compose ps --status running -q postgres)" ]] || { echo "start the stack first (scripts/infra.sh up --app)" >&2; exit 1; }
    for t in "fleet vehicle" "customer customer"; do
      read -r db tbl <<<"$t"
      [[ "$(docker compose exec -T postgres psql -U postgres -d "$db" -tAc "select to_regclass('public.$tbl') is not null")" == t ]] \
        || { echo "no $tbl table yet: start the services once (scripts/infra.sh up --app, or bootRun) so Flyway creates it" >&2; exit 1; }
    done
    for db in fleet customer; do
      docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -q -U postgres -d "$db" < "infra/postgres/seed/$db.sql"
    done
    echo "Demo data present: 10 vehicles (VIN SEED...), 6 customers (@seed.example.com)" ;;
  *) echo "$USAGE" >&2; exit 1 ;;
esac
