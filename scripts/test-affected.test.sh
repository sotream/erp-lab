#!/usr/bin/env bash
# Self-check for scripts/test-affected.sh: one function per spec scenario
# (openspec/changes/add-skeleton/specs/affected-tests/spec.md), run in throwaway git repos with stubbed tools.
set -euo pipefail

REAL="$(cd "$(dirname "$0")/.." && pwd)"
ROOT="$(mktemp -d)"
trap 'rm -rf "$ROOT"' EXIT
export GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@t GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@t
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null

# new_repo: fresh repo on main with fake layout and stubs; sets T, R, LOG
new_repo() {
  T="$(mktemp -d "$ROOT/XXXXXX")"; R="$T/repo"; LOG="$T/log"; : >"$LOG"
  mkdir -p "$R" "$T/bin"
  cd "$R"
  git init -q -b main
  mkdir -p services/gateway services/lib frontend/shell frontend/remotes/fleet frontend/packages/tokens gradle docs scripts
  for f in services/gateway/build.gradle.kts services/lib/build.gradle.kts frontend/shell/package.json frontend/remotes/fleet/package.json frontend/packages/tokens/package.json \
    frontend/pnpm-workspace.yaml frontend/package.json frontend/pnpm-lock.yaml gradle/libs.versions.toml \
    settings.gradle.kts docs/x.md docker-compose.yml; do echo "$f" >"$f"; done
  [ -f "$REAL/scripts/test-affected.sh" ] && cp -p "$REAL/scripts/test-affected.sh" scripts/
  printf '#!/usr/bin/env bash\necho selfcheck >>"$LOG"\n' >scripts/test-affected.test.sh
  printf '#!/usr/bin/env bash\necho "gradlew $*" >>"$LOG"\nexit "${GRADLE_RC:-0}"\n' >gradlew
  printf '#!/usr/bin/env bash\necho "pnpm $*" >>"$LOG"\nexit "${PNPM_RC:-0}"\n' >"$T/bin/pnpm"
  printf '#!/usr/bin/env bash\necho "docker $*" >>"$LOG"\n' >"$T/bin/docker"
  chmod +x gradlew scripts/test-affected.test.sh "$T/bin/pnpm" "$T/bin/docker"
  git add -A && git commit -q -m init
}
# run_ta [args]: runs the script in $R; sets OUT, RC
run_ta() {
  RC=0
  OUT="$(cd "$R" && PATH="$T/bin:$PATH" LOG="$LOG" scripts/test-affected.sh "$@" 2>&1)" || RC=$?
}
fail() { echo "  $*"; exit 1; }
log_is() { [ "$(cat "$LOG")" = "$1" ] || fail "log expected [$1] got [$(cat "$LOG")]"; }
log_has() { grep -qxF -- "$1" "$LOG" || fail "log lacks [$1]; got [$(cat "$LOG")]"; }
log_lacks() { ! grep -qF -- "$1" "$LOG" || fail "log has unexpected [$1]; got [$(cat "$LOG")]"; }
rc_is() { [ "$RC" = "$1" ] || fail "exit $RC, expected $1; output: $OUT"; }
rc_nonzero() { [ "$RC" != 0 ] || fail "exit 0, expected non-zero; output: $OUT"; }
sha() { git -C "$R" rev-parse "$1"; }
commit() { git -C "$R" add -A && git -C "$R" commit -q -m "$1"; }

