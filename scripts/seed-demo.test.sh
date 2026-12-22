#!/usr/bin/env bash
# Self-check for seed-demo.sh without a stack: it parses its arguments and fails when nothing answers.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
printf 'SHELL_PORT=1\nERP_DEV_PASSWORD=x\n' >"$tmp/.env"

ERP_ROOT="$tmp" SHELL_PORT=1 ERP_DEV_PASSWORD=x scripts/seed-demo.sh --help >/dev/null || { echo "FAIL: --help" >&2; exit 1; }
if ERP_ROOT="$tmp" SHELL_PORT=1 ERP_DEV_PASSWORD=x scripts/seed-demo.sh --seed x >/dev/null 2>&1; then echo "FAIL: bad --seed accepted" >&2; exit 1; fi
if ERP_ROOT="$tmp" SHELL_PORT=1 ERP_DEV_PASSWORD=x scripts/seed-demo.sh >/dev/null 2>&1; then echo "FAIL: succeeded without a stack" >&2; exit 1; fi
echo "seed-demo: ok"
