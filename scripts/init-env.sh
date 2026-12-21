#!/usr/bin/env bash
# Create .env from .env.example with random _PASSWORD and _SECRET values: scripts/init-env.sh [--missing]
# --missing appends the keys an older .env lacks. Prints key names and counts, never values.
set -euo pipefail
set +x # never trace generated values
USAGE="usage: scripts/init-env.sh [--missing]"
cd "$(dirname "${BASH_SOURCE[0]}")/.."

MISSING=false
case "${1:-}" in
  "") ;;
  --missing) [[ -z "${2:-}" ]] || { echo "$USAGE" >&2; exit 1; }; MISSING=true ;;
  *) echo "$USAGE" >&2; exit 1 ;;
esac

if $MISSING; then
  [[ -f .env ]] || { echo "init-env: no .env to upgrade; run scripts/init-env.sh without --missing" >&2; exit 1; }
else
  [[ ! -e .env ]] || { echo "init-env: .env exists and was left as it is; run scripts/init-env.sh --missing to add new keys" >&2; exit 1; }
fi
command -v openssl >/dev/null || { echo "init-env: openssl is required" >&2; exit 1; }

umask 077
TMP=$(mktemp .env.XXXXXX)
trap 'rm -f "$TMP"' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

gen() {
  local v; v=$(openssl rand -base64 48 | tr -dc A-Za-z0-9 || true); v=${v:0:32}
  [[ ${#v} -eq 32 ]] || { echo "init-env: could not generate a secret" >&2; exit 1; }
  printf '%s' "$v"
}

# line -> stdout: the line as it goes into .env
emit() {
  local v
  if [[ $1 =~ ^([A-Za-z_][A-Za-z0-9_]*_(PASSWORD|SECRET))= ]]; then v=$(gen) || exit 1; printf '%s=%s\n' "${BASH_REMATCH[1]}" "$v"
  else printf '%s\n' "$1"; fi
}

if ! $MISSING; then
  while IFS= read -r line || [[ -n $line ]]; do emit "$line"; done <.env.example >"$TMP"
  chmod 600 "$TMP"
  ln "$TMP" .env 2>/dev/null || {
    if [[ -e .env ]]; then echo "init-env: .env appeared meanwhile and was left as it is" >&2
    else echo "init-env: could not link .env" >&2; fi
    exit 1
  }
  echo "created .env with $(grep -cE '^[A-Za-z_][A-Za-z0-9_]*_(PASSWORD|SECRET)=' .env) generated secrets"
  exit 0
fi

chmod 600 .env # before any new secret lands in it
added=()
while IFS= read -r line || [[ -n $line ]]; do
  [[ $line =~ ^([A-Za-z_][A-Za-z0-9_]*)= ]] || continue
  key=${BASH_REMATCH[1]}
  grep -qE "^ *(export +)?$key=" .env || { emit "$line" >>"$TMP"; added+=("$key"); }
done <.env.example
if ((${#added[@]})); then
  [[ -z $(tail -c1 .env) ]] || printf '\n' >>.env
  { echo "# added by scripts/init-env.sh --missing"; cat "$TMP"; } >>.env
  printf '%s\n' "${added[@]}"
  db=()
  for k in "${added[@]}"; do [[ $k == POSTGRES_PASSWORD || $k == *_DB_PASSWORD ]] && db+=("$k"); done
  if ((${#db[@]})); then
    echo "init-env: added ${db[*]}; an existing Postgres volume keeps its old passwords until scripts/infra.sh reset (deletes data) or an ALTER ROLE" >&2
  fi
fi
chmod 600 .env
