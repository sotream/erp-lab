-- Fixture mode (the default for tests): a session of the app role that has set no tenant reads as the default
-- tenant, so the many tests that seed and check rows with a bare JdbcTemplate keep working. A tenant set inside a
-- transaction (set_config with is_local) still wins. Strict tests (erp.test.strict-rls=true) skip this file.
alter role contract_app set app.tenant_id = 'acme';
-- Tests that change the schema (triggers, functions) need the owner's rights.
grant contract_owner to contract_app;
