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

/** Writes the worked-example return and its vehicle to frontend/fixtures. Runs only with ERP_WRITE_FIXTURES=1; then run prettier. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteFixtureTest {

    static final UUID VEHICLE = UUID.fromString("c3a1f9d4-6e28-4b7a-9f10-84d2e6b0a5c7");
    static final UUID CONTRACT = UUID.fromString("0f8e6a4c-2b7d-4c61-8d35-1a9b3c5d7e21");
    static final UUID RETURN = UUID.fromString("9a4e7c25-1d6b-4f38-b0a9-5e2c8d7f3b14");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    @Test
    void writeReturnAndReturningVehicle() throws Exception {
        jdbc.update("delete from vehicle_return_damage where return_id = ?", RETURN);
        jdbc.update("delete from vehicle_return where id = ?", RETURN);
        jdbc.update("delete from vehicle where id = ?", VEHICLE);
        jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version, created_at,"
                + " contract_id, lease_start_date, lease_start_km, lease_prior_km, lease_list_price) values (?, 'WVWZZZ1KZ9W000001', 'Volkswagen', 'Golf', 2024,"
                + " 28990.00, 11262, 'LEASED', 5, timestamptz '2026-12-01 09:00:00+01', ?, date '2027-01-01', 12, 0, 28990.00)",
                VEHICLE, CONTRACT);
        jdbc.update("insert into vehicle_return (id, vehicle_id, contract_id, return_date, start_km, odometer_km,"
                + " damages_total, status, recorded_by, recorded_at) values (?, ?, ?, date '2027-08-15', 12, 11262, 770.55,"
                + " 'RECORDED', 'fleet', timestamptz '2027-08-15 16:20:00+02')", RETURN, VEHICLE, CONTRACT);
        jdbc.update("insert into vehicle_return_damage (return_id, position, description, amount) values"
                + " (?, 0, 'Scratch on the rear bumper', 350.00), (?, 1, 'Cracked windscreen', 420.55)", RETURN, RETURN);

        RestClient http = RestClient.create("http://localhost:" + port);
        String token = "Bearer " + TestJwt.token("fleet", "fleet-manager");
        Path dir = Path.of("../../frontend/fixtures");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("vehicle-return.json"),
                http.get().uri("/api/fleet/returns/" + RETURN).header("Authorization", token).retrieve().body(String.class));
        Files.writeString(dir.resolve("vehicle-returning.json"),
                http.get().uri("/api/fleet/vehicles/" + VEHICLE).header("Authorization", token).retrieve().body(String.class));
    }
}
