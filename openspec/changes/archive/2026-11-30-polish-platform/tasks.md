# Tasks

Each task is one Conventional Commit on branch `polish-platform`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written, except 3.1, which fixes a
flaky test against unchanged app behaviour (design D6). Implementers never edit tester files; a test that looks wrong
goes back to the tester. Every implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use`
and Java 25, never read or print the owner's `.env`, stop every server and container they start, use
`COMPOSE_PROJECT_NAME=erp-lab-test` for experiments, and never run `scripts/infra.sh reset` or
`docker compose down -v` on the dev project. Only one agent at a time uses ports 3000-3004, 8080-8084, 9092 or
Docker; the owner's stack holds port 3000, so any Verify step that needs it waits until the orchestrator frees it. No
README or screenshot tasks (owner decision). Docs that describe behaviour change in the same task. Run
`openspec validate polish-platform --strict` after every edit of this change.

## 1. Generated local secrets

- [x] 1.1 [sonnet][tester] `scripts/init-env.test.sh` in the style of `scripts/test-affected.test.sh`: one function
  per scenario of the `local-environment` delta ("First setup", "Secrets are random letters and digits", "Other keys
  copied", "New values on every run", "Owner-only file" with `umask 000`, "openssl absent" (a `PATH` without
  `openssl`), "No temporary file after a failure", "Refused when .env exists", "Concurrent create does not clobber"
  (a stub `openssl` on `PATH` that creates `.env` before printing, so `.env` appears between the check and the `ln`),
  "Unknown argument", the eight `--missing` scenarios including "Database password appended" and "No warning without a
  database password", "Output of a first setup", "Output of an upgrade", "Up without .env" and "Up with an existing
  .env"). After every scenario, success or failure, it asserts no `.env.*` file other than `.env.example` is left in
  the directory. Each runs in a throwaway directory (`mktemp -d`, removed by `trap`) holding copies of
  `scripts/init-env.sh`, `scripts/infra.sh` and the real `.env.example`, with a stub `docker` on `PATH` that logs its
  arguments and exits 0; the up scenarios also check that `.env` existed before the first `docker` call. Mode checks
  work on macOS and Linux (`stat -f %Lp` or `stat -c %a`). The test never touches the repo's `.env`. Also in
  `scripts/infra.test.sh` (tester-owned): the `kafka_pw` hint "add the four Kafka passwords from .env.example" becomes
  "run scripts/init-env.sh --missing" (message only). Verify: red
  (`scripts/init-env.sh` does not exist; the infra scenarios fail on the copied throwaway values)
- [x] 1.2 [sonnet] Design D1 to D4: `scripts/init-env.sh` (generation, atomic no-clobber create, `--missing`, mode
  600, names-only output, usage, `openssl` check, generation as `v=$(openssl rand -base64 48 | tr -dc A-Za-z0-9 ||
  true); v=${v:0:32}` with a length-32 check, temp-file `trap` on `EXIT INT TERM`, the Postgres warning of
  `--missing`), `scripts/infra.sh` calls it instead of `cp`, `.env.example` header comments, `.gitignore` adds
  `.env.*` and `!.env.example` (so a leftover temp file cannot be committed).
  Docs: `docs/development.md` (".env" setup under Local infrastructure, the generate-by-hand commands, the `--missing`
  upgrade path replacing the "add these keys to an older .env" blocks in the Kafka, Billing and Sign in locally
  sections, the `pgdata` warning and the `--missing` database-password warning, "Start" wording, and in "Full-stack
  browser test" one line that running `test:stack` by hand needs the `.env` values exported first because the
  `erp-dev-local` and `admin-local` fallbacks no longer match) and `docs/security.md` (Dev users paragraph, curl example with
  `"$ERP_DEV_PASSWORD"`, the `billing-secret-local` Known limit). Verify: `scripts/init-env.test.sh` green,
  `bash -n scripts/init-env.sh`, `shellcheck scripts/init-env.sh scripts/infra.sh` if installed, the static part of
  `scripts/infra.test.sh` still green (when Docker is free), each new docs command run as written in a scratch
  directory (never against the owner's `.env`)

## 2. Shared TableRegion and Facts

- [x] 2.1 [sonnet][tester] `frontend/packages/ui/test/table-region.test.tsx` and `facts.test.tsx` against the design
  D5 contract, imported from `../src/index.ts`, queried by role and name. `TableRegion`: the table is named by its
  caption, the caption is visually hidden, `aria-busy` follows `busy`; while the wrapper overflows (stub
  `scrollWidth`/`clientWidth` and `ResizeObserver` like the `useOverflow` test) it is a region named by the caption
  with `tabIndex` 0, and when it fits it has no role, name or tab stop; wrapper and table carry
  `<prefix>-table-wrap` and `<prefix>-table`. `Facts`: a `dl` with class `<prefix>-facts`, one `dt`/`dd` pair per
  item in order, a `ReactNode` value rendered as given. Scenarios covered: `accessibility` "Tables" (Captions and
  headers, Overflowing table). Verify: red under `pnpm -C frontend --filter @erp/ui test`
- [x] 2.2 [haiku] Add `packages/ui/src/TableRegion.tsx` and `packages/ui/src/Facts.tsx` (the billing copies with the
  class prefix as the required `prefix` prop, design D5) and export both from `src/index.ts`
  (`export { TableRegion } from './TableRegion.tsx';`, `export { Facts } from './Facts.tsx';`). In
  `TableRegion.tsx` the hook import is exactly `import { useOverflow } from './useOverflow.ts';`, not `'@erp/ui'`. Verify:
  `pnpm -C frontend --filter @erp/ui test` green, `pnpm -C frontend typecheck`
- [x] 2.3 [sonnet] Switch every user to `@erp/ui` and delete the local copies (design D5 list): billing, contracts
  and customers `TableRegion.tsx`, billing and contracts `Facts.tsx`, the local `Facts` in customers
  `ApplicationDetail.tsx`, the inline `dl` in customers `Detail.tsx`, fleet `Detail.tsx` and `ReturnPanel.tsx`, and
  fleet `List.tsx` `Table` wrapper. Inline rows passed to `Facts` (fleet `Detail`, fleet `ReturnPanel`, customers
  `Detail`) are typed `[string, ReactNode][]` by annotation or a typed `const`. Fleet's damages table stays as it is. Rendered DOM must stay identical. Docs:
  the table lines of `docs/modules/{fleet,customers,contracts}.md` say "`TableRegion` from `@erp/ui`" instead of
  "(`useOverflow`)", and `docs/modules/billing.md` gets the same sentence for its two tables. Verify:
  `git grep -n "function TableRegion\|function Facts\|-facts\"" frontend/remotes` finds no definition or inline `dl`
  left, `scripts/test-affected.sh` (four remotes and `@erp/ui` green, no test file edited), `pnpm -C frontend lint`,
  `pnpm -C frontend typecheck`, and with port 3000 free `pnpm -C frontend test:e2e` (every `audit.spec.ts` and
  `shell/e2e/backdrop.spec.ts` green)

## 3. Shell sign-in e2e

- [x] 3.1 [sonnet][tester] Design D6 in `frontend/shell/e2e/shell.spec.ts`: `stubSignedOut` fulfils the login URL
  with a `200 text/html` stub login page instead of `302 /`; "Abandoned login" walks the `frontend-shell` scenario
  (login page, Back, login page, Back): after `goto` and after each `page.goBack()`,
  `await expect.poll(logins).toBe(n)` with n = 1, 2, 3 and `await expect(page).toHaveURL(loginUrl)`, never an
  immediate read of the counter, plus the "Sign-in failed" heading has count 0 on the current page; "Failed sign-in reported"
  and "Sign-in does not loop" keep their assertions on the new stub. No change under `frontend/shell/src`. Verify:
  with port 3000 free, `pnpm -C frontend --filter shell exec playwright test e2e/shell.spec.ts -g "Abandoned login|Failed sign-in|Sign-in does not loop" --repeat-each=30`
  green every time; the full shell e2e green once

## 4. Checks

- [x] 4.1 [sonnet] Security review of the whole branch diff against `main` (the `security-review` skill or a
  `code-reviewer` run with a security brief): randomness source and length, character set against every consumer
  (JAAS, `.properties`, Compose, URL-encoded form, realm substitution), `.env` mode 600 on create and on `--missing`
  whatever the umask, no window where `.env` or the temp file is readable by others, no clobber of an existing
  `.env`, temp file removed on every exit path, no secret value on stdout or stderr in any path (including `set -x`
  free code and error messages), no secret in the docs beyond the throwaway values of `.env.example`, the realm still
  reading every secret from env. Fix findings in their group's files, or record them in `docs/security.md` Known
  limits with the owner's agreement. Verify: review notes go into the PR description, any fix commit passes its
  group's Verify line
- [ ] 4.2 [orchestrator] Final checks: `scripts/test-affected.sh --full`,
  `scripts/init-env.test.sh`, `scripts/infra.test.sh --app` (on a checkout without `.env` it now creates one with
  generated secrets and must still pass), `pnpm -C frontend lint`, `pnpm -C frontend typecheck`,
  `pnpm -C frontend test:e2e`, `openspec validate polish-platform --strict`. By hand, in a scratch clone with no
  `.env` and `COMPOSE_PROJECT_NAME=erp-lab-test`: `scripts/infra.sh up --app`, sign in as `fleet` with the generated
  `ERP_DEV_PASSWORD` (the manual half of "Up without .env"), open Billing as `accountant` (proves the generated `ERP_BILLING_CLIENT_SECRET` matches on both
  sides), then `scripts/infra.sh reset` in that project. Verify: all green, results noted under this task
  Results 2026-11-30: `test-affected.sh --full` green, `init-env.test.sh` 22/22, `infra.test.sh --app` 67 PASS on a
  checkout without `.env` (generated secrets), lint and typecheck green, `test:e2e` 504 + 387 + 143 passed, validate
  strict green. Manual sign-in in a scratch clone not run by the agent (reading the generated password was refused);
  left to the owner, see the PR.

## Workflow follow-up

- PR notes: "Nothing to do for an existing `.env`. To pick up keys added later, run `scripts/init-env.sh --missing`."
- README: replace "default `erp-dev-local`" with where to read the generated value (owner's README change).
- Push `polish-platform` and open a PR into `main`. The owner merges.
- Archive the change after merge.
