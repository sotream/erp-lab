package lab.erp.customer.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import lab.erp.customer.TestcontainersConfiguration;
import lab.erp.customer.security.TestJwt;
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
 * ADR 0024 / spec tenant-rollout: one tenant never sees, changes or collides with another tenant's customers.
 * Strict mode: the app role has no default tenant, so a missing tenant context shows as an empty table, not as acme.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "erp.test.strict-rls=true")
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, lab.erp.customer.FixedClockConfig.class})
class TenantIsolationTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String[] TABLES = {"lease_application", "customer"};

    @LocalServerPort int port;
    @Autowired DataSource appDataSource;
    @Autowired PostgreSQLContainer postgres;
    RestClient http;

    record Resp(int status, JsonNode body) {}

    @BeforeEach
    void clean() throws SQLException {
        http = RestClient.create("http://localhost:" + port);
        try (Connection c = connect("customer_owner", "owner")) {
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

    static String person(String email) {
        return "{\"kind\":\"PERSON\",\"firstName\":\"Olena\",\"lastName\":\"Koval\",\"dateOfBirth\":\"1990-04-12\",\"email\":\"%s\"}"
                .formatted(email);
    }

    static String company(String regNo, String email) {
        return "{\"kind\":\"COMPANY\",\"companyName\":\"Nordlicht GmbH\",\"registrationNumber\":\"%s\",\"email\":\"%s\"}"
                .formatted(regNo, email);
    }

    String register(String token, String json) {
        Resp r = call("POST", "/api/customers", json, token);
        assertThat(r.status()).isEqualTo(201);
        return r.body().get("id").asString();
    }

    // ---- API ----

    @Test
    void listShowsOnlyOwnCustomers() {
        register(acme(), person("a@example.com"));
        register(beta(), person("b@example.com"));
        JsonNode acmeList = call("GET", "/api/customers", null, acme()).body();
        JsonNode betaList = call("GET", "/api/customers", null, beta()).body();
        assertThat(acmeList.get("items")).hasSize(1);
        assertThat(acmeList.get("items").get(0).get("email").asString()).isEqualTo("a@example.com");
        assertThat(betaList.get("items")).hasSize(1);
        assertThat(betaList.get("items").get(0).get("email").asString()).isEqualTo("b@example.com");
    }

    @Test
    void anotherTenantsCustomerIsNotFound() {
        String id = register(acme(), person("a@example.com"));
        assertThat(call("GET", "/api/customers/" + id, null, beta()).status()).isEqualTo(404);
        assertThat(call("GET", "/api/customers/" + id, null, acme()).status()).isEqualTo(200);
    }

    @Test
    void sameEmailAndRegistrationNumberInTwoTenantsButNotTwiceInOne() {
        register(acme(), person("same@example.com"));
        register(beta(), person("same@example.com"));
        register(acme(), company("HRB 1", "c1@example.com"));
        register(beta(), company("HRB 1", "c2@example.com"));
        assertThat(call("POST", "/api/customers", person("same@example.com"), acme()).status()).isEqualTo(409);
        assertThat(call("POST", "/api/customers", company("HRB 1", "c3@example.com"), beta()).status()).isEqualTo(409);
    }

    @Test
    void searchStaysInsideTheTenant() {
        register(acme(), person("a@example.com"));
        JsonNode betaHit = call("GET", "/api/customers?q=Koval", null, beta()).body();
        assertThat(betaHit.get("items")).isEmpty();
    }

    @Test
    void tokenWithoutOrWithMalformedTenantGets403() {
        assertThat(call("GET", "/api/customers", null, TestJwt.withoutTenant("sales", "sales")).status()).isEqualTo(403);
        for (String bad : new String[] {"", "ACME", "a b", "acme;drop table customer", "-acme", "a".repeat(64)}) {
            assertThat(call("GET", "/api/customers", null, TestJwt.forTenant(bad, "sales", "sales")).status())
                    .as("tenant '%s'", bad).isEqualTo(403);
        }
    }

    @Test
    void noTokenStays401AndHeaderIsIgnored() {
        assertThat(call("GET", "/api/customers", null, null).status()).isEqualTo(401);
        register(acme(), person("a@example.com"));
        var res = http.get().uri("/api/customers").header("Authorization", "Bearer " + beta())
                .header("X-Tenant-Id", "acme").retrieve().body(JsonNode.class);
        assertThat(res.get("items")).isEmpty();
    }

    // ---- database ----

    @Test
    void appRoleWithoutATenantSeesNothingAndCannotInsert() throws SQLException {
        register(acme(), person("a@example.com"));
        try (Connection c = appDataSource.getConnection()) {
            assertThat(count(c, "select count(*) from customer")).isZero();
            assertThatThrownBy(() -> c.createStatement().executeUpdate(
                    "insert into customer (id, kind, first_name, last_name, date_of_birth, email, email_key, sort_name,"
                            + " registered_at, version) values ('" + UUID.randomUUID() + "', 'PERSON', 'A', 'B',"
                            + " date '1990-01-01', 'x@example.com', 'x@example.com', 'b a', now(), 0)"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    void appRoleSeesOnlyTheTenantItSetsAndCannotWriteForAnother() throws SQLException {
        register(acme(), person("a@example.com"));
        register(beta(), person("b@example.com"));
        try (Connection c = appDataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, "beta");
            assertThat(count(c, "select count(*) from customer")).isEqualTo(1);
            assertThat(count(c, "select count(*) from customer where email = 'a@example.com'")).isZero();
            assertThat(c.createStatement().executeUpdate("update customer set email = 'z@example.com'")).isEqualTo(1);
            assertThat(c.createStatement().executeUpdate("delete from customer where email_key = 'a@example.com'")).isZero();
            assertThatThrownBy(() -> c.createStatement().executeUpdate(
                    "insert into customer (id, tenant_id, kind, first_name, last_name, date_of_birth, email, email_key,"
                            + " sort_name, registered_at, version) values ('" + UUID.randomUUID() + "', 'acme', 'PERSON',"
                            + " 'A', 'B', date '1990-01-01', 'y@example.com', 'y@example.com', 'b a', now(), 0)"))
                    .isInstanceOf(SQLException.class);
            c.rollback();
        }
    }

    @Test
    void ownerRoleIsSubjectToRlsToo() throws SQLException {
        register(acme(), person("a@example.com"));
        try (Connection c = connect("customer_owner", "owner")) {
            assertThat(count(c, "select count(*) from customer")).as("FORCE ROW LEVEL SECURITY").isZero();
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
            assertThatThrownBy(() -> c.createStatement().execute("alter table customer disable row level security"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    void tenantSettingDoesNotLeakThroughThePool() throws SQLException {
        register(beta(), person("b@example.com"));
        call("GET", "/api/customers", null, beta());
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
        try (Connection c = connect("customer_owner", "owner")) {
            for (String table : TABLES) {
                assertThat(count(c, "select count(*) from information_schema.columns where table_name = '" + table
                        + "' and column_name = 'tenant_id' and is_nullable = 'NO'")).as(table).isEqualTo(1);
            }
        }
    }
}
