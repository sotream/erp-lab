# Tasks

Each task is one Conventional Commit on branch `harden-sign-in`, committed by the orchestrator with explicit paths
only. `[tester]` tasks are written from the specs only and must fail (red) when written. Implementers never edit tester
files. Every implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use`, never read `.env`,
stop every server they start, use `COMPOSE_PROJECT_NAME=erp-lab-test` for experiments (`scripts/infra.test.sh` does),
never `scripts/infra.sh reset` or `docker compose down -v` on the dev project, and run the whole `pnpm -C frontend
lint`. Only one agent at a time uses ports 3000-3003 or Docker. Run `openspec validate harden-sign-in --strict` after
every edit.

## 1. Keycloak on the app origin

- [x] 1.0 [sonnet] Spike (at most 30 minutes, in `COMPOSE_PROJECT_NAME=erp-lab-test`, throwaway compose and theme edits, reverted
  afterwards so 1.2 and 3.2 start clean; only the notes are committed):
  the three checks of design D2 (admin console login on the Keycloak port with `KC_HOSTNAME_ADMIN`, then with the master realm `frontendUrl`; a common theme
  without `theme.properties`, backchannel `iss`). Write the results and any fallback taken into `design.md` D2. Verify:
  `openspec validate harden-sign-in --strict`
- [x] 1.1 [sonnet][tester] `infra/auth-allowlist.json` (design D6 table) and the tests that read it: a shell
  unit test of the dev middleware (and of the dev proxy's cookie strip against a local `http.createServer` target),
  an `infra.test.sh` check of the nginx cookie strip against an echo stub, and the stack e2e and `scripts/infra.test.sh` requests on the shell origin. Stack e2e
  (`frontend/stack-e2e/e2e/stack.spec.ts`): move the hard-coded Keycloak URLs to `/auth` on `$KC_PORT` for the admin
  API; "Successful login" (no request to the Keycloak port), "Logout through the shell origin", "Issuer on the app
  origin", "Login starts on the shell origin", "Admin console not on the app origin", "Other realms and endpoints"
  (with `Accept: text/html` and the case variant), "Path tricks", "Login actions are reachable", "App cookies stay in
  the app", "No server version", "Admin console on the Keycloak port". `scripts/infra.test.sh`: `realm_after_reset` on
  `$KC_PORT/auth`, master `frontendUrl` check, "Keycloak on loopback only". Check whether `TestJwt.ISSUER` in the three services must follow.
  Verify: red under `scripts/infra.test.sh --app`
- [x] 1.2 [sonnet] Design D2, D3 and D6 in containers: Keycloak env and loopback port; per app service
  `KEYCLOAK_PUBLIC_URL` and `KEYCLOAK_INTERNAL_URL` in compose; defaults in the four `application.yml`; `.env.example`
  comment; the `keycloak-init` one-shot that sets the master realm `frontendUrl` (design D2); nginx allowlist, guard, cookie `map`, cleared forwarding headers, 404 and `server_tokens off`;
  `ERP_KEYCLOAK_URL` in `frontend-app.Dockerfile`; `docs/security.md` admin console address (Keycloak port, `frontendUrl` step) and the host-scoped cookie
  note; `docs/development.md` URL table, defaults and the `SHELL_PORT` coupling. Verify: `scripts/test-affected.sh`,
  `scripts/infra.test.sh --app`
- [x] 1.3 [sonnet] Design D1 and D6 in dev: rspack `/auth` proxy with the cookie strip in `onProxyReq` and the
  first-in-list 404 middleware with the same allowlist; `docs/development.md` dev section. Verify: the allowlist unit
  test, shell e2e, a manual sign-in with `bootRun` and `pnpm -C frontend dev` (servers stopped afterwards)

## 2. Brute force

- [x] 2.1 [sonnet][tester] Stack e2e "Lockout" with the `lockout` user, run serially, unlocked in `finally` with
  `DELETE /auth/admin/realms/erp-lab/attack-detection/brute-force/users/{id}`; `infra.test.sh` checks for the
  brute-force fields and the `lockout` user. Verify: red
- [x] 2.2 [sonnet] Realm brute-force fields and the `lockout` user (design D5, values fully given). Verify:
  `scripts/infra.test.sh --app`

## 3. Login theme

- [x] 3.1 [sonnet][tester] Stack e2e "Branded login" (including no request that answers 404) and "Login and wrong
  password" at 1280 and 320 px (audit with `@erp/a11y-testing`, added to `frontend/stack-e2e/package.json` and the
  lockfile, no second Playwright); `infra.test.sh` `loginTheme` check; add
  `infra/keycloak/themes/erp-lab/login/template.ftl` to the copies list of `packages/icons/test/logo.test.tsx` for
  "Mark stays in sync". Verify: red
- [x] 3.2 [sonnet] Theme wiring (design D4, D7): the two directory mounts in compose, realm `loginTheme`,
  `displayName`, client `baseUrl`, a minimal `theme.properties` with `parent=base` and `import=common/erp-lab`, no `stylesCommon`. Verify: `scripts/infra.test.sh
  --app` (`loginTheme` check green)
- [x] 3.3 [sonnet] Theme files (design D7): `theme.properties`, `template.ftl` and `login.ftl` from Keycloak 26.4.0
  base, edited; `erp-lab.css`; messages. `template.ftl` links `tokens.css`, `fonts.css`, `base.css` from `common/erp-lab` itself (design D7 caveat). Verify: the theme e2e, icons tests, lint

## 4. Sign-in failure

- [x] 4.1 [sonnet][tester] Gateway `UserSessionsTest` for "Unknown state on the callback", "Keycloak denies access" and
  "Success carries the marker"; shell `App.test.tsx` for "Sign-in does not loop", "Failed sign-in reported", "Marker
  while signed in" (parameter read once, removed with replace) and the `pageshow` handler; shell e2e for the same;
  stack e2e "Abandoned login" (Back twice). Update, not duplicate, the existing tests the new marker changes: the
  `UserSessionsTest` success-redirect assertion (now `/?login=ok`) and the stack e2e checks that a login "ends at `/`".
  Verify: red
- [x] 4.2 [sonnet] Gateway success and failure handlers (design D8); `docs/security.md` the `login=ok`/`login=failed`
  contract. Verify: gateway tests, `scripts/test-affected.sh`
- [x] 4.3 [sonnet] Shell `Layout` logic, the `pageshow` handler and `Cache-Control: no-store` on the shell HTML (nginx
  and the dev server), and removal of the in-flight flag in `@erp/auth` (design D8). Verify: shell and
  auth unit and e2e, `pnpm -C frontend lint`, typecheck

## 5. Docs

- [x] 5.1 [sonnet] (the ADR records decisions, so not haiku) `docs/adr/0010-keycloak-on-the-app-origin.md` (D1, D2,
  D3, D6; it updates the "one issuer" consequence of ADR 0005 without editing it); `docs/security.md` diagram with
  Keycloak behind `/auth`, brute force, the allowlist and known limits; `docs/accessibility.md` (the login page is now
  audited, 3.3.8). Verify: links resolve, prettier

## 6. Checks

- [x] 6.1 [orchestrator] Run `scripts/test-affected.sh --full`, `scripts/infra.test.sh --app`, `pnpm -C frontend
  lint`; check by hand that the address bar never shows the Keycloak port during login, wrong password, lockout and
  logout

## Workflow follow-up

- Push `harden-sign-in` and open a PR stacked on `adopt-inter-typeface` (#10). The owner merges. Then archive.
