#!/usr/bin/env bash
# Seed freshly generated demo data for both demo tenants through the gateway API: scripts/seed-demo.sh [--seed N]
# Needs curl, jq, the stack up (scripts/infra.sh up --app) and tenants with no customers yet. Everything is created by
# the real API and sagas. The API refuses past start dates, so for history the script then moves the dates of some
# signed contracts back with SQL, and restarts billing-service so that its job marks overdue invoices and writes late
# fees. --seed repeats the same random choices. ERP_ROOT points at another checkout that holds the running stack's .env.
set -euo pipefail
set +x # never trace the password
USAGE="usage: scripts/seed-demo.sh [--seed N]"
cd "${ERP_ROOT:-$(dirname "${BASH_SOURCE[0]}")/..}"

case "${1:-}" in
  --help) echo "$USAGE"; exit 0 ;;
  "") SEED=$(((RANDOM * 32768 + RANDOM) % 1000000)) ;;
  --seed) [[ ${2:-} =~ ^[0-9]+$ && -z ${3:-} ]] || { echo "$USAGE" >&2; exit 1; }; SEED=$2 ;;
  *) echo "$USAGE" >&2; exit 1 ;;
esac
for tool in curl jq; do command -v "$tool" >/dev/null || { echo "seed-demo: $tool is required" >&2; exit 1; }; done

die() { echo "seed-demo: $*" >&2; exit 1; }

# as in compose, the environment wins over .env
setting() {
  local v=${!1:-}
  [[ -n $v ]] || v=$(sed -n "s/^$1=//p" .env | tail -1)
  printf '%s' "$v"
}
port=$(setting SHELL_PORT)
BASE="http://localhost:${port:-3000}"
PASSWORD=$(setting ERP_DEV_PASSWORD)
[[ -n $PASSWORD ]] || die "ERP_DEV_PASSWORD is not set in .env"
TODAY=$(date +%F)
TENANTS=(acme beta)

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

# ---- API -------------------------------------------------------------------------------------------------------------

# login <tenant> <role>: a signed-in browser session (BFF cookies) in its own cookie jar
login() {
  local user=$2 jar="$TMP/$1.$2" page action url
  [[ $1 == acme ]] || user="$1-$2"
  page=$(curl -sS -L -c "$jar" -b "$jar" "$BASE/oauth2/authorization/keycloak") || die "no answer from $BASE"
  action=$(grep -oE '(action="|"loginAction": *")[^"]+' <<<"$page" | head -1 | sed -e 's/^.*"//' -e 's/&amp;/\&/g' -e 's#\\/#/#g')
  [[ -n $action ]] || die "no sign-in form in the Keycloak page"
  # the password goes through stdin, never onto a command line
  url=$(printf '%s' "$PASSWORD" | curl -sS -L -c "$jar" -b "$jar" -o /dev/null -w '%{url_effective}' \
    --data-urlencode "username=$user" --data-urlencode password@- "$action")
  [[ $url == *login=ok* ]] || die "sign-in failed for $user"
}

# call <tenant> <role> <method> <path> [json]: prints the response body, waits out the per-user write limit
call() {
  local jar="$TMP/$1.$2" method=$3 path=$4 body=${5:-} xsrf status retry attempt
  local out="$TMP/body" head="$TMP/head"
  for attempt in 1 2 3 4 5 6 7 8; do
    xsrf=$(awk -F'\t' '$6 == "XSRF-TOKEN" { v = $7 } END { print v }' "$jar")
    status=$(curl -sS --max-time 60 -c "$jar" -b "$jar" -D "$head" -o "$out" -w '%{http_code}' -X "$method" \
      -H 'Content-Type: application/json' -H 'Accept: application/json' -H "X-XSRF-TOKEN: $xsrf" \
      ${body:+--data-binary "$body"} "$BASE$path") || die "$method $path: no answer"
    case $status in
      2??) cat "$out"; return 0 ;;
      429) retry=$(sed -n 's/^[Rr]etry-[Aa]fter: *\([0-9]*\).*/\1/p' "$head")
           sleep $((${retry:-2} + 1)) ;;
      *) die "$method $path: $status $(head -c 400 "$out")" ;;
    esac
  done
  die "$method $path: still rate limited"
}

