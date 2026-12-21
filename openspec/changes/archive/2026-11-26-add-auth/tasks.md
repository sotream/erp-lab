# Tasks

Each task is one Conventional Commit on branch `add-auth`, committed by the orchestrator with explicit paths only.
`[tester]` tasks are written from the specs only and must fail (red) when written; implementers never edit them.
Every implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use` and Java 25 first, never
read `.env`, never `reset` the dev project, and stop every server they start.

## 1. Realm and environment

- [x] 1.1 [sonnet][tester] Extend `scripts/infra.test.sh` with the `local-environment` scenario "Realm after reset" (realm, five roles, five users, and the `erp-gateway` client's redirect and post-logout URIs on the configured ports, via the admin REST API with the admin credentials the script already loads); verify it fails and every existing scenario still passes
- [x] 1.2 [sonnet] Write `infra/keycloak/realm-erp-lab.json` per design D1 (roles, `erp-gateway` client, five dev users, roles mapper, lifetimes, `${...}` placeholders) and wire compose per D2/D8 (`--import-realm`, volume, `KC_HOSTNAME`, back-channel, ports and secrets as env); add the two throwaway vars to `.env.example`; verify the 1.1 scenario passes and the discovery document shows issuer `http://localhost:8180/realms/erp-lab`

## 2. Fleet service as resource server

- [x] 2.1 [sonnet][tester] Update `VehicleApiTests` to send tokens from a test token helper with a test `JwtDecoder` per design D4, and add the `fleet-vehicles` "Fleet access by role" and `role-access` "Services enforce permissions" scenarios (incl. wrong key, wrong issuer, expired), and give `FleetServiceApplicationTests` the test decoder; verify the new tests fail and the updated existing ones fail only for lack of security (401/403 expectations)
- [x] 2.2 [sonnet] Make `fleet-service` a resource server per design D2 and D4 (catalog alias for the resource-server starter, converter, filter-chain rules, problem+json 401/403, issuer and expiry validation, env, comments on the new env vars); verify all fleet-service tests pass via `scripts/test-affected.sh`

## 3. Gateway BFF

