# Design

## Context

Keycloak 26.4 runs in compose in dev mode with no realm. The gateway (Spring Cloud Gateway, WebFlux) routes
`/api/fleet/**` and renders errors as problem+json. The shell proxies `/api` to the gateway in dev and in nginx
(ADR-0004), so everything already sits on one origin. `fleet-service` is Spring MVC with no security. The owner chose
the BFF pattern (see proposal.md). Boot 4.2 brings Spring Security 7.

## Goals / Non-Goals

**Goals:**
- The browser holds only an httpOnly session cookie and a CSRF cookie. Tokens stay in the gateway.
- Services trust only signed tokens from the realm and enforce roles themselves (defence in depth: a direct call to
  a service port is refused).
- One frontend package owns "who is signed in", shared by the shell and every remote at runtime.

**Non-Goals:**
- No shared session store: the gateway keeps sessions in memory (one instance locally).
- No audience-restricted tokens per service, no fine-grained scopes, no user admin UI.
- No permissions for modules that do not exist yet.

## Decisions

### D1. Realm as code
- `infra/keycloak/realm-erp-lab.json`, mounted read-only at `/opt/keycloak/data/import`, Keycloak started with
  `start-dev --import-realm`. Import skips an existing realm, so a realm change needs `scripts/infra.sh reset`
  (documented).
- Realm roles: `sales`, `credit-officer`, `fleet-manager`, `accountant`, `admin`. The realm-roles mapper sets
  `access.token.claim=true` and `id.token.claim=true`, so `realm_access.roles` is in both tokens: the gateway reads
  the ID token (for `/api/me` and its own authorities), services read the access token. Keycloak's own roles
  (`default-roles-*`, `offline_access`, `uma_authorization`) are filtered out everywhere.
- Client `erp-gateway`: confidential, standard flow only (no implicit, no direct grant). Redirect URIs
  `http://localhost:${SHELL_PORT:3000}/login/oauth2/code/keycloak` and
  `http://localhost:${FLEET_MFE_PORT:3001}/login/oauth2/code/keycloak` (the Fleet remote standalone), the matching
  `post.logout.redirect.uris`, secret `${ERP_GATEWAY_CLIENT_SECRET}`. The ports are placeholders because
  `SHELL_PORT` and `FLEET_MFE_PORT` are configurable; the Keycloak container receives them.
- Users `sales`, `credit`, `fleet`, `accountant`, `admin`, one role each, password `${ERP_DEV_PASSWORD}`, first and
  last names that say the role (for example "Fleet Manager"). Keycloak substitutes `${...}` placeholders from the
  environment on import. Both values are throwaway and live in `.env.example`.
