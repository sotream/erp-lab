-- Fixture mode (the default for tests): a session of the app role that has set no tenant reads as the default
-- tenant, so the many tests that seed and check rows with a bare JdbcTemplate keep working. A tenant set inside a
-- transaction (set_config with is_local) still wins. Strict tests (erp.test.strict-rls=true) skip this file.
alter role fleet_app set app.tenant_id = 'acme';
-- Some tests create and drop triggers on the tables to force a rollback; that needs the owner's rights.
grant fleet_owner to fleet_app;
