## Context

See proposal.md for the why. Current state the decisions build on:

- `scripts/infra.sh` runs `[[ -f .env ]] || cp .env.example .env` before every command. `.env.example` holds
  throwaway values (`postgres-local`, `gateway-secret-local`, `billing-secret-local`, `erp-dev-local`, ...). `.env` is
  git-ignored. The Kafka passwords go into JAAS strings, so they must not contain a quote, `;`, `$`, `#`, a space or a
  backslash.
- Every consumer of a secret reads it from the one `.env`, either through Compose substitution or, for `bootRun`,
  through `spring.config.import: optional:file:../../.env[.properties]` in each of the five `application.yml`.
  The Keycloak realm file has no literal secret: it uses `${ERP_GATEWAY_CLIENT_SECRET}`,
  `${ERP_BILLING_CLIENT_SECRET}` and `${ERP_DEV_PASSWORD}`, which Keycloak substitutes from its container env
  (set from `.env` in `docker-compose.yml`).
- Only Postgres has a data volume (`pgdata`). Keycloak, Kafka and Grafana keep no state, so they take new passwords
  on the next `stop` and `up`.
- `scripts/infra.test.sh` sources `.env` after `up` (`load_env`), exports it to the stack e2e, and renders its
  static Compose checks with `--env-file /dev/null` and `x` values. It never creates `.env` itself and never reads
  `.env.example`.
- `TableRegion` exists three times (`remotes/{billing,contracts,customers}/src/TableRegion.tsx`), identical except
  for the class prefix (`billing-`, `contracts-`, `customers-`). Fleet inlines the same markup in `List.tsx`
  (`Table`). `Facts` exists as a file in billing and contracts and as a local function in customers
  `ApplicationDetail.tsx`; customers `Detail.tsx`, fleet `Detail.tsx` and fleet `ReturnPanel.tsx` inline the same
  `dl`. The shell has neither. CSS stays per remote (`.<prefix>-table-wrap`, `.<prefix>-table`, `.<prefix>-facts`),
  and `shell/e2e/backdrop.spec.ts` locates `.fleet-table-wrap` and `.customers-table-wrap`.
- `@erp/ui` already exports `useOverflow` and `useScreenTitle`, is a dependency of every remote and an MF singleton
  in the shell and all remotes.
- The shell (`App.tsx`, `Layout`) calls `login()` whenever `/api/me` is 401 and the address has no `login` marker,
  and again on `pageshow` with `persisted`. The gateway ends every login round trip on `/?login=ok` or
  `/?login=failed` (`SecurityConfig` success and failure handlers).

## Goals / Non-Goals

**Goals:**

- A fresh checkout never runs on secrets that are in the repo, with no extra step for the developer.
- One upgrade command for an older `.env` instead of copy-paste instructions per change.
- One implementation of the table region and the fact list, with the DOM unchanged.
- A sign-in e2e that models the real gateway and cannot race.

**Non-Goals:**

- Rotating secrets of an existing `.env`, a secret manager, encrypting `.env`.
- Changing Compose, the realm or any `application.yml`.
- Moving the remotes' table or fact CSS into a shared stylesheet.

## Decisions

### D1. `init-env.sh`: line-by-line copy, `openssl rand`, atomic write

One bash script, `set -euo pipefail`, `cd` to the repo root like `infra.sh`. It reads `.env.example` line by line:
comments and blank lines are copied; a `KEY=VALUE` line is copied as it is unless `KEY` matches `_(PASSWORD|SECRET)$`,
then it becomes `KEY=<generated>`.

Generation in the script (no `head` in the pipe, so `pipefail` cannot trip on a SIGPIPE):

```bash
v=$(openssl rand -base64 48 | tr -dc A-Za-z0-9 || true); v=${v:0:32}
[[ ${#v} -eq 32 ]] || { echo "init-env: could not generate a secret" >&2; exit 1; }
```

The `|| true` keeps a failing pipe from ending the script before the length check, which is the single failure
test: an absent or failing `openssl` gives an empty or short value and the script exits with a message, never
printing the value. Before any work it also checks `command -v openssl` and names `openssl` in the error.
48 random bytes give 64 base64 characters, of which about 62 are letters or digits, so 32 are always there in
practice. 32 characters of
62 symbols are about 190 bits. Letters and digits only, so the value is safe in a JAAS string, a `.properties` file,
a Compose `.env`, a URL-encoded form and a Keycloak realm substitution. `openssl` is on macOS and in every Linux
image the project uses; the script fails with a clear message if it is missing.

