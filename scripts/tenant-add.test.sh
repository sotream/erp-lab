#!/usr/bin/env bash
# Self-check for scripts/tenant-add.sh (spec tenant-settings "Onboarding a tenant"): a stub docker records its
# calls, so nothing real is touched. Run: scripts/tenant-add.test.sh
set -euo pipefail
REAL="$(cd "$(dirname "$0")/.." && pwd)"
ROOT="$(mktemp -d)"; trap 'rm -rf "$ROOT"' EXIT
mkdir -p "$ROOT/scripts" "$ROOT/bin"
cp "$REAL/scripts/tenant-add.sh" "$ROOT/scripts/"
printf '#!/usr/bin/env bash\necho "docker $*" >>"%s/log"\n[[ "$*" == *"ps --status"* ]] && echo abc123 || { [[ -t 0 ]] || cat >/dev/null; }\nexit 0\n' "$ROOT" >"$ROOT/bin/docker"
chmod +x "$ROOT/bin/docker"
run() { : >"$ROOT/log"; RC=0; OUT="$(PATH="$ROOT/bin:$PATH" "$ROOT/scripts/tenant-add.sh" "$@" 2>&1 </dev/null)" || RC=$?; }
fail() { echo "FAIL: $*" >&2; exit 1; }

for args in "" "gamma" "gamma Name" "Gamma Name admin" "g Name admin" "gamma '' admin" "gamma Name Admin" "gamma Name admin toolong"; do
  eval "run $args"
  [[ $RC -ne 0 ]] || fail "'$args' should exit non-zero"
  [[ "$OUT" == *usage:* ]] || fail "'$args' should print usage"
  [[ ! -s "$ROOT/log" ]] || fail "'$args' must not touch docker"
done

run gamma "Gamma Cars" gamma-admin
[[ $RC -eq 0 ]] || fail "valid call failed: $OUT"
grep -q "keycloak" "$ROOT/log" && grep -q "psql" "$ROOT/log" || fail "expected keycloak and psql calls"
[[ "$OUT" == *"password: "* ]] || fail "password not printed"
echo "tenant-add.test.sh: ok"