# wait_for <what> <command...>: until the command succeeds, at most two minutes
wait_for() {
  local what=$1 end=$((SECONDS + 120))
  shift
  while ((SECONDS < end)); do
    if ("$@") 2>/dev/null; then return 0; fi
    sleep 1
  done
  die "timed out waiting for $what"
}

sql() { # sql <database> <statements>
  printf 'begin;\n%s\ncommit;\n' "$2" |
    docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -q -U postgres -d "$1" >/dev/null
}

# ---- random data ------------------------------------------------------------------------------------------------------
# These set R instead of printing: RANDOM inside $(...) would not advance the seeded sequence.

rand() { R=$(($1 + (RANDOM * 32768 + RANDOM) % ($2 - $1 + 1))); }
pick() { rand 1 $#; R=${!R}; }
money() { printf -v R '%d.%02d' $(($1 / 100)) $(($1 % 100)); } # from cents

FIRST=(Anna Jonas Maria Lukas Sofia Felix Lea Paul Mila Noah Emilia Ben Clara David Hanna Julian Laura Moritz Nina
  Oskar Elif Marek Ines Tariq)
LAST=(Becker Weber Schmidt Fischer Wagner Hoffmann Koch Richter Klein Wolf Neumann Schwarz Zimmermann Braun Krause
  Hartmann Lange Werner Yilmaz Novak)
FIRMS=(Nordlicht Rheinblick Alpenhof Hafenkante Sonnenfeld Brückner Elbwerk Tannenberg Kupferhaus Seewind Morgenrot
  Steinbach)
TRADES=("Logistik GmbH" "Bau AG" "Pflegedienst GmbH" "Elektro KG" "Catering GmbH" "IT Services GmbH")
MODELS=("Volkswagen:Golf:32990" "Volkswagen:Passat:41500" "Skoda:Octavia:29900" "BMW:320d:48500" "Audi:A4:44900"
  "Toyota:Corolla:27500" "Renault:Clio:18500" "Tesla:Model 3:42990" "Ford:Transit:39800" "Opel:Astra:24500"
  "Mercedes-Benz:C 200:52900" "Hyundai:Kona:28900" "Kia:Ceed:23900" "Volvo:XC40:45900" "Peugeot:3008:36400"
  "Cupra:Born:38900")
DAMAGES=("Scratch on rear bumper" "Cracked windscreen" "Dented passenger door" "Torn driver seat" "Kerbed alloy wheel")
VIN_CHARS=ABCDEFGHJKLMNPRSTUVWXYZ0123456789

# months the contract started in the past : term : payment behaviour : what happens afterwards
PLAN=(8:36:good:- 6:24:good:mileage 5:48:late:- 4:36:late:waive 3:24:partial:- 10:36:good:credit 11:12:good:buyout
  7:24:good:return 9:36:good:return-damaged 2:60:late:- 1:36:good:- 0:24:none:-)

# ---- one tenant -------------------------------------------------------------------------------------------------------

CUSTOMERS=() # "id:kind"
STOCK=()     # "id:listPrice", taken from the end

register_vehicles() { # <tenant>
  local n i make model price vin year mileage body res pct
  rand 30 34; n=$R
  STOCK=()
  for ((i = 0; i < n; i++)); do
    pick "${MODELS[@]}"; IFS=: read -r make model price <<<"$R"
    vin=""
    while ((${#vin} < 17)); do rand 0 $((${#VIN_CHARS} - 1)); vin+=${VIN_CHARS:R:1}; done
    rand $((${TODAY%%-*} - 3)) "${TODAY%%-*}"; year=$R
    rand 90 112; pct=$R
    price=$(((price * pct + 500) / 1000 * 10))
    rand 0 2
    case $R in 0) mileage=0 ;; 1) rand 10 200; mileage=$R ;; *) rand 2000 60000; mileage=$R ;; esac
    body=$(jq -nc --arg vin "$vin" --arg make "$make" --arg model "$model" --argjson year "$year" \
      --argjson price "$price" --argjson km "$mileage" \
      '{vin: $vin, make: $make, model: $model, year: $year, listPrice: $price, mileageKm: $km}')
    res=$(call "$1" fleet POST /api/fleet/vehicles "$body")
    STOCK+=("$(jq -r .id <<<"$res"):$price")
  done
}

register_customer() { # <tenant> <kind> <json>
  local res
  res=$(call "$1" sales POST /api/customers "$3")
  CUSTOMERS+=("$(jq -r .id <<<"$res"):$2")
}

register_customers() { # <tenant>
  local n i first last dob firm used=" " y m
  CUSTOMERS=()
  rand 16 20; n=$R
  for ((i = 0; i < n; i++)); do
    while :; do
      pick "${FIRST[@]}"; first=$R
      pick "${LAST[@]}"; last=$R
      [[ $used == *" $first.$last "* ]] || break
    done
    used+="$first.$last "
    rand 1960 2002; y=$R; rand 1 12; m=$R; rand 1 28
    printf -v dob '%d-%02d-%02d' "$y" "$m" "$R"
    register_customer "$1" PERSON "$(jq -nc --arg f "$first" --arg l "$last" --arg d "$dob" --arg t "$1" \
      '{kind: "PERSON", firstName: $f, lastName: $l, dateOfBirth: $d, email: ("\($f).\($l)@\($t).example.com" | ascii_downcase)}')"
  done
  used=" "
  rand 5 7; n=$R
  for ((i = 0; i < n; i++)); do
    while :; do
      pick "${FIRMS[@]}"; firm=$R
      [[ $used == *" $firm "* ]] || break
    done
    used+="$firm "
    pick "${TRADES[@]}"; firm+=" $R"
    rand 10000 99999
    register_customer "$1" COMPANY "$(jq -nc --arg n "$firm" --arg r "HRB $R$i" --arg e "office$i@$1-firms.example.com" \
      '{kind: "COMPANY", companyName: $n, registrationNumber: $r, email: $e}')"
  done
}

APP="" # the last application (json)
VEHICLE=""

apply() { # <tenant> <monthly burden in per mille> <term>
  local burden=$2 term=$3 customer kind price down obligations body
  pick "${CUSTOMERS[@]}"; IFS=: read -r customer kind <<<"$R"
  IFS=: read -r VEHICLE price <<<"${STOCK[${#STOCK[@]} - 1]}"
  unset "STOCK[${#STOCK[@]}-1]"
  rand 12 25
  down=$(((price * R + 5000) / 10000 * 100))
  rand 2 17; obligations=$((R * 50))
  if [[ $kind == COMPANY ]]; then burden=$((burden / 4)); obligations=$((obligations * 4)); fi
  money $(((obligations * term + price - down) * 100000 / (term * burden))) # income for that burden
  body=$(jq -nc --arg c "$customer" --arg v "$VEHICLE" --argjson t "$term" --argjson d "$down" --argjson i "$R" \
    --argjson o "$obligations" \
    '{customerId: $c, vehicleId: $v, termMonths: $t, downPayment: $d, monthlyIncome: $i, monthlyObligations: $o}')
  APP=$(call "$1" sales POST /api/applications "$body")
}

CONTRACT="" # the last contract (json)

new_contract() { # <tenant> <term>
  local residual km body
  rand 200 300
  apply "$1" "$R" "$2"
  [[ $(jq -r .status <<<"$APP") == APPROVED ]] || die "expected an approved application"
  pick 20 25 30; residual=$R
  pick 10000 15000 20000 30000; km=$R
  body=$(jq -c --argjson r "$residual" --argjson k "$km" --arg s "$TODAY" \
    '{applicationId: .id, residualPercent: $r, kmPerYear: $k, startDate: $s}' <<<"$APP")
  CONTRACT=$(call "$1" sales POST /api/contracts "$body")
}

is_signed() { [[ $(call "$1" sales GET "/api/contracts/$2" | jq -r .status) == SIGNED ]]; }
has_invoices() { (($(call "$1" accountant GET "/api/billing/invoices?contractId=$2&size=1" | jq .total) > 0)); }

sign() { # <tenant>
  local id
  id=$(jq -r .id <<<"$CONTRACT")
  call "$1" sales POST "/api/contracts/$id/sign" "$(jq -c '{version}' <<<"$CONTRACT")" >/dev/null
  wait_for signing is_signed "$1" "$id"
  wait_for invoices has_invoices "$1" "$id"
}

# one payment per past invoice; "late" leaves the last one or two unpaid, "partial" halves the last one
pay() { # <tenant> <contract id> <behaviour>
  local past count unpaid=0 n=0 id amount issue due version role paid_on body
  past=$(call "$1" accountant GET "/api/billing/invoices?contractId=$2&size=100" | jq -r --arg today "$TODAY" \
    '.items[] | select(.status == "ISSUED" and .dueDate < $today)
     | "\(.id) \(.outstanding) \(.issueDate) \(.dueDate) \(.version)"')
  [[ -n $past ]] || return 0
  count=$(wc -l <<<"$past")
  if [[ $3 == late ]]; then rand 1 2; unpaid=$R; fi
  while read -r id amount issue due version; do
    ((n < count - unpaid)) || break
    if [[ $3 == partial ]] && ((n == count - 1)); then amount=$(jq -n "($amount / 2 * 100 | round) / 100"); fi
    rand 0 6
    paid_on=$(jq -rn --arg i "$issue" --arg d "$due" --argjson k "$R" \
      '[$i, (($d + "T00:00:00Z" | fromdate) - $k * 86400 | strftime("%Y-%m-%d"))] | max')
    role=admin
    ((n % 2 == 0)) || role=accountant
    body=$(jq -nc --argjson a "$amount" --arg p "$paid_on" --argjson v "$version" '{amount: $a, paidOn: $p, version: $v}')
    call "$1" "$role" POST "/api/billing/invoices/$id/payments" "$body" >/dev/null
    n=$((n + 1))
  done <<<"$past"
}

seed_tenant() { # <tenant>
  local t=$1 burden entry months term pays then id back due active=()
  local contract_sql="" billing_sql="" fleet_sql=""
  register_vehicles "$t"
  register_customers "$t"

  # applications that stay without a contract: open reviews, rejections, one approved and waiting
  for burden in 420 450 470; do apply "$t" "$burden" 36; done
  apply "$t" 900 24
  apply "$t" 440 48
  call "$t" credit POST "/api/applications/$(jq -r .id <<<"$APP")/decision" \
    "$(jq -c '{decision: "REJECTED", reason: "Income proof does not support the instalment", version}' <<<"$APP")" >/dev/null
  apply "$t" 250 36

  new_contract "$t" 36 # stays DRAFT
  new_contract "$t" 24
  call "$t" sales POST "/api/contracts/$(jq -r .id <<<"$CONTRACT")/cancel" \
    "$(jq -c '{version, reason: "Customer withdrew"}' <<<"$CONTRACT")" >/dev/null

  for entry in "${PLAN[@]}"; do
    IFS=: read -r months term pays then <<<"$entry"
    new_contract "$t" "$term"
    sign "$t"
    active+=("$(jq -r .id <<<"$CONTRACT"):$VEHICLE:$months:$pays:$then")
  done

  # history: move the dates of the older contracts back
  for entry in "${active[@]}"; do
    IFS=: read -r id _ months _ _ <<<"$entry"
    ((months > 0)) || continue
    rand 2 20
    back="interval '$months months $R days'"
    contract_sql+="update contract set start_date = start_date - $back, created_at = created_at - $back, signed_at = signed_at - $back where id = '$id';
update contract_schedule_row set due_date = due_date - $back where contract_id = '$id';
"
    due="(due_date - $back)::date"
    billing_sql+="update invoice set due_date = $due, issue_date = $due - 14, status = case when $due - 14 <= current_date then 'ISSUED' else status end, issued_on = case when $due - 14 <= current_date then $due - 14 end, version = version + 1 where contract_id = '$id';
"
    fleet_sql+="update vehicle set lease_start_date = lease_start_date - $back where contract_id = '$id';
"
  done
  sql contract "$contract_sql"
  sql billing "$billing_sql"
  sql fleet "$fleet_sql"

  for entry in "${active[@]}"; do
    IFS=: read -r id _ _ pays _ <<<"$entry"
    [[ $pays == none ]] || pay "$t" "$id" "$pays"
  done
  printf '%s\n' "${active[@]}" >"$TMP/$t.active"
  printf '%s\n' "${STOCK[@]}" >"$TMP/$t.stock"
}

has_overdue() { (($(call "$1" accountant GET "/api/billing/invoices?status=OVERDUE&size=1" | jq .total) > 0)); }

# after the billing job: fee waiver, credit note, mileage, returns, buyout, workshop and sale
finish_tenant() { # <tenant>
  local t=$1 id vid months then inv vehicle km damages first second n=0 status
  while IFS=: read -r id vid months _ then <&3; do
    case $then in
      -) ;;
      waive | credit)
        status=PAID
        [[ $then == credit ]] || status=OVERDUE
        inv=$(call "$t" accountant GET "/api/billing/invoices?contractId=$id&size=100" |
          jq -ce --arg s "$status" 'first(.items[] | select(.status == $s))') || die "no $status invoice to $then"
        if [[ $then == waive ]]; then
          call "$t" accountant POST "/api/billing/invoices/$(jq -r .id <<<"$inv")/fee-waiver" \
            "$(jq -c '{reason: "Bank delay confirmed by the customer", version}' <<<"$inv")" >/dev/null
        else
          call "$t" accountant POST "/api/billing/invoices/$(jq -r .id <<<"$inv")/credit-notes" \
            "$(jq -c '{amount: 45.00, reason: "Goodwill for a workshop delay", version}' <<<"$inv")" >/dev/null
        fi ;;
      buyout)
        call "$t" sales POST "/api/contracts/$id/buyout" \
          "$(call "$t" sales GET "/api/contracts/$id" | jq -c '{version}')" >/dev/null ;;
      *)
        vehicle=$(call "$t" fleet GET "/api/fleet/vehicles/$vid")
        rand 800 1900
        km=$(($(jq .mileageKm <<<"$vehicle") + months * R))
        if [[ $then == mileage ]]; then
          call "$t" fleet POST "/api/fleet/vehicles/$vid/mileage" \
            "$(jq -c --argjson km "$km" '{mileageKm: $km, version}' <<<"$vehicle")" >/dev/null
        else
          damages='[]'
          if [[ $then == return-damaged ]]; then
            pick "${DAMAGES[@]}"; first=$R
            second=$first
            while [[ $second == "$first" ]]; do pick "${DAMAGES[@]}"; second=$R; done
            rand 120 900; n=$R; rand 120 900
            damages=$(jq -nc --arg a "$first" --arg x "$n.00" --arg b "$second" --arg y "$R.00" \
              '[{description: $a, amount: $x}, {description: $b, amount: $y}]')
          fi
          call "$t" fleet POST "/api/fleet/vehicles/$vid/return" \
            "$(jq -c --argjson km "$km" --argjson d "$damages" '{version, odometerKm: $km, damages: $d}' <<<"$vehicle")" >/dev/null
        fi ;;
    esac
  done 3<"$TMP/$t.active"

  n=0
  for status in IN_SERVICE IN_SERVICE SOLD; do
    n=$((n + 1))
    vid=$(tail -n "$n" "$TMP/$t.stock" | head -1 | cut -d: -f1)
    vehicle=$(call "$t" fleet GET "/api/fleet/vehicles/$vid")
    call "$t" fleet POST "/api/fleet/vehicles/$vid/status" \
      "$(jq -c --arg s "$status" '{status: $s, version}' <<<"$vehicle")" >/dev/null
  done
}

# ---- run --------------------------------------------------------------------------------------------------------------

# check every tenant before writing to any
for t in "${TENANTS[@]}"; do
  for role in fleet sales credit accountant admin; do login "$t" "$role"; done
  total=$(call "$t" sales GET "/api/customers?size=1" | jq .total)
  ((total == 0)) || die "tenant $t already has customers; run scripts/infra.sh reset first"
done

echo "seed $SEED"
RANDOM=$SEED
for t in "${TENANTS[@]}"; do seed_tenant "$t"; done

docker compose restart billing-service # the job runs at start-up: overdue and late fees
docker compose up -d --wait --no-deps billing-service
for t in "${TENANTS[@]}"; do
  wait_for "the billing job" has_overdue "$t"
  finish_tenant "$t"
  echo "$t: done"
done
