package lab.erp.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Spec tenant-settings, "Database enforcement of the tenant registry". */
@SpringBootTest
@Import(TestDb.class)
class TenantRlsTest {

    @Autowired
    DataSource dataSource;

    /** Runs the statements on the gateway's own pool, in a transaction that names {@code tenant}. */
    <T> T asTenant(String tenant, java.util.function.Function<JdbcTemplate, T> work) {
        var jdbc = new JdbcTemplate(dataSource);
        return new TransactionTemplate(new DataSourceTransactionManager(dataSource)).execute(s -> {
            jdbc.queryForObject("select set_config('app.tenant_id', ?, true)", String.class, tenant);
            var result = work.apply(jdbc);
            s.setRollbackOnly();
            return result;
        });
    }

    static List<String> ids(JdbcTemplate jdbc) {
        return jdbc.queryForList("select id from tenant order by id", String.class);
    }

    @Test
    void theGatewayLoginOwnsNothingAndCannotBypass() {
        var jdbc = new JdbcTemplate(dataSource);
        assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo("gateway_app");
        assertThat(jdbc.queryForObject(
                "select rolsuper or rolbypassrls from pg_roles where rolname = current_user", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject(
                "select tableowner from pg_tables where tablename = 'tenant'", String.class)).isEqualTo("gateway");
    }

    @Test
    void noTenantNoRows() {
        for (var jdbc : List.of(new JdbcTemplate(dataSource), TestDb.as("gateway", "owner"))) {
            assertThat(ids(jdbc)).isEmpty();
            assertThat(jdbc.update("update tenant set name = 'x'")).isZero();
        }
        assertThat(asTenant("", TenantRlsTest::ids)).isEmpty();
    }

    @Test
    void onlyTheNamedTenantIsReachable() {
        assertThat(asTenant("acme", TenantRlsTest::ids)).containsExactly("acme");
        assertThat(asTenant("beta", TenantRlsTest::ids)).containsExactly("beta");
        assertThat((int) asTenant("acme", j -> j.update("update tenant set name = 'x' where id = 'beta'"))).isZero();
        assertThat((int) asTenant("acme", j -> j.update("update tenant set name = 'x'"))).isEqualTo(1);
        assertThatThrownBy(() -> asTenant("acme", j -> j.update("update tenant set id = 'other'")))
                .isInstanceOf(DataAccessException.class).hasStackTraceContaining("row-level security");
    }

    @Test
    void noNewOrRemovedTenants() {
        assertThatThrownBy(() -> asTenant("gamma",
                j -> j.update("insert into tenant(id, name, initials) values ('gamma', 'G', 'G')")))
                .hasStackTraceContaining("permission denied");
        assertThatThrownBy(() -> asTenant("acme", j -> j.update("delete from tenant")))
                .hasStackTraceContaining("permission denied");
    }

    @Test
    void theTenantDoesNotStayOnThePooledConnection() {
        asTenant("acme", TenantRlsTest::ids);
        var jdbc = new JdbcTemplate(dataSource);
        for (int i = 0; i < 20; i++) {
            assertThat(jdbc.queryForObject(
                    "select coalesce(current_setting('app.tenant_id', true), '')", String.class)).isEmpty();
        }
    }
}