Writing: `umask 077`, write to a temp file in the repo root (`mktemp .env.XXXXXX`), `chmod 600`, then hard-link it
to `.env` with `ln` and remove the temp file. A crash leaves no half-written `.env`, and the file is never readable
by others, not even for a moment. `ln` fails if `.env` appeared in the meantime, so a second concurrent run cannot
clobber the first (`mv -n` reports success on some platforms when it skips). The temp file is removed by a `trap`
on exit (`EXIT`, plus `INT` and `TERM`), so no temp file holding secrets is left after success or failure. As a second
guard, `.gitignore` gets `.env.*` and `!.env.example`, so a temp file left by a `kill -9` cannot be committed.

`--missing`: a key counts as present when `.env` has a line `KEY=` (leading spaces and `export ` allowed). Missing
keys are collected in `.env.example` order, generated or copied as above, and appended in one write after a newline
if `.env` does not end with one, preceded by a comment `# added by scripts/init-env.sh --missing`. Then `chmod 600`.
Appending in place (not temp plus rename) keeps the inode, so an editor or a running `docker compose` that holds the
file sees no swap; the appended block is one `printf` to the open file.
The appended key names go to stdout, one per line. Comments of `.env.example` are not appended. If an appended key is
`POSTGRES_PASSWORD` or ends in `_DB_PASSWORD`, a warning on stderr names those keys (never values) and says that an
existing `pgdata` volume keeps the old passwords until `scripts/infra.sh reset` (deletes data) or an `ALTER ROLE`.

Output: key names and counts only, never values. Errors go to stderr. Usage:
`scripts/init-env.sh [--missing]`.

Alternatives: `/dev/urandom` with `tr` (equivalent, but the owner asked for `openssl rand`, and the docs show the same
command); `openssl rand -hex 16` (only 16 symbols, needs 32 characters for 128 bits, same length); a Python or Node
helper (another runtime for a bash setup script).

### D2. Secrets that must match: all read one key, so none is excluded

Every pair below reads the same `.env` key on both sides, so a random value matches by construction. No key is
excluded from generation, and the realm import needs no change.

| Key | Side A | Side B |
|---|---|---|
| `ERP_GATEWAY_CLIENT_SECRET` | realm import `${ERP_GATEWAY_CLIENT_SECRET}` (Keycloak env from compose) | gateway `client-secret` (compose env, or `.env` in `bootRun`) |
| `ERP_BILLING_CLIENT_SECRET` | realm import `${ERP_BILLING_CLIENT_SECRET}` | billing-service `client-secret` (compose env, or `.env` in `bootRun`) |
| `ERP_DEV_PASSWORD` | realm import, the five dev users | the person signing in; `frontend/stack-e2e` (env exported by `infra.test.sh` from `.env`) |
| `*_DB_PASSWORD` (4) | Postgres init script, run once on an empty volume | each service's datasource |
| `POSTGRES_PASSWORD` | Postgres superuser, set once on an empty volume | `infra.test.sh` and manual `psql` |
| `*_KAFKA_PASSWORD` (4) | broker JAAS and `infra/kafka/start.sh` | each service's SASL client |
| `KEYCLOAK_ADMIN_PASSWORD` | Keycloak bootstrap admin | `infra.sh` `kcadm.sh` login, stack e2e |
| `GRAFANA_ADMIN_PASSWORD` | Grafana admin | the person signing in, `infra.test.sh` |

The Compose fallbacks (`${ERP_GATEWAY_CLIENT_SECRET:-gateway-secret-local}`, `${ERP_DEV_PASSWORD:-erp-dev-local}`)
and the gateway's `application.yml` default stay. They apply only when the key is absent, and then both sides fall
back to the same value. Removing them is out of scope and would break `infra.test.sh`'s static renders.

The only state bound to a value is `pgdata`: the Postgres logins keep the passwords of the `.env` that existed when
the volume was first initialised. `init-env.sh` never overwrites `.env`, so this only bites a developer who deletes
`.env` while the volume exists. The docs say so and give both ways out (restore the old values, or `reset`, which
deletes the data).

Alternatives: exclude the three realm keys from generation (keeps the known `billing-secret-local`, the Known limit
this change wants to close, for no gain since the realm already reads env); bake the secrets into the realm file at
setup time (a generated file to keep in sync, and the realm file is committed).

### D3. `infra.sh` calls `init-env.sh`

