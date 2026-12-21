package lab.erp.contract.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import lab.erp.contract.TestcontainersConfiguration;
import lab.erp.contract.security.TestJwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * ADR 0024 / spec tenant-rollout: one tenant never sees or changes another tenant's contracts.
 * Strict mode: the app role has no default tenant, so a missing tenant context shows as an empty table, not as acme.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "erp.test.strict-rls=true")
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, lab.erp.contract.FixedClockConfig.class})
class TenantIsolationTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String[] TABLES = {"contract_vehicle_swap", "contract_schedule_row", "contract"};

    @LocalServerPort int port;
    @Autowired DataSource appDataSource;
    @Autowired PostgreSQLContainer postgres;
    RestClient http;

    record Resp(int status, JsonNode body) {}

    @BeforeEach
    void clean() throws SQLException {
        http = RestClient.create("http://localhost:" + port);
        try (Connection c = connect("contract_owner", "owner")) {
            c.setAutoCommit(false);
            for (String t : TABLES) {
                for (String tenant : new String[] {"acme", "beta"}) {
                    setTenant(c, tenant);
                    c.createStatement().executeUpdate("delete from " + t);
                }
            }
            c.commit();
        }
    }

    Connection connect(String user, String password) throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), user, password);
    }

    static void setTenant(Connection c, String tenant) throws SQLException {
        try (var s = c.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
            s.setString(1, tenant);
            s.execute();
        }
    }

    static long count(Connection c, String sql) throws SQLException {
        try (var rs = c.createStatement().executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    Resp call(String method, String path, String json, String token) {
        var spec = http.method(HttpMethod.valueOf(method)).uri(path);
        if (token != null) spec.header("Authorization", "Bearer " + token);
        if (json != null) spec.contentType(MediaType.APPLICATION_JSON).body(json);
        return spec.exchange((req, res) -> {
            String text = new String(res.getBody().readAllBytes());
            return new Resp(res.getStatusCode().value(), text.isBlank() ? null : JSON.readTree(text));
        });
    }

    String acme() { return TestJwt.forTenant("acme", "sales", "sales"); }

    String beta() { return TestJwt.forTenant("beta", "beta-sales", "sales"); }

    /** A DRAFT contract for the tenant, inserted as the schema owner with the tenant set (the API needs Customer). */
    UUID insert(String tenant) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = connect("contract_owner", "owner")) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            c.createStatement().executeUpdate("insert into contract (id, application_id, customer_id, customer_name,"
                    + " vehicle_id, vin, make, model, list_price, term_months, down_payment, residual_percent,"
                    + " residual_value, km_per_year, annual_rate, monthly_payment, total_payments, total_interest,"
                    + " start_date, status, created_by, created_at, version) values ('" + id + "', '" + UUID.randomUUID()
                    + "', '" + UUID.randomUUID() + "', 'Olena Koval', '" + UUID.randomUUID() + "', 'WVWZZZ1KZAW000001',"
                    + " 'VW', 'Golf', 24000.00, 48, 4800.00, 40, 9600.00, 15000, 0.0499, 400.00, 19200.00, 1000.00,"
                    + " date '2027-01-01', 'DRAFT', 'sales', now(), 0)");
            c.commit();
        }
        return id;
    }

    // ---- API ----

    @Test
    void listShowsOnlyOwnContracts() throws SQLException {
        UUID a = insert("acme");
        UUID b = insert("beta");
        JsonNode acmeList = call("GET", "/api/contracts", null, acme()).body();
        JsonNode betaList = call("GET", "/api/contracts", null, beta()).body();
        assertThat(acmeList.get("items")).hasSize(1);
        assertThat(acmeList.get("items").get(0).get("id").asString()).isEqualTo(a.toString());
        assertThat(betaList.get("items")).hasSize(1);
        assertThat(betaList.get("items").get(0).get("id").asString()).isEqualTo(b.toString());
    }

    @Test
    void anotherTenantsContractIsNotFoundForReadAndWrite() throws SQLException {
        UUID id = insert("acme");
        assertThat(call("GET", "/api/contracts/" + id, null, beta()).status()).isEqualTo(404);
        assertThat(call("POST", "/api/contracts/" + id + "/cancel", "{\"version\":0,\"reason\":\"x\"}", beta()).status())
                .isEqualTo(404);
        assertThat(call("POST", "/api/contracts/" + id + "/sign", "{\"version\":0}", beta()).status()).isEqualTo(404);
        Resp own = call("GET", "/api/contracts/" + id, null, acme());
        assertThat(own.status()).isEqualTo(200);
        assertThat(own.body().get("status").asString()).isEqualTo("DRAFT");
    }

    @Test
    void tokenWithoutOrWithMalformedTenantGets403() {
        assertThat(call("GET", "/api/contracts", null, TestJwt.withoutTenant("sales", "sales")).status()).isEqualTo(403);
        for (String bad : new String[] {"", "ACME", "a b", "acme;drop table contract", "-acme", "a".repeat(64)}) {
            assertThat(call("GET", "/api/contracts", null, TestJwt.forTenant(bad, "sales", "sales")).status())
                    .as("tenant '%s'", bad).isEqualTo(403);
        }
    }

    @Test
    void noTokenStays401AndHeaderIsIgnored() throws SQLException {
        assertThat(call("GET", "/api/contracts", null, null).status()).isEqualTo(401);
        insert("acme");
        var res = http.get().uri("/api/contracts").header("Authorization", "Bearer " + beta())
                .header("X-Tenant-Id", "acme").retrieve().body(JsonNode.class);
        assertThat(res.get("items")).isEmpty();
    }

    // ---- database ----

    @Test
    void appRoleWithoutATenantSeesNothing() throws SQLException {
        insert("acme");
        try (Connection c = appDataSource.getConnection()) {
            assertThat(count(c, "select count(*) from contract")).isZero();
        }
    }

    @Test
    void appRoleSeesOnlyTheTenantItSetsAndCannotWriteForAnother() throws SQLException {
        insert("acme");
        insert("beta");
        try (Connection c = appDataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, "beta");
            assertThat(count(c, "select count(*) from contract")).isEqualTo(1);
            assertThat(c.createStatement().executeUpdate("delete from contract where vin = 'WVWZZZ1KZAW000001'"))
                    .isEqualTo(1);
            assertThatThrownBy(() -> c.createStatement().executeUpdate("insert into contract (id, tenant_id, application_id,"
                    + " customer_id, customer_name, vehicle_id, vin, make, model, list_price, term_months, down_payment,"
                    + " residual_percent, residual_value, km_per_year, annual_rate, monthly_payment, total_payments,"
                    + " total_interest, start_date, status, created_by, created_at, version) values ('"
                    + UUID.randomUUID() + "', 'acme', '" + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', 'N', '"
                    + UUID.randomUUID() + "', 'V', 'M', 'M', 1, 12, 0, 0, 0, 1, 0, 1, 1, 0, date '2027-01-01', 'DRAFT',"
                    + " 'x', now(), 0)")).isInstanceOf(SQLException.class);
            c.rollback();
        }
    }

    @Test
    void ownerRoleIsSubjectToRlsToo() throws SQLException {
        insert("acme");
        try (Connection c = connect("contract_owner", "owner")) {
            assertThat(count(c, "select count(*) from contract")).as("FORCE ROW LEVEL SECURITY").isZero();
        }
    }

    @Test
    void appRoleIsNeitherOwnerNorSuperuserNorBypassRls() throws SQLException {
        try (Connection c = appDataSource.getConnection()) {
            assertThat(count(c, "select count(*) from pg_roles where rolname = current_user"
                    + " and not rolsuper and not rolbypassrls")).isEqualTo(1);
            for (String table : TABLES) {
                assertThat(count(c, "select count(*) from pg_tables where tablename = '" + table
                        + "' and tableowner = current_user")).as(table + " owner").isZero();
                assertThat(count(c, "select count(*) from pg_class where relname = '" + table
                        + "' and relrowsecurity and relforcerowsecurity")).as(table + " RLS").isEqualTo(1);
            }
            assertThatThrownBy(() -> c.createStatement().execute("alter table contract disable row level security"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    void tenantSettingDoesNotLeakThroughThePool() throws SQLException {
        insert("beta");
        call("GET", "/api/contracts", null, beta());
        for (int i = 0; i < 12; i++) {
            try (Connection c = appDataSource.getConnection()) {
                var rs = c.createStatement().executeQuery("select coalesce(current_setting('app.tenant_id', true), '')");
                rs.next();
                assertThat(rs.getString(1)).as("tenant left on a pooled connection").isEmpty();
            }
        }
    }

    @Test
    void everyTenantTableHasTheNotNullColumn() throws SQLException {
        try (Connection c = connect("contract_owner", "owner")) {
            for (String table : TABLES) {
                assertThat(count(c, "select count(*) from information_schema.columns where table_name = '" + table
                        + "' and column_name = 'tenant_id' and is_nullable = 'NO'")).as(table).isEqualTo(1);
            }
        }
    }

    // ---- the system login: cross-tenant reads only where a policy says so (ADR 0025) ----

    @Test
    void sysLoginCountsContractsOfAllTenantsButChangesNothing() throws SQLException {
        insert("acme");
        insert("beta");
        try (Connection c = connect("contract_sys", "sys")) {
            assertThat(count(c, "select count(*) from contract")).isEqualTo(2);
            assertThatThrownBy(() -> c.createStatement().executeUpdate("update contract set status = 'CANCELLED'"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> c.createStatement().executeQuery("select * from contract_schedule_row"))
                    .isInstanceOf(SQLException.class);
        }
    }
}
