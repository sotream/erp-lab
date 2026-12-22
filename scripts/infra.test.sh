#!/usr/bin/env bash
# Self-check for scripts/infra.sh (spec: openspec/changes/add-skeleton/specs/local-environment/spec.md).
# Usage: scripts/infra.test.sh [--app | --observability]
#   --app            adds the full-stack scenarios
#   --observability  runs only the static checks plus the observability scenarios
#                    (spec: openspec/changes/add-observability/specs/local-environment/spec.md)
#
# Names the implementation must match:
#   compose project : erp-lab-test (set here via COMPOSE_PROJECT_NAME); dev stack is erp-lab
#   compose service : postgres, redis (also gateway, shell under profile "app")
#   .env vars       : POSTGRES_PASSWORD (superuser "postgres"), FLEET_DB_PASSWORD, CUSTOMER_DB_PASSWORD,
#                     CONTRACT_DB_PASSWORD, BILLING_DB_PASSWORD, REDIS_PASSWORD, ERP_BILLING_CLIENT_SECRET (no compose default: `:?`); logins equal database names
#   postgres image  : postgres:19 (compose and every service's TestcontainersConfiguration.POSTGRES_IMAGE);
#                     volume pgdata mounted at /var/lib/postgresql (spec: upgrade-postgres-19 local-environment)
#   databases       : fleet, customer, contract, billing (each owned by its own login)
#   commands        : scripts/infra.sh up [--app | --observability] | stop | reset | seed
#   demo markers    : `seed` inserts vehicles with VIN starting SEED and customers with email ending @seed.example.com;
#                     the seed checks find demo rows by these markers only (spec: upgrade-postgres-19 local-environment)
#   compose service : prometheus, tempo, grafana under profile "observability"; app services get
#                     LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs and ERP_TRACING_EXPORT (default false)
#   .env vars       : GRAFANA_ADMIN_PASSWORD (Grafana user admin)
#   .env port vars  : POSTGRES_PORT (5432), KAFKA_PORT (9092), KEYCLOAK_PORT (8180), GATEWAY_PORT (8080),
#                     SHELL_PORT (3000), FLEET_MFE_PORT (3001), CUSTOMER_SERVICE_PORT (8082),
#                     CUSTOMERS_MFE_PORT (3002),
#                     CONTRACT_SERVICE_PORT (8083), CONTRACTS_MFE_PORT (3003),
#                     BILLING_SERVICE_PORT (8084), BILLING_MFE_PORT (3004), PROMETHEUS_PORT (9090),
#                     TEMPO_PORT (3200), GRAFANA_PORT (3300); defaults in parentheses, used when unset
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
INFRA="${INFRA:-scripts/infra.sh}"
REMOTES=frontend/shell/public/remotes.json
BACKUP="$(mktemp)"
ORIG="$(mktemp)"                             # remotes.json as found at start: the only source of every restore
[[ -f frontend/shell/public/remotes.json ]] && cp frontend/shell/public/remotes.json "$ORIG"
BODY="$(mktemp)"
SEEDDIR="$(mktemp -d)"                      # seed outputs and notes; scenarios run in subshells, so files carry state
STUB="kc-stub-$$"; PROBE="shell-probe-$$"   # containers of nginx_strips_app_cookies
GW2="gateway-two-$$"                           # the second gateway of gateway_two_instances
PG17="pg17-old-volume-$$"                    # container that initialises the old volume in old_volume_refused
WITH_APP=0; WITH_OBS=0
[[ "${1:-}" == "--app" ]] && WITH_APP=1
[[ "${1:-}" == "--observability" ]] && WITH_OBS=1

if [[ -n "$(docker ps --filter label=com.docker.compose.project=erp-lab -q)" ]]; then
  echo "refusing to run: containers of compose project 'erp-lab' are running (fixed ports clash). Run scripts/infra.sh stop first." >&2
  exit 2
fi
export COMPOSE_PROJECT_NAME=erp-lab-test
export ERP_RATE_LIMIT_SIGN_IN_CAPACITY=600   # stack e2e shares one address in Docker; the default 60/min would 429 the callbacks

cleanup() {
  # Always put back the file as found at start (scenarios run in subshells and may fail half way through an edit).
  if [[ -s $ORIG ]]; then cat "$ORIG" > "$REMOTES"; fi
  rm -rf "$BACKUP" "$ORIG" "$BODY" "$SEEDDIR"
  docker rm -f "$STUB" "$PROBE" "$PG17" "$GW2" >/dev/null 2>&1 || true
  if [[ -x $INFRA || -f $INFRA ]]; then bash "$INFRA" reset >/dev/null 2>&1 || true; fi
}
trap cleanup EXIT

