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
 * Writes frontend/fixtures/contract-buying-out.json and contract-bought-out.json (ids of docs/events). Runs only with
 * ERP_WRITE_FIXTURES=1; then run prettier. Deletes only its own rows.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, FixedClockConfig.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteBuyoutFixtureTest {

    static final UUID CONTRACT = UUID.fromString("0f8e6a4c-2b7d-4c61-8d35-1a9b3c5d7e21");
    static final UUID VEHICLE = UUID.fromString("c3a1f9d4-6e28-4b7a-9f10-84d2e6b0a5c7");
    static final UUID INVOICE = UUID.fromString("d5b2f8a1-4c70-4e93-86a1-7f3e9c0b2d64");
    static final UUID APPLICATION = UUID.fromString("dcc12525-e1f2-4ed8-a55c-beffb5a78bf8");
    static final UUID CUSTOMER = UUID.fromString("7b74b510-2737-4ae1-b50f-12ac33e974f9");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    @Test
    void writeBuyingOutAndBoughtOut() throws Exception {
        JsonNode quote = JsonMapper.builder().build()
                .readTree(Files.readString(Path.of("../../frontend/fixtures/quote-worked-example.json")));
        try {
            jdbc.update("insert into contract (id, application_id, customer_id, customer_name, vehicle_id, vin, make, model, "
                    + "list_price, term_months, down_payment, residual_percent, residual_value, km_per_year, annual_rate, "
                    + "monthly_payment, total_payments, total_interest, start_date, status, signed_by, signed_at, "
                    + "buyout_date, buyout_requested_by, buyout_requested_at, created_by, created_at, version) "
                    + "values (?, ?, ?, 'Olena Koval', ?, 'WVWZZZ1KZAW000001', 'Volkswagen', 'Golf', 24000.00, 48, "
                    + "4800.00, 30, 7200.00, 15000, 0.0590, 316.67, 15200.24, 3200.24, date '2027-01-01', 'BUYING_OUT', "
                    + "'sales', timestamptz '2026-12-15 10:00:00+00', date '2030-12-10', 'sales', "
                    + "timestamptz '2030-12-10 09:00:00+00', 'sales', timestamptz '2026-12-15 09:00:00+00', 4)",
                    CONTRACT, APPLICATION, CUSTOMER, VEHICLE);
            for (JsonNode r : quote.get("schedule")) {
                jdbc.update("insert into contract_schedule_row (contract_id, number, due_date, payment, interest, "
                        + "principal, balance) values (?, ?, ?::date, ?::numeric, ?::numeric, ?::numeric, ?::numeric)",
                        CONTRACT, r.get("number").asInt(), r.get("dueDate").asString(), r.get("payment").asString(),
                        r.get("interest").asString(), r.get("principal").asString(), r.get("balance").asString());
            }
            write("contract-buying-out.json");
            jdbc.update("update contract set status = 'CLOSED', closed_at = timestamptz '2030-12-10 09:00:30+00', "
                    + "final_invoice_id = ?, version = 5 where id = ?", INVOICE, CONTRACT);
            write("contract-bought-out.json");
        } finally {
            jdbc.update("delete from contract_schedule_row where contract_id = ?", CONTRACT);
            jdbc.update("delete from contract where id = ?", CONTRACT);
        }
    }

    void write(String name) throws Exception {
        String body = RestClient.create("http://localhost:" + port).get().uri("/api/contracts/" + CONTRACT)
                .header("Authorization", "Bearer " + TestJwt.token("sales", "sales")).retrieve().body(String.class);
        Path out = Path.of("../../frontend/fixtures/" + name);
        Files.createDirectories(out.getParent());
        Files.writeString(out, body);
    }
}
