package lab.erp.fleet.vehicle;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import lab.erp.fleet.TestcontainersConfiguration;
import lab.erp.fleet.security.TestJwt;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Design D5: a lease from before this change is migrated V3 to V4. The context starts on a V3 database. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, MutableClock.Config.class,
        VehicleMigrationTests.PreV4Data.class})
class VehicleMigrationTests {

    static final UUID LEASED = UUID.fromString("11111111-1111-4111-8111-111111111111");
    static final UUID IN_STOCK = UUID.fromString("22222222-2222-4222-8222-222222222222");
    static final UUID HOLDER = UUID.fromString("33333333-3333-4333-8333-333333333333");
    static final JsonMapper JSON = JsonMapper.builder().build();

    @TestConfiguration(proxyBeanMethods = false)
    static class PreV4Data {
        @Bean
        FlywayMigrationStrategy migrateToV3ThenSeedThenLatest() {
            return flyway -> {
                Flyway.configure().configuration(flyway.getConfiguration()).target("3").load().migrate();
                JdbcTemplate jdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
                jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version,"
                        + " created_at, contract_id) values (?, 'MIG00000000000001', 'Audi', 'A3', 2023, 30000.00,"
                        + " 4200, 'LEASED', 3, now(), ?)", LEASED, HOLDER);
                jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version,"
                        + " created_at) values (?, 'MIG00000000000002', 'Audi', 'A4', 2023, 32000.00, 100,"
                        + " 'IN_STOCK', 0, now())", IN_STOCK);
                flyway.migrate();
            };
        }
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired MutableClock clock;

    RestClient http;

    @BeforeEach
    void setUp() {
        clock.set("2020-01-01T10:00:00Z");
        http = RestClient.create("http://localhost:" + port);
    }

    JsonNode call(String method, String path, String json, int expected) {
        var spec = http.method(HttpMethod.valueOf(method)).uri(path)
                .header("Authorization", "Bearer " + TestJwt.token("fleet", "fleet-manager"));
        if (json != null) spec.contentType(MediaType.APPLICATION_JSON).body(json);
        return spec
                .exchange((req, res) -> {
                    assertThat(res.getStatusCode().value()).as(method + " " + path).isEqualTo(expected);
                    String text = new String(res.getBody().readAllBytes());
                    return text.isBlank() ? null : JSON.readTree(text);
                });
    }

    @Test
    void leaseFromBeforeThisChange() {
        JsonNode leased = call("GET", "/api/fleet/vehicles/" + LEASED, null, 200);
        assertThat(leased.get("status").asString()).isEqualTo("LEASED");
        assertThat(leased.has("leaseStartDate")).as("leaseStartDate field present").isTrue();
        assertThat(leased.get("leaseStartDate").isNull()).isTrue();
        assertThat(jdbc.queryForObject("select lease_start_km from vehicle where id = ?", Integer.class, LEASED))
                .isEqualTo(4200);

        assertThat(jdbc.queryForObject("select lease_prior_km from vehicle where id = ?", Integer.class, LEASED))
                .as("carried km of a lease from before the swap").isZero();
        assertThat(jdbc.queryForObject("select lease_prior_km from vehicle where id = ?", Integer.class, IN_STOCK))
                .isNull();

        JsonNode inStock = call("GET", "/api/fleet/vehicles/" + IN_STOCK, null, 200);
        assertThat(inStock.get("leaseStartDate").isNull()).isTrue();
        assertThat(jdbc.queryForObject("select lease_start_km from vehicle where id = ?", Integer.class, IN_STOCK))
                .isNull();

        // Any date is accepted: the clock says 2020, long before any contract could have started.
        JsonNode ret = call("POST", "/api/fleet/vehicles/" + LEASED + "/return",
                "{\"version\":%d,\"odometerKm\":5000,\"damages\":[]}".formatted(leased.get("version").asLong()), 201);
        assertThat(ret.get("startKm").asInt()).isEqualTo(4200);
        assertThat(ret.get("kmDriven").asInt()).isEqualTo(800);
        assertThat(ret.get("priorKm").asInt()).isZero();
        assertThat(ret.get("contractId").asString()).isEqualTo(HOLDER.toString());
    }
}