cur=""
fail() { echo "FAIL $cur: $*"; exit 1; }
dc() { docker compose "$@"; }
infra() {
  [[ -f $INFRA ]] || fail "$INFRA does not exist"
  local out rc=0
  out="$(mktemp)"
  bash "$INFRA" "$@" >"$out" 2>&1 || rc=$?
  if (( rc != 0 )); then
    echo "--- $INFRA $* failed (exit $rc), last 40 lines of its output:"
    # compose and build output can echo environment lines: never print those
    grep -Eiv '(PASSWORD|SECRET|TOKEN|KEY)=' "$out" | tail -n 40 | sed 's/^/| /' || true
    rm -f "$out"
    fail "$INFRA $* exited non-zero"
  fi
  rm -f "$out"
}
load_env() {
  [[ -f .env ]] || fail ".env missing after up"
  # Caller-set variables win over .env (compose does the same), e.g. POSTGRES_PORT=5433 when 5432 is taken.
  local keep; keep="$(export -p | sed -n 's/^declare -x \([A-Z_]*_PORT=\)/export \1/p')"
  set -a; . ./.env; set +a
  [[ -z $keep ]] || eval "$keep"
  PG_PORT="${POSTGRES_PORT:-5432}"; KF_PORT="${KAFKA_PORT:-9092}"; KC_PORT="${KEYCLOAK_PORT:-8180}"
  GW_PORT="${GATEWAY_PORT:-8080}"; SH_PORT="${SHELL_PORT:-3000}"
  FL_PORT="${FLEET_MFE_PORT:-3001}"; CS_PORT="${CUSTOMER_SERVICE_PORT:-8082}"; CU_PORT="${CUSTOMERS_MFE_PORT:-3002}"
  CT_PORT="${CONTRACT_SERVICE_PORT:-8083}"; CM_PORT="${CONTRACTS_MFE_PORT:-3003}"
  BL_PORT="${BILLING_SERVICE_PORT:-8084}"; BM_PORT="${BILLING_MFE_PORT:-3004}"
  PM_PORT="${PROMETHEUS_PORT:-9090}"; TP_PORT="${TEMPO_PORT:-3200}"; GF_PORT="${GRAFANA_PORT:-3300}"
}
psql_su() { dc exec -T postgres psql -U postgres -d "${2:-postgres}" -tAc "$1"; }
psql_as() { # login db sql ; password auth over TCP inside the container
  local pwvar; pwvar="$(echo "$1" | tr a-z A-Z)_DB_PASSWORD"
  dc exec -T -e PGPASSWORD="${!pwvar}" postgres psql -h localhost -U "$1" -d "$2" -tAc "$3"
}
port_open() { nc -z -w 3 localhost "$1" >/dev/null 2>&1; }
# Sign in as a dev user with a curl cookie jar (the client has no direct grant): follow the login redirect to
# Keycloak's form, post the credentials to its action URL, follow back to the shell origin.
signin() { # jar user
  local jar=$2 user=$1 form action
  : > "$jar"
  form="$(curl -sS -L -c "$jar" -b "$jar" "http://localhost:$SH_PORT/oauth2/authorization/keycloak")" || fail "login start failed"
  action="$(grep -o 'action="[^"]*"' <<<"$form" | head -1 | sed -e 's/^action="//' -e 's/"$//' -e 's/&amp;/\&/g')"
  [[ -n $action ]] || fail "no Keycloak login form for $user (is the shell origin redirecting to Keycloak?)"
  curl -sS -L -c "$jar" -b "$jar" -o /dev/null --data-urlencode "username=$user" \
    --data-urlencode "password=${ERP_DEV_PASSWORD:-erp-dev-local}" "$action" || fail "posting credentials for $user failed"
  [[ "$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' "http://localhost:$SH_PORT/api/me")" == 200 ]] \
    || fail "no session after signing in as $user"
}
xsrf() { awk '$6=="XSRF-TOKEN"{print $7}' "$1" | tail -1; }
# Create an in-stock vehicle as fleet and echo its id; then post a customer as sales and echo its id.
create_vehicle() { # jar [listPrice] -> id
  local jar=$1 price=${2:-28990.00} vin="TST$(printf '%014d' $(( $(date +%s) * 10000 + RANDOM % 10000 )))"
  curl -fsS -b "$jar" -X POST -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" \
    "http://localhost:$SH_PORT/api/fleet/vehicles" \
    -d "{\"vin\":\"$vin\",\"make\":\"Volkswagen\",\"model\":\"Golf\",\"year\":2024,\"listPrice\":\"$price\",\"mileageKm\":12}" \
    | jq -er .id || fail "POST vehicle through shell origin failed"
}
person_json() { # last name
  printf '{"kind":"PERSON","firstName":"Olena","lastName":"%s","dateOfBirth":"1990-04-12","email":"%s@example.com"}' "$1" "$(tr A-Z a-z <<<"$1")"
}
# Claims of a JWT as JSON (jq's @base64d accepts the unpadded base64url payload).
jwt_claims() { jq -R 'split(".")[1] | gsub("-";"+") | gsub("_";"/") | @base64d | fromjson' <<<"$1"; }
# Client-credentials token of erp-billing from the loopback Keycloak port.
billing_token() {
  curl -fsS -d grant_type=client_credentials -d client_id=erp-billing --data-urlencode "client_secret=$ERP_BILLING_CLIENT_SECRET" \
    "http://localhost:$KC_PORT/auth/realms/erp-lab/protocol/openid-connect/token" | jq -er .access_token
}
# Sign a contract as sales (vehicle as fleet first), start in 30 days; echo "<contractId>" once it is SIGNED.
# Optional second argument: start date (default in 30 days). If VID_FILE is set, the vehicle id is written to it.
signed_contract() { # jar [start] -> contract id ; leaves the jar signed in as sales
  local jar=$1 base="http://localhost:$SH_PORT/api" vid cid aid kid ver start i
  post() { curl -fsS -b "$jar" -X POST -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" "$base/$1" -d "$2"; }
  signin fleet "$jar"; vid="$(create_vehicle "$jar")"
  [[ -z ${VID_FILE:-} ]] || echo "$vid" > "$VID_FILE"
  signin sales "$jar"
  cid="$(post customers "$(person_json "Billing$$-$RANDOM$RANDOM")" | jq -er .id)" || fail "POST customer failed"
  aid="$(post applications "{\"customerId\":\"$cid\",\"vehicleId\":\"$vid\",\"termMonths\":36,\"downPayment\":\"8000.00\",\"monthlyIncome\":\"10000.00\",\"monthlyObligations\":\"0.00\"}" \
    | jq -er 'select(.status=="APPROVED") | .id')" || fail "application was not APPROVED"
  start="${2:-$(date -v+30d +%F 2>/dev/null || date -d '+30 days' +%F)}"
  read -r kid ver < <(post contracts "{\"applicationId\":\"$aid\",\"residualPercent\":30,\"kmPerYear\":15000,\"startDate\":\"$start\"}" \
    | jq -er '"\(.id) \(.version)"') || fail "POST contract failed"
  post "contracts/$kid/sign" "{\"version\":$ver}" >/dev/null || fail "sign failed"
  for i in $(seq 20); do curl -fsS -b "$jar" "$base/contracts/$kid" | jq -e '.status=="SIGNED"' >/dev/null && { echo "$kid"; return; }; sleep 2; done
  fail "contract $kid did not become SIGNED"
}
# Poll the invoices of a contract as accountant until the jq test holds (40 s).
wait_invoices() { # jar contractId description jq-test
  local i
  for i in $(seq 20); do
    curl -fsS -b "$1" "http://localhost:$SH_PORT/api/billing/invoices?contractId=$2&size=100" | jq -e "$4" >/dev/null && return 0
    sleep 2
  done
  fail "$3 (gave up after 40 s; do the events and the service-token read work in the network?)"
}
# Today (+N days) in Europe/Berlin, the date Fleet and Billing use.
berlin_date() { TZ=Europe/Berlin date -v+"${1:-0}"d +%F 2>/dev/null || TZ=Europe/Berlin date -d "+${1:-0} days" +%F; }
# POST /api/<path> with the jar's session; echoes the status, leaves the body in $BODY.
call() { # jar path body
  curl -s -b "$1" -o "$BODY" -w '%{http_code}' -X POST -H 'Content-Type: application/json' \
    -H "X-XSRF-TOKEN: $(xsrf "$1")" "http://localhost:$SH_PORT/api/$2" -d "$3"
}
# Record a return for a vehicle with its current version; echoes the status, body in $BODY.
record_return() { # jar vehicleId odometerKm
  local ver
  ver="$(curl -fsS -b "$1" "http://localhost:$SH_PORT/api/fleet/vehicles/$2" | jq -er .version)" || fail "cannot read vehicle $2"
  call "$1" "fleet/vehicles/$2/return" \
    "{\"version\":$ver,\"odometerKm\":$3,\"damages\":[{\"description\":\"Scratch on the rear bumper\",\"amount\":\"350.00\"}]}"
}
# Record a swap of a vehicle for another with its current version; echoes the status, body in $BODY.
swap_vehicle() { # jar vehicleId replacementId odometerKm damages-json
  local ver
  ver="$(curl -fsS -b "$1" "http://localhost:$SH_PORT/api/fleet/vehicles/$2" | jq -er .version)" || fail "cannot read vehicle $2"
  call "$1" "fleet/vehicles/$2/swap" "{\"version\":$ver,\"replacementVehicleId\":\"$3\",\"odometerKm\":$4,\"damages\":$5}"
}
vehicle_json() { curl -fsS -b "$1" "http://localhost:$SH_PORT/api/fleet/vehicles/$2"; }
all_healthy() {
  local ids n=0 id
  ids="$(dc ps -q)"
  for id in $ids; do
    [[ "$(docker inspect -f '{{.State.Health.Status}}' "$id")" == healthy ]] || return 1
    n=$((n+1))
  done
  (( n >= 3 ))
}

clean_start() {
  infra reset; infra up; load_env
  all_healthy || fail "not all containers healthy (need postgres, kafka, keycloak)"
  for p in $PG_PORT $KF_PORT $KC_PORT; do port_open "$p" || fail "port $p not reachable"; done
}

start_when_already_running() {
  infra up; load_env
  local before after
  before="$(dc ps -q | sort)"
  psql_as fleet fleet "create table keep_me(i int); insert into keep_me values (1);" >/dev/null || fail "seed failed"
  infra up
  after="$(dc ps -q | sort)"
  [[ -n $before && "$before" == "$after" ]] || fail "container ids changed on second up"
  [[ "$(psql_as fleet fleet 'select count(*) from keep_me')" == 1 ]] || fail "data lost on second up"
  psql_as fleet fleet "drop table keep_me" >/dev/null
}

service_databases_exist_on_first_start() {
  infra reset; infra up; load_env
  local db out
  for db in fleet customer contract billing; do
    out="$(psql_su "select pg_get_userbyid(datdba) from pg_database where datname='$db'")"
    [[ "$out" == "$db" ]] || fail "database $db owner is '${out:-<missing>}', expected $db"
  done
}

cross_database_access_is_denied() {
  infra up; load_env
  local out rc=0
  out="$(dc exec -T -e PGPASSWORD="$FLEET_DB_PASSWORD" postgres psql -h localhost -U fleet -d billing -c 'select 1' 2>&1)" || rc=$?
  [[ $rc != 0 ]] || fail "fleet login connected to billing"
  grep -qi 'permission denied' <<<"$out" || fail "refused, but not with a permission error: $out"
}

stop_leaves_no_containers_behind() {
  infra up; load_env
  infra stop
  local f="label=com.docker.compose.project=$COMPOSE_PROJECT_NAME"
  [[ -z "$(docker ps -a --filter "$f" -q)" ]] || fail "containers still exist after stop"
  [[ -z "$(docker network ls --filter "$f" -q)" ]] || fail "networks still exist after stop"
  [[ -n "$(docker volume ls --filter "$f" -q)" ]] || fail "data volumes missing after stop"
}

restart_keeps_data() {
  infra up; load_env
  psql_as fleet fleet "create table restart_t(i int); insert into restart_t values (1),(2);" >/dev/null || fail "seed failed"
  infra stop; infra up; load_env
  [[ "$(psql_as fleet fleet 'select count(*) from restart_t')" == 2 ]] || fail "rows missing after stop+up"
}

reset_wipes_data() {
  infra up; load_env
  psql_as fleet fleet "create table if not exists wipe_t(i int); insert into wipe_t values (1);" >/dev/null || fail "seed failed"
  infra reset; infra up; load_env
  local db n
  for db in fleet customer contract billing; do
    [[ "$(psql_su "select count(*) from pg_database where datname='$db'")" == 1 ]] || fail "database $db missing after reset+up"
    n="$(psql_su "select count(*) from pg_tables where schemaname='public'" "$db")"
    [[ $n == 0 ]] || fail "database $db has $n tables after reset"
  done
}

infrastructure_only() {
  infra up
  [[ -z "$(dc ps -q gateway shell 2>/dev/null)" ]] || fail "gateway/shell container running without --app"
  [[ -z "$(obs_containers)" ]] || fail "prometheus/tempo/grafana container running without --observability"
}

full_stack() {
  infra up --app; load_env
  curl -fsS "http://localhost:$GW_PORT/actuator/health" | grep -q UP || fail "gateway health is not UP on $GW_PORT"
  local p code
  for p in / /fleet; do
    code="$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:$SH_PORT$p")"
    [[ $code == 200 ]] || fail "shell GET $p returned $code"
    curl -s "http://localhost:$SH_PORT$p" | grep -qi '<html' || fail "shell GET $p is not HTML"
  done
}

remote_manifest_replaced_in_the_running_container() {
  load_env
  [[ -f $REMOTES ]] || fail "$REMOTES missing"
  cp "$ORIG" "$BACKUP"
  local marker="{\"remotes\":[],\"marker\":\"infra-test-$$\"}"
  printf '%s' "$marker" > "$REMOTES"   # write in place: keeps the bind-mounted inode
  sleep 1
  [[ "$(curl -fsS http://localhost:$SH_PORT/remotes.json)" == "$marker" ]] || fail "container did not serve edited remotes.json"
  cat "$BACKUP" > "$REMOTES"
}

fleet_through_the_shell() {
  load_env
  local hdr jar; jar="$(mktemp)"
  hdr="$(curl -s -D - -o "$BODY" "http://localhost:$SH_PORT/api/fleet/vehicles")"
  head -1 <<<"$hdr" | grep -q ' 401' || fail "anonymous GET /api/fleet/vehicles is not 401: $hdr"
  grep -qi '^content-type: *application/problem+json' <<<"$hdr" || fail "401 is not problem+json: $hdr"
  grep -qi '^location:' <<<"$hdr" && fail "401 carries a Location header"
  signin fleet "$jar"
  hdr="$(curl -s -b "$jar" -D - -o "$BODY" -w 'code=%{http_code}\n' "http://localhost:$SH_PORT/api/fleet/vehicles")"
  rm -f "$jar"
  grep -q 'code=200' <<<"$hdr" || fail "signed-in GET /api/fleet/vehicles on shell port is not 200: $hdr"
  grep -qi '^content-type: *application/json' <<<"$hdr" || fail "list is not JSON: $hdr"
  grep -q '"total"' "$BODY" || fail "list body has no total field"
  [[ "$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:$FL_PORT/mf-manifest.json")" == 200 ]] \
    || fail "mf-manifest.json on $FL_PORT is not 200"
}

customers_through_the_shell() {
  load_env
  local hdr jar id; jar="$(mktemp)"
  hdr="$(curl -s -D - -o "$BODY" "http://localhost:$SH_PORT/api/customers")"
  head -1 <<<"$hdr" | grep -q ' 401' || fail "anonymous GET /api/customers is not 401: $hdr"
  grep -qi '^content-type: *application/problem+json' <<<"$hdr" || fail "401 is not problem+json: $hdr"
  signin sales "$jar"
  hdr="$(curl -s -b "$jar" -D - -o "$BODY" -w 'code=%{http_code}\n' -X POST -H 'Content-Type: application/json' \
    -H "X-XSRF-TOKEN: $(xsrf "$jar")" "http://localhost:$SH_PORT/api/customers" -d "$(person_json "Shell$$")")"
  grep -q 'code=201' <<<"$hdr" || fail "sales POST /api/customers through the shell is not 201: $hdr"
  id="$(jq -er .id "$BODY")" || fail "created customer has no id"
  curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/customers/$id" | grep -q "Shell$$" || fail "customer $id not readable through the shell"
  signin fleet "$jar"
  [[ "$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' "http://localhost:$SH_PORT/api/customers")" == 403 ]] \
    || fail "fleet GET /api/customers is not 403"
  rm -f "$jar"
  [[ "$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:$CU_PORT/mf-manifest.json")" == 200 ]] \
    || fail "mf-manifest.json on $CU_PORT is not 200"
}

contracts_through_the_shell() {
  load_env
  local hdr jar quote; jar="$(mktemp)"
  hdr="$(curl -s -D - -o "$BODY" "http://localhost:$SH_PORT/api/contracts")"
  head -1 <<<"$hdr" | grep -q ' 401' || fail "anonymous GET /api/contracts is not 401: $hdr"
  grep -qi '^content-type: *application/problem+json' <<<"$hdr" || fail "401 is not problem+json: $hdr"
  signin sales "$jar"
  hdr="$(curl -s -b "$jar" -D - -o "$BODY" -w 'code=%{http_code}\n' -X POST -H 'Content-Type: application/json' \
    -H "X-XSRF-TOKEN: $(xsrf "$jar")" "http://localhost:$SH_PORT/api/quotes" \
    -d '{"listPrice":"24000.00","downPayment":"4800.00","termMonths":48,"residualPercent":30,"kmPerYear":15000}')"
  grep -q 'code=200' <<<"$hdr" || fail "sales POST /api/quotes through the shell is not 200: $hdr"
  quote="$(jq -er .monthlyPayment "$BODY")" || fail "quote has no monthlyPayment"
  [[ $quote == 316.67 ]] || fail "worked example monthlyPayment is $quote, expected 316.67"
  signin fleet "$jar"
  [[ "$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' "http://localhost:$SH_PORT/api/contracts")" == 403 ]] \
    || fail "fleet GET /api/contracts is not 403"
  rm -f "$jar"
  [[ "$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:$CM_PORT/mf-manifest.json")" == 200 ]] \
    || fail "mf-manifest.json on $CM_PORT is not 200"
}

billing_through_the_shell() {
  load_env
  local hdr jar u; jar="$(mktemp)"
  hdr="$(curl -s -D - -o "$BODY" "http://localhost:$SH_PORT/api/billing/invoices")"
  head -1 <<<"$hdr" | grep -q ' 401' || fail "anonymous GET /api/billing/invoices is not 401: $hdr"
  grep -qi '^content-type: *application/problem+json' <<<"$hdr" || fail "401 is not problem+json: $hdr"
  signin accountant "$jar"
  hdr="$(curl -s -b "$jar" -D - -o "$BODY" -w 'code=%{http_code}\n' "http://localhost:$SH_PORT/api/billing/invoices")"
  grep -q 'code=200' <<<"$hdr" || fail "accountant GET /api/billing/invoices through the shell is not 200: $hdr"
  grep -q '"total"' "$BODY" || fail "billing list body has no total field"
  for u in sales credit accountant admin fleet; do
    signin "$u" "$jar"
    curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/me" | grep -q 'billing-service' && fail "/api/me of $u lists billing-service"
  done
  signin fleet "$jar"
  [[ "$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' "http://localhost:$SH_PORT/api/billing/invoices")" == 403 ]] \
    || fail "fleet GET /api/billing/invoices is not 403"
  rm -f "$jar"
  [[ "$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:$BM_PORT/mf-manifest.json")" == 200 ]] \
    || fail "mf-manifest.json on $BM_PORT is not 200"
  jq -e 'any(.[]; .name=="billing")' < <(curl -fsS "http://localhost:$SH_PORT/remotes.json") >/dev/null \
    || fail "remotes.json served by the shell does not list billing"
}

# Specs "Signed contract reaches Billing" and "Cancel reaches Billing".
billing_invoices_follow_the_contract() {
  load_env
  local jar kid ver base="http://localhost:$SH_PORT/api"; jar="$(mktemp)"
  kid="$(signed_contract "$jar")" || fail "signed_contract failed"
  [[ -n $kid ]] || fail "signed_contract returned no contract id"
  signin accountant "$jar"
  wait_invoices "$jar" "$kid" "no 36 SCHEDULED invoices for contract $kid" '.total==36 and (.items|length)==36 and all(.items[]; .status=="SCHEDULED")'
  signin sales "$jar"
  ver="$(curl -fsS -b "$jar" "$base/contracts/$kid" | jq -er .version)"
  curl -fsS -b "$jar" -X POST -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" "$base/contracts/$kid/cancel" \
    -d "{\"version\":$ver,\"reason\":\"billing check\"}" >/dev/null || fail "cancel of the signed contract failed"
  signin accountant "$jar"
  wait_invoices "$jar" "$kid" "invoices of cancelled contract $kid are not all VOID" '.total==36 and all(.items[]; .status=="VOID")'
  rm -f "$jar"
}

# Specs "Return through the shell" (start today, vehicle at 12 km, reading 1362: 1 month of use, allowance 1250 km,
# 100 km excess = 15.00, plus the 350.00 damage = 365.00; the return voids every installment, so the early-termination
# part adds the remaining principal 12293.00 (28990.00 - 8000.00 - 30 % residual 8697.00) and the 3 % penalty 368.79: 13026.79).
vehicle_return_through_the_shell() {
  load_env
  local jar kid vid rid fid i; jar="$(mktemp)"; export VID_FILE; VID_FILE="$(mktemp)"
  kid="$(signed_contract "$jar" "$(berlin_date 0)")" || fail "signed_contract failed"
  [[ -n $kid ]] || fail "signed_contract returned no contract id"
  vid="$(cat "$VID_FILE")"; [[ -n $vid ]] || fail "no vehicle id recorded"
  signin fleet "$jar"
  [[ "$(record_return "$jar" "$vid" 1362)" == 201 ]] || fail "recording the return is not 201: $(cat "$BODY")"
  rid="$(jq -er .id "$BODY")" || fail "the return has no id: $(cat "$BODY")"
  [[ -n $rid ]] || fail "empty return id"
  signin sales "$jar"
  for i in $(seq 20); do
    curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/contracts/$kid" | jq -e '.status=="CLOSED" and (.finalInvoiceId|type=="string")' >/dev/null && break
    [[ $i != 20 ]] || fail "contract $kid is not CLOSED with a finalInvoiceId after 40 s"
    sleep 2
  done
  fid="$(curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/contracts/$kid" | jq -er .finalInvoiceId)"
  signin fleet "$jar"
  for i in $(seq 20); do
    vehicle_json "$jar" "$vid" | jq -e '.status=="IN_SERVICE" and .mileageKm==1362 and .contractId==null' >/dev/null && break
    [[ $i != 20 ]] || fail "vehicle $vid is not IN_SERVICE (the return had a damage) with mileage 1362 and no holder after 40 s"
    sleep 2
  done
  curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/fleet/returns/$rid" | jq -e '.status=="COMPLETED"' >/dev/null \
    || fail "return $rid is not COMPLETED"
  signin accountant "$jar"
  wait_invoices "$jar" "$kid" "no ISSUED FINAL invoice of 13026.79 for contract $kid" \
    "any(.items[]; .id==\"$fid\" and .kind==\"FINAL\" and .amount==\"13026.79\" and .status==\"ISSUED\")"
  rm -f "$jar" "$VID_FILE"
}

# Specs "Swap through the shell" and "Swap roles and band through the shell" (start today, vehicle at 12 km, reading
# 512: 500 km, within the first month's allowance, so the swap invoice is the 420.00 damage alone).
vehicle_swap_through_the_shell() {
  load_env
  local jar kid vid nid xid sid i; jar="$(mktemp)"; export VID_FILE; VID_FILE="$(mktemp)"
  kid="$(signed_contract "$jar" "$(berlin_date 0)")" || fail "signed_contract failed"
  [[ -n $kid ]] || fail "signed_contract returned no contract id"
  vid="$(cat "$VID_FILE")"; [[ -n $vid ]] || fail "no vehicle id recorded"
  signin fleet "$jar"
  nid="$(create_vehicle "$jar")"; xid="$(create_vehicle "$jar" 34788.00)"   # same price; 20 % more than 28990.00
  signin sales "$jar"
  [[ "$(swap_vehicle "$jar" "$vid" "$nid" 512 '[]')" == 403 ]] || fail "sales swapping is not 403: $(cat "$BODY")"
  signin fleet "$jar"
  [[ "$(swap_vehicle "$jar" "$vid" "$xid" 512 '[]')" == 422 ]] || fail "swap to a car 20 % more expensive is not 422: $(cat "$BODY")"
  vehicle_json "$jar" "$vid" | jq -e '.status=="LEASED"' >/dev/null || fail "vehicle $vid changed after the 403 and the 422"
  [[ "$(swap_vehicle "$jar" "$vid" "$nid" 512 '[{"description":"Dented door","amount":"420.00"}]')" == 201 ]] \
    || fail "the swap is not 201: $(cat "$BODY")"
  sid="$(jq -er .id "$BODY")" || fail "the swap has no id: $(cat "$BODY")"
  vehicle_json "$jar" "$vid" | jq -e '.status=="IN_SERVICE" and .mileageKm==512 and .contractId==null' >/dev/null \
    || fail "old vehicle $vid is not IN_SERVICE with mileage 512 and no holder"
  vehicle_json "$jar" "$nid" | jq -e --arg k "$kid" '.status=="LEASED" and .contractId==$k' >/dev/null \
    || fail "replacement $nid is not LEASED for contract $kid"
  signin sales "$jar"
  for i in $(seq 30); do
    curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/contracts/$kid" | jq -e --arg o "$vid" --arg n "$nid" --arg s "$sid" \
      '(.vehicleId // .vehicle.id)==$n and (.swaps|length)==1 and .swaps[0].swapId==$s and .swaps[0].oldVehicle.id==$o and .swaps[0].newVehicle.id==$n and .swaps[0].odometerKm==512' \
      >/dev/null && break
    [[ $i != 30 ]] || fail "contract $kid does not show vehicle $nid and one swap after 60 s"
    sleep 2
  done
  signin accountant "$jar"
  for i in $(seq 30); do
    curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/billing/invoices?contractId=$kid&size=100" \
      | jq -e '[.items[] | select(.kind=="SWAP")] | length==1 and .[0].amount=="420.00"' >/dev/null && break
    [[ $i != 30 ]] || fail "no single SWAP invoice of 420.00 for contract $kid after 60 s"
    sleep 2
  done
  rm -f "$jar" "$VID_FILE"
}

# Specs "Buyout through the shell" and "Buyout refused through the shell". The contract starts today and is then moved
# 35 months back in the test project's own databases (never the dev project), so its window opens today.
# 28990.00 list price, 30 % residual = 8697.00.
vehicle_buyout_through_the_shell() {
  load_env
  [[ ${COMPOSE_PROJECT_NAME:-} == erp-lab-test ]] || fail "refusing to backdate outside the erp-lab-test project (COMPOSE_PROJECT_NAME=${COMPOSE_PROJECT_NAME:-})"
  local jar kid vid fid i today; jar="$(mktemp)"; export VID_FILE; VID_FILE="$(mktemp)"; today="$(berlin_date 0)"
  kid="$(signed_contract "$jar" "$today")" || fail "signed_contract failed"
  [[ -n $kid ]] || fail "signed_contract returned no contract id"
  vid="$(cat "$VID_FILE")"; [[ -n $vid ]] || fail "no vehicle id recorded"
  signin sales "$jar"
  [[ "$(call "$jar" "contracts/$kid/buyout" "{\"version\":$(curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/contracts/$kid" | jq -er .version)}")" == 409 ]] \
    || fail "buyout before the window is not 409: $(cat "$BODY")"
  curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/contracts/$kid" | jq -e '.status=="SIGNED"' >/dev/null || fail "contract $kid changed after the 409"
  # Move the lease 35 months into the past (subtracting then re-adding months never lands after today).
  psql_su "update contract set start_date = start_date - interval '35 months' where id='$kid';
           update contract_schedule_row set due_date = due_date - interval '35 months' where contract_id='$kid'" contract >/dev/null
  psql_su "update invoice set issue_date = issue_date - interval '35 months', due_date = due_date - interval '35 months' where contract_id='$kid'" billing >/dev/null
  psql_su "update vehicle set lease_start_date = lease_start_date - interval '35 months' where id='$vid'" fleet >/dev/null
  signin fleet "$jar"
  [[ "$(call "$jar" "contracts/$kid/buyout" '{"version":1}')" == 403 ]] || fail "fleet buying out is not 403: $(cat "$BODY")"
  signin sales "$jar"
  local ver; ver="$(curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/contracts/$kid" | jq -er .version)"
  [[ "$(call "$jar" "contracts/$kid/buyout" "{\"version\":$ver}")" == 202 ]] || fail "buyout in the window is not 202: $(cat "$BODY")"
  for i in $(seq 30); do
    curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/contracts/$kid" \
      | jq -e --arg t "$today" '.status=="CLOSED" and (.finalInvoiceId|type=="string") and .buyout.date==$t' >/dev/null && break
    [[ $i != 30 ]] || fail "contract $kid is not CLOSED with a buyout and a finalInvoiceId after 60 s"
    sleep 2
  done
  signin fleet "$jar"
  vehicle_json "$jar" "$vid" | jq -e --arg t "$today" '.status=="SOLD" and .soldOn==$t and .contractId==null' >/dev/null \
    || fail "vehicle $vid is not SOLD today with no holder: $(vehicle_json "$jar" "$vid")"
  [[ "$(record_return "$jar" "$vid" 1362)" == 409 ]] || fail "return of the sold vehicle is not 409: $(cat "$BODY")"
  signin sales "$jar"
  fid="$(curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/contracts/$kid" | jq -er .finalInvoiceId)"
  signin accountant "$jar"
  wait_invoices "$jar" "$kid" "no single BUYOUT invoice $fid for contract $kid" \
    "[.items[] | select(.kind==\"BUYOUT\")] | length==1 and .[0].id==\"$fid\""
  curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/billing/invoices/$fid" | jq -e '.buyout.residualValue=="8697.00"' >/dev/null \
    || fail "BUYOUT invoice $fid has no residualValue 8697.00"
  rm -f "$jar" "$VID_FILE"
}

# Spec "Return before the start through the shell".
vehicle_return_before_start_through_the_shell() {
  load_env
  local jar kid vid; jar="$(mktemp)"; export VID_FILE; VID_FILE="$(mktemp)"
  kid="$(signed_contract "$jar" "$(berlin_date 1)")" || fail "signed_contract failed"
  [[ -n $kid ]] || fail "signed_contract returned no contract id"
  vid="$(cat "$VID_FILE")"; [[ -n $vid ]] || fail "no vehicle id recorded"
  signin fleet "$jar"
  [[ "$(record_return "$jar" "$vid" 1362)" == 409 ]] || fail "return before the start is not 409: $(cat "$BODY")"
  vehicle_json "$jar" "$vid" | jq -e '.status=="LEASED" and .returnId==null' >/dev/null || fail "vehicle $vid changed after the 409"
  rm -f "$jar" "$VID_FILE"
}

# Spec "Return roles through the shell".
vehicle_return_roles_through_the_shell() {
  load_env
  local jar kid vid; jar="$(mktemp)"; export VID_FILE; VID_FILE="$(mktemp)"
  kid="$(signed_contract "$jar" "$(berlin_date 0)")" || fail "signed_contract failed"
  [[ -n $kid ]] || fail "signed_contract returned no contract id"
  vid="$(cat "$VID_FILE")"; [[ -n $vid ]] || fail "no vehicle id recorded"
  signin sales "$jar"
  [[ "$(call "$jar" "fleet/vehicles/$vid/return" '{"version":1,"odometerKm":1362,"damages":[]}')" == 403 ]] \
    || fail "sales recording a return is not 403: $(cat "$BODY")"
  signin fleet "$jar"
  vehicle_json "$jar" "$vid" | jq -e '.status=="LEASED" and .returnId==null' >/dev/null || fail "vehicle $vid changed after the 403"
  [[ "$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' "http://localhost:$SH_PORT/api/billing/invoices")" == 403 ]] \
    || fail "fleet listing invoices is not 403"
  rm -f "$jar" "$VID_FILE"
}

# Static: billing-service gets FLEET_SERVICE_URL and waits for fleet-service; fleet-service does not wait for
# contract-service (that would close a cycle through customer-service).
compose_billing_reaches_fleet() {
  local out blk fleet
  out="$(env POSTGRES_PASSWORD=x FLEET_DB_PASSWORD=x FLEET_APP_DB_PASSWORD=x FLEET_SYS_DB_PASSWORD=x CUSTOMER_APP_DB_PASSWORD=x CONTRACT_APP_DB_PASSWORD=x CONTRACT_SYS_DB_PASSWORD=x BILLING_SYS_DB_PASSWORD=x BILLING_APP_DB_PASSWORD=x CUSTOMER_DB_PASSWORD=x CONTRACT_DB_PASSWORD=x BILLING_DB_PASSWORD=x GATEWAY_DB_PASSWORD=x GATEWAY_APP_DB_PASSWORD=x REDIS_PASSWORD=x KAFKA_ADMIN_PASSWORD=x FLEET_KAFKA_PASSWORD=x CONTRACT_KAFKA_PASSWORD=x BILLING_KAFKA_PASSWORD=x ERP_BILLING_CLIENT_SECRET=x \
    docker compose --env-file /dev/null --profile app config 2>&1)" || fail "docker compose config failed: $out"
  blk="$(awk '$0=="  billing-service:"{f=1;next} f&&/^  [^ ]/{f=0} f' <<<"$out")"
  grep -Eq 'FLEET_SERVICE_URL: "?http://fleet-service:8081"?$' <<<"$blk" || fail "billing-service has no FLEET_SERVICE_URL=http://fleet-service:8081"
  grep -A1 -E '^      fleet-service:$' <<<"$blk" | grep -q 'condition: service_healthy' \
    || fail "billing-service does not depend on fleet-service with service_healthy"
  fleet="$(awk '$0=="  fleet-service:"{f=1;next} f&&/^  [^ ]/{f=0} f' <<<"$out")"
  ! grep -q 'contract-service' <<<"$(awk '/^    depends_on:/{f=1;next} f&&/^    [^ ]/{f=0} f' <<<"$fleet")" \
    || fail "fleet-service depends on contract-service"
}

billing_data_survives_a_restart() {
  load_env
  local jar kid; jar="$(mktemp)"
  kid="$(signed_contract "$jar")" || fail "signed_contract failed"
  [[ -n $kid ]] || fail "signed_contract returned no contract id"
  signin accountant "$jar"
  wait_invoices "$jar" "$kid" "no 36 SCHEDULED invoices for contract $kid" '.total==36'
  infra stop; infra up --app; load_env
  signin accountant "$jar"
  curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/billing/invoices?contractId=$kid&size=100" \
    | jq -e '.total==36 and all(.items[]; .status=="SCHEDULED")' >/dev/null || fail "invoices of contract $kid missing after stop+up --app"
  rm -f "$jar"
}

remote_assets_load_cross_origin() {
  load_env
  local headers # captured first: under pipefail, grep -q closing the pipe early can fail curl
  headers="$(curl -s -D - -o /dev/null -H "Origin: http://localhost:$SH_PORT" "http://localhost:$FL_PORT/mf-manifest.json")" || true
  grep -qi "^access-control-allow-origin: *\(http://localhost:$SH_PORT\|\*\)" <<<"$headers" \
    || fail "manifest response does not allow origin http://localhost:$SH_PORT: $headers"
}

fleet_data_survives_a_restart() {
  load_env
  local vin="TST$(printf '%014d' $(( $(date +%s) * 10000 + RANDOM % 10000 )))"   # 17 chars, no I/O/Q
  local url="http://localhost:$SH_PORT/api/fleet/vehicles"
  local jar; jar="$(mktemp)"
  signin fleet "$jar"
  curl -fsS -b "$jar" -X POST -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" "$url" \
    -d "{\"vin\":\"$vin\",\"make\":\"Volkswagen\",\"model\":\"Golf\",\"year\":2024,\"listPrice\":\"28990.00\",\"mileageKm\":12}" >/dev/null \
    || fail "POST vehicle through shell origin failed"
  infra stop; infra up --app; load_env
  # `stop` removes Redis too, and it keeps no volume
  [[ "$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' "$url")" == 401 ]] || fail "old session still valid after the stack restarted"
  signin fleet "$jar"
  curl -fsS -b "$jar" "$url?size=100" | grep -q "$vin" || fail "vehicle $vin missing after stop+up --app"
  rm -f "$jar"
}

customer_data_survives_a_restart() {
  load_env
  local base="http://localhost:$SH_PORT/api" jar vid cid aid name="Restart$$"; jar="$(mktemp)"
  signin fleet "$jar"; vid="$(create_vehicle "$jar")"
  signin sales "$jar"
  cid="$(curl -fsS -b "$jar" -X POST -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" "$base/customers" \
    -d "$(person_json "$name")" | jq -er .id)" || fail "POST customer failed"
  aid="$(curl -fsS -b "$jar" -X POST -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" "$base/applications" \
    -d "{\"customerId\":\"$cid\",\"vehicleId\":\"$vid\",\"termMonths\":36,\"downPayment\":\"2000.00\",\"monthlyIncome\":\"4000.00\",\"monthlyObligations\":\"300.00\"}" \
    | jq -er .id)" || fail "POST application failed"
  infra stop; infra up --app; load_env
  signin sales "$jar"
  curl -fsS -b "$jar" "$base/customers/$cid" | grep -q "$name" || fail "customer $cid missing after stop+up --app"
  curl -fsS -b "$jar" "$base/applications/$aid" | grep -q "$aid" || fail "application $aid missing after stop+up --app"
  rm -f "$jar"
}

contract_data_survives_a_restart() {
  load_env
  local base="http://localhost:$SH_PORT/api" jar vid cid aid kid name="Contract$$"; jar="$(mktemp)"
  signin fleet "$jar"; vid="$(create_vehicle "$jar")"
  signin sales "$jar"
  cid="$(curl -fsS -b "$jar" -X POST -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" "$base/customers" \
    -d "$(person_json "$name")" | jq -er .id)" || fail "POST customer failed"
  # High down payment and income, no obligations: scored APPROVED.
  aid="$(curl -fsS -b "$jar" -X POST -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" "$base/applications" \
    -d "{\"customerId\":\"$cid\",\"vehicleId\":\"$vid\",\"termMonths\":36,\"downPayment\":\"8000.00\",\"monthlyIncome\":\"10000.00\",\"monthlyObligations\":\"0.00\"}" \
    | jq -er 'select(.status=="APPROVED") | .id')" || fail "application was not APPROVED"
  kid="$(curl -fsS -b "$jar" -X POST -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" "$base/contracts" \
    -d "{\"applicationId\":\"$aid\",\"residualPercent\":30,\"kmPerYear\":15000}" | jq -er .id)" || fail "POST contract failed"
  infra stop; infra up --app; load_env
  signin sales "$jar"
  curl -fsS -b "$jar" "$base/contracts/$kid" | jq -e --arg id "$kid" '.id==$id and (.schedule|length)==36' >/dev/null \
    || fail "contract $kid or its 36-row schedule missing after stop+up --app"
  rm -f "$jar"
}

# Spec "Services in containers reach Kafka": behavioural, through the gateway API. Signing publishes ReserveVehicle
# (contract-service -> kafka:19092), fleet reserves and replies, contract-service applies it; cancel publishes
# ReleaseVehicle back to fleet.
services_reach_kafka_in_the_compose_network() {
  load_env
  local base="http://localhost:$SH_PORT/api" jar vid cid aid kid ver start code
  jar="$(mktemp)"
  post() { curl -fsS -b "$jar" -X POST -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" "$base/$1" -d "$2"; }
  wait_for() { # description, jq filter, path ; polls up to 40 s
    local i
    for i in $(seq 20); do curl -fsS -b "$jar" "$base/$3" | jq -e "$2" >/dev/null && return 0; sleep 2; done
    fail "$1 (gave up after 40 s; do the services reach kafka:19092?)"
  }
  signin fleet "$jar"; vid="$(create_vehicle "$jar")"
  [[ -z ${VID_FILE:-} ]] || echo "$vid" > "$VID_FILE"
  signin sales "$jar"
  cid="$(post customers "$(person_json "Kafka$$")" | jq -er .id)" || fail "POST customer failed"
  aid="$(post applications "{\"customerId\":\"$cid\",\"vehicleId\":\"$vid\",\"termMonths\":36,\"downPayment\":\"8000.00\",\"monthlyIncome\":\"10000.00\",\"monthlyObligations\":\"0.00\"}" \
    | jq -er 'select(.status=="APPROVED") | .id')" || fail "application was not APPROVED"
  start="${2:-$(date -v+30d +%F 2>/dev/null || date -d '+30 days' +%F)}"
  read -r kid ver < <(post contracts "{\"applicationId\":\"$aid\",\"residualPercent\":30,\"kmPerYear\":15000,\"startDate\":\"$start\"}" \
    | jq -er '"\(.id) \(.version)"') || fail "POST contract failed"
  code="$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' \
    -H "X-XSRF-TOKEN: $(xsrf "$jar")" "$base/contracts/$kid/sign" -d "{\"version\":$ver}")"
  [[ $code == 202 ]] || fail "sign returned $code, expected 202"
  wait_for "contract $kid did not become SIGNED" '.status=="SIGNED"' "contracts/$kid"
  wait_for "vehicle $vid is not LEASED with contractId $kid" ".status==\"LEASED\" and .contractId==\"$kid\"" "fleet/vehicles/$vid"
  ver="$(curl -fsS -b "$jar" "$base/contracts/$kid" | jq -er .version)"
  post "contracts/$kid/cancel" "{\"version\":$ver,\"reason\":\"kafka check\"}" >/dev/null || fail "cancel of the signed contract failed"
  wait_for "vehicle $vid is not back IN_STOCK after cancel" '.status=="IN_STOCK" and .contractId==null' "fleet/vehicles/$vid"
  rm -f "$jar"
}

# Real browser, real Keycloak page, shell origin: frontend/stack-e2e (needs `pnpm install` and
# `pnpm -C frontend/stack-e2e exec playwright install chromium` done once; Node from .nvmrc).
stack_browser_flows() {
  load_env
  (cd frontend && pnpm --filter stack-e2e run test:stack) || fail "frontend/stack-e2e failed"
}

# Spec api-gateway "Any gateway instance serves any request" (ADR 0029): a second gateway container next to the first.
# The shell (:SH_PORT) reaches the first; the second is called directly, with the headers the shell proxy would send.
gateway_two_instances() {
  load_env
  local port=18080 jar action callback name i
  local one="http://localhost:$SH_PORT" two="http://localhost:$port"
  local fwd=(-H "X-Forwarded-Host: localhost:$SH_PORT" -H "X-Forwarded-Proto: http" -H "X-Forwarded-Port: $SH_PORT")
  jar="$(mktemp)"
  dc --profile app run -d --no-deps --name "$GW2" -p "127.0.0.1:$port:8080" gateway >/dev/null 2>&1 || fail "second gateway did not start"
  for i in $(seq 40); do curl -fsS "$two/actuator/health" >/dev/null 2>&1 && break; sleep 2; done
  curl -fsS "$two/actuator/health" | grep -q UP || fail "second gateway is not UP"

  # sign-in starts on the first instance and its callback lands on the second (OAuth2 state is shared)
  action="$(curl -sS -L -c "$jar" -b "$jar" "$one/oauth2/authorization/keycloak" \
    | grep -o 'action="[^"]*"' | head -1 | sed -e 's/^action="//' -e 's/"$//' -e 's/&amp;/\&/g')"
  [[ -n $action ]] || fail "no Keycloak login form"
  callback="$(curl -sS -c "$jar" -b "$jar" -o /dev/null -w '%{redirect_url}' --data-urlencode "username=admin" \
    --data-urlencode "password=${ERP_DEV_PASSWORD:-erp-dev-local}" "$action")"
  [[ $callback == "$one/login/oauth2/code/keycloak?"* ]] || fail "unexpected redirect after the Keycloak form"
  curl -sS "${fwd[@]}" -c "$jar" -b "$jar" -o /dev/null "$two/${callback#"$one/"}"
  [[ "$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' "$two/api/me")" == 200 ]] || fail "no session on the second instance"
  [[ "$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' "$one/api/me")" == 200 ]] || fail "no session on the first instance"
  # the tokens are shared too: each instance relays the call to a service
  for i in "$one" "$two"; do
    curl -fsS -b "$jar" -o /dev/null "$i/api/fleet/vehicles" || fail "relayed call failed on $i"
  done

  # update through one, read through the other, both ways
  put() { curl -fsS -b "$jar" -o /dev/null -X PUT -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" \
    "${fwd[@]}" "$1/api/tenants/acme" -d "{\"name\":\"$2\",\"accent\":\"terracotta\",\"initials\":\"AL\"}"; }
  me() { curl -fsS -b "$jar" "$1/api/me" | jq -er .tenant.name; }
  name="$(me "$one")"
  for i in 1 2; do
    put "$two" "Two $i" || fail "PUT on the second instance failed"
    [[ "$(me "$one")" == "Two $i" ]] || fail "the first instance still shows '$(me "$one")'"
    put "$one" "One $i" || fail "PUT on the first instance failed"
    [[ "$(me "$two")" == "One $i" ]] || fail "the second instance still shows '$(me "$two")'"
  done
  # a change made in the table shows on both at once
  psql_su "update tenant set name='By hand' where id='acme'" gateway >/dev/null
  [[ "$(me "$one")" == "By hand" && "$(me "$two")" == "By hand" ]] || fail "a manual change is not visible on both"
  put "$one" "$name" || fail "could not restore the tenant name"

  # logout on one signs out on the other
  curl -sS "${fwd[@]}" -b "$jar" -c "$jar" -o /dev/null -X POST -H "X-XSRF-TOKEN: $(xsrf "$jar")" "$two/logout"
  [[ "$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' "$one/api/me")" == 401 ]] || fail "still signed in after logout on the other instance"
  docker rm -f "$GW2" >/dev/null
  rm -f "$jar"
}

# Spec tenant-settings "Script creates tenant and admin": the tenant row and a Keycloak admin user with tenant_id.
tenant_added_by_script() {
  load_env
  local out n attr roles
  out="$(scripts/tenant-add.sh gamma "Gamma Cars" gamma-admin GC 2>&1)" || fail "tenant-add.sh failed: ${out//$'\n'/ | }"
  [[ "$out" == *"password: "* ]] || fail "tenant-add.sh printed no password"
  n="$(psql_su "select name || '|' || initials || '|' || accent from tenant where id='gamma'" gateway)"
  [[ "$n" == "Gamma Cars|GC|terracotta" ]] || fail "tenant row is '$n'"
  attr="$(dc exec -T keycloak bash -c '
    K=/opt/keycloak/bin/kcadm.sh
    $K config credentials --server http://localhost:8080/auth --realm master --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null
    $K get users -r erp-lab -q exact=true -q username=gamma-admin --fields attributes,username --format csv --noquotes
    $K get-roles -r erp-lab --uusername gamma-admin --effective --fields name --format csv --noquotes' 2>&1)" || fail "keycloak lookup failed"
  [[ "$attr" == *gamma* && "$attr" == *admin* ]] || fail "keycloak user lacks tenant_id or role: $attr"
  out="$(scripts/tenant-add.sh gamma2 "Gamma Two" gamma-admin 2>&1)" && fail "a second tenant-add with an existing user must fail"
  [[ "$(psql_su "select count(*) from tenant where id='gamma2'" gateway)" == 0 ]] || fail "a refused user left a tenant row"
}

gateway_down() {
  load_env
  local code index jar; jar="$(mktemp)"
  index="$(curl -fsS "http://localhost:$SH_PORT/")"
  signin fleet "$jar"
  dc stop gateway >/dev/null 2>&1 || fail "could not stop gateway"
  code="$(curl -s -b "$jar" -o "$BODY" -w '%{http_code}' "http://localhost:$SH_PORT/api/fleet/vehicles")"
  rm -f "$jar"
  [[ $code =~ ^5[0-9][0-9]$ ]] || fail "gateway down: expected 5xx, got $code"
  [[ "$(cat "$BODY")" != "$index" ]] || fail "gateway down: body is the shell's index.html"
}

# Static: compose defaults only; no second stack is started (ports may clash with other projects).
default_ports() {
  local out svc want
  out="$(env -u POSTGRES_PORT -u KAFKA_PORT -u KEYCLOAK_PORT -u GATEWAY_PORT -u SHELL_PORT -u CUSTOMER_SERVICE_PORT -u CUSTOMERS_MFE_PORT -u CONTRACT_SERVICE_PORT -u CONTRACTS_MFE_PORT -u BILLING_SERVICE_PORT -u BILLING_MFE_PORT \
    POSTGRES_PASSWORD=x FLEET_DB_PASSWORD=x FLEET_APP_DB_PASSWORD=x FLEET_SYS_DB_PASSWORD=x CUSTOMER_APP_DB_PASSWORD=x CONTRACT_APP_DB_PASSWORD=x CONTRACT_SYS_DB_PASSWORD=x BILLING_SYS_DB_PASSWORD=x BILLING_APP_DB_PASSWORD=x CUSTOMER_DB_PASSWORD=x CONTRACT_DB_PASSWORD=x BILLING_DB_PASSWORD=x GATEWAY_DB_PASSWORD=x GATEWAY_APP_DB_PASSWORD=x REDIS_PASSWORD=x KAFKA_ADMIN_PASSWORD=x FLEET_KAFKA_PASSWORD=x CONTRACT_KAFKA_PASSWORD=x BILLING_KAFKA_PASSWORD=x ERP_BILLING_CLIENT_SECRET=x \
    docker compose --env-file /dev/null --profile app config 2>&1)" || fail "docker compose config failed: $out"
  for want in postgres:5432 kafka:9092 keycloak:8180 customer-mfe:3002 contract-mfe:3003 billing-mfe:3004; do
    svc="${want%%:*}"
    awk -v s="  $svc:" '$0==s{f=1;next} f&&/^  [^ ]/{f=0} f' <<<"$out" | grep -Eq "published: \"?${want##*:}\"?\$" \
      || fail "$svc does not publish default host port ${want##*:}"
  done
}

# Static: BILLING_MFE_PORT overrides the published host port (the services publish none).
billing_port_overrides() {
  local out svc want
  out="$(env BILLING_MFE_PORT=13004 \
    POSTGRES_PASSWORD=x FLEET_DB_PASSWORD=x FLEET_APP_DB_PASSWORD=x FLEET_SYS_DB_PASSWORD=x CUSTOMER_APP_DB_PASSWORD=x CONTRACT_APP_DB_PASSWORD=x CONTRACT_SYS_DB_PASSWORD=x BILLING_SYS_DB_PASSWORD=x BILLING_APP_DB_PASSWORD=x CUSTOMER_DB_PASSWORD=x CONTRACT_DB_PASSWORD=x BILLING_DB_PASSWORD=x GATEWAY_DB_PASSWORD=x GATEWAY_APP_DB_PASSWORD=x REDIS_PASSWORD=x KAFKA_ADMIN_PASSWORD=x FLEET_KAFKA_PASSWORD=x CONTRACT_KAFKA_PASSWORD=x BILLING_KAFKA_PASSWORD=x ERP_BILLING_CLIENT_SECRET=x \
    docker compose --env-file /dev/null --profile app config 2>&1)" || fail "docker compose config failed: $out"
  for want in billing-mfe:13004; do
    svc="${want%%:*}"
    awk -v s="  $svc:" '$0==s{f=1;next} f&&/^  [^ ]/{f=0} f' <<<"$out" | grep -Eq "published: \"?${want##*:}\"?\$" \
      || fail "$svc does not publish the overridden host port ${want##*:}"
  done
}

# Spec "Billing client secret missing": the secret has no compose default (`:?`), so compose fails before any
# container could start. Static: --env-file /dev/null, .env untouched, nothing started.
billing_secret_missing() {
  local out rc=0
  out="$(env -u ERP_BILLING_CLIENT_SECRET \
    POSTGRES_PASSWORD=x FLEET_DB_PASSWORD=x FLEET_APP_DB_PASSWORD=x FLEET_SYS_DB_PASSWORD=x CUSTOMER_APP_DB_PASSWORD=x CONTRACT_APP_DB_PASSWORD=x CONTRACT_SYS_DB_PASSWORD=x BILLING_SYS_DB_PASSWORD=x BILLING_APP_DB_PASSWORD=x CUSTOMER_DB_PASSWORD=x CONTRACT_DB_PASSWORD=x BILLING_DB_PASSWORD=x GATEWAY_DB_PASSWORD=x GATEWAY_APP_DB_PASSWORD=x REDIS_PASSWORD=x KAFKA_ADMIN_PASSWORD=x FLEET_KAFKA_PASSWORD=x CONTRACT_KAFKA_PASSWORD=x BILLING_KAFKA_PASSWORD=x \
    docker compose --env-file /dev/null config 2>&1)" || rc=$?
  [[ $rc != 0 ]] || fail "docker compose config succeeded without ERP_BILLING_CLIENT_SECRET"
  grep -q 'ERP_BILLING_CLIENT_SECRET' <<<"$out" || fail "the message does not name ERP_BILLING_CLIENT_SECRET: $out"
}

# Static helper: rendered compose config as JSON, every profile, default ports.
compose_json() {
  env -u POSTGRES_PORT -u KAFKA_PORT -u KEYCLOAK_PORT -u GATEWAY_PORT -u SHELL_PORT -u FLEET_SERVICE_PORT -u CUSTOMER_SERVICE_PORT -u CUSTOMERS_MFE_PORT -u CONTRACT_SERVICE_PORT -u CONTRACTS_MFE_PORT -u BILLING_SERVICE_PORT -u BILLING_MFE_PORT -u FLEET_MFE_PORT \
    POSTGRES_PASSWORD=x FLEET_DB_PASSWORD=x FLEET_APP_DB_PASSWORD=x FLEET_SYS_DB_PASSWORD=x CUSTOMER_APP_DB_PASSWORD=x CONTRACT_APP_DB_PASSWORD=x CONTRACT_SYS_DB_PASSWORD=x BILLING_SYS_DB_PASSWORD=x BILLING_APP_DB_PASSWORD=x CUSTOMER_DB_PASSWORD=x CONTRACT_DB_PASSWORD=x BILLING_DB_PASSWORD=x GATEWAY_DB_PASSWORD=x GATEWAY_APP_DB_PASSWORD=x REDIS_PASSWORD=x KAFKA_ADMIN_PASSWORD=x FLEET_KAFKA_PASSWORD=x CONTRACT_KAFKA_PASSWORD=x BILLING_KAFKA_PASSWORD=x ERP_BILLING_CLIENT_SECRET=x \
    KEYCLOAK_ADMIN=x KEYCLOAK_ADMIN_PASSWORD=x docker compose --env-file /dev/null --profile '*' config --format json 2>/dev/null
}

# Spec "Every host port on loopback". Static; replaces kafka_loopback_only.
every_host_port_on_loopback() {
  local out bad
  out="$(compose_json)" || fail "docker compose config failed: $out"
  bad="$(jq -r '.services | to_entries[] | .key as $k | (.value.ports // [])[] | select(.host_ip != "127.0.0.1") | "\($k):\(.published)"' <<<"$out")"
  [[ -z $bad ]] || fail "ports without host_ip 127.0.0.1: $(xargs <<<"$bad")"
  [[ "$(jq '[.services[].ports // [] | length] | add' <<<"$out")" -gt 0 ]] || fail "no published port found at all"
}

# Specs "No service port in the compose file" and "Containers listen on the network". Static.
services_publish_nothing_and_listen_on_network() {
  local out svc
  out="$(compose_json)" || fail "docker compose config failed: $out"
  for svc in fleet-service customer-service contract-service billing-service; do
    [[ "$(jq --arg s "$svc" '.services[$s].ports // [] | length' <<<"$out")" == 0 ]] || fail "$svc publishes a host port"
  done
  for svc in gateway fleet-service customer-service contract-service billing-service; do
    [[ "$(jq -r --arg s "$svc" '.services[$s].environment.SERVER_ADDRESS // ""' <<<"$out")" == 0.0.0.0 ]] \
      || fail "$svc has no SERVER_ADDRESS=0.0.0.0"
  done
}

# Spec "Spring default listen address". Static: server.address is 127.0.0.1 in each application.yml.
spring_default_listen_address() {
  local svc f
  for svc in gateway fleet-service customer-service contract-service billing-service; do
    f=services/$svc/src/main/resources/application.yml
    awk '/^server:/{f=1;next} f&&/^[^ #]/{f=0} f' "$f" | grep -Eq '^ +address: *"?127\.0\.0\.1"?( *#.*)?$' \
      || fail "$f: server.address is not 127.0.0.1"
  done
}

# Spec "Compose passes the values". Static: the four ERP_RATE_LIMIT_* variables reach the gateway unchanged.
compose_passes_rate_limit_variables() {
  local out v
  out="$(ERP_RATE_LIMIT_WRITES_CAPACITY=7 ERP_RATE_LIMIT_WRITES_PERIOD=11s ERP_RATE_LIMIT_SIGN_IN_CAPACITY=13 \
    ERP_RATE_LIMIT_SIGN_IN_PERIOD=17s compose_json)" || fail "docker compose config failed: $out"
  for v in WRITES_CAPACITY=7 WRITES_PERIOD=11s SIGN_IN_CAPACITY=13 SIGN_IN_PERIOD=17s; do
    [[ "$(jq -r --arg k "ERP_RATE_LIMIT_${v%%=*}" '.services.gateway.environment[$k] // ""' <<<"$out")" == "${v#*=}" ]] \
      || fail "gateway does not get ERP_RATE_LIMIT_${v%%=*}=${v#*=}"
  done
}

# Spec "Running stack publishes nothing on other interfaces" (--app): docker ps bindings of the project.
running_stack_binds_loopback_only() {
  infra up --app; load_env
  local ports
  ports="$(docker ps --filter "label=com.docker.compose.project=$COMPOSE_PROJECT_NAME" --format '{{.Names}} {{.Ports}}')"
  [[ -n $ports ]] || fail "no container of project $COMPOSE_PROJECT_NAME"
  grep -Eq '(^|[ ,])(0\.0\.0\.0|\[?::\]?):[0-9]+->' <<<"$ports" || return 0
  fail "published on all interfaces: $(grep -E '(0\.0\.0\.0|:::)[0-9]+->' <<<"$ports")"
}

# Spec "Service ports closed on the host" (--app): 8081-8084 refuse, the shell still reaches fleet.
service_ports_closed_on_the_host() {
  load_env
  local p jar; jar="$(mktemp)"
  for p in 8081 8082 8083 8084; do
    ! port_open "$p" || fail "localhost:$p accepts connections"
  done
  signin fleet "$jar"
  [[ "$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' "http://localhost:$SH_PORT/api/fleet/vehicles")" == 200 ]] \
    || { rm -f "$jar"; fail "/api/fleet/vehicles through the shell is not 200"; }
  rm -f "$jar"
}

# Realm as code (spec: add-auth local-environment "Realm after reset"), read through the admin REST API.
realm_after_reset() {
  infra reset; infra up; load_env
  local kc="http://localhost:$KC_PORT/auth" tok i=0 want got
  until tok="$(curl -fsS -d client_id=admin-cli -d grant_type=password --data-urlencode "username=$KEYCLOAK_ADMIN" \
      --data-urlencode "password=$KEYCLOAK_ADMIN_PASSWORD" "$kc/realms/master/protocol/openid-connect/token" 2>/dev/null \
      | jq -er .access_token)"; do
    (( ++i < 30 )) || fail "no admin token from $kc"; sleep 2
  done
  api() { curl -fsS -H "Authorization: Bearer $tok" "$kc/admin/realms/erp-lab$1" 2>/dev/null; }
  api "" >/dev/null || fail "realm erp-lab does not exist"
  # The master realm's frontendUrl keeps the admin console on the Keycloak port (design D2, set by keycloak-init).
  got="$(curl -fsS -H "Authorization: Bearer $tok" "$kc/admin/realms/master" | jq -r '.attributes.frontendUrl // ""')" \
    || fail "cannot read the master realm"
  [[ "$got" == "http://localhost:$KC_PORT/auth" ]] \
    || fail "master realm frontendUrl is '$got', expected 'http://localhost:$KC_PORT/auth'"
  want="accountant admin billing-service credit-officer fleet-manager sales"
  got="$(api /roles | jq -r '.[].name' | grep -Fxv -e default-roles-erp-lab -e offline_access -e uma_authorization | sort | xargs)"
  [[ "$got" == "$want" ]] || fail "realm roles are '$got', expected '$want'"
  want="accountant admin beta-accountant beta-admin beta-credit beta-fleet beta-sales credit fleet lockout no-tenant sales"
  got="$(api "/users?max=100" | jq -r '.[].username' | sort | xargs)"
  [[ "$got" == "$want" ]] || fail "users are '$got', expected '$want'"
  # [2.1 brute force] temporary lockout after 5 failures; the lockout user has no role of its own.
  got="$(api "" | jq -r '[.bruteForceProtected, .permanentLockout, .failureFactor] | map(tostring) | join(" ")')"
  [[ "$got" == "true false 5" ]] \
    || fail "brute force fields (protected permanent failureFactor) are '$got', expected 'true false 5'"
  local lid
  lid="$(api "/users?username=lockout&exact=true" | jq -r '.[0].id // empty')"
  [[ -n $lid ]] || fail "user lockout missing"
  got="$(api "/users/$lid/role-mappings/realm" | jq -r '.[].name' | grep -Fxv default-roles-erp-lab | xargs || true)"
  [[ -z "$got" ]] || fail "user lockout has roles '$got', expected none"
  # [2.4 browser security headers] spec security-headers "Realm headers after reset" (design D4).
  got="$(api "" | jq -S -c '.browserSecurityHeaders // {}')"
  want="$(jq -S -c . <<<'{"contentSecurityPolicy":"default-src '"'"'none'"'"'; script-src '"'"'unsafe-inline'"'"'; style-src '"'"'self'"'"'; font-src '"'"'self'"'"'; img-src '"'"'self'"'"'; form-action '"'"'self'"'"'; frame-ancestors '"'"'none'"'"'; base-uri '"'"'none'"'"'","contentSecurityPolicyReportOnly":"","xFrameOptions":"DENY","xContentTypeOptions":"nosniff","xRobotsTag":"none","referrerPolicy":"no-referrer","strictTransportSecurity":""}')"
  [[ "$got" == "$want" ]] || fail "realm browserSecurityHeaders are $got, expected $want"
  # [3.1 login theme] the realm uses the erp-lab login theme and names itself.
  got="$(api "" | jq -r '[.loginTheme, .displayName] | join(" ")')"
  [[ "$got" == "erp-lab erp-lab" ]] || fail "loginTheme and displayName are '$got', expected 'erp-lab erp-lab'"
  local c
  c="$(api "/clients?clientId=erp-gateway" | jq -c '.[0] // empty')"
  [[ -n $c ]] || fail "client erp-gateway missing"
  local ru="http://localhost:$SH_PORT/login/oauth2/code/keycloak http://localhost:$FL_PORT/login/oauth2/code/keycloak http://localhost:$CU_PORT/login/oauth2/code/keycloak http://localhost:$CM_PORT/login/oauth2/code/keycloak http://localhost:$BM_PORT/login/oauth2/code/keycloak"
  got="$(jq -r '.redirectUris[]' <<<"$c" | sort | xargs)"
  [[ "$got" == "$(tr ' ' '\n' <<<"$ru" | sort | xargs)" ]] || fail "redirect URIs are '$got', expected '$ru'"
  want="http://localhost:$SH_PORT/ http://localhost:$FL_PORT/ http://localhost:$CU_PORT/ http://localhost:$CM_PORT/ http://localhost:$BM_PORT/"
  got="$(jq -r '.attributes["post.logout.redirect.uris"] // ""' <<<"$c" | tr '#' '\n' | grep . | sort | xargs)"
  [[ "$got" == "$(tr ' ' '\n' <<<"$want" | sort | xargs)" ]] || fail "post-logout redirect URIs are '$got', expected '$want'"
  # [Service account for Billing] confidential, client credentials only, role billing-service and nothing else.
  c="$(api "/clients?clientId=erp-billing" | jq -c '.[0] // empty')"
  [[ -n $c ]] || fail "client erp-billing missing"
  got="$(jq -r '[.publicClient, .serviceAccountsEnabled, .standardFlowEnabled, .directAccessGrantsEnabled, .implicitFlowEnabled] | map(tostring) | join(" ")' <<<"$c")"
  [[ "$got" == "false true false false false" ]] \
    || fail "erp-billing (public serviceAccounts standard direct implicit) is '$got', expected 'false true false false false'"
  local cid sa
  cid="$(jq -r .id <<<"$c")"
  sa="$(api "/clients/$cid/service-account-user" | jq -r '.id // empty')"
  [[ -n $sa ]] || fail "erp-billing has no service account user"
  got="$(api "/users/$sa/role-mappings/realm" | jq -r '.[].name' | grep -Fxv default-roles-erp-lab | xargs || true)"
  [[ "$got" == billing-service ]] || fail "the erp-billing service account has roles '$got', expected 'billing-service'"
  local u uid
  for u in sales credit accountant admin fleet lockout; do
    uid="$(api "/users?username=$u&exact=true" | jq -r '.[0].id // empty')"
    api "/users/$uid/role-mappings/realm/composite" | jq -e 'any(.[]; .name=="billing-service")' >/dev/null \
      && fail "user $u holds billing-service"
  done
  return 0
}

# Spec "Service account for Billing": client-credentials token and no browser login (infrastructure only).
billing_service_account() {
  infra up; load_env
  local tok claims got
  tok="$(billing_token)" || fail "no client-credentials token for erp-billing (is ERP_BILLING_CLIENT_SECRET imported?)"
  claims="$(jwt_claims "$tok")"
  jq -e '.realm_access.roles | index("billing-service")' <<<"$claims" >/dev/null || fail "the token has no realm role billing-service: $claims"
  got="$(jq -r '.realm_access.roles[]' <<<"$claims" | grep -Fx -e accountant -e admin -e credit-officer -e fleet-manager -e sales | xargs || true)"
  [[ -z $got ]] || fail "the service token carries user roles '$got'"
  local hdr
  hdr="$(curl -s -D - -o "$BODY" "http://localhost:$KC_PORT/auth/realms/erp-lab/protocol/openid-connect/auth?client_id=erp-billing&response_type=code&scope=openid&redirect_uri=http://localhost:$BM_PORT/")"
  ! grep -q 'kc-form-login' "$BODY" || fail "Keycloak shows a login form for client_id=erp-billing"
  ! grep -qi '^set-cookie: *\(KC_RESTART\|AUTH_SESSION_ID\|KEYCLOAK_SESSION\)' <<<"$hdr" || fail "a session cookie was set for client_id=erp-billing"
}

# Spec local-environment "Keycloak on loopback only": the published host port is bound to 127.0.0.1.
keycloak_on_loopback_only() {
  infra up; load_env
  local id ip
  id="$(dc ps -q keycloak)"
  [[ -n $id ]] || fail "keycloak container not found"
  ip="$(docker inspect -f '{{json .NetworkSettings.Ports}}' "$id" | jq -r '.["8080/tcp"][]?.HostIp' | sort -u | xargs)"
  [[ "$ip" == 127.0.0.1 ]] || fail "keycloak 8080 is published on '${ip:-<nothing>}', expected 127.0.0.1 only"
}

# Spec "Shared allowlist" (container side): every row of infra/auth-allowlist.json answers as the table says on the
# shell origin. Raw request targets (--path-as-is): curl must not normalise the tricks away.
ALLOWLIST=infra/auth-allowlist.json
shell_allowlist_rows() {
  load_env
  local path expect accept status code n=0 ver
  # Keycloak serves static files only under its real resource version: read it off the login page.
  ver="$(curl -sL "http://localhost:$SH_PORT/oauth2/authorization/keycloak" | grep -oE '/auth/resources/[^/"]+/' | head -1 | cut -d/ -f4)"
  [[ -n $ver ]] || fail "no Keycloak resource version on the login page"
  while IFS=$'\t' read -r path expect accept status; do
    [[ $accept == - ]] && accept="*/*"
    path="${path//\/auth\/resources\/x\//\/auth\/resources\/$ver\/}"
    code="$(curl -s --path-as-is -o "$BODY" -w '%{http_code}' -H "Accept: $accept" "http://localhost:$SH_PORT$path")"
    case $expect in
      404) [[ $code == 404 ]] || fail "$path: expected 404, got $code" ;;
      shell) [[ $code == 200 ]] && grep -q '<div id="root"' "$BODY" || fail "$path: expected the shell page, got $code" ;;
      proxied)
        [[ $code != 404 ]] || fail "$path: expected to reach Keycloak, got 404"
        ! grep -q '<div id="root"' "$BODY" || fail "$path: answered the shell page, not Keycloak"
        [[ $status == - || $code == "$status" ]] || fail "$path: expected $status, got $code" ;;
      *) fail "$path: unknown expectation '$expect'" ;;
    esac
    n=$((n+1))
  done < <(jq -r '.rows[] | [.path, .expect, (.accept // "-"), ((.status // "-") | tostring)] | @tsv' "$ALLOWLIST")
  (( n > 0 )) || fail "$ALLOWLIST has no rows"
}

# Spec "No server version": no response of the shell origin names a version.
no_server_version() {
  load_env
  local p h
  for p in / /fleet /auth/ /auth/admin/ /auth/realms/erp-lab/protocol/openid-connect/auth /api/me; do
    h="$(curl -s -D - -o /dev/null "http://localhost:$SH_PORT$p")"
    ! grep -Eqi '^server:.*[0-9]' <<<"$h" || fail "$p carries a Server header with a version: $(grep -i '^server:' <<<"$h")"
  done
}

# Spec security-headers. Expected policies: R is the origin list of the committed remotes.json (design D2).
# csp [R] -> the shell policy, or the remote policy when R is empty.
csp() {
  local r=${1:+ $1}
  echo "default-src 'self'; script-src 'self'$r; style-src 'self'$r; font-src 'self'; img-src 'self'; connect-src 'self'$r; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'"
}
REMOTE_ORIGINS="http://localhost:3001 http://localhost:3002 http://localhost:3003 http://localhost:3004"
PERMISSIONS="camera=(), microphone=(), geolocation=(), payment=(), usb=()"
# expect_header "<headers>" name value : the header is present exactly once with exactly this value.
expect_header() {
  local n got
  n="$(grep -ic "^$2:" <<<"$1" || true)"
  [[ $n == 1 ]] || { echo "header $2 is sent $n times, expected once"; return 1; }
  got="$(grep -i "^$2:" <<<"$1" | sed -e 's/^[^:]*:[[:space:]]*//' -e 's/[[:space:]]*$//')"
  [[ $got == "$3" ]] || { echo "header $2 is '$got', expected '$3'"; return 1; }
}
# expect_no_header "<headers>" name
expect_no_header() { [[ "$(grep -ic "^$2:" <<<"$1" || true)" == 0 ]] || { echo "header $2 is sent"; return 1; }; }
# check_headers url policy : the policy and the three other headers, once each, and no HSTS.
check_headers() {
  local h out
  h="$(curl -s -D - -o /dev/null "$1" | tr -d '\r')"
  [[ -n $h ]] || fail "no response from $1"
  out="$(expect_header "$h" content-security-policy "$2" \
    && expect_header "$h" x-content-type-options nosniff \
    && expect_header "$h" referrer-policy same-origin \
    && expect_header "$h" permissions-policy "$PERMISSIONS" \
    && expect_no_header "$h" strict-transport-security)" || fail "$1: $out"
}

# Specs "Headers on the shell in containers" and "Policy in containers" (an empty R would fail the exact policy).
shell_security_headers() {
  load_env
  local p
  for p in / /fleet /remotes.json; do check_headers "http://localhost:$SH_PORT$p" "$(csp "$REMOTE_ORIGINS")"; done
}

# Specs "Headers on a remote in containers" and "Remote policy in containers".
remote_security_headers() {
  load_env
  local port p
  for port in $FL_PORT $CU_PORT $CM_PORT $BM_PORT; do
    for p in / /mf-manifest.json; do check_headers "http://localhost:$port$p" "$(csp)"; done
  done
}

# Specs "Login page headers in containers" and "No duplicate security headers on the login page": the last
# response of the sign-in redirect chain is Keycloak's login page.
login_page_headers() {
  load_env
  local jar h out; jar="$(mktemp)"
  h="$(curl -sL -c "$jar" -b "$jar" -D - -o /dev/null "http://localhost:$SH_PORT/oauth2/authorization/keycloak" \
    | tr -d '\r' | awk 'BEGIN{RS=""}{b=$0}END{print b}')"
  rm -f "$jar"
  [[ -n $h ]] || fail "no login page response"
  out="$(expect_header "$h" content-security-policy "default-src 'none'; script-src 'unsafe-inline'; style-src 'self'; font-src 'self'; img-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'" \
    && expect_header "$h" x-frame-options DENY \
    && expect_header "$h" x-content-type-options nosniff \
    && expect_header "$h" referrer-policy no-referrer \
    && expect_header "$h" x-robots-tag none \
    && expect_header "$h" permissions-policy "$PERMISSIONS" \
    && expect_no_header "$h" strict-transport-security)" || fail "login page: $out"
}

# Spec "Policy follows remotes.json at server start": fleet moves to :3999, the shell container restarts, the
# original file and a restarted shell are put back before the verdict (a failed run still resets in cleanup).
policy_follows_remotes_json() {
  load_env
  [[ -f $REMOTES ]] || fail "$REMOTES missing"
  cp "$ORIG" "$BACKUP"
  local url="http://localhost:$SH_PORT/" err="" i
  sed 's#localhost:3001/#localhost:3999/#' "$BACKUP" > "$BODY"
  cat "$BODY" > "$REMOTES"   # write in place: keeps the bind-mounted inode
  restart_shell() { dc restart shell >/dev/null 2>&1 || err="cannot restart shell"
    for i in $(seq 30); do curl -s -o /dev/null "$url" && return 0; sleep 1; done; err="${err:-shell not up after restart}"; }
  restart_shell
  [[ -n $err ]] || err="$(check_headers "$url" "$(csp "http://localhost:3999 http://localhost:3002 http://localhost:3003 http://localhost:3004")" 2>&1)" || true
  cat "$BACKUP" > "$REMOTES"; : > "$BACKUP"; restart_shell
  [[ -z $err ]] || fail "$err"
}

# Spec "App cookies stay in the app" (container side): the shell image with ERP_KEYCLOAK_URL pointing at a stub that
# answers with the Cookie header it received, on the compose network (nginx resolves through Docker's DNS).
nginx_strips_app_cookies() {
  load_env
  docker rm -f "$STUB" "$PROBE" >/dev/null 2>&1 || true
  local sid net img port sent kept got
  sid="$(dc ps -q shell)"; [[ -n $sid ]] || fail "shell container not running"
  net="$(docker inspect -f '{{range $k, $_ := .NetworkSettings.Networks}}{{$k}}{{end}}' "$sid")"
  img="$(docker inspect -f '{{.Config.Image}}' "$sid")"
  docker run -d --rm --name "$STUB" --network "$net" node:26-alpine node -e \
    "require('http').createServer((q,r)=>r.end('COOKIE['+(q.headers.cookie??'')+']REALIP['+(q.headers['x-real-ip']??'')+']FPORT['+(q.headers['x-forwarded-port']??'')+']')).listen(8080)" >/dev/null \
    || fail "could not start the echo stub"
  docker run -d --rm --name "$PROBE" --network "$net" -p 127.0.0.1::8080 \
    -e ERP_KEYCLOAK_URL="http://$STUB:8080" -e ERP_GATEWAY_URL=http://gateway:8080 "$img" >/dev/null \
    || fail "could not start the shell image with ERP_KEYCLOAK_URL"
  port="$(docker port "$PROBE" 8080/tcp | head -1 | sed 's/.*://')"
  local i=0
  until curl -s -o /dev/null "http://127.0.0.1:$port/"; do (( ++i < 30 )) || fail "probe shell not up"; sleep 1; done
  while IFS='|' read -r sent kept; do
    got="$(curl -sS -H "Cookie: $sent" -H 'X-Real-IP: 203.0.113.9' -H 'X-Forwarded-Port: 9999' \
      "http://127.0.0.1:$port/auth/realms/erp-lab/protocol/openid-connect/auth")"
    [[ $got == COOKIE\[*\]REALIP\[*\]FPORT\[*\] ]] || fail "'$sent': stub not reached, got: ${got:0:80}"
    [[ $got == *'REALIP[]FPORT[]' ]] || fail "'$sent': X-Real-IP or X-Forwarded-Port reached Keycloak: ${got#*]}"
    got="${got%REALIP\[*}"; got="${got#COOKIE[}"; got="${got%]}"
    [[ $got != *ERP_SESSION=a* && $got != *XSRF-TOKEN* ]] || fail "'$sent': app cookie reached Keycloak: '$got'"
    [[ $got == "$kept" ]] || fail "'$sent': expected '$kept' to be forwarded, got '$got'"
  done <<'CASES'
ERP_SESSION=a; KC_X=1; OTHER=2|KC_X=1; OTHER=2
KC_X=1; ERP_SESSION=a; OTHER=2|KC_X=1; OTHER=2
KC_X=1; OTHER=2; ERP_SESSION=a|KC_X=1; OTHER=2
ERP_SESSION=a|
XSRF-TOKEN=t; KC_X=1|KC_X=1
KC_X=1; XSRF-TOKEN=t; OTHER=2|KC_X=1; OTHER=2
KC_X=1; XSRF-TOKEN=t|KC_X=1
XSRF-TOKEN=t|
ERP_SESSION=a; K=1; ERP_SESSION=c|K=1
XSRF-TOKEN=b; XSRF-TOKEN=c|
ERP_SESSION=a; KC_X=1; XSRF-TOKEN=t|KC_X=1
MY_ERP_SESSION=1; ERP_SESSION=a|MY_ERP_SESSION=1
CASES
}

# Spec "Forged forwarding header through nginx": the shell image replaces a client X-Forwarded-For with the
# connection address; an echo stub plays the gateway.
nginx_overwrites_x_forwarded_for() {
  load_env
  docker rm -f "$STUB" "$PROBE" >/dev/null 2>&1 || true
  local sid net img port path got
  sid="$(dc ps -q shell)"; [[ -n $sid ]] || fail "shell container not running"
  net="$(docker inspect -f '{{range $k, $_ := .NetworkSettings.Networks}}{{$k}}{{end}}' "$sid")"
  img="$(docker inspect -f '{{.Config.Image}}' "$sid")"
  docker run -d --rm --name "$STUB" --network "$net" node:26-alpine node -e \
    "require('http').createServer((q,r)=>r.end('XFF['+q.rawHeaders.filter((_,i)=>i%2==0?false:q.rawHeaders[i-1].toLowerCase()=='x-forwarded-for').join('|')+']')).listen(8080)" >/dev/null \
    || fail "could not start the echo stub"
  docker run -d --rm --name "$PROBE" --network "$net" -p 127.0.0.1::8080 \
    -e ERP_GATEWAY_URL="http://$STUB:8080" "$img" >/dev/null || fail "could not start the shell image with ERP_GATEWAY_URL"
  port="$(docker port "$PROBE" 8080/tcp | head -1 | sed 's/.*://')"
  local i=0
  until curl -s -o /dev/null "http://127.0.0.1:$port/"; do (( ++i < 30 )) || fail "probe shell not up"; sleep 1; done
  for path in /oauth2/authorization/keycloak /api/me; do
    got="$(curl -sS -H 'X-Forwarded-For: 203.0.113.7' "http://127.0.0.1:$port$path")"
    [[ $got == XFF\[*\] ]] || fail "$path: stub not reached, got: ${got:0:80}"
    [[ $got != *203.0.113.7* ]] || fail "$path: forged address reached the gateway: $got"
    [[ $got =~ ^XFF\[[0-9a-f.:]+\]$ ]] || fail "$path: expected exactly one connection address, got: $got"
  done
}

# ---- Kafka authentication and ACLs (spec: harden-platform local-environment, "Kafka requires authentication",
# "Kafka rights follow topic ownership", "Kafka credentials are required"). Clients run inside the kafka container
# (its own CLI tools); properties are written there from the loaded .env values. Short timeouts: an anonymous call
# otherwise hangs about 60 s.
KT=(fleet.vehicle-commands fleet.vehicle-events contract.contract-events billing.billing-events)
kafka_pw() { # principal -> password from the loaded .env, or fail
  local var; case $1 in admin) var=KAFKA_ADMIN_PASSWORD;; *) var="$(tr a-z A-Z <<<"$1")_KAFKA_PASSWORD";; esac
  [[ -n ${!var:-} ]] || fail "$var is not set in .env (run scripts/init-env.sh --missing)"
  printf '%s' "${!var}"
}
kprops() { # name principal password [group] : write /tmp/k-<name>.properties in the kafka container
  { printf '%s\n' default.api.timeout.ms=8000 request.timeout.ms=5000 delivery.timeout.ms=10000 max.block.ms=10000
    if [[ -n $2 ]]; then
      printf '%s\n' security.protocol=SASL_PLAINTEXT sasl.mechanism=PLAIN \
        "sasl.jaas.config=org.apache.kafka.common.security.plain.PlainLoginModule required username=\"$2\" password=\"$3\";"
    fi
    [[ -z ${4:-} ]] || echo "group.id=$4"
  } | dc exec -T kafka sh -c "cat > /tmp/k-$1.properties"
}
ktool() { local tool=$1; shift; dc exec -T kafka "/opt/kafka/bin/$tool" "$@" 2>&1; }   # callers capture output and status
kproduce() { # props topic value
  printf '%s\n' "$3" | dc exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:19092 \
    --topic "$2" --producer.config "/tmp/k-$1.properties" 2>&1
}
kconsume() { # props topic [bootstrap]
  dc exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server "${3:-kafka:19092}" --topic "$2" \
    --from-beginning --max-messages 1 --timeout-ms 8000 --consumer.config "/tmp/k-$1.properties" 2>&1 || true
}
kafka_setup() { # up, load .env, write every client config, make sure the four topics exist (as admin)
  infra up; load_env
  local t
  kprops anon "" ""
  kprops admin admin "$(kafka_pw admin)"
  kprops fleet fleet "$(kafka_pw fleet)"
  kprops fleet-bad fleet "wrong-$$"
  kprops admin-bad admin "wrong-$$"
  kprops contract contract "$(kafka_pw contract)"
  kprops contract-bg contract "$(kafka_pw contract)" billing-service
  kprops billing billing "$(kafka_pw billing)" billing-service
  for t in "${KT[@]}"; do
    ktool kafka-topics.sh --bootstrap-server kafka:19092 --command-config /tmp/k-admin.properties --create --if-not-exists --topic "$t" >/dev/null \
      || fail "admin cannot create $t"
  done
}
refused() { # description, status, output, pattern : status non-zero or pattern in output, and no topic name leaked
  local t
  [[ $2 != 0 ]] || fail "$1: the call succeeded"
  for t in "${KT[@]}"; do [[ $3 != *$t* ]] || fail "$1: a topic name was returned: $3"; done
}
anonymous_client_on_the_internal_listener() {
  kafka_setup
  local out rc=0
  out="$(ktool kafka-topics.sh --bootstrap-server kafka:19092 --command-config /tmp/k-anon.properties --list)" || rc=$?
  refused "anonymous kafka:19092" "$rc" "$out"
}
anonymous_client_on_the_host_listener() {
  kafka_setup
  port_open "$KF_PORT" || fail "host port $KF_PORT is not open"
  local out rc=0   # inside the container the host listener is on the same port
  out="$(ktool kafka-topics.sh --bootstrap-server "localhost:$KF_PORT" --command-config /tmp/k-anon.properties --list)" || rc=$?
  refused "anonymous localhost:$KF_PORT" "$rc" "$out"
}
wrong_password() {
  kafka_setup
  local out rc=0
  out="$(ktool kafka-topics.sh --bootstrap-server kafka:19092 --command-config /tmp/k-fleet-bad.properties --list)" || rc=$?
  [[ $rc != 0 ]] || fail "fleet with a wrong password was accepted"
  grep -qi 'authentication failed' <<<"$out" || fail "no authentication failure in: $out"
  rc=0; out="$(ktool kafka-topics.sh --bootstrap-server "localhost:$KF_PORT" --command-config /tmp/k-fleet-bad.properties --list)" || rc=$?
  [[ $rc != 0 ]] && grep -qi 'authentication failed' <<<"$out" || fail "wrong password on the host listener: rc=$rc $out"
}
controller_listener_not_open() {
  kafka_setup
  local out rc=0 who
  out="$(ktool kafka-metadata-quorum.sh --bootstrap-controller kafka:9093 --command-config /tmp/k-admin.properties describe --status)" \
    || fail "control: admin cannot reach the controller: $out"
  grep -q LeaderId <<<"$out" || fail "control: no LeaderId for admin: $out"
  for who in anon fleet admin-bad; do
    rc=0; out="$(ktool kafka-metadata-quorum.sh --bootstrap-controller kafka:9093 --command-config "/tmp/k-$who.properties" describe --status)" || rc=$?
    [[ $rc != 0 ]] || fail "$who read the controller: $out"
    [[ $out != *LeaderId* ]] || fail "$who got controller metadata: $out"
  done
}
forge_is_refused() { # description, props, topic
  local marker="forged-$$-$RANDOM" out
  out="$(kproduce "$2" "$3" "$marker" || true)"
  grep -Eq 'TopicAuthorizationException|Not authorized' <<<"$out" || fail "$1: no topic authorization error in: $out"
  [[ "$(kconsume admin "$3")" != *"$marker"* ]] || fail "$1: the forged record reached $3"
}
a_principal_cannot_forge_another_services_event() {
  kafka_setup
  forge_is_refused "fleet -> contract.contract-events" fleet contract.contract-events
}
billing_cannot_forge_a_vehicle_return_or_a_command() {
  kafka_setup
  forge_is_refused "billing -> fleet.vehicle-events" billing fleet.vehicle-events
  forge_is_refused "billing -> fleet.vehicle-commands" billing fleet.vehicle-commands
}
contract_cannot_forge_a_final_invoice() {
  kafka_setup
  forge_is_refused "contract -> billing.billing-events" contract billing.billing-events
}
a_principal_cannot_read_a_topic_it_does_not_consume() {
  kafka_setup
  local marker="seed-$$-$RANDOM" out
  kproduce admin fleet.vehicle-commands "$marker" >/dev/null || true
  out="$(kconsume billing fleet.vehicle-commands)"
  grep -Eq 'TopicAuthorizationException|Not authorized' <<<"$out" || fail "no topic authorization error in: $out"
  [[ $out != *"$marker"* ]] || fail "billing received a record of fleet.vehicle-commands"
}
a_principal_cannot_join_another_services_group() {
  kafka_setup
  local before after out
  before="$(ktool kafka-consumer-groups.sh --bootstrap-server kafka:19092 --command-config /tmp/k-admin.properties --describe --group billing-service || true)"
  out="$(kconsume contract-bg fleet.vehicle-events)"
  grep -Eq 'GroupAuthorizationException|Not authorized to access group' <<<"$out" || fail "no group authorization error in: $out"
  after="$(ktool kafka-consumer-groups.sh --bootstrap-server kafka:19092 --command-config /tmp/k-admin.properties --describe --group billing-service || true)"
  [[ $before == "$after" ]] || fail "offsets of billing-service changed: $before --- $after"
}
billing_reads_its_own_topic() { # control for the refusals above: the rights that the table grants do work
  kafka_setup
  local marker="own-$$-$RANDOM" out
  kproduce admin contract.contract-events "$marker" >/dev/null || true
  out="$(kconsume billing contract.contract-events)"
  [[ $out == *"$marker"* ]] || fail "billing cannot read contract.contract-events: $out"
}
acl_rows() { # actual ACLs as admin, one normalized row each: TYPE|name|pattern|principal|host|operation|permission
  local out
  out="$(ktool kafka-acls.sh --bootstrap-server kafka:19092 --command-config /tmp/k-admin.properties --list)" || fail "kafka-acls --list failed: $out"
  awk '
    function val(s, key,   m) { match(s, key "=[^,)]+"); return substr(s, RSTART + length(key) + 1, RLENGTH - length(key) - 1) }
    /^Current ACLs/ { t = val($0, "resourceType"); n = val($0, "name"); p = val($0, "patternType") }
    /principal=/    { print t "|" n "|" p "|" val($0, "principal") "|" val($0, "host") "|" val($0, "operation") "|" val($0, "permissionType") }
  ' <<<"$out" | sort
}
acl_table_rows() { # the spec table, same format, sorted
  local p t group write read cd
  row() { echo "$1|$2|LITERAL|User:$3|*|$4|ALLOW"; }
  while IFS='|' read -r p group write read cd; do
    for t in $write; do row TOPIC "$t" "$p" WRITE; done
    for t in $read; do row TOPIC "$t" "$p" READ; done
    for t in $cd; do row TOPIC "$t" "$p" CREATE; row TOPIC "$t" "$p" DESCRIBE; done
    row GROUP "$group" "$p" READ
  done <<'TABLE' | sort
fleet|fleet-service|fleet.vehicle-events|fleet.vehicle-commands|fleet.vehicle-commands fleet.vehicle-events
contract|contract-service|fleet.vehicle-commands contract.contract-events|fleet.vehicle-events billing.billing-events|fleet.vehicle-commands fleet.vehicle-events contract.contract-events billing.billing-events
billing|billing-service|billing.billing-events|contract.contract-events|contract.contract-events billing.billing-events
TABLE
}
acls_match_the_table() {
  local want got
  want="$(acl_table_rows)"; got="$(acl_rows)"
  [[ $got == "$want" ]] || fail "ACLs differ from the table. diff (< table, > broker): $(diff <(echo "$want") <(echo "$got") | xargs)"
}
healthy_only_with_acls() { # no waiting: up has returned, so the ACLs must already be there
  infra up; load_env
  kprops admin admin "$(kafka_pw admin)"
  acls_match_the_table
}
acls_after_a_restart() {
  infra up; load_env
  kprops admin admin "$(kafka_pw admin)"
  acls_match_the_table
  infra stop; infra up; load_env
  kprops admin admin "$(kafka_pw admin)"
  acls_match_the_table
}
# Static: --env-file /dev/null, nothing started. One variable missing at a time, the other three set.
kafka_password_missing() {
  local var out rc v set_vars
  for var in KAFKA_ADMIN_PASSWORD FLEET_KAFKA_PASSWORD CONTRACT_KAFKA_PASSWORD BILLING_KAFKA_PASSWORD; do
    rc=0; set_vars=()
    for v in KAFKA_ADMIN_PASSWORD FLEET_KAFKA_PASSWORD CONTRACT_KAFKA_PASSWORD BILLING_KAFKA_PASSWORD; do [[ $v == "$var" ]] || set_vars+=("$v=x"); done
    out="$(env -u KAFKA_ADMIN_PASSWORD -u FLEET_KAFKA_PASSWORD -u CONTRACT_KAFKA_PASSWORD -u BILLING_KAFKA_PASSWORD \
      POSTGRES_PASSWORD=x FLEET_DB_PASSWORD=x FLEET_APP_DB_PASSWORD=x FLEET_SYS_DB_PASSWORD=x CUSTOMER_APP_DB_PASSWORD=x CONTRACT_APP_DB_PASSWORD=x CONTRACT_SYS_DB_PASSWORD=x BILLING_SYS_DB_PASSWORD=x BILLING_APP_DB_PASSWORD=x CUSTOMER_DB_PASSWORD=x CONTRACT_DB_PASSWORD=x BILLING_DB_PASSWORD=x GATEWAY_DB_PASSWORD=x GATEWAY_APP_DB_PASSWORD=x REDIS_PASSWORD=x ERP_BILLING_CLIENT_SECRET=x \
      KEYCLOAK_ADMIN=x KEYCLOAK_ADMIN_PASSWORD=x \
      "${set_vars[@]}" \
      docker compose --env-file /dev/null config 2>&1)" || rc=$?
    [[ $rc != 0 ]] || fail "docker compose config succeeded without $var"
    grep -q "$var" <<<"$out" || fail "the message does not name $var: $out"
  done
}
# Spec "Every topic flows with its own principal": the full return flow, then every topic holds a record and every
# service group holds offsets on the topics it reads.
every_topic_flows_with_its_own_principal() {
  vehicle_return_through_the_shell
  load_env
  kprops admin admin "$(kafka_pw admin)"
  local t g out
  for t in "${KT[@]}"; do
    [[ -n "$(kconsume admin "$t")" ]] || fail "no record on $t"
  done
  while read -r g t; do
    out="$(ktool kafka-consumer-groups.sh --bootstrap-server kafka:19092 --command-config /tmp/k-admin.properties --describe --group "$g" || true)"
    grep -q "$t" <<<"$out" || fail "group $g has no offsets on $t: $out"
  done <<'PAIRS'
fleet-service fleet.vehicle-commands
contract-service fleet.vehicle-events
contract-service billing.billing-events
billing-service contract.contract-events
PAIRS
}

# ---- observability (spec: add-observability local-environment) ------------------------------------------------------
APP_SERVICES="gateway fleet-service customer-service contract-service billing-service"
# Containers of the test project that belong to the three observability services.
obs_containers() {
  local s
  for s in prometheus tempo grafana; do
    docker ps -a -q --filter "label=com.docker.compose.project=$COMPOSE_PROJECT_NAME" --filter "label=com.docker.compose.service=$s"
  done
}
# Rendered compose config with defaults only (no .env, no port vars, no tracing switch); args are compose flags + command.
render() {
  env -u POSTGRES_PORT -u KAFKA_PORT -u KEYCLOAK_PORT -u PROMETHEUS_PORT -u TEMPO_PORT -u GRAFANA_PORT -u ERP_TRACING_EXPORT \
    POSTGRES_PASSWORD=x FLEET_DB_PASSWORD=x FLEET_APP_DB_PASSWORD=x FLEET_SYS_DB_PASSWORD=x CUSTOMER_APP_DB_PASSWORD=x CONTRACT_APP_DB_PASSWORD=x CONTRACT_SYS_DB_PASSWORD=x BILLING_SYS_DB_PASSWORD=x BILLING_APP_DB_PASSWORD=x CUSTOMER_DB_PASSWORD=x CONTRACT_DB_PASSWORD=x BILLING_DB_PASSWORD=x GATEWAY_DB_PASSWORD=x GATEWAY_APP_DB_PASSWORD=x REDIS_PASSWORD=x KAFKA_ADMIN_PASSWORD=x FLEET_KAFKA_PASSWORD=x CONTRACT_KAFKA_PASSWORD=x BILLING_KAFKA_PASSWORD=x ERP_BILLING_CLIENT_SECRET=x \
    docker compose --env-file /dev/null "$@" 2>&1
}
svc_block() { awk -v s="  $1:" '$0==s{f=1;next} f&&/^  [^ ]/{f=0} f'; }
poll() { local n=$1 i; shift; for ((i=0; i<n; i++)); do "$@" && return 0; sleep 2; done; return 1; }

# Static, spec "Not started without the flag": the three services exist only under profile observability.
observability_only_under_its_profile() {
  local flags svc out
  for flags in "" "--profile app"; do
    # shellcheck disable=SC2086
    out="$(render $flags config --services)" || fail "docker compose config --services failed: $out"
    for svc in prometheus tempo grafana; do
      ! grep -qx "$svc" <<<"$out" || fail "$svc is in the config without profile observability (flags: '${flags:-none}')"
    done
  done
  out="$(render --profile observability config --services)" || fail "docker compose config --services failed: $out"
  for svc in prometheus tempo grafana; do
    grep -qx "$svc" <<<"$out" || fail "$svc is not in the config under profile observability"
  done
}

# Static, spec "Loopback only": defaults 9090, 3200, 3300 on 127.0.0.1; Tempo's OTLP port stays internal.
observability_loopback_only() {
  local out svc want blk
  out="$(render --profile app --profile observability config)" || fail "docker compose config failed: $out"
  for want in prometheus:9090 tempo:3200 grafana:3300; do
    svc="${want%%:*}"
    blk="$(svc_block "$svc" <<<"$out")"
    [[ -n $blk ]] || fail "$svc missing from the rendered config"
    grep -Eq "^ +host_ip: \"?127\.0\.0\.1\"?\$" <<<"$blk" || fail "$svc is not published on host_ip 127.0.0.1"
    grep -Eq "published: \"?${want##*:}\"?\$" <<<"$blk" || fail "$svc does not publish default host port ${want##*:}"
    [[ "$(grep -c 'published:' <<<"$blk")" == 1 ]] || fail "$svc publishes more than one host port"
  done
}

# Static: PROMETHEUS_PORT, TEMPO_PORT and GRAFANA_PORT override the published host ports (still on loopback).
observability_port_overrides() {
  local out svc want blk
  out="$(env PROMETHEUS_PORT=19090 TEMPO_PORT=13200 GRAFANA_PORT=13300 \
    POSTGRES_PASSWORD=x FLEET_DB_PASSWORD=x FLEET_APP_DB_PASSWORD=x FLEET_SYS_DB_PASSWORD=x CUSTOMER_APP_DB_PASSWORD=x CONTRACT_APP_DB_PASSWORD=x CONTRACT_SYS_DB_PASSWORD=x BILLING_SYS_DB_PASSWORD=x BILLING_APP_DB_PASSWORD=x CUSTOMER_DB_PASSWORD=x CONTRACT_DB_PASSWORD=x BILLING_DB_PASSWORD=x GATEWAY_DB_PASSWORD=x GATEWAY_APP_DB_PASSWORD=x REDIS_PASSWORD=x KAFKA_ADMIN_PASSWORD=x FLEET_KAFKA_PASSWORD=x CONTRACT_KAFKA_PASSWORD=x BILLING_KAFKA_PASSWORD=x ERP_BILLING_CLIENT_SECRET=x \
    docker compose --env-file /dev/null --profile app --profile observability config 2>&1)" || fail "docker compose config failed: $out"
  for want in prometheus:19090 tempo:13200 grafana:13300; do
    svc="${want%%:*}"
    blk="$(svc_block "$svc" <<<"$out")"
    grep -Eq "published: \"?${want##*:}\"?\$" <<<"$blk" || fail "$svc does not publish the overridden host port ${want##*:}"
    grep -Eq "^ +host_ip: \"?127\.0\.0\.1\"?\$" <<<"$blk" || fail "$svc overridden port is not on 127.0.0.1"
  done
}

# Static: the five app services log ECS JSON in containers and export traces only when ERP_TRACING_EXPORT says so
# (default false), to Tempo's OTLP HTTP receiver.
app_services_log_json_and_export_off() {
  local out svc blk
  out="$(render --profile app config)" || fail "docker compose config failed: $out"
  for svc in $APP_SERVICES; do
    blk="$(svc_block "$svc" <<<"$out")"
    [[ -n $blk ]] || fail "$svc missing from the rendered config"
    grep -Eq 'LOGGING_STRUCTURED_FORMAT_CONSOLE: "?ecs"?$' <<<"$blk" || fail "$svc has no LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs"
    grep -Eq 'ERP_TRACING_EXPORT: "?false"?$' <<<"$blk" || fail "$svc does not default ERP_TRACING_EXPORT to false"
    grep -Eq 'ERP_OTLP_TRACES_URL: "?http://tempo:4318/v1/traces"?$' <<<"$blk" || fail "$svc has no ERP_OTLP_TRACES_URL=http://tempo:4318/v1/traces"
  done
  out="$(env ERP_TRACING_EXPORT=true POSTGRES_PASSWORD=x FLEET_DB_PASSWORD=x FLEET_APP_DB_PASSWORD=x FLEET_SYS_DB_PASSWORD=x CUSTOMER_APP_DB_PASSWORD=x CONTRACT_APP_DB_PASSWORD=x CONTRACT_SYS_DB_PASSWORD=x BILLING_SYS_DB_PASSWORD=x BILLING_APP_DB_PASSWORD=x CUSTOMER_DB_PASSWORD=x CONTRACT_DB_PASSWORD=x BILLING_DB_PASSWORD=x GATEWAY_DB_PASSWORD=x GATEWAY_APP_DB_PASSWORD=x REDIS_PASSWORD=x KAFKA_ADMIN_PASSWORD=x FLEET_KAFKA_PASSWORD=x CONTRACT_KAFKA_PASSWORD=x BILLING_KAFKA_PASSWORD=x ERP_BILLING_CLIENT_SECRET=x \
    docker compose --env-file /dev/null --profile app config 2>&1)" || fail "docker compose config failed: $out"
  for svc in $APP_SERVICES; do
    svc_block "$svc" <<<"$out" | grep -Eq 'ERP_TRACING_EXPORT: "?true"?$' || fail "$svc ignores ERP_TRACING_EXPORT=true from the environment"
  done
}

# Static, spec-less safety net of design D10: `up --app --observability` (either order) exits 1 with the usage line and
# starts nothing. A fake `docker` on PATH records its calls, so even a broken infra.sh cannot start a stack here.
usage_rejects_app_with_observability() {
  local shim log args rc err want="usage: scripts/infra.sh up [--app | --observability] | stop | reset | seed"
  shim="$(mktemp -d)"; log="$shim/calls"
  printf '#!/bin/sh\necho "$@" >> "%s"\nexit 0\n' "$log" > "$shim/docker"; chmod +x "$shim/docker"
  for args in "up --app --observability" "up --observability --app"; do
    rc=0; : > "$log"
    # shellcheck disable=SC2086
    err="$(PATH="$shim:$PATH" bash "$INFRA" $args 2>&1 >/dev/null)" || rc=$?
    [[ $rc == 1 ]] || { rm -rf "$shim"; fail "infra.sh $args exited $rc, expected 1"; }
    [[ "$err" == "$want" ]] || { rm -rf "$shim"; fail "infra.sh $args printed '$err', expected '$want'"; }
    [[ ! -s $log ]] || { err="$(cat "$log")"; rm -rf "$shim"; fail "infra.sh $args called docker: $err"; }
  done
  rc=0
  err="$(PATH="$shim:$PATH" bash "$INFRA" bogus 2>&1 >/dev/null)" || rc=$?
  rm -rf "$shim"
  [[ $rc == 1 && "$err" == "$want" ]] || fail "unknown command: exit $rc, message '$err', expected exit 1 and '$want'"
}

# Spec "Started with the flag" (and the healthy half of "Not started without the flag" for the app stack).
observability_started() {
  infra reset; infra up --observability; load_env
  local s id n=0
  for s in prometheus tempo grafana $APP_SERVICES; do
    [[ -n "$(docker ps -q --filter "label=com.docker.compose.project=$COMPOSE_PROJECT_NAME" --filter "label=com.docker.compose.service=$s")" ]] \
      || fail "$s is not running after up --observability"
  done
  for id in $(docker ps -q --filter "label=com.docker.compose.project=$COMPOSE_PROJECT_NAME"); do
    [[ "$(docker inspect -f '{{.State.Health.Status}}' "$id")" == healthy ]] || fail "container $(docker inspect -f '{{.Name}}' "$id") is not healthy"
    n=$((n+1))
  done
  (( n >= 8 )) || fail "only $n containers running"
  for s in $PM_PORT $TP_PORT $GF_PORT; do port_open "$s" || fail "observability port $s not reachable on localhost"; done
}

# Spec "Targets up": five targets (job = service name), all up, within a few scrape intervals.
prometheus_targets_up() {
  load_env
  targets_ok() {
    curl -fsS "http://localhost:$PM_PORT/api/v1/targets" | jq -e '
      [.data.activeTargets[]] as $t
      | ($t | map(.labels.job) | sort) == ["billing-service","contract-service","customer-service","fleet-service","gateway"]
        and ($t | all(.health == "up"))' >/dev/null
  }
  poll 30 targets_ok || fail "Prometheus does not report the five targets gateway, fleet-service, customer-service, contract-service, billing-service all up after 60 s: $(curl -s "http://localhost:$PM_PORT/api/v1/targets" | jq -c '[.data.activeTargets[]? | {job: .labels.job, health}]' 2>&1)"
}

# Spec "Outbox gauge per service": one erp_outbox_unsent series for each of fleet, contract and billing (not for
# customer-service or the gateway, which have no outbox).
outbox_gauge_per_service() {
  load_env
  outbox_ok() {
    curl -fsS -G "http://localhost:$PM_PORT/api/v1/query" --data-urlencode 'query=erp_outbox_unsent' \
      | jq -e '[.data.result[].metric.job] | sort == ["billing-service","contract-service","fleet-service"]' >/dev/null
  }
  poll 30 outbox_ok || fail "erp_outbox_unsent is not one series each for billing-service, contract-service, fleet-service: $(curl -s -G "http://localhost:$PM_PORT/api/v1/query" --data-urlencode 'query=erp_outbox_unsent' | jq -c '[.data.result[]?.metric.job]' 2>&1)"
}

grafana_get() { curl -fsS -u "admin:${GRAFANA_ADMIN_PASSWORD:?GRAFANA_ADMIN_PASSWORD missing from .env}" "http://localhost:$GF_PORT$1"; }

# Spec "Dashboard provisioned": uid erp-lab with a panel for each of the seven topics. Panel titles are not fixed by
# the spec, so each topic is identified by the metric its panel queries.
grafana_dashboard_provisioned() {
  load_env
  local dash panels
  dash="$(grafana_get /api/dashboards/uid/erp-lab)" || fail "dashboard uid erp-lab not found (Grafana up on $GF_PORT? admin password from .env?)"
  panels="$(jq -c '[.dashboard | .. | objects | select(has("targets")) | {title, q: ([.targets[]? | (.expr // "")] | join(" "))}]' <<<"$dash")"
  jq -e 'length >= 7' <<<"$panels" >/dev/null || fail "dashboard has fewer than 7 panels with queries: $panels"
  jq -e '[.[] | select(.q | test("http_server_requests_seconds_count"))] | length >= 2' <<<"$panels" >/dev/null \
    || fail "need two panels on http_server_requests_seconds_count (request rate, errors): $panels"
  jq -e 'any(.[]; .q | test("http_server_requests_seconds_(bucket|sum)"))' <<<"$panels" >/dev/null \
    || fail "no latency panel on http_server_requests_seconds_bucket or _sum: $panels"
  jq -e 'any(.[]; .q | test("kafka_consumer_fetch_manager_records_lag"))' <<<"$panels" >/dev/null || fail "no Kafka consumer lag panel: $panels"
  jq -e 'any(.[]; .q | test("erp_outbox_unsent"))' <<<"$panels" >/dev/null || fail "no outbox backlog panel: $panels"
  jq -e 'any(.[]; .q | test("erp_saga_contracts") and test("SIGNING") and test("RETURNING"))' <<<"$panels" >/dev/null \
    || fail "no panel on erp_saga_contracts showing SIGNING and RETURNING: $panels"
  jq -e 'any(.[]; .q | test("erp_invoices_overdue"))' <<<"$panels" >/dev/null || fail "no overdue invoices panel: $panels"
}

# Spec "Data sources provisioned": a Prometheus and a Tempo data source, health checks pass.
grafana_data_sources_provisioned() {
  load_env
  local list type uid
  list="$(grafana_get /api/datasources)" || fail "cannot list Grafana data sources"
  for type in prometheus tempo; do
    uid="$(jq -r --arg t "$type" '[.[] | select(.type==$t)][0].uid // empty' <<<"$list")"
    [[ -n $uid ]] || fail "no $type data source: $list"
    grafana_get "/api/datasources/uid/$uid/health" | jq -e '.status == "OK"' >/dev/null || fail "$type data source health check does not pass"
  done
}

# Spec "Trace of a request through the shell": fixed trace id T, spans of gateway and fleet-service in Tempo within 30 s,
# and a JSON access line of the gateway with trace id T.
trace_of_a_request_through_the_shell() {
  load_env
  local tid=4bf92f3577b34da6a3ce929d0e0e4736 jar code; jar="$(mktemp)"
  signin fleet "$jar"
  code="$(curl -s -b "$jar" -o /dev/null -w '%{http_code}' -H "traceparent: 00-$tid-00f067aa0ba902b7-01" "http://localhost:$SH_PORT/api/fleet/vehicles")"
  rm -f "$jar"
  [[ $code == 200 ]] || fail "signed-in GET /api/fleet/vehicles is $code, expected 200"
  tempo_has_both() {
    curl -fsS -H 'Accept: application/json' "http://localhost:$TP_PORT/api/traces/$tid" | jq -e '
      [(.batches // .trace.resourceSpans // .resourceSpans // [])[] | (.resource.attributes // [])[]
       | select(.key == "service.name") | .value.stringValue] as $s
      | ($s | index("gateway")) != null and ($s | index("fleet-service")) != null' >/dev/null
  }
  poll 15 tempo_has_both || fail "Tempo has no trace $tid with services gateway and fleet-service after 30 s"
  access_line() {
    dc logs --no-log-prefix gateway 2>/dev/null | grep '^{' | jq -e --arg t "$tid" '
      def f($k): .[$k] // (try getpath($k | split(".")) catch null);
      select(f("log.logger") == "lab.erp.gateway.access" and f("trace.id") == $t and f("service.name") == "gateway")' >/dev/null 2>&1
  }
  poll 5 access_line || fail "no JSON access line (log.logger lab.erp.gateway.access, trace.id $tid) in the gateway log"
}

# Spec (proposal): metrics are never served through the shell. Anonymous and signed in; /actuator/prometheus and
# /api/actuator/prometheus. A positive control proves the gateway does expose metrics inside the network.
no_metrics_through_the_shell() {
  load_env
  curl -fsS -G "http://localhost:$PM_PORT/api/v1/query" --data-urlencode 'query=up{job="gateway"}' \
    | jq -e '.data.result | length == 1 and .[0].value[1] == "1"' >/dev/null \
    || fail "control failed: Prometheus does not see the gateway up, so an empty shell answer would prove nothing"
  local jar p who series='^# (HELP|TYPE) |^(jvm|http|process|erp|spring|kafka|system)_[a-z_]*(\{[^}]*\})? [0-9]'; jar="$(mktemp)"
  for who in anonymous fleet; do
    if [[ $who == fleet ]]; then signin fleet "$jar"; else : > "$jar"; fi
    for p in /actuator/prometheus /api/actuator/prometheus; do
      curl -s -b "$jar" -o "$BODY" "http://localhost:$SH_PORT$p" || true
      ! grep -Eq "$series" "$BODY" || fail "$who GET $p on the shell origin returned metric series"
    done
  done
  rm -f "$jar"
}

# Spec "Stop removes them".
observability_stop_removes_everything() {
  infra up --observability; load_env
  [[ -n "$(obs_containers)" ]] || fail "observability containers not running before stop"
  infra stop
  local f="label=com.docker.compose.project=$COMPOSE_PROJECT_NAME"
  [[ -z "$(docker ps -a --filter "$f" -q)" ]] || fail "containers still exist after stop: $(docker ps -a --filter "$f" --format '{{.Names}}' | xargs)"
  [[ -z "$(docker network ls --filter "$f" -q)" ]] || fail "networks still exist after stop"
}

# Spec "App stack without the profile" (runs in --app mode, stack up --app): no observability container, the export
# switch is off in every app container, and no trace export error in their logs. The env assertion keeps the log
# check from passing on an app that simply has no tracing at all.
app_stack_does_not_export() {
  load_env
  local s id env out
  [[ -z "$(obs_containers)" ]] || fail "prometheus/tempo/grafana container running under up --app"
  for s in $APP_SERVICES; do
    id="$(dc ps -q "$s")"; [[ -n $id ]] || fail "$s not running"
    env="$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$id")"
    grep -qx 'ERP_TRACING_EXPORT=false' <<<"$env" || fail "$s has no ERP_TRACING_EXPORT=false under up --app"
    out="$(dc logs --no-color "$s" 2>&1 | grep -i 'export' | grep -Ei 'error|fail|refus|unable|exception|warn' | head -3 || true)"
    [[ -z $out ]] || fail "$s logged a trace export problem: $out"
  done
}

# Spec "Tests use the stack's image". Static: compose image == every service's POSTGRES_IMAGE, no other
# `postgres:` literal under services/*/src/test, pgdata mounted at /var/lib/postgresql.
tests_use_the_stacks_image() {
  local out img svc f got other
  out="$(compose_json)" || fail "docker compose config failed: $out"
  img="$(jq -r '.services.postgres.image' <<<"$out")"
  for svc in fleet-service customer-service contract-service billing-service; do
    f="$(find "services/$svc/src/test" -name TestcontainersConfiguration.java | head -1)"
    [[ -n $f ]] || fail "$svc has no TestcontainersConfiguration.java"
    got="$(sed -n 's/.*String POSTGRES_IMAGE *= *"\([^"]*\)".*/\1/p' "$f")"
    [[ -n $got ]] || fail "$f has no POSTGRES_IMAGE constant"
    [[ "$got" == "$img" ]] || fail "$svc tests use '$got', compose uses '$img'"
  done
  other="$(grep -rn 'postgres:' services/*/src/test | grep -v 'String POSTGRES_IMAGE *=' || true)"
  [[ -z $other ]] || fail "other postgres: literal under services/*/src/test: $(head -3 <<<"$other")"
  got="$(jq -r '.services.postgres.volumes[] | select(.source=="pgdata") | .target' <<<"$out")"
  [[ "$got" == /var/lib/postgresql ]] || fail "pgdata is mounted at '$got', expected /var/lib/postgresql"
}

# Spec "Fresh start on 19".
fresh_start_on_19() {
  infra reset; infra up; load_env
  local v db out
  v="$(psql_su 'show server_version_num')"
  [[ $v == 19???? ]] || fail "server_version_num is '$v', expected 19xxxx"
  for db in fleet customer contract billing; do
    out="$(psql_su "select pg_get_userbyid(datdba) from pg_database where datname='$db'")"
    [[ "$out" == "$db" ]] || fail "database $db owner is '${out:-<missing>}', expected $db"
  done
}

# Checksum listing of every file in the old volume (empty directories such as 19/docker are allowed) (read-only, no network).
volume_listing() {
  docker run --rm --network none --entrypoint sh -v erp-lab-test_pgdata:/v:ro postgres:17 \
    -c 'cd /v && find . -type f -exec sha256sum {} + | sort -k2'
}

# Spec "Old volume refused" (design D2): a Postgres 17 cluster at the volume root.
old_volume_refused() {
  infra reset
  docker volume create --label com.docker.compose.project=erp-lab-test --label com.docker.compose.volume=pgdata \
    erp-lab-test_pgdata >/dev/null || fail "cannot create volume erp-lab-test_pgdata"
  docker run -d --name "$PG17" --network none -e POSTGRES_PASSWORD=x -v erp-lab-test_pgdata:/var/lib/postgresql/data \
    postgres:17 >/dev/null || fail "cannot start the postgres:17 initialiser"
  local i out
  for i in $(seq 60); do
    out="$(docker logs "$PG17" 2>&1)"
    grep -q 'init process complete' <<<"$out" && docker exec "$PG17" pg_isready -U postgres >/dev/null 2>&1 && break
    [[ $i != 60 ]] || fail "postgres:17 did not finish initialising"
    sleep 1
  done
  docker stop "$PG17" >/dev/null && docker rm "$PG17" >/dev/null || fail "cannot stop the postgres:17 initialiser"
  local before after rc=0 pgid code out
  before="$(volume_listing)"; [[ -n $before ]] || fail "the 17 volume is empty"
  bash "$INFRA" up >/dev/null 2>&1 || rc=$?
  [[ $rc != 0 ]] || fail "infra.sh up exited 0 on a Postgres 17 volume"
  pgid="$(dc ps -aq postgres)"; [[ -n $pgid ]] || fail "no postgres container after the refused up"
  code="$(docker inspect -f '{{.State.ExitCode}}' "$pgid")"
  [[ $code =~ ^[0-9]+$ && $code != 0 ]] || fail "postgres container exit code is '$code', expected non-zero"
  out="$(dc logs --no-color postgres 2>&1)"
  grep -q 'in 18+' <<<"$out" || fail "postgres log has no 'in 18+' message"
  after="$(volume_listing)"
  [[ "$before" == "$after" ]] || fail "volume content changed: $(diff <(echo "$before") <(echo "$after") | head -5)"
  [[ "$(docker run --rm --network none --entrypoint cat -v erp-lab-test_pgdata:/v:ro postgres:17 /v/PG_VERSION)" == 17 ]] \
    || fail "PG_VERSION is not 17"
}

# Spec "Reset, then start on 19": follows old_volume_refused.
reset_then_start_on_19() {
  infra reset; infra up; load_env
  local v db n
  v="$(psql_su 'show server_version_num')"
  [[ $v == 19???? ]] || fail "server_version_num is '$v', expected 19xxxx"
  for db in fleet customer contract billing; do
    [[ "$(psql_su "select count(*) from pg_database where datname='$db'")" == 1 ]] || fail "database $db missing after reset+up"
    n="$(psql_su "select count(*) from pg_tables where schemaname='public'" "$db")"
    [[ $n == 0 ]] || fail "database $db has $n tables after reset"
  done
}


# ---- demo data (spec: upgrade-postgres-19 local-environment "Demo data on request") ---------------------------------
# Demo rows are found by marker only (VIN starting SEED, email ending @seed.example.com), never by totals or ids.
SEED_VEHICLES='SEED0000000000001|Volkswagen|Golf|IN_STOCK
SEED0000000000002|Skoda|Octavia|IN_STOCK
SEED0000000000003|BMW|320d|IN_STOCK
SEED0000000000004|Audi|A4|IN_STOCK
SEED0000000000005|Toyota|Corolla|IN_STOCK
SEED0000000000006|Renault|Clio|IN_STOCK
SEED0000000000007|Tesla|Model 3|IN_STOCK
SEED0000000000008|Ford|Focus|IN_SERVICE
SEED0000000000009|Opel|Astra|IN_SERVICE
SEED0000000000010|Mercedes-Benz|C 200|SOLD'
SEED_CUSTOMERS='Anna Becker|PERSON|anna.becker@seed.example.com|
Jonas Weber|PERSON|jonas.weber@seed.example.com|
Maria Schmidt|PERSON|maria.schmidt@seed.example.com|
Lukas Fischer|PERSON|lukas.fischer@seed.example.com|
Nordlicht Logistik GmbH|COMPANY|nordlicht@seed.example.com|HRB 10101
Rheinblick Bau AG|COMPANY|rheinblick@seed.example.com|HRB 20202'
# Run `infra.sh seed`; the combined output goes to $SEEDDIR/<name>.out, the exit status is echoed.
seed_run() { local rc=0; bash "$INFRA" seed > "$SEEDDIR/$1.out" 2>&1 || rc=$?; echo "$rc"; }
# Demo vehicles as "vin|make|model|status" and demo customers as "name|kind|email|registration", sorted, read through the shell.
seed_vehicles_as() { # jar
  curl -fsS -b "$1" "http://localhost:$SH_PORT/api/fleet/vehicles?size=100" \
    | jq -r '.items[] | select(.vin|startswith("SEED")) | "\(.vin)|\(.make)|\(.model)|\(.status)"' | sort
}
seed_customers_as() { # jar
  curl -fsS -b "$1" "http://localhost:$SH_PORT/api/customers?size=100&q=%40seed.example.com" \
    | jq -r '.items[] | select(.email|endswith("@seed.example.com"))
        | "\(if .kind=="PERSON" then .firstName+" "+.lastName else .companyName end)|\(.kind)|\(.email)|\(.registrationNumber // "")"' | sort
}
# Counts of rows that are not demo rows (vehicles by marker in SQL, customers through the API total minus the marker hits).
seed_other_counts() { # sales-jar -> "<vehicles> <customers>"
  local v c d
  v="$(psql_su "select count(*) from vehicle where vin not like 'SEED%'" fleet)"
  c="$(curl -fsS -b "$1" "http://localhost:$SH_PORT/api/customers?size=1" | jq -er .total)"
  d="$(curl -fsS -b "$1" "http://localhost:$SH_PORT/api/customers?size=1&q=%40seed.example.com" | jq -er .total)"
  echo "$v $((c - d))"
}
demo_vehicle_rows() { psql_su "select count(*) from vehicle where vin like 'SEED%'" fleet; }

# Spec "Seed with the stack stopped".
seed_with_the_stack_stopped() {
  infra up; infra stop
  local rc; rc="$(seed_run stopped)"
  [[ $rc != 0 ]] || fail "seed exited 0 with the stack stopped"
  grep -qi 'start the stack' "$SEEDDIR/stopped.out" || fail "no 'start the stack' message: $(head -3 "$SEEDDIR/stopped.out")"
}

# Spec "Seed before the services ran".
seed_before_the_services_ran() {
  infra reset; infra up; load_env
  local rc; rc="$(seed_run early)"
  [[ $rc != 0 ]] || fail "seed exited 0 before the services ran"
  grep -qi 'start the services' "$SEEDDIR/early.out" || fail "output does not name starting the services: $(head -3 "$SEEDDIR/early.out")"
  [[ "$(psql_su "select to_regclass('public.vehicle') is null" fleet)" == t ]] || fail "public.vehicle exists in fleet"
  [[ "$(psql_su "select to_regclass('public.customer') is null" customer)" == t ]] || fail "public.customer exists in customer"
}

# ---- demo data, --app group, last: the stack is up with the services started on empty databases ----
# Spec "No seed without the command"; then one vehicle and one customer are created through the shell origin.
no_seed_without_the_command() {
  infra up --app; load_env
  [[ "$(demo_vehicle_rows)" == 0 ]] || fail "SEED vehicles exist without the seed command"
  local jar vid cid; jar="$SEEDDIR/jar"
  signin sales "$jar"
  [[ "$(curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/customers?size=1&q=%40seed.example.com" | jq -er .total)" == 0 ]] \
    || fail "@seed.example.com customers exist without the seed command"
  cid="$(curl -fsS -b "$jar" -X POST -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $(xsrf "$jar")" \
    "http://localhost:$SH_PORT/api/customers" -d "$(person_json "Keep$$")" | jq -er .id)" || fail "POST customer failed"
  curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/customers/$cid" > "$SEEDDIR/customer.json"
  signin fleet "$jar"
  vid="$(create_vehicle "$jar")"
  vehicle_json "$jar" "$vid" > "$SEEDDIR/vehicle.json"
  signin sales "$jar"; seed_other_counts "$jar" > "$SEEDDIR/before.counts"
  echo "$cid" > "$SEEDDIR/cid"; echo "$vid" > "$SEEDDIR/vid"
  rm -f "$jar"
}

# Spec "Seed a fresh stack".
seed_a_fresh_stack() {
  load_env
  local rc jar; rc="$(seed_run fresh)"; jar="$SEEDDIR/jar"
  [[ $rc == 0 ]] || fail "seed exited $rc: $(head -5 "$SEEDDIR/fresh.out")"
  signin fleet "$jar"
  [[ "$(seed_vehicles_as "$jar")" == "$(sort <<<"$SEED_VEHICLES")" ]] \
    || fail "demo vehicles differ: $(diff <(seed_vehicles_as "$jar") <(sort <<<"$SEED_VEHICLES") | head -6)"
  signin sales "$jar"
  [[ "$(seed_customers_as "$jar")" == "$(sort <<<"$SEED_CUSTOMERS")" ]] \
    || fail "demo customers differ: $(diff <(seed_customers_as "$jar") <(sort <<<"$SEED_CUSTOMERS") | head -6)"
  rm -f "$jar"
}

# Spec "Seed keeps other data".
seed_keeps_other_data() {
  load_env
  local jar; jar="$SEEDDIR/jar"
  signin sales "$jar"
  [[ "$(seed_other_counts "$jar")" == "$(cat "$SEEDDIR/before.counts")" ]] \
    || fail "non-demo counts changed: before '$(cat "$SEEDDIR/before.counts")', after '$(seed_other_counts "$jar")'"
  [[ "$(curl -fsS -b "$jar" "http://localhost:$SH_PORT/api/customers/$(cat "$SEEDDIR/cid")")" == "$(cat "$SEEDDIR/customer.json")" ]] \
    || fail "the created customer changed"
  signin fleet "$jar"
  [[ "$(vehicle_json "$jar" "$(cat "$SEEDDIR/vid")")" == "$(cat "$SEEDDIR/vehicle.json")" ]] || fail "the created vehicle changed"
  rm -f "$jar"
}

# Spec "Seed twice".
seed_twice() {
  load_env
  local rc jar vin n; rc="$(seed_run twice)"; jar="$SEEDDIR/jar"
  [[ $rc == 0 ]] || fail "second seed exited $rc: $(head -5 "$SEEDDIR/twice.out")"
  while IFS='|' read -r vin _; do
    n="$(psql_su "select count(*) from vehicle where vin='$vin'" fleet)"
    [[ $n == 1 ]] || fail "vehicle $vin exists $n times"
  done <<<"$SEED_VEHICLES"
  [[ "$(demo_vehicle_rows)" == 10 ]] || fail "expected 10 demo vehicles, found $(demo_vehicle_rows)"
  signin sales "$jar"
  [[ "$(seed_customers_as "$jar" | wc -l | tr -d ' ')" == 6 ]] || fail "expected 6 demo customers"
  [[ "$(seed_customers_as "$jar")" == "$(sort <<<"$SEED_CUSTOMERS")" ]] || fail "demo customers differ after the second seed"
  rm -f "$jar"
}

# Spec "Demo rows are valid through the app": reads as fleet and sales, then one in-stock demo vehicle to in service and back.
demo_rows_are_valid_through_the_app() {
  load_env
  local jar id ver base="http://localhost:$SH_PORT/api"; jar="$SEEDDIR/jar"
  signin sales "$jar"
  for id in $(curl -fsS -b "$jar" "$base/customers?size=100&q=%40seed.example.com" | jq -r '.items[].id'); do
    curl -fsS -b "$jar" "$base/customers/$id" >/dev/null || fail "demo customer $id does not read back"
  done
  signin fleet "$jar"
  id="$(curl -fsS -b "$jar" "$base/fleet/vehicles?size=100" | jq -er '.items[] | select(.vin=="SEED0000000000001") | .id')" \
    || fail "SEED0000000000001 not listed"
  for i in $(curl -fsS -b "$jar" "$base/fleet/vehicles?size=100" | jq -r '.items[] | select(.vin|startswith("SEED")) | .id'); do
    vehicle_json "$jar" "$i" >/dev/null || fail "demo vehicle $i does not read back"
  done
  ver="$(vehicle_json "$jar" "$id" | jq -er .version)"
  [[ "$(call "$jar" "fleet/vehicles/$id/status" "{\"status\":\"IN_SERVICE\",\"version\":$ver}")" == 200 ]] \
    || fail "in stock -> in service refused: $(cat "$BODY")"
  [[ "$(jq -er .status "$BODY")" == IN_SERVICE && "$(jq -er .version "$BODY")" == $((ver + 1)) ]] || fail "unexpected body: $(cat "$BODY")"
  [[ "$(call "$jar" "fleet/vehicles/$id/status" "{\"status\":\"IN_STOCK\",\"version\":$((ver + 1))}")" == 200 ]] \
    || fail "in service -> in stock refused: $(cat "$BODY")"
  [[ "$(jq -er .status "$BODY")" == IN_STOCK ]] || fail "vehicle did not return to in stock: $(cat "$BODY")"
  rm -f "$jar"
}

# Spec "No secret in the seed output": every *_PASSWORD / *_SECRET value of .env against the outputs of the success and both refusals.
no_secret_in_the_seed_output() {
  load_env
  local f val n=0 line
  for f in stopped early fresh twice; do [[ -s $SEEDDIR/$f.out ]] || fail "no captured output for the $f run"; done
  while IFS= read -r line; do
    val="${line#*=}"; val="${val%\"}"; val="${val#\"}"; val="${val%\'}"; val="${val#\'}"
    (( ${#val} >= 8 )) || continue   # shorter values would match by accident
    n=$((n + 1))
    grep -qF -- "$val" "$SEEDDIR"/*.out && fail "a value of ${line%%=*} appears in the seed output"
  done < <(grep -E '^[A-Za-z0-9_]*(_PASSWORD|_SECRET)=' .env)
  (( n > 0 )) || fail "no *_PASSWORD or *_SECRET value found in .env"
  return 0
}

rc=0
run() { cur=$1; if ( "$1" ); then echo "PASS $1"; else rc=1; fi; }

STATIC=(default_ports every_host_port_on_loopback services_publish_nothing_and_listen_on_network
  spring_default_listen_address compose_passes_rate_limit_variables billing_port_overrides billing_secret_missing
  kafka_password_missing compose_billing_reaches_fleet
  observability_only_under_its_profile observability_loopback_only observability_port_overrides
  app_services_log_json_and_export_off usage_rejects_app_with_observability tests_use_the_stacks_image)
if [[ $WITH_OBS == 1 ]]; then
  for t in "${STATIC[@]}"; do run "$t"; done
  run observability_started
  run prometheus_targets_up
  run outbox_gauge_per_service
  run grafana_dashboard_provisioned
  run grafana_data_sources_provisioned
  run trace_of_a_request_through_the_shell
  run no_metrics_through_the_shell
  run observability_stop_removes_everything   # last: removes the stack
  exit $rc
fi

run clean_start
run start_when_already_running
run service_databases_exist_on_first_start
run cross_database_access_is_denied
run stop_leaves_no_containers_behind
run restart_keeps_data
run reset_wipes_data
run fresh_start_on_19
run old_volume_refused
run reset_then_start_on_19
run infrastructure_only
for t in "${STATIC[@]:0:8}"; do run "$t"; done
run realm_after_reset
run keycloak_on_loopback_only
run billing_service_account
run compose_billing_reaches_fleet
for t in "${STATIC[@]:9}"; do run "$t"; done
run anonymous_client_on_the_internal_listener
run anonymous_client_on_the_host_listener
run wrong_password
run controller_listener_not_open
run a_principal_cannot_forge_another_services_event
run billing_cannot_forge_a_vehicle_return_or_a_command
run contract_cannot_forge_a_final_invoice
run a_principal_cannot_read_a_topic_it_does_not_consume
run a_principal_cannot_join_another_services_group
run billing_reads_its_own_topic
run healthy_only_with_acls
run acls_after_a_restart
run seed_with_the_stack_stopped
run seed_before_the_services_ran
if [[ $WITH_APP == 1 ]]; then
  run full_stack
  run running_stack_binds_loopback_only
  run service_ports_closed_on_the_host
  run app_stack_does_not_export
  run shell_allowlist_rows
  run no_server_version
  run shell_security_headers
  run remote_security_headers
  run login_page_headers
  run nginx_strips_app_cookies
  run nginx_overwrites_x_forwarded_for
  run remote_manifest_replaced_in_the_running_container
  run policy_follows_remotes_json
  run fleet_through_the_shell
  run customers_through_the_shell
  run contracts_through_the_shell
  run billing_through_the_shell
  run services_reach_kafka_in_the_compose_network
  run billing_invoices_follow_the_contract
  run vehicle_return_through_the_shell
  run every_topic_flows_with_its_own_principal
  run vehicle_return_before_start_through_the_shell
  run vehicle_return_roles_through_the_shell
  run vehicle_swap_through_the_shell
  run vehicle_buyout_through_the_shell
  run remote_assets_load_cross_origin
  run stack_browser_flows
  run gateway_two_instances
  run tenant_added_by_script
  run fleet_data_survives_a_restart
  run customer_data_survives_a_restart
  run contract_data_survives_a_restart
  run billing_data_survives_a_restart
  run gateway_down   # leaves the gateway stopped; the seed scenarios start it again with up --app
  run no_seed_without_the_command   # seed scenarios last: they put demo rows into the databases
  run seed_a_fresh_stack
  run seed_keeps_other_data
  run seed_twice
  run demo_rows_are_valid_through_the_app
  run no_secret_in_the_seed_output
fi
exit $rc
