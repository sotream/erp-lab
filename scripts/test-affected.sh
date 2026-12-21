#!/usr/bin/env bash
# Runs only the tests a change can affect. Usage: scripts/test-affected.sh [--full] [base-ref]
set -euo pipefail
cd "$(dirname "$0")/.."

full=0
[ "${1:-}" = "--full" ] && { full=1; shift; }
base="${1:-}"
if [ -z "$base" ]; then
  base=origin/main
  git rev-parse --verify --quiet "$base^{commit}" >/dev/null || base=main
fi
git rev-parse --verify --quiet "$base^{commit}" >/dev/null || { echo "unknown base ref: $base" >&2; exit 2; }
mb=$(git merge-base "$base" HEAD) || {
  echo "no merge base with $base: history is incomplete, fetch full history (git fetch --unshallow, or fetch-depth: 0 in CI)" >&2; exit 2; }
g() { git -c core.quotePath=false "$@"; }

all_backend=$full all_front=$full pkgs=() selfcheck=$full infra=0 services=()
while IFS= read -r f; do
  case "$f" in
    build.gradle.kts|settings.gradle.kts|gradle.properties|gradle/*|build-logic/*|gradlew*) all_backend=1 ;;
    services/*/*) s=${f#services/}; s=${s%%/*}; [ -f "services/$s/build.gradle.kts" ] && services+=("$s") ;;
    frontend/pnpm-workspace.yaml|frontend/package.json|frontend/pnpm-lock.yaml) all_front=1 ;;
    frontend/*/*) d=$(dirname "$f")  # nearest ancestor below frontend/ with a package.json
      while [ "$d" != frontend ]; do [ -f "$d/package.json" ] && { pkgs+=("${d#frontend/}"); break; }; d=$(dirname "$d"); done ;;
    scripts/test-affected*) selfcheck=1 ;;
  esac
  case "$f" in docker-compose.yml|infra/*|scripts/infra*) infra=1 ;; esac
done < <({ g diff --no-renames --name-only "$mb" HEAD; g diff --no-renames --name-only HEAD; g ls-files --others --exclude-standard; } | sort -u)

rc=0 ran=0
run() { ran=1; echo "+ $*"; "$@" || rc=1; }

if [ "$all_backend" = 1 ]; then run ./gradlew test
else for s in $(printf '%s\n' ${services[@]+"${services[@]}"} | sort -u); do run ./gradlew ":services:$s:buildDependents"; done; fi

if [ "$all_front" = 1 ]; then run pnpm -C frontend -r test
else for p in $(printf '%s\n' ${pkgs[@]+"${pkgs[@]}"} | sort -u); do run pnpm -C frontend --filter "...{./$p}" test; done; fi
[ "$full" = 1 ] && run pnpm -C frontend test:e2e
[ "$selfcheck" = 1 ] && run scripts/test-affected.test.sh
[ "$infra" = 1 ] && { echo "infra changed: run scripts/infra.test.sh (not started here)"; ran=1; }

[ "$ran" = 1 ] || echo "nothing affected"
exit "$rc"
