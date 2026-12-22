## Decisions

**D1. The gateway owns the tenant table (ADR 0027).** Every `/api/**` call already needs the tenant name and
branding at the gate. A table in another service would cost a network hop per request and make that service a
dependency of every call. The gateway gets its own database `gateway` (ADR 0002: database per service), a login
`gateway` that owns it, and Flyway. It uses blocking JDBC on `boundedElastic` (the tenant row is a primary-key read;
no cache, see the `ponytail:` note in the code). No row-level security: the table is the registry of tenants, not
tenant data. Isolation is in the controller (the id is always the token's `tenant_id`) and covered by tests.

**D2. Admin API shape.** `GET /api/tenants` returns a list with only the caller's tenant, so the API stays
list/get/update as asked without ever exposing another tenant. A foreign or unknown id is 403, never 404 (no probing).
Only role `admin` may call any of the three. Body of PUT: `name` (1-60 chars after trim), `accent` (one of the
palette slugs), `initials` (1-3 letters or digits, stored upper case). Invalid body: 400 problem+json.

**D3. Accent is a palette slug, not a free colour.** The strict CSP forbids injecting `<style>` or `style=""`
attributes, and a free colour needs computed tokens for hover, soft background, text and dark theme. A fixed set of
slugs (`terracotta`, `ocean`, `forest`, `plum`, `slate`) lives in `tokens.css` as `:root[data-accent=...]` blocks
(light and dark). The shell only sets `document.documentElement.dataset.accent`. Contrast of every accent in both
themes is checked by the tokens contrast test at 5:1 for text, 3:1 for graphics. A database CHECK and the API both
reject anything else, so "any chosen accent" is clamped to a validated one by construction.

**D4. Logo initials.** 1-3 characters shown in the sidebar brand mark in place of the default logo glyph. White text
on the brand gradient is covered by the same contrast test.

**D5. Shell startup.** `/api/me` already loads before anything renders; the tenant object there grows `accent` and
`initials`. After a save the settings screen reloads the page state (a `refresh` in `@erp/auth`), so the new look
applies without sign-out.

**D6. Onboarding.** `scripts/tenant-add.sh <id> "<name>" <admin-username> [password]` inserts the tenant row
(`psql` in the postgres container) and creates the Keycloak user with attribute `tenant_id` and role `admin` through
`kcadm.sh` in the keycloak container. Idempotent for the row, refuses an existing user.

**D7. Old Kafka messages.** Messages written before phase 3 have no `tenantId` and are refused by consumers (ADR
0026). The dev stack is reset (`scripts/infra.sh reset`) after upgrading; documented in `docs/development.md`.
