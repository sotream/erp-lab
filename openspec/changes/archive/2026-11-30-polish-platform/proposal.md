## Why

Three small loose ends remain after `harden-platform`. A fresh checkout runs on the known throwaway secrets in
`.env.example` (`billing-secret-local` opens contract-service and fleet-service to anyone who reads the repo, see
`docs/security.md` Known limits), and an older `.env` has to be patched by hand with every new key. `TableRegion` and
`Facts` are copied into three remotes, and Fleet and Customers inline the same markup again. The shell e2e test
"Abandoned login" fails now and then with 18 login redirects instead of 1.

## What Changes

- **Generated local secrets.** New `scripts/init-env.sh` creates `.env` from `.env.example`, with a random
  letters-and-digits value for every key ending in `_PASSWORD` or `_SECRET` and the other keys copied as they are.
  It never overwrites an existing `.env`, writes it with mode 600 and never prints a secret value. `--missing`
  appends only the keys `.env` lacks (the upgrade path for an older `.env`). `scripts/infra.sh` calls it instead of
  copying `.env.example`. `.env.example` keeps its throwaway values; `scripts/infra.test.sh` is unchanged.
  `docs/development.md` gets the upgrade steps and the one-line commands to generate a password by hand.
- **Shared `TableRegion` and `Facts`.** One version of each moves into `@erp/ui` with tests. Every remote uses it,
  including Fleet's inline table wrapper and the inline fact lists in Fleet and Customers. The local copies are
  deleted. Markup, class names and behaviour stay the same.
- **Stable "Abandoned login" e2e.** The shell is not at fault: the test's stubbed login answers with a redirect
  straight back to `/` without the gateway's `login` marker, which the real gateway never does, so the shell
  correctly starts login again and the stub turns that into a loop. The test gets a stub login page and walks the
  spec scenario (login page, Back, login page, Back). No app change.

Out of scope: README and screenshots (deferred by the owner), rotating secrets in an existing `.env`, a secret
manager, `test-affected.sh` mapping for the new script, other shared components.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `local-environment`: `.env` is created with generated secrets, never overwritten, upgraded with `--missing`, kept
  private (mode 600, no secret in output), and `scripts/infra.sh up` creates it that way when it is missing.

`TableRegion`, `Facts` and the e2e fix change no spec-level behaviour: they keep `accessibility` "Tables" and
`frontend-shell` "Signed-out users are sent to login" as they are and are tested against those scenarios.

## Impact

- New `scripts/init-env.sh` and `scripts/init-env.test.sh`; `scripts/infra.sh` (one line); `.env.example`
  (comments only).
- `frontend/packages/ui` (two components, tests, exports); `frontend/remotes/{fleet,customers,contracts,billing}/src`
  (imports switched, local copies removed); `frontend/shell/e2e/shell.spec.ts` (sign-in stub and the abandoned-login
  test).
- Docs: `docs/development.md` (start, older `.env`, generate by hand), `docs/security.md` (dev users, curl example,
  Known limits), `docs/modules/{fleet,customers,contracts,billing}.md` (table region line).
- No backend, compose or realm change: every secret pair already reads the same `.env` key (design D2).