- Lifetimes: access token 5 minutes, SSO session idle 30 minutes (the spec's session expiry), max 10 hours.

### D2. One issuer, two network names
- The browser reaches Keycloak at `http://localhost:8180`. Containers reach it at `http://keycloak:8080`. Tokens
  must carry one issuer.
- Keycloak: `KC_HOSTNAME=http://localhost:${KEYCLOAK_PORT:-8180}` and `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true`. The
  issuer is always the public URL, and the back channel answers on the internal name.
- Apps get `KEYCLOAK_PUBLIC_URL` (default `http://localhost:8180`) and `KEYCLOAK_INTERNAL_URL` (default the same;
  compose sets `http://keycloak:8080`). The gateway builds its `ClientRegistration` in code (a `ReactiveClientRegistrationRepository` bean), not from
  properties: `authorizationUri` on the public URL, `tokenUri` and `jwkSetUri` on the internal one,
  `userNameAttributeName` `preferred_username`, and `providerConfigurationMetadata` with `end_session_endpoint` on the
  **public** URL (properties cannot set it, and without it the OIDC logout handler silently skips Keycloak). It does
  not use `issuer-uri` discovery, which would hand containers `localhost` endpoints. No user-info endpoint: the ID
  token carries what `/api/me` needs.
- ID tokens: without `issuer-uri` Spring skips issuer validation, so a `ReactiveJwtDecoderFactory<ClientRegistration>`
  bean decodes ID tokens with the internal JWKS and an issuer validator for the public issuer.
- Resource servers use `jwk-set-uri` on the internal URL plus an issuer validator expecting the public issuer.

### D3. Gateway security (BFF)
- `SecurityWebFilterChain`:
  - `/actuator/health` permitAll. `/api/**` authenticated, with an entry point that answers 401
    `application/problem+json` (no redirect). Everything else is permitted (the shell serves its own pages).
  - `oauth2Login` with login page `/oauth2/authorization/keycloak` (no generated login page). Success always
    redirects to `/`; the shell restores the deep link itself (D6).
  - Logout on `POST /logout` with `OidcClientInitiatedServerLogoutSuccessHandler`, post-logout URI
    `{baseUrl}/`.
  - CSRF: `CookieServerCsrfTokenRepository.withHttpOnlyFalse()` with the plain
    `ServerCsrfTokenRequestAttributeHandler` (the default XOR handler rejects the raw cookie value an SPA echoes), and
    a `WebFilter` that subscribes to the token so the cookie is always issued. Unsafe methods need `X-XSRF-TOKEN`, or
    the `_csrf` form field for the logout form. A rejected token is 403 problem+json.
  - `.cors(withDefaults())`, so the existing `CorsWebFilter` configuration answers preflights before
    authentication. Same-origin traffic never needs it; it stays for direct callers of the gateway.
- Session: in-memory `WebSession`, cookie `ERP_SESSION`, httpOnly, `SameSite=Lax`, not `Secure` (local dev is
  HTTP), idle timeout 30 minutes. `ponytail:` notes next to the config (task 3.2) name both ceilings: Spring Session
  with Redis when the gateway runs more than one instance, and `Secure` cookies once it is served over HTTPS.
- Roles: a `ReactiveOAuth2UserService` / authorities mapper reads `realm_access.roles` from the ID token. `GET
  /api/me` is a small WebFlux handler in the gateway returning `username`, `name` and the erp-lab roles.
- Routes: `default-filters: [TokenRelay=, RemoveRequestHeader=Cookie]`. An explicit
  `ReactiveOAuth2AuthorizedClientManager` bean with `authorizationCode()` and `refreshToken()` providers refreshes an
  expired access token (Boot's default may lack refresh). The manager serialises concurrent refreshes of one session
  well enough for a lab; a lost race only costs one extra refresh. If the refresh fails (the Keycloak session ended),
  the gateway invalidates the session and answers 401, never 500.
- Behind the shell proxy the gateway must build `redirect_uri` from the shell origin:
  `server.forward-headers-strategy: framework`, and both proxies send `X-Forwarded-Host` (with the port) and `-Proto`.
- Tests: `WebTestClient` bound to the context with `springSecurity()` and `mockOidcLogin()`; if that does not reach
  TokenRelay's authorized-client repository, `mockOAuth2Client()` does. The JDK `HttpServer` stub from `FleetRouteTest`
  asserts the relayed header. The refresh case saves an expired `OAuth2AuthorizedClient` and stubs the token endpoint.
  A unit test checks the logout redirect carries `id_token_hint` and `post_logout_redirect_uri`. Existing gateway
  tests (`FleetRouteTest`, `GatewayIntegrationTest`, CORS) are updated by the tester for the new 401. The real
  Keycloak flow is covered by the full-stack test (D9).

### D4. Fleet service as resource server
- `spring-boot-starter-oauth2-resource-server`. A `JwtAuthenticationConverter` maps `realm_access.roles` to
  `ROLE_<role>` authorities.
- Authorization lives in the `SecurityFilterChain` by method and path, not in `@PreAuthorize`. That way 403 comes
  before body validation (400), as the spec orders it: `GET /api/fleet/**` needs any erp-lab role, `POST
  /api/fleet/**` needs `fleet-manager` or `admin`, everything else under `/api` is denied, `/actuator/health` is
  public. Stateless, no CSRF (bearer only). JWTs are checked for signature (internal JWKS), issuer (public URL) and
  expiry; any failure is 401.
- Service-to-service calls (later changes, for example a contract service calling Fleet over HTTP) will use
  client-credentials tokens with a service role added to these rules by that change. Sagas over Kafka carry no user
  token and are unaffected.
- 401 and 403 bodies are problem+json through the entry point and the access-denied handler.
- Tests: a `@TestConfiguration` supplies a `JwtDecoder` built on an RSA key generated per test run, and a helper
  mints tokens with a given user and roles (Nimbus is already on the classpath through the resource-server starter).
  The wrong-key case mints with a second key; the wrong-issuer and expired cases mint with the right key and a bad
  `iss` or past `exp`. `FleetServiceApplicationTests` gets the same test decoder. The tester updates `VehicleApiTests` to send tokens and adds the
  role scenarios.

### D5. `@erp/auth` (shared frontend package)
- `frontend/packages/auth`, TypeScript source, no build. Exports `AuthProvider` (fetches `/api/me` once), `useUser()`
  (`{status: 'loading' | 'signed-in' | 'signed-out', user}`), `hasRole(user, ...roles)` (admin implies every role),
  `apiFetch(input, init)` and `login()` / `logout()`.
- `apiFetch` sends `credentials: 'same-origin'`, adds `X-XSRF-TOKEN` from the `XSRF-TOKEN` cookie on unsafe methods,
  and on 401 calls `login()`.
- `login(returnTo = current path)` stores `returnTo` in `sessionStorage` only if `new URL(returnTo,
  location.origin).origin === location.origin` (rejects `//evil`, `/\evil`, absolute URLs), then assigns
  `/oauth2/authorization/keycloak`. A one-shot `sessionStorage` flag marks a login in flight: if `/api/me` is still 401
  right after returning from Keycloak (cookies blocked), the shell shows "Sign-in failed" with a retry instead of
  looping. `logout()` submits a hidden form
  `POST /logout` with `_csrf`, so the browser follows the redirect to Keycloak and back.
- Module Federation: `@erp/auth` is a `shared` singleton in the shell and in every remote, so the shell's provider
  and a remote's `useUser()` see one context.

### D6. Shell
- `App` wraps everything in `AuthProvider`. While loading it shows the existing loading frame. Signed out, it calls
  `login()`. Signed in, after login, it reads the stored `returnTo`, clears it and navigates there.
- The header shows `user.name` and a "Sign out" button (`logout()`).
- Manifest entries gain an optional `roles: string[]` (only the five known roles; an unknown role makes the entry
  invalid and dropped, like other invalid entries). Links and routes are filtered with `hasRole`.
- Proxy: the dev server proxies `/api`, `/oauth2`, `/login` and `/logout` with `xfwd: true` and the original host.
  The nginx template gets one `location ~ ^/(api|oauth2|login|logout)(/|$)` with `proxy_set_header` for
  `Host $http_host`, `X-Forwarded-Host $http_host` and `X-Forwarded-Proto $scheme`; no `X-Forwarded-Port`, since
  nginx only knows its container port and Spring would let it override the port in the host. The SPA routes have no
  `/login` page, so nothing collides.

### D7. Fleet remote
- `api.ts` calls `apiFetch` from `@erp/auth` instead of `fetch`. `canWrite = hasRole(user, 'fleet-manager')`
  (admin included). It hides "Add vehicle" and "Register a vehicle", the status actions and the mileage reading, and
  turns `/fleet/new` into a not-allowed message. A 403 from the API shows "You are not allowed to do that.".
- The standalone bootstrap wraps `App` in `AuthProvider`. Its dev server proxies the same four paths to the gateway.

### D8. Compose and env
- `keycloak`: `command: start-dev --import-realm`, the import volume, `KC_HOSTNAME`,
  `KC_HOSTNAME_BACKCHANNEL_DYNAMIC`, `ERP_GATEWAY_CLIENT_SECRET`, `ERP_DEV_PASSWORD`.
- `keycloak` also receives `SHELL_PORT` and `FLEET_MFE_PORT` for the redirect URI placeholders.
- `gateway` and `fleet-service`: `KEYCLOAK_INTERNAL_URL=http://keycloak:8080`, `KEYCLOAK_PUBLIC_URL`, and the client
  secret for the gateway. Both `depends_on` keycloak healthy.
- `scripts/infra.test.sh` scenarios that call `/api/fleet` (tester, task 7.1) sign in with a curl cookie jar: follow
  `/oauth2/authorization/keycloak` to Keycloak's login form, post the dev credentials to its action URL, follow
  back to the shell, then call the API with the session and CSRF cookies. The client has no direct grant, by design.
- `.env.example`: `ERP_GATEWAY_CLIENT_SECRET` and `ERP_DEV_PASSWORD` (throwaway). `bootRun` already reads `.env`.

### D9. Full-stack browser test
- New workspace package `frontend/stack-e2e` (added to `pnpm-workspace.yaml`) (Playwright, no `webServer`, base URL `http://localhost:${SHELL_PORT}`).
  Its script is `test:stack`, not `test` or `test:e2e`, so neither affected runs nor `--full` pick it up, because it
  needs the running stack.
- It signs in through the real Keycloak page as `fleet` (registers a vehicle, signs out, `/api/me` is 401) and as
  `sales` (read-only). `scripts/infra.test.sh --app` (tester) runs it after the stack is up. Passwords come from the
  environment the test script already loads.

### D10. Existing tests and screenshots
- Unit and e2e tests in the shell and Fleet stub `/api/me` (and keep stubbing `/api/fleet/**`). The tester updates
  them. Screenshots intercept `/api/me` with the fixture user `{username: "fleet", name: "Fleet Manager", roles:
  ["fleet-manager"]}`.
- `test-affected`: `frontend/packages/auth` is a package, so its dependents (shell, fleet) run through the existing
  `...{./packages/auth}` filter.

### D11. Docs
- `docs/security.md`: the login, relay and logout flow as a Mermaid sequence; why no token reaches the browser; the
  role matrix (today: Fleet read for all, write for fleet-manager and admin); dev users and where the password lives;
  the Keycloak console; how a new module adds its rules (service filter chain plus `hasRole` in its remote plus
  `roles` in `remotes.json`).
- ADR-0005: BFF through the gateway instead of tokens in the SPA. `docs/development.md` and
  `docs/modules/fleet.md` updated (permissions, reset after realm edits).

## Risks / Trade-offs

- [Spring Security 7 changes reactive OAuth2 and CSRF APIs] → check each API against the resolved version before
  writing it. The gateway tests pin the behaviour.
- [Issuer mismatch between public and internal Keycloak URLs] → D2. The full-stack test is the only place this is
  proven, so it runs before the PR.
- [Keycloak placeholder substitution in the import file] → Keycloak substitutes `${VAR}` and `${VAR:default}` from the
  environment on import; if a field is not substituted, fall back to a throwaway literal and say so in the security
  docs.
- [In-memory sessions die with the gateway] → acceptable locally. The `ponytail:` note names Redis as the upgrade.
- [Return-path handling could become an open redirect] → only same-origin absolute paths, checked in `@erp/auth`,
  unit-tested.
- [Proxies dropping forwarded headers breaks `redirect_uri`] → the frontend-shell scenario "Login starts on the
  shell origin" checks it in the full stack.
