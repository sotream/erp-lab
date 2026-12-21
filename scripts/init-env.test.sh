#!/usr/bin/env bash
# Self-check for scripts/init-env.sh and the .env step of scripts/infra.sh: one function per scenario of
# openspec/changes/polish-platform/specs/local-environment/spec.md, run in throwaway dirs with a stub docker.
# Never touches the repo's .env: every scenario works on copies in a mktemp dir.
set -euo pipefail

REAL="$(cd "$(dirname "$0")/.." && pwd)"
ROOT="$(mktemp -d)"
trap 'rm -rf "$ROOT"' EXIT
REAL_OPENSSL="$(command -v openssl || true)"

SECRET_RE='_(PASSWORD|SECRET)$'
# new_dir: fresh repo-root copy with scripts and the real .env.example; sets T, BIN
new_dir() {
  T="$(mktemp -d "$ROOT/XXXXXX")"; BIN="$T/bin"; mkdir -p "$T/scripts" "$BIN"
  cp "$REAL/.env.example" "$T/.env.example"
  local f; for f in init-env.sh infra.sh; do
    if [ -f "$REAL/scripts/$f" ]; then cp -p "$REAL/scripts/$f" "$T/scripts/"; fi
  done
  printf '#!/usr/bin/env bash\necho "env=$([ -f .env ] && echo yes || echo no) docker $*" >>"$DOCKER_LOG"\n' >"$BIN/docker"
  chmod +x "$BIN/docker"; DOCKER_LOG="$T/docker.log"; : >"$DOCKER_LOG"; export DOCKER_LOG
}
# run_init [umask] [args]: sets OUT (stdout), ERR (stderr), RC; PATH_EXTRA is put before PATH
run_init() {
  RC=0; local um=$1; shift
  ( umask "$um"; cd "$T" && PATH="${PATH_OVERRIDE:-$BIN:$PATH}" scripts/init-env.sh "$@" ) >"$T/out" 2>"$T/err" || RC=$?
  OUT="$(cat "$T/out")"; ERR="$(cat "$T/err")"
}
fail() { echo "  $*"; exit 1; }
rc_is() { [ "$RC" = "$1" ] || fail "exit $RC, expected $1; stdout: $OUT; stderr: $ERR"; }
rc_nonzero() { [ "$RC" != 0 ] || fail "exit 0, expected non-zero; stdout: $OUT"; }
no_temp() { # no .env.* other than .env.example in the dir; also asserted after every scenario
  local x; x="$(cd "$T" && ls -A | grep '^\.env\.' | grep -vxF '.env.example' || true)"
  [ -z "$x" ] || fail "temporary file left: $x"
}
keys_of() { sed -n 's/^\(export \)\{0,1\}\([A-Za-z_][A-Za-z0-9_]*\)=.*/\2/p' "$1"; }
val() { grep -m1 "^$2=" "$1" | cut -d= -f2-; } # file key -> value
mode_of() { stat -f %Lp "$1" 2>/dev/null || stat -c %a "$1"; }
secret_keys() { keys_of "$1" | grep -E "$SECRET_RE" || true; }
is_secret_value() { [[ ${#1} -eq 32 && $1 =~ ^[A-Za-z0-9]+$ ]]; }
# old_env KEY...: .env = .env.example without those keys, secrets replaced by unique "existing-<key>" tokens
old_env() {
  local re; re="^($(IFS='|'; echo "$*"))="
  if [ $# -eq 0 ]; then re='^$NOPE'; fi
  grep -vE "$re" "$T/.env.example" | sed -E 's/^([A-Za-z_]*(_PASSWORD|_SECRET))=.*/\1=existing-\1/' >"$T/.env"
}
no_value_in_output() { # file with values (KEY=VALUE lines, secrets only) -> none in OUT/ERR
  local k v; for k in $(secret_keys "$1"); do v="$(val "$1" "$k")"
    [[ -n $v ]] || continue
    [[ $OUT$ERR != *"$v"* ]] || fail "value of $k appears in the output"; done
}

# ---- creation
first_setup() {
  new_dir; run_init 022
  rc_is 0
  [ -f "$T/.env" ] || fail ".env not created"
  [ "$(keys_of "$T/.env")" = "$(keys_of "$T/.env.example")" ] || fail "keys differ from .env.example (set or order)"
  no_temp
}
secrets_are_random_letters_and_digits() {
  new_dir; run_init 022; rc_is 0
  local k seen="" v
  for k in $(secret_keys "$T/.env.example"); do
    v="$(val "$T/.env" "$k")"
    is_secret_value "$v" || fail "$k is not 32 letters/digits: [$v]"
    [ "$v" != "$(val "$T/.env.example" "$k")" ] || fail "$k equals its .env.example value"
    [[ " $seen " != *" $v "* ]] || fail "$k repeats another value"
    seen="$seen $v"
  done
  [ -n "$seen" ] || fail "no secret keys found in .env.example"
  no_temp
}
other_keys_copied() {
  new_dir; run_init 022; rc_is 0
  local k; for k in $(keys_of "$T/.env.example" | grep -vE "$SECRET_RE"); do
    [ "$(val "$T/.env" "$k")" = "$(val "$T/.env.example" "$k")" ] || fail "$k not copied as it is"
  done
  # comments and blank lines too, in order
  diff <(grep -vE "^[A-Za-z_]*($SECRET_RE|_PASSWORD=|_SECRET=)" "$T/.env.example" | grep -vE '^[A-Za-z_]+(_PASSWORD|_SECRET)=') \
       <(grep -vE '^[A-Za-z_]+(_PASSWORD|_SECRET)=' "$T/.env") >/dev/null || fail "comments, blank lines or plain keys differ"
  no_temp
}
new_values_on_every_run() {
  new_dir; run_init 022; rc_is 0; cp "$T/.env" "$T/first"
  rm "$T/.env"; run_init 022; rc_is 0
  local k; for k in $(secret_keys "$T/.env.example"); do
    [ "$(val "$T/.env" "$k")" != "$(val "$T/first" "$k")" ] || fail "$k has the same value on the second run"
  done
  no_temp
}
owner_only_file() {
  new_dir; run_init 000; rc_is 0
  [ "$(mode_of "$T/.env")" = 600 ] || fail "mode is $(mode_of "$T/.env"), expected 600 under umask 000"
  no_temp
}
# a PATH with the usual tools but no openssl
path_without_openssl() {
  mkdir -p "$T/nossl"; local t p
  for t in bash env tr mktemp chmod ln rm cat grep sed awk dirname basename stat head tail cut mkdir cp mv touch wc sort date id readlink printf uname ls; do
    p="$(command -v "$t" 2>/dev/null || true)"; [[ $p == /* ]] && ln -sf "$p" "$T/nossl/$t"
  done
  echo "$T/nossl"
}
openssl_absent() {
  new_dir; PATH_OVERRIDE="$(path_without_openssl)" run_init 022
  rc_nonzero
  [[ $ERR$OUT == *openssl* ]] || fail "message does not name openssl: $ERR$OUT"
  [ ! -e "$T/.env" ] || fail ".env was created"
  ! grep -qE '[A-Za-z0-9]{32}' <<<"$OUT$ERR" || fail "output looks like it carries a generated value"
  no_temp
}
no_temporary_file_after_a_failure() {
  new_dir
  # openssl creates .env first, then fails: the script fails after it started writing
  printf '#!/usr/bin/env bash\n[ -e "%s/.env" ] || echo other >"%s/.env"\nexit 1\n' "$T" "$T" >"$BIN/openssl"; chmod +x "$BIN/openssl"
  run_init 022
  rc_nonzero
  no_temp
  # and a plain failing openssl, with no .env at all
  rm -f "$T/.env"; printf '#!/usr/bin/env bash\nexit 1\n' >"$BIN/openssl"
  run_init 022
  rc_nonzero
  [ ! -e "$T/.env" ] || fail ".env created although openssl failed"
  no_temp
}

# ---- never overwritten
refused_when_env_exists() {
  new_dir; printf 'POSTGRES_PASSWORD=mine\nX=1\n' >"$T/.env"; cp "$T/.env" "$T/before"
  run_init 022
  rc_nonzero
  [[ $ERR == *.env* && $ERR == *--missing* ]] || fail "stderr does not say .env exists and name --missing: $ERR"
  cmp -s "$T/.env" "$T/before" || fail ".env changed"
  no_temp
}
concurrent_create_does_not_clobber() {
  new_dir
  # stub openssl: another process creates .env while the script generates, then real openssl answers
  printf '#!/usr/bin/env bash\n[ -e "%s/.env" ] || printf "OTHER=1\\n" >"%s/.env"\nexec "%s" "$@"\n' "$T" "$T" "$REAL_OPENSSL" >"$BIN/openssl"
  chmod +x "$BIN/openssl"
  run_init 022
  rc_nonzero
  [ "$(cat "$T/.env")" = "OTHER=1" ] || fail "the other process's .env was changed: $(cat "$T/.env")"
  no_temp
}
unknown_argument() {
  new_dir; run_init 022 --force
  rc_nonzero
  [[ $ERR == *usage* || $ERR == *Usage* ]] || fail "stderr has no usage: $ERR"
  [ ! -e "$T/.env" ] || fail ".env created"
  no_temp
  printf 'A=1\n' >"$T/.env"; run_init 022 --force
  rc_nonzero
  [ "$(cat "$T/.env")" = "A=1" ] || fail ".env changed by an unknown argument"
  no_temp
}

# ---- --missing
KAFKA4="KAFKA_ADMIN_PASSWORD FLEET_KAFKA_PASSWORD CONTRACT_KAFKA_PASSWORD BILLING_KAFKA_PASSWORD"
older_env_without_the_kafka_keys() {
  new_dir; old_env $KAFKA4; cp "$T/.env" "$T/before"
  run_init 022 --missing
  rc_is 0
  local n; n=$(wc -l <"$T/before")
  cmp -s "$T/before" <(head -n "$n" "$T/.env") || fail "old lines changed at the start of .env"
  local k; for k in $KAFKA4; do
    [ "$(grep -c "^$k=" "$T/.env")" = 1 ] || fail "$k not present exactly once"
    is_secret_value "$(val "$T/.env" "$k")" || fail "$k is not 32 letters/digits"
    [ "$(tail -n +"$((n+1))" "$T/.env" | grep -c "^$k=")" = 1 ] || fail "$k not appended after the old lines"
  done
  [ "$(tail -n +"$((n+1))" "$T/.env" | grep -c '^[A-Za-z_]*=')" = 4 ] || fail "more than the four keys appended"
  no_temp
}
missing_plain_key_copied() {
  new_dir; old_env GRAFANA_PORT GRAFANA_ADMIN_PASSWORD
  run_init 022 --missing; rc_is 0
  [ "$(val "$T/.env" GRAFANA_PORT)" = "$(val "$T/.env.example" GRAFANA_PORT)" ] || fail "GRAFANA_PORT not copied"
  is_secret_value "$(val "$T/.env" GRAFANA_ADMIN_PASSWORD)" || fail "GRAFANA_ADMIN_PASSWORD not generated"
  no_temp
}
values_the_developer_set_are_kept() {
  new_dir; old_env KAFKA_ADMIN_PASSWORD
  sed -i.bak -e 's/^POSTGRES_PASSWORD=.*/POSTGRES_PASSWORD=my-own/' -e 's/^SHELL_PORT=.*/SHELL_PORT=3010/' "$T/.env"; rm "$T/.env.bak"
  run_init 022 --missing; rc_is 0
  [ "$(grep -c '^POSTGRES_PASSWORD=my-own$' "$T/.env")" = 1 ] || fail "POSTGRES_PASSWORD changed or repeated"
  [ "$(grep -c '^SHELL_PORT=3010$' "$T/.env")" = 1 ] || fail "SHELL_PORT changed or repeated"
  [ "$(grep -c '^POSTGRES_PASSWORD=' "$T/.env")" = 1 ] || fail "POSTGRES_PASSWORD appears more than once"
  no_temp
}
nothing_missing() {
  new_dir; old_env; cp "$T/.env" "$T/before"
  run_init 022 --missing; rc_is 0
  cmp -s "$T/.env" "$T/before" || fail ".env changed"
  no_temp
}
no_env_to_upgrade() {
  new_dir; run_init 022 --missing
  rc_nonzero
  [[ $ERR$OUT == *init-env.sh* && $ERR$OUT == *without* ]] || fail "no hint to run without --missing: $ERR$OUT"
  [ ! -e "$T/.env" ] || fail ".env created"
  no_temp
}
upgrade_tightens_the_mode() {
  new_dir; old_env KAFKA_ADMIN_PASSWORD; chmod 644 "$T/.env"
  run_init 022 --missing; rc_is 0
  [ "$(mode_of "$T/.env")" = 600 ] || fail "mode is $(mode_of "$T/.env"), expected 600"
  no_temp
}

# ---- warning
database_password_appended() {
  new_dir; old_env BILLING_DB_PASSWORD
  run_init 022 --missing; rc_is 0
  is_secret_value "$(val "$T/.env" BILLING_DB_PASSWORD)" || fail "BILLING_DB_PASSWORD not generated"
  [[ $ERR == *BILLING_DB_PASSWORD* ]] || fail "stderr does not name BILLING_DB_PASSWORD: $ERR"
  [[ $ERR == *"infra.sh reset"* && $ERR == *"ALTER ROLE"* ]] || fail "stderr lacks the reset / ALTER ROLE advice: $ERR"
  [[ $OUT$ERR != *"$(val "$T/.env" BILLING_DB_PASSWORD)"* ]] || fail "the value is printed"
  no_temp
}
no_warning_without_a_database_password() {
  new_dir; old_env $KAFKA4
  run_init 022 --missing; rc_is 0
  ! grep -qiE 'postgres|ALTER ROLE|pgdata' <<<"$ERR" || fail "unexpected Postgres warning: $ERR"
  no_temp
}

# ---- output
output_of_a_first_setup() {
  new_dir; run_init 022; rc_is 0
  no_value_in_output "$T/.env"
  no_temp
}
output_of_an_upgrade() {
  new_dir; old_env $KAFKA4 POSTGRES_PASSWORD
  run_init 022 --missing; rc_is 0
  local k; for k in $KAFKA4 POSTGRES_PASSWORD; do
    [[ $OUT == *"$k"* ]] || fail "stdout does not name $k: $OUT"
  done
  no_value_in_output "$T/.env"
  [[ $OUT$ERR != *existing-* ]] || fail "a value already in .env appears in the output"
  no_temp
}

# ---- infra.sh
up_without_env() {
  new_dir; RC=0
  ( cd "$T" && PATH="$BIN:$PATH" scripts/infra.sh up ) >"$T/out" 2>"$T/err" || RC=$?
  OUT="$(cat "$T/out")"; ERR="$(cat "$T/err")"
  [ -f "$T/.env" ] || fail ".env not created by infra.sh up (exit $RC; $ERR)"
  [ "$(mode_of "$T/.env")" = 600 ] || fail "mode is $(mode_of "$T/.env"), expected 600"
  local k v; for k in $(secret_keys "$T/.env.example"); do
    v="$(val "$T/.env" "$k")"; is_secret_value "$v" || fail "$k is not generated: [$v]"
    [ "$v" != "$(val "$T/.env.example" "$k")" ] || fail "$k keeps its .env.example value"
  done
  [ -s "$DOCKER_LOG" ] || fail "docker was never called"
  grep -q '^env=no' "$DOCKER_LOG" && fail ".env did not exist before a docker call: $(cat "$DOCKER_LOG")"
  no_temp
}
up_with_an_existing_env() {
  new_dir; printf 'POSTGRES_PASSWORD=mine\nSHELL_PORT=3010\n' >"$T/.env"; cp "$T/.env" "$T/before"
  local c; for c in up stop reset; do
    ( cd "$T" && PATH="$BIN:$PATH" scripts/infra.sh "$c" ) >"$T/out" 2>&1 || true
    cmp -s "$T/.env" "$T/before" || fail ".env changed by infra.sh $c"
  done
  [ -s "$DOCKER_LOG" ] || fail "docker was never called"
  no_temp
}

FAILED=0
for s in first_setup secrets_are_random_letters_and_digits other_keys_copied new_values_on_every_run owner_only_file openssl_absent \
  no_temporary_file_after_a_failure refused_when_env_exists concurrent_create_does_not_clobber unknown_argument \
  older_env_without_the_kafka_keys missing_plain_key_copied values_the_developer_set_are_kept nothing_missing no_env_to_upgrade \
  upgrade_tightens_the_mode database_password_appended no_warning_without_a_database_password \
  output_of_a_first_setup output_of_an_upgrade up_without_env up_with_an_existing_env; do
  if [ ! -x "$REAL/scripts/init-env.sh" ]; then
    echo "FAIL $s: scripts/init-env.sh does not exist"; FAILED=1
  elif ( "$s" ) >"$ROOT/out" 2>&1; then echo "PASS $s"
  else echo "FAIL $s"; cat "$ROOT/out"; FAILED=1; fi
done
exit "$FAILED"
