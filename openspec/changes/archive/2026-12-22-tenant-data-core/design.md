## Decisions

**D1. Claim from the token, in each service.** The gateway already checks the claim, but a service must not trust a
header. `TenantFilter` reads `tenant_id` from the JWT and only accepts a lowercase slug.

**D2. Two database logins.** `fleet` owns the schema and runs Flyway. `fleet_app` queries. `FORCE ROW LEVEL SECURITY`
binds the owner as well. Roles are created by `infra/postgres/init/02-app-roles.sh`, which `infra.sh up` reruns.

**D3. Transaction-local setting.** `set_config('app.tenant_id', t, true)` after `doBegin` of a custom
`JpaTransactionManager`. `JdbcTemplate` shares that connection. No tenant, no setting, no rows.

**D4. Column default from the setting.** Raw SQL inserts (swap, return rows) need no change and cannot write another
tenant: the policy checks the value.

**D5. `@TenantId` as a second layer.** The resolver answers `-` without a tenant instead of throwing, so Hibernate
sessions opened by test harness code still work and see nothing.

**D6. Test fixture mode.** The existing tests seed and check rows with a bare `JdbcTemplate`. In the test base the app
role defaults to tenant `acme` at session level; the transaction-local setting still wins. Isolation tests set
`erp.test.strict-rls=true` to remove that default. Existing assertions are unchanged; only the base and the token helper
(tenant claim) changed.

**D7. Interim for messages.** Consumers run as `erp.tenancy.default-tenant`. The billing service account has tenant
`acme`. Both go away with the event envelope phase.