`[[ -f .env ]] || cp .env.example .env` becomes `[[ -f .env ]] || scripts/init-env.sh`. Same trigger, same place
(before the argument check, so `stop` and `reset` without `.env` behave as today apart from the values). Its output
line ("created .env with N generated secrets") is the only new output of `infra.sh`.

`infra.test.sh` keeps working unchanged: it reads every value from `.env` after `up`, and its static checks do not
use `.env`. On a machine without `.env`, its first `up` now creates one with random values instead of throwaway ones;
the dev stack and the test stack use the same `.env` anyway. The fallbacks `${ERP_DEV_PASSWORD:-erp-dev-local}` in the
test and the stack e2e apply only when the variable is unset and need no change.

Testing `infra.sh` without Docker: `init-env.test.sh` copies `infra.sh` and `init-env.sh` into a throwaway directory
with a stub `docker` on `PATH` (the `test-affected.test.sh` pattern), runs `scripts/infra.sh up`, and checks `.env`.

### D4. Docs

- `docs/development.md`, "Local infrastructure": `.env` setup (`scripts/init-env.sh`, or the first `infra.sh up`),
  where to read a generated value (`grep '^ERP_DEV_PASSWORD=' .env`, run by the developer, never by the script),
  the upgrade path for an older `.env` (`scripts/init-env.sh --missing`, then `stop` and `up`), the `pgdata` warning,
  including the stderr warning `--missing` prints when it adds a database password, and the one-line command to
  generate a password by hand: `openssl rand -base64 48 | tr -dc A-Za-z0-9 | head -c 32` (run in an interactive
  shell; `head` closing the pipe early is harmless there, unlike in a script with `pipefail`). No `/dev/urandom`
  variant: `tr` reading an endless stream gets SIGPIPE and fails under `pipefail`.
- `docs/development.md`, "Full-stack browser test": one line that running `test:stack` by hand needs the `.env`
  values exported first (`set -a; . ./.env; set +a`), because the spec fallbacks `erp-dev-local` and `admin-local`
  no longer match a generated `.env`.
  The per-change "add these keys to an older `.env`" blocks (Kafka, Billing, Sign in locally) point to `--missing`
  instead of listing throwaway values. "Start" no longer says the script copies `.env.example`.
- `docs/security.md`: "Dev users" says the password is generated into `.env`; the curl example reads
  `"$ERP_DEV_PASSWORD"` instead of `erp-dev-local`; the Known limit about `billing-secret-local` says a generated
  `.env` has a random secret and only an `.env` copied by hand from `.env.example` keeps the known one.
- `scripts/infra.test.sh` (tester-owned, so changed in tester task 1.1): the hint "add the four Kafka passwords from
  .env.example" becomes "run scripts/init-env.sh --missing". No behaviour change.
- `.env.example` comments: the header says `scripts/init-env.sh` creates `.env` from this file with generated secrets
  and `--missing` adds new keys; the "copy any that are missing" line goes.
- README stays as it is (owner: later change). It still says "default `erp-dev-local`"; listed as a follow-up.

### D5. `TableRegion` and `Facts` in `@erp/ui` with a class prefix

```ts
TableRegion(props: { prefix: string; caption: string; busy?: boolean; children: ReactNode })
// <div class="{prefix}-table-wrap" [role=region aria-labelledby tabIndex=0 while overflowing]>
//   <table class="{prefix}-table" aria-busy={busy}><caption id class="visually-hidden">{caption}</caption>{children}</table>
Facts(props: { prefix: string; items: [string, ReactNode][] })
// <dl class="{prefix}-facts"><div key={label}><dt>{label}</dt><dd>{value}</dd></div>...</dl>
```

The canonical body is the existing billing copy with the prefix as a prop. Inside the package it imports the hook
relatively, `import { useOverflow } from './useOverflow.ts';`, never from `'@erp/ui'` (a package importing its own
name would resolve through the workspace and can cycle through `index.ts`). Files `packages/ui/src/TableRegion.tsx`
and `packages/ui/src/Facts.tsx`, named exports from `src/index.ts`. A required `prefix` keeps every class name, so
the per-remote CSS, the backdrop e2e locators and the screenshots stay as they are.

Users switched: billing (`Detail`, `List`), contracts (`List`, `Schedule`, `Calculator`, `Detail`, `Prepare`),
customers (`Applications`, `Detail` table and its inline `dl`, `List`, `ApplicationDetail`), fleet (`List` `Table`
body, `Detail` facts, `ReturnPanel` facts). Inline rows that become `Facts` items (fleet `Detail`, fleet `ReturnPanel`, customers `Detail`) are typed
`[string, ReactNode][]`, by annotation or a typed `const`, since an untyped array literal infers `(string | ...)[][]`
and does not fit `items`. Fleet's `ReturnPanel` damages table has no scroll wrapper today and stays
a plain table (wrapping it would change its DOM). The five local copies are deleted.

