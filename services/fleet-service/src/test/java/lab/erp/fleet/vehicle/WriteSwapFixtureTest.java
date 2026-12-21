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

/**
 * Writes the worked-example swap and a page of in-stock cars around its band to frontend/fixtures. Runs only with
 * ERP_WRITE_FIXTURES=1, alone on a fresh database; then run prettier.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteSwapFixtureTest {

    static final UUID CONTRACT = UUID.fromString("0f8e6a4c-2b7d-4c61-8d35-1a9b3c5d7e21");
    static final UUID OLD = UUID.fromString("c3a1f9d4-6e28-4b7a-9f10-84d2e6b0a5c7");
    static final UUID NEW = UUID.fromString("4f6b2d80-a1c3-4e57-b9d4-7c0e8a2f1b36");
    static final UUID SWAP = UUID.fromString("a7c3e951-0b4d-4f26-8d7a-3e5b9c1f6d08");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    void vehicle(UUID id, String vin, String price, int km, String status, String created) {
        jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version, created_at)"
                + " values (?, ?, 'Volkswagen', 'Golf', 2024, ?::numeric, ?, ?, 0, timestamptz '" + created + "')",
                id, vin, price, km, status);
    }

    @Test
    void writeSwapAndInStockList() throws Exception {
        // only this test's own rows, so a second run works and other tests' rows stay
        jdbc.update("delete from vehicle_swap_damage where swap_id = ?", SWAP);
        jdbc.update("delete from vehicle_swap where id = ?", SWAP);
        jdbc.update("delete from vehicle_return_damage where return_id in (select id from vehicle_return where vehicle_id in (?, ?))", OLD, NEW);
        jdbc.update("delete from vehicle_return where vehicle_id in (?, ?)", OLD, NEW);
        jdbc.update("delete from vehicle where id in (?, ?) or vin in ('WVWZZZ1JZXW000124', 'WVWZZZ1JZXW000125',"
                + " 'WVWZZZ1JZXW000126', 'WVWZZZ1JZXW000127')", OLD, NEW);
        vehicle(OLD, "WVWZZZ1KZ9W000001", "24000.00", 7512, "IN_SERVICE", "2026-12-01 09:00:00+01");
        vehicle(NEW, "WVWZZZ1JZXW000123", "25500.00", 300, "IN_STOCK", "2026-12-02 09:00:00+01");
        vehicle(UUID.fromString("5b1d9e72-3c40-4a86-9f1e-2d7a6c8b0e43"), "WVWZZZ1JZXW000124", "21600.00", 150, "IN_STOCK",
                "2026-12-03 09:00:00+01");
        vehicle(UUID.fromString("6c2e0f83-4d51-4b97-a02f-3e8b7d9c1f54"), "WVWZZZ1JZXW000125", "23200.00", 90, "IN_STOCK",
                "2026-12-04 09:00:00+01");
        vehicle(UUID.fromString("7d3f1a94-5e62-4ca8-b130-4f9c8e0d2a65"), "WVWZZZ1JZXW000126", "26400.00", 410, "IN_STOCK",
                "2026-12-05 09:00:00+01");
        vehicle(UUID.fromString("8e4a2ba5-6f73-4db9-8241-50ad9f1e3b76"), "WVWZZZ1JZXW000127", "27800.00", 60, "IN_STOCK",
                "2026-12-06 09:00:00+01");
        jdbc.update("insert into vehicle_swap (id, contract_id, old_vehicle_id, new_vehicle_id, swap_date, start_km,"
                + " odometer_km, prior_km, new_start_km, damages_total, old_vehicle_status, recorded_by, recorded_at)"
                + " values (?, ?, ?, ?, date '2027-05-10', 12, 7512, 0, 300, 420.00, 'IN_SERVICE', 'fleet',"
                + " timestamptz '2027-05-10 11:15:00+02')", SWAP, CONTRACT, OLD, NEW);
        jdbc.update("insert into vehicle_swap_damage (swap_id, position, description, amount) values (?, 0, 'Dented door', 420.00)",
                SWAP);

        RestClient http = RestClient.create("http://localhost:" + port);
        String token = "Bearer " + TestJwt.token("fleet", "fleet-manager");
        Path dir = Path.of("../../frontend/fixtures");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("vehicle-swap.json"),
                http.get().uri("/api/fleet/swaps/" + SWAP).header("Authorization", token).retrieve().body(String.class));
        Files.writeString(dir.resolve("vehicle-in-stock-list.json"),
                http.get().uri("/api/fleet/vehicles?status=IN_STOCK&minListPrice=21600.00&maxListPrice=26400.00&size=100")
                        .header("Authorization", token).retrieve().body(String.class));
    }
}
