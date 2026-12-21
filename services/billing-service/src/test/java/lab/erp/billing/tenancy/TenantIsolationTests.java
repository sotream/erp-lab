package lab.erp.billing.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import lab.erp.billing.TestcontainersConfiguration;
import lab.erp.billing.security.TestJwt;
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
 * ADR 0024 / spec tenant-rollout: one tenant never sees or changes another tenant's invoices.
 * Strict mode: the app role has no default tenant, so a missing tenant context shows as an empty table, not as acme.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "erp.test.strict-rls=true")
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, lab.erp.billing.SettableClockConfig.class})
class TenantIsolationTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String[] TABLES = {"credit_note", "credit_balance", "late_fee", "invoice_payment", "invoice_damage", "invoice"};

    @org.springframework.test.context.DynamicPropertySource
    static void props(org.springframework.test.context.DynamicPropertyRegistry r) {
        r.add("CONTRACT_SERVICE_URL", () -> "http://localhost:1");
        r.add("KEYCLOAK_INTERNAL_URL", () -> "http://localhost:1");
        r.add("KEYCLOAK_PUBLIC_URL", () -> "http://localhost:8180");
        r.add("ERP_BILLING_CLIENT_SECRET", () -> "test-billing-secret");
        r.add("erp.billing.job.cron", () -> "-");
    }

    @LocalServerPort int port;
    @Autowired DataSource appDataSource;
    @Autowired PostgreSQLContainer postgres;
    RestClient http;

    record Resp(int status, JsonNode body) {}

    @BeforeEach
    void clean() throws SQLException {
        http = RestClient.create("http://localhost:" + port);
        try (Connection c = connect("billing_owner", "owner")) {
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

    String acme() { return TestJwt.forTenant("acme", "accountant", "accountant"); }

    String beta() { return TestJwt.forTenant("beta", "beta-accountant", "accountant"); }

    /** An ISSUED invoice for the tenant, inserted as the schema owner with the tenant set. */
    UUID insert(String tenant) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = connect("billing_owner", "owner")) {
            c.setAutoCommit(false);
            setTenant(c, tenant);
            c.createStatement().executeUpdate("insert into invoice (id, contract_id, customer_id, customer_name, installment,"
                    + " installments, issue_date, due_date, amount, status, created_at, version) values ('" + id + "', '"
                    + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', 'Olena Koval', 1, 12, date '2026-12-01',"
                    + " date '2026-12-31', 316.67, 'ISSUED', now(), 0)");
            c.commit();
        }
        return id;
    }

    // ---- API ----

    @Test
    void listShowsOnlyOwnInvoices() throws SQLException {
        UUID a = insert("acme");
        UUID b = insert("beta");
        JsonNode acmeList = call("GET", "/api/billing/invoices", null, acme()).body();
        JsonNode betaList = call("GET", "/api/billing/invoices", null, beta()).body();
        assertThat(acmeList.get("items")).hasSize(1);
        assertThat(acmeList.get("items").get(0).get("id").asString()).isEqualTo(a.toString());
        assertThat(betaList.get("items")).hasSize(1);
        assertThat(betaList.get("items").get(0).get("id").asString()).isEqualTo(b.toString());
    }

    @Test
    void anotherTenantsInvoiceIsNotFoundForReadAndWrite() throws SQLException {
        UUID id = insert("acme");
        assertThat(call("GET", "/api/billing/invoices/" + id, null, beta()).status()).isEqualTo(404);
        assertThat(call("POST", "/api/billing/invoices/" + id + "/payments",
                "{\"amount\":\"10.00\",\"paidOn\":\"2026-12-15\",\"version\":0}", beta()).status()).isEqualTo(404);
        Resp own = call("GET", "/api/billing/invoices/" + id, null, acme());
        assertThat(own.status()).isEqualTo(200);
        assertThat(own.body().get("paid").asString()).isEqualTo("0.00");
    }

    @Test
    void tokenWithoutOrWithMalformedTenantGets403() {
        assertThat(call("GET", "/api/billing/invoices", null, TestJwt.withoutTenant("accountant", "accountant")).status())
                .isEqualTo(403);
        for (String bad : new String[] {"", "ACME", "a b", "acme;drop table invoice", "-acme", "a".repeat(64)}) {
            assertThat(call("GET", "/api/billing/invoices", null, TestJwt.forTenant(bad, "accountant", "accountant")).status())
                    .as("tenant '%s'", bad).isEqualTo(403);
        }
    }

    @Test
    void noTokenStays401AndHeaderIsIgnored() throws SQLException {
        assertThat(call("GET", "/api/billing/invoices", null, null).status()).isEqualTo(401);
        insert("acme");
        var res = http.get().uri("/api/billing/invoices").header("Authorization", "Bearer " + beta())
                .header("X-Tenant-Id", "acme").retrieve().body(JsonNode.class);
        assertThat(res.get("items")).isEmpty();
    }

    // ---- database ----

    @Test
    void appRoleWithoutATenantSeesNothing() throws SQLException {
        insert("acme");
        try (Connection c = appDataSource.getConnection()) {
            assertThat(count(c, "select count(*) from invoice")).isZero();
        }
    }

    @Test
    void appRoleSeesOnlyTheTenantItSetsAndCannotWriteForAnother() throws SQLException {
        insert("acme");
        insert("beta");
        try (Connection c = appDataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, "beta");
            assertThat(count(c, "select count(*) from invoice")).isEqualTo(1);
            assertThat(c.createStatement().executeUpdate("delete from invoice")).isEqualTo(1);
            assertThatThrownBy(() -> c.createStatement().executeUpdate("insert into invoice (id, tenant_id, contract_id,"
                    + " customer_id, customer_name, installment, installments, issue_date, due_date, amount, status,"
                    + " created_at, version) values ('" + UUID.randomUUID() + "', 'acme', '" + UUID.randomUUID() + "', '"
                    + UUID.randomUUID() + "', 'N', 1, 1, date '2026-12-01', date '2026-12-31', 1, 'ISSUED', now(), 0)"))
                    .isInstanceOf(SQLException.class);
            c.rollback();
        }
    }

    @Test
    void ownerRoleIsSubjectToRlsToo() throws SQLException {
        insert("acme");
        try (Connection c = connect("billing_owner", "owner")) {
            assertThat(count(c, "select count(*) from invoice")).as("FORCE ROW LEVEL SECURITY").isZero();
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
            assertThatThrownBy(() -> c.createStatement().execute("alter table invoice disable row level security"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    void tenantSettingDoesNotLeakThroughThePool() throws SQLException {
        insert("beta");
        call("GET", "/api/billing/invoices", null, beta());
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
        try (Connection c = connect("billing_owner", "owner")) {
            for (String table : TABLES) {
                assertThat(count(c, "select count(*) from information_schema.columns where table_name = '" + table
                        + "' and column_name = 'tenant_id' and is_nullable = 'NO'")).as(table).isEqualTo(1);
            }
        }
    }

    // ---- the system login: cross-tenant reads only where a policy says so (ADR 0025) ----

    @Test
    void sysLoginReadsInvoicesOfAllTenantsButChangesNothing() throws SQLException {
        insert("acme");
        insert("beta");
        try (Connection c = connect("billing_sys", "sys")) {
            assertThat(count(c, "select count(*) from invoice")).isEqualTo(2);
            assertThat(count(c, "select count(distinct tenant_id) from invoice")).isEqualTo(2);
            assertThatThrownBy(() -> c.createStatement().executeUpdate("update invoice set status = 'VOID'"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> c.createStatement().executeQuery("select * from invoice_payment"))
                    .isInstanceOf(SQLException.class);
        }
    }
}
