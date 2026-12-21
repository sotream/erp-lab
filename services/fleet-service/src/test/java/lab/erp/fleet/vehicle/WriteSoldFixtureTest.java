package lab.erp.fleet.vehicle;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import lab.erp.fleet.TestcontainersConfiguration;
import lab.erp.fleet.security.TestJwt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

/** Writes a car sold for a buyout to frontend/fixtures. Runs only with ERP_WRITE_FIXTURES=1; then run prettier. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteSoldFixtureTest {

    static final UUID CONTRACT = UUID.fromString("0f8e6a4c-2b7d-4c61-8d35-1a9b3c5d7e21");
    static final UUID VEHICLE = UUID.fromString("9f5b3cc6-7a84-4ec1-9352-61be0a2f4c87");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    @Test
    void writeSoldVehicle() throws Exception {
        // only this test's own row, so a second run works and other tests' rows stay
        jdbc.update("delete from vehicle where id = ? or vin = 'WVWZZZ1KZ9W000009'", VEHICLE);
        jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version, created_at,"
                + " sold_contract_id, sold_on) values (?, 'WVWZZZ1KZ9W000009', 'Volkswagen', 'Golf', 2024, 24000.00,"
                + " 61250, 'SOLD', 4, timestamptz '2026-12-01 09:00:00+01', ?, date '2030-12-10')", VEHICLE, CONTRACT);

        RestClient http = RestClient.create("http://localhost:" + port);
        Path dir = Path.of("../../frontend/fixtures");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("vehicle-sold.json"), http.get().uri("/api/fleet/vehicles/" + VEHICLE)
                .header("Authorization", "Bearer " + TestJwt.token("fleet", "fleet-manager")).retrieve().body(String.class));
    }
}
