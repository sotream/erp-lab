## Decisions

**D1. Tenant ids are slugs, names live in the gateway.** `erp.tenancy.tenants` maps id to display name
(`acme: Acme Leasing`, `beta: Beta Fleet`). Only the id is in the token, so renaming needs no Keycloak change.
An id missing from the map is "unknown" and refused.

**D2. The gateway reads the ID token.** Like the roles for `/api/me`. The claim is on the access token too, for the
services in phase 2. A `TenantFilter` runs after authorization on `/api/**`, so anonymous calls stay 401.

**D3. Header is set, never trusted.** `X-Tenant-Id` is overwritten on every `/api` call. The access log line gets
`tenant=<id>`; the line still has no path, query or header.

**D4. Keycloak.** An `oidc-usermodel-attribute-mapper` on the `erp-gateway` client. Verified on a real realm import
that unmanaged user attributes from the import reach the mapper. Existing users get `acme`.

**D5. Shell.** `User.tenant` is optional in `@erp/auth` so other tests' `/api/me` doubles still compile. 403 on
`/api/me` becomes status `forbidden`; the shell shows "No access" with Sign out, because Keycloak would sign the user
straight back in. The name uses `data-testid="tenant-name"` and the existing role-chip style.