- [x] 3.1 [sonnet][tester] Write gateway tests for the `user-sessions` scenarios that do not need a real Keycloak (`/api/me` signed in and out with Keycloak's own roles filtered, 401 without session and no redirect, CSRF missing (403 problem+json) and valid, logout ends the session and its redirect carries `id_token_hint`) and the `api-gateway` scenarios (token relayed, no cookie forwarded, token refreshed, failed refresh gives 401, health public) with `mockOidcLogin()`/`mockOAuth2Client()` and the existing `HttpServer` stub; update `FleetRouteTest`, `GatewayIntegrationTest` and the CORS tests for authentication; verify the new tests fail
- [x] 3.2 [sonnet] Implement the gateway security per design D2 and D3 (catalog aliases, `ClientRegistration` in code with `end_session_endpoint`, ID-token decoder factory with issuer validation, filter chain with `.cors()`, 401 entry point, plain CSRF handler, session cookie, logout, `/api/me`, authorized-client manager with refresh and 401 on failure, TokenRelay and cookie removal, forwarded headers, `ponytail:` notes on sessions and `Secure`); verify all gateway tests pass via `scripts/test-affected.sh`

## 4. Shared auth package

- [x] 4.1 [sonnet][tester] Write Vitest tests for `@erp/auth` from design D5 (provider states, `hasRole` with admin, `apiFetch` CSRF header on unsafe methods only, 401 triggers login, `returnTo` stored only for same-origin paths incl. `//x` and `/\x` rejected, login-loop guard, logout form posts `_csrf`); verify they fail
- [x] 4.2 [sonnet] Implement `frontend/packages/auth` per design D5 and add it as a Module Federation shared singleton in the shell and the Fleet remote; verify the package tests pass and `pnpm -C frontend lint` and `typecheck` pass

## 5. Shell

- [x] 5.1 [sonnet][tester] Update the shell unit and e2e tests to stub `/api/me`, and add the `frontend-shell` scenarios (deep link while signed out goes to login and back, sign-in does not loop, unsafe return path ignored, header user and sign out, module hidden by role, admin sees everything); verify the new tests fail and the updated ones pass or fail only for missing auth
- [x] 5.2 [sonnet] Implement the shell auth flow, header user menu and role filtering of manifest entries per design D6; verify shell unit and e2e tests pass
- [x] 5.3 [sonnet] Forward `/oauth2`, `/login` and `/logout` with forwarded headers in the shell dev server and the nginx template per design D6; verify with the gateway running that `curl -sI localhost:3000/oauth2/authorization/keycloak` redirects to Keycloak with a `redirect_uri` on `localhost:3000`

## 6. Fleet remote

- [x] 6.1 [sonnet][tester] Update the Fleet unit and e2e tests to stub `/api/me` with a fleet-manager, and add the `fleet-ui` "Write actions follow the user's roles" scenarios (read-only sales, forbidden form, API 403, 401 sends to login); verify the new tests fail
- [x] 6.2 [sonnet] Move Fleet's `api.ts` onto `apiFetch`, gate the write actions with `hasRole`, handle 403, and wrap the standalone bootstrap in `AuthProvider` with the auth proxy paths per design D7; verify Fleet unit tests pass via `scripts/test-affected.sh`, e2e via `pnpm -C frontend --filter fleet test:e2e`, and `sloplint --scope app` 0 FAIL

## 7. Full stack

- [x] 7.1 [sonnet][tester] Create `frontend/stack-e2e` per design D9 (added to `pnpm-workspace.yaml`) with the `user-sessions` "Successful login", "Wrong password" and "Logout", `role-access` "Each dev user can sign in", `frontend-shell` "Login starts on the shell origin" and `local-environment` end-to-end scenarios, and run it from `scripts/infra.test.sh --app`; update the existing `infra.test.sh` scenarios that call `/api/fleet` (`fleet_through_the_shell`, `fleet_data_survives_a_restart`, `gateway_down`, any other) to sign in with a curl cookie jar per design D8 and expect 401 when anonymous; include one logout with an ID token older than its 5-minute lifetime; verify only the new and rewritten scenarios fail before 7.2 and every other scenario still passes (no task between 3.2 and 7.2 gates on `infra.test.sh --app`)
- [x] 7.2 [sonnet] Wire gateway and fleet-service to Keycloak in the compose `app` profile per design D8 and fix whatever the full-stack test exposes; verify `scripts/infra.test.sh --app` passes every scenario and leaves no containers

## 8. Screenshots and docs

- [x] 8.1 [sonnet][tester] Extend the screenshot tests for the `ui-screenshots` scenario "Signed-in header"; verify it fails
- [x] 8.2 [sonnet] Stub `/api/me` with the fixture user in `capture.mjs` per design D10 and regenerate all screenshots; verify the screenshot tests pass and every image shows "Fleet Manager" in the header
- [x] 8.3 [sonnet] Write `docs/security.md` and `docs/adr/0005-bff-through-the-gateway.md` and update `docs/development.md`, `docs/modules/fleet.md`, `README.md` per design D11; verify every command and dev-user instruction works against the full stack

## 9. Integration checks

- [x] 9.1 [orchestrator] Run `scripts/test-affected.sh --full` with `./gradlew test --rerun-tasks` and `scripts/infra.test.sh --app`; verify all pass and nothing is left running (`lsof -nP -iTCP:<port> -sTCP:LISTEN`)
- [x] 9.2 [sonnet] Security-focused code review of the full branch against all add-auth specs and design (token never reaches the browser, CSRF, open redirect, cookie flags, issuer checks, role checks in the service, secrets only throwaway); verify every finding is fixed or answered

## Workflow follow-up

- Push `add-auth` and open a PR into `main`. The owner merges.
- Run CI `full` once the GitHub billing issue is fixed.
- After merge, archive with `/openspec-archive-change`.