default_base() {
  new_repo
  git init -q --bare "$T/remote.git"
  git remote add origin "$T/remote.git"; git push -q origin main
  C0=$(sha HEAD)
  echo 1 >>services/lib/a.kt; echo 1 >>frontend/shell/a.ts; commit lib   # on local main, not on origin/main
  git checkout -q -b feature
  echo 1 >services/gateway/b.kt; commit gw
  run_ta
  rc_is 0
  log_has "gradlew :services:gateway:buildDependents"
  log_has "gradlew :services:lib:buildDependents"
  log_has "pnpm -C frontend --filter ...{./shell} test"
}
explicit_base() {
  new_repo
  echo 1 >>services/gateway/a.kt; commit gw
  echo 1 >>services/lib/a.kt; commit lib
  run_ta HEAD~1
  rc_is 0
  log_is "gradlew :services:lib:buildDependents"
}
unknown_base() {
  new_repo
  echo 1 >>services/gateway/a.kt
  run_ta no-such-ref
  rc_nonzero
  grep -qF no-such-ref <<<"$OUT" || fail "message does not name the ref: $OUT"
  log_is ""
}
fallback_to_main_without_origin() {
  new_repo
  echo 1 >>services/gateway/a.kt
  run_ta
  rc_is 0
  log_is "gradlew :services:gateway:buildDependents"
}
change_in_one_service() {
  new_repo
  echo 1 >services/gateway/new.kt   # untracked
  run_ta
  rc_is 0
  log_is "gradlew :services:gateway:buildDependents"
}
change_in_a_shared_library() {
  new_repo
  echo 1 >>services/lib/build.gradle.kts
  run_ta
  rc_is 0
  log_is "gradlew :services:lib:buildDependents"   # dependents are walked by Gradle's buildDependents
}
path_under_services_that_is_not_a_project() {
  new_repo
  mkdir services/gone; echo x >services/gone/build.gradle.kts; commit gone
  echo 1 >services/README.md
  git rm -q -r services/gone
  run_ta
  rc_is 0
  log_is ""
}
shared_build_file_changed() {
  new_repo
  echo 1 >>gradle/libs.versions.toml
  run_ta
  rc_is 0
  log_is "gradlew test"
}
change_in_the_shell() {
  new_repo
  echo 1 >>frontend/shell/a.ts
  run_ta
  rc_is 0
  log_is "pnpm -C frontend --filter ...{./shell} test"
}
new_untracked_file_in_a_package() {
  new_repo
  echo 1 >frontend/shell/new.ts   # untracked, nothing committed
  run_ta
  rc_is 0
  log_is "pnpm -C frontend --filter ...{./shell} test"
}
lockfile_changed() {
  new_repo
  echo 1 >>frontend/pnpm-lock.yaml
  run_ta
  rc_is 0
  log_is "pnpm -C frontend -r test"
}
script_changed() {
  new_repo
  echo "# x" >>scripts/test-affected.sh
  run_ta
  log_is "selfcheck"
}
infra_changed() {
  new_repo
  echo 1 >>docker-compose.yml
  run_ta
  rc_is 0
  grep -qF scripts/infra.test.sh <<<"$OUT" || fail "output does not name scripts/infra.test.sh: $OUT"
  log_is ""
}
docs_only_change() {
  new_repo
  echo 1 >>docs/x.md; mkdir openspec; echo 1 >openspec/y.md
  run_ta
  rc_is 0
  grep -qiF "nothing affected" <<<"$OUT" || fail "output lacks 'nothing affected': $OUT"
  log_is ""
}
full_mode() {
  new_repo
  run_ta --full
  rc_is 0
  log_has "gradlew test"
  log_has "pnpm -C frontend -r test"
  log_has "pnpm -C frontend test:e2e"
  log_has "selfcheck"
}
failing_test() {
  new_repo
  echo 1 >>services/gateway/a.kt; echo 1 >>frontend/shell/a.ts
  RC=0; OUT="$(cd "$R" && PATH="$T/bin:$PATH" LOG="$LOG" GRADLE_RC=1 scripts/test-affected.sh 2>&1)" || RC=$?
  rc_nonzero
  log_has "gradlew :services:gateway:buildDependents"
  log_has "pnpm -C frontend --filter ...{./shell} test"
}
no_common_history_with_the_base() {
  new_repo
  git checkout -q --orphan unrelated && git rm -q -rf . && echo 1 >u.txt && commit unrelated
  git checkout -q main && echo 1 >>services/gateway/a.kt
  run_ta unrelated
  rc_nonzero
  grep -qiE "merge base|history" <<<"$OUT" || fail "message does not mention merge base/history: $OUT"
  grep -qi fetch <<<"$OUT" || fail "message does not suggest a full fetch: $OUT"
  log_is ""
}
file_moved_between_services() {
  new_repo
  echo 1 >services/gateway/x.kt; commit x
  git checkout -q -b feature
  git mv services/gateway/x.kt services/lib/x.kt; commit mv
  run_ta
  rc_is 0
  log_has "gradlew :services:gateway:buildDependents"
  log_has "gradlew :services:lib:buildDependents"
}
frontend_test_fails() {
  new_repo
  echo 1 >>frontend/shell/a.ts
  RC=0; OUT="$(cd "$R" && PATH="$T/bin:$PATH" LOG="$LOG" PNPM_RC=1 scripts/test-affected.sh 2>&1)" || RC=$?
  rc_nonzero
  log_has "pnpm -C frontend --filter ...{./shell} test"
}
frontend_package_with_root_file() {
  new_repo
  echo 1 >>frontend/shell/a.ts; echo 1 >>frontend/pnpm-lock.yaml
  run_ta
  rc_is 0
  log_is "pnpm -C frontend -r test"
}
change_in_a_nested_remote() {
  new_repo
  mkdir -p frontend/remotes/fleet/src; echo 1 >frontend/remotes/fleet/src/a.ts
  run_ta
  rc_is 0
  log_is "pnpm -C frontend --filter ...{./remotes/fleet} test"
}
change_in_a_shared_package() {
  new_repo
  echo 1 >>frontend/packages/tokens/a.ts
  run_ta
  rc_is 0
  log_is "pnpm -C frontend --filter ...{./packages/tokens} test"
}
path_under_frontend_in_no_package() {
  new_repo
  echo 1 >frontend/README.md
  run_ta
  rc_is 0
  log_is ""
}

FAILED=0
for s in default_base explicit_base unknown_base no_common_history_with_the_base fallback_to_main_without_origin change_in_one_service \
  change_in_a_shared_library file_moved_between_services path_under_services_that_is_not_a_project shared_build_file_changed \
  change_in_the_shell lockfile_changed script_changed infra_changed docs_only_change full_mode failing_test frontend_test_fails frontend_package_with_root_file new_untracked_file_in_a_package \
  change_in_a_nested_remote change_in_a_shared_package path_under_frontend_in_no_package; do
  if [ ! -x "$REAL/scripts/test-affected.sh" ]; then
    echo "FAIL $s: scripts/test-affected.sh does not exist"; FAILED=1
  elif ( "$s" ) >"$ROOT/out" 2>&1; then echo "PASS $s"
  else echo "FAIL $s"; cat "$ROOT/out"; FAILED=1; fi
done
exit "$FAILED"