No new shared dependency: `@erp/ui` is already an MF singleton everywhere (frontend rule). It gains a `.tsx` source,
which its tsconfig (`jsx: react-jsx` from the base) and Vitest setup already handle.

Alternatives: shared class names plus a shared stylesheet in `@erp/ui` (moves CSS, changes selectors, the backdrop
e2e and the screenshots: not a pure move); a `className` prop per element (more call-site noise for the same result).

### D6. "Abandoned login": fix the stub, not the shell

Cause. `stubSignedOut` answers `/oauth2/authorization/keycloak` with `302 Location: /`. The shell loads `/` with
`/api/me` 401 and no `login` marker, so by spec ("Without a marker it always sends the browser to login") it calls
`login()` again, which hits the stub again: an endless redirect loop made by the stub. `expect.poll(logins).toBe(1)`
passes only if its first non-zero sample lands while the count is still 1; when the dev server is fast, the count is
already 2 or more by the next sample and keeps climbing (18 in the failed run) until the 5 s timeout. "Failed sign-in
reported" uses the same helper after Retry and has the same race.

The real gateway never redirects back to the shell without a marker: success goes to `/?login=ok`, failure to
`/?login=failed`, and otherwise the browser stays on Keycloak's login page waiting for the user. With the marker and a
401 the shell stops and shows "Sign-in failed" ("Sign-in does not loop" covers that). So the shell has no loop bug
and no app change is planned.

Fix (tester). `stubSignedOut` fulfils the login URL with `200 text/html` and a small "Login page" document, so the
browser stays there like on Keycloak. "Abandoned login" then walks the spec scenario: open `/`, then
`await expect.poll(logins).toBe(1)` and `await expect(page).toHaveURL(loginUrl)`; `page.goBack()`, then the same two
waits with 2; Back again, 3. Never an immediate read of the counter: the shell redirects after `goBack` resolves.
After each step it asserts that the "Sign-in failed" heading is absent on the current page (`toHaveCount(0)`). "Failed sign-in reported" keeps its assertions; after Retry the count stays at 1.

Alternatives: keep the 302 and assert `toBeGreaterThanOrEqual(1)` (hides a real loop, and does not test the Back
steps of the scenario); add a loop guard to the shell (a fix for a case the gateway never produces, with a new failure
mode of its own).

## Risks / Trade-offs

- [`--missing` adds a database password to an `.env` whose `pgdata` already exists] → the new value does not match
  the role; the stderr warning names the key and the two ways out.
- [Developer deletes `.env` while `pgdata` exists] → services fail to log in to Postgres with the new passwords.
  Docs: restore the old `.env`, or `scripts/infra.sh reset` (deletes data). `init-env.sh` itself never overwrites.
- [README still says `erp-dev-local`] → wrong for a generated `.env`. Docs say where to read the value; README update
  is the owner's later change.
- [A key ends in `_PASSWORD` but must stay fixed] → none today (D2). A future key with a fixed value must use another
  suffix; noted in the `.env.example` header comment.
- [Generated values in `.env` differ per developer] → nothing shared depends on them; tests read `.env`.
- [`@erp/ui` singleton version skew] → a remote dev server on this branch against a shell container built from
  `main` would find no `TableRegion` in the shared `@erp/ui`. Rebuild the shell (`up --app` builds every app) or run
  all dev servers from one checkout. Same risk as any `@erp/ui` change.
- [Flaky e2e fix cannot run while the owner's stack holds port 3000] → its Verify step waits for a free port 3000,
  coordinated by the orchestrator.

## Migration Plan

Nothing to do for an existing `.env`: it keeps working and is never touched. To pick up keys added later, run
`scripts/init-env.sh --missing`, then `scripts/infra.sh stop` and `up`. To get random secrets for an existing setup,
the developer edits `.env` by hand with the documented command (DB passwords need `reset` or an `ALTER ROLE`).

## Open Questions

- Should `scripts/test-affected.sh` run `scripts/init-env.test.sh` when `scripts/init-env*` changes? Today only
  `test-affected*` and `infra*` are mapped; this change runs the new test in its Verify lines. Adding it changes the
  `affected-tests` spec, so it is left for a later change.
