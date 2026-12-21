package lab.erp.fleet.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import lab.erp.fleet.TestcontainersConfiguration;
import lab.erp.fleet.security.TestJwt;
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
 * ADR 0024 / spec tenant-data-core: one tenant never sees, changes or collides with another tenant's vehicles.
 * Strict mode: the app role has no default tenant, so a missing tenant context shows as an empty table, not as acme.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "erp.test.strict-rls=true")
@Import({TestcontainersConfiguration.class, TestJwt.Config.class})
class TenantIsolationTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String VIN = "WVWZZZ1KZAW777001";

    @LocalServerPort int port;
    @Autowired DataSource appDataSource;
    @Autowired PostgreSQLContainer postgres;
    RestClient http;

    record Resp(int status, JsonNode body) {}

    @BeforeEach
    void clean() throws SQLException {
        http = RestClient.create("http://localhost:" + port);
        try (Connection c = connect("fleet_owner", "owner")) {
            c.setAutoCommit(false);
            for (String t : new String[] {"vehicle_swap_damage", "vehicle_swap", "vehicle_return_damage", "vehicle_return", "vehicle"}) {
                for (String tenant : new String[] {"acme", "beta"}) {
                    setTenant(c, tenant);
                    c.createStatement().executeUpdate("delete from " + t);
                }
            }
            c.commit();
        }
    }

    // ---- helpers ----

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

    String acme() { return TestJwt.forTenant("acme", "fleet", "fleet-manager"); }

    String beta() { return TestJwt.forTenant("beta", "beta-fleet", "fleet-manager"); }

    static String reg(String vin) {
        return "{\"vin\":\"%s\",\"make\":\"Volkswagen\",\"model\":\"Golf\",\"year\":2024,\"listPrice\":\"28990.00\",\"mileageKm\":12}"
                .formatted(vin);
    }

    String register(String token, String vin) {
        Resp r = call("POST", "/api/fleet/vehicles", reg(vin), token);
        assertThat(r.status()).isEqualTo(201);
        return r.body().get("id").asString();
    }

    // ---- API ----

    @Test
    void listShowsOnlyOwnVehicles() {
        register(acme(), VIN);
        register(beta(), "WVWZZZ1KZAW777002");

        JsonNode acmeList = call("GET", "/api/fleet/vehicles", null, acme()).body();
        JsonNode betaList = call("GET", "/api/fleet/vehicles", null, beta()).body();

        assertThat(acmeList.get("items")).hasSize(1);
        assertThat(acmeList.get("items").get(0).get("vin").asString()).isEqualTo(VIN);
        assertThat(betaList.get("items")).hasSize(1);
        assertThat(betaList.get("items").get(0).get("vin").asString()).isEqualTo("WVWZZZ1KZAW777002");
    }

    @Test
    void anotherTenantsVehicleIsNotFoundForReadAndWrite() {
        String id = register(acme(), VIN);

        assertThat(call("GET", "/api/fleet/vehicles/" + id, null, beta()).status()).isEqualTo(404);
        assertThat(call("POST", "/api/fleet/vehicles/" + id + "/status",
                "{\"status\":\"IN_SERVICE\",\"version\":0}", beta()).status()).isEqualTo(404);
        assertThat(call("POST", "/api/fleet/vehicles/" + id + "/mileage",
                "{\"mileageKm\":999,\"version\":0}", beta()).status()).isEqualTo(404);

        Resp own = call("GET", "/api/fleet/vehicles/" + id, null, acme());
        assertThat(own.status()).isEqualTo(200);
        assertThat(own.body().get("status").asString()).isEqualTo("IN_STOCK");
        assertThat(own.body().get("mileageKm").asInt()).isEqualTo(12);
    }

    @Test
    void sameVinCanBeRegisteredByTwoTenantsButNotTwiceByOne() {
        register(acme(), VIN);
        register(beta(), VIN);

        assertThat(call("POST", "/api/fleet/vehicles", reg(VIN), acme()).status()).isEqualTo(409);
        assertThat(call("POST", "/api/fleet/vehicles", reg(VIN), beta()).status()).isEqualTo(409);
    }

    @Test
    void tokenWithoutTenantGets403BeforeAnyRoleCheck() {
        assertThat(call("GET", "/api/fleet/vehicles", null, TestJwt.withoutTenant("fleet", "fleet-manager")).status())
                .isEqualTo(403);
        assertThat(call("POST", "/api/fleet/vehicles", reg(VIN), TestJwt.withoutTenant("fleet", "fleet-manager")).status())
                .isEqualTo(403);
    }

    @Test
    void malformedTenantClaimGets403() {
        for (String bad : new String[] {"", " ", "ACME", "a b", "acme;drop table vehicle", "-acme", "a".repeat(64)}) {
            assertThat(call("GET", "/api/fleet/vehicles", null, TestJwt.forTenant(bad, "fleet", "fleet-manager")).status())
                    .as("tenant '%s'", bad).isEqualTo(403);
        }
    }

    @Test
    void noTokenStays401() {
        assertThat(call("GET", "/api/fleet/vehicles", null, null).status()).isEqualTo(401);
    }

    @Test
    void tenantHeaderFromTheCallerIsIgnored() {
        register(acme(), VIN);
        var res = http.get().uri("/api/fleet/vehicles").header("Authorization", "Bearer " + beta())
                .header("X-Tenant-Id", "acme").retrieve().body(JsonNode.class);
        assertThat(res.get("items")).isEmpty();
    }

    // ---- database ----

    @Test
    void appRoleWithoutATenantSeesNothingAndCannotInsert() throws SQLException {
        register(acme(), VIN);
        try (Connection c = appDataSource.getConnection()) {
            assertThat(count(c, "select count(*) from vehicle")).isZero();
            assertThatThrownBy(() -> c.createStatement().executeUpdate(
                    "insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version, created_at)"
                            + " values ('" + UUID.randomUUID() + "', 'WVWZZZ1KZAW777009', 'VW', 'Golf', 2024, 1, 0,"
                            + " 'IN_STOCK', 0, now())")).isInstanceOf(SQLException.class);
        }
    }

    @Test
    void appRoleSeesOnlyTheTenantItSetsAndCannotWriteForAnother() throws SQLException {
        register(acme(), VIN);
        register(beta(), "WVWZZZ1KZAW777002");
        try (Connection c = appDataSource.getConnection()) {
            c.setAutoCommit(false);
            setTenant(c, "beta");
            assertThat(count(c, "select count(*) from vehicle")).isEqualTo(1);
            assertThat(count(c, "select count(*) from vehicle where vin = '" + VIN + "'")).isZero();
            assertThat(c.createStatement().executeUpdate("update vehicle set mileage_km = 1 where vin = '" + VIN + "'"))
                    .isZero();
            assertThat(c.createStatement().executeUpdate("delete from vehicle where vin = '" + VIN + "'")).isZero();
            assertThatThrownBy(() -> c.createStatement().executeUpdate(
                    "insert into vehicle (id, tenant_id, vin, make, model, year, list_price, mileage_km, status, version,"
                            + " created_at) values ('" + UUID.randomUUID() + "', 'acme', 'WVWZZZ1KZAW777008', 'VW',"
                            + " 'Golf', 2024, 1, 0, 'IN_STOCK', 0, now())")).isInstanceOf(SQLException.class);
            c.rollback();
        }
    }

    @Test
    void ownerRoleIsSubjectToRlsToo() throws SQLException {
        register(acme(), VIN);
        try (Connection c = connect("fleet_owner", "owner")) {
            assertThat(count(c, "select count(*) from vehicle")).as("FORCE ROW LEVEL SECURITY").isZero();
        }
    }

    @Test
    void appRoleIsNeitherOwnerNorSuperuserNorBypassRls() throws SQLException {
        try (Connection c = appDataSource.getConnection()) {
            assertThat(count(c, "select count(*) from pg_roles where rolname = current_user"
                    + " and not rolsuper and not rolbypassrls")).isEqualTo(1);
            for (String table : new String[] {"vehicle", "vehicle_return", "vehicle_return_damage", "vehicle_swap",
                    "vehicle_swap_damage"}) {
                assertThat(count(c, "select count(*) from pg_tables where tablename = '" + table
                        + "' and tableowner = current_user")).as(table + " owner").isZero();
                assertThat(count(c, "select count(*) from pg_class where relname = '" + table
                        + "' and relrowsecurity and relforcerowsecurity")).as(table + " RLS").isEqualTo(1);
            }
            assertThatThrownBy(() -> c.createStatement().execute("alter table vehicle disable row level security"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    void tenantSettingDoesNotLeakThroughThePool() throws SQLException {
        register(beta(), VIN);
        call("GET", "/api/fleet/vehicles", null, beta());
        // the pool is small: every connection a request used is handed out again here
        for (int i = 0; i < 12; i++) {
            try (Connection c = appDataSource.getConnection()) {
                var rs = c.createStatement().executeQuery("select coalesce(current_setting('app.tenant_id', true), '')");
                rs.next();
                assertThat(rs.getString(1)).as("tenant left on a pooled connection").isEmpty();
            }
        }
    }

    @Test
    void everyTenantTableHasTheColumnAndNoRowIsWithoutATenant() throws SQLException {
        try (Connection c = connect("fleet_owner", "owner")) {
            for (String table : new String[] {"vehicle", "vehicle_return", "vehicle_return_damage", "vehicle_swap",
                    "vehicle_swap_damage"}) {
                assertThat(count(c, "select count(*) from information_schema.columns where table_name = '" + table
                        + "' and column_name = 'tenant_id' and is_nullable = 'NO'")).as(table).isEqualTo(1);
            }
        }
    }
}
