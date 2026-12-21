package lab.erp.contract.contract;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import lab.erp.contract.FixedClockConfig;
import lab.erp.contract.TestcontainersConfiguration;
import lab.erp.contract.security.TestJwt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the detail of a SIGNED contract with one swap to frontend/fixtures (ids of docs/events/VehicleSwapped.json).
 * Runs only with ERP_WRITE_FIXTURES=1; then run prettier. Deletes only its own rows.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, FixedClockConfig.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteSwapFixtureTest {

    static final UUID CONTRACT = UUID.fromString("0f8e6a4c-2b7d-4c61-8d35-1a9b3c5d7e21");
    static final UUID SWAP = UUID.fromString("a7c3e951-0b4d-4f26-8d7a-3e5b9c1f6d08");
    static final UUID OLD_VEHICLE = UUID.fromString("c3a1f9d4-6e28-4b7a-9f10-84d2e6b0a5c7");
    static final UUID NEW_VEHICLE = UUID.fromString("4f6b2d80-a1c3-4e57-b9d4-7c0e8a2f1b36");

    static final UUID APPLICATION = UUID.fromString("dcc12525-e1f2-4ed8-a55c-beffb5a78bf8");
    static final UUID CUSTOMER = UUID.fromString("7b74b510-2737-4ae1-b50f-12ac33e974f9");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    @Test
    void writeContractWithASwap() throws Exception {
        JsonNode quote = JsonMapper.builder().build()
                .readTree(Files.readString(Path.of("../../frontend/fixtures/quote-worked-example.json")));
        try {
            jdbc.update("insert into contract (id, application_id, customer_id, customer_name, vehicle_id, vin, make, model, "
                    + "list_price, term_months, down_payment, residual_percent, residual_value, km_per_year, annual_rate, "
                    + "monthly_payment, total_payments, total_interest, start_date, status, signed_by, signed_at, "
                    + "created_by, created_at, version) values (?, ?, ?, 'Olena Koval', ?, 'WVWZZZ1JZXW000123', 'Volkswagen', "
                    + "'Golf', 24000.00, 48, 4800.00, 30, 7200.00, 15000, 0.0590, 316.67, 15200.24, 3200.24, "
                    + "date '2027-01-01', 'SIGNED', 'sales', timestamptz '2026-12-15 10:00:00+00', 'sales', "
                    + "timestamptz '2026-12-15 09:00:00+00', 3)",
                    CONTRACT, APPLICATION, CUSTOMER, NEW_VEHICLE);
            for (JsonNode r : quote.get("schedule")) {
                jdbc.update("insert into contract_schedule_row (contract_id, number, due_date, payment, interest, "
                        + "principal, balance) values (?, ?, ?::date, ?::numeric, ?::numeric, ?::numeric, ?::numeric)",
                        CONTRACT, r.get("number").asInt(), r.get("dueDate").asString(), r.get("payment").asString(),
                        r.get("interest").asString(), r.get("principal").asString(), r.get("balance").asString());
            }
            jdbc.update("insert into contract_vehicle_swap (swap_id, contract_id, old_vehicle_id, old_vin, new_vehicle_id, "
                    + "new_vin, swap_date, odometer_km, new_start_km, swapped_at) values (?, ?, ?, 'WVWZZZ1KZAW000001', ?, "
                    + "'WVWZZZ1JZXW000123', date '2027-05-10', 7512, 300, timestamptz '2027-05-10 09:15:01+00')",
                    SWAP, CONTRACT, OLD_VEHICLE, NEW_VEHICLE);
            String body = RestClient.create("http://localhost:" + port).get().uri("/api/contracts/" + CONTRACT)
                    .header("Authorization", "Bearer " + TestJwt.token("sales", "sales")).retrieve().body(String.class);
            Path out = Path.of("../../frontend/fixtures/contract-swapped.json");
            Files.createDirectories(out.getParent());
            Files.writeString(out, body);
        } finally {
            jdbc.update("delete from contract_vehicle_swap where contract_id = ?", CONTRACT);
            jdbc.update("delete from contract_schedule_row where contract_id = ?", CONTRACT);
            jdbc.update("delete from contract where id = ?", CONTRACT);
        }
    }
}
