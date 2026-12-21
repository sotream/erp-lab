package lab.erp.billing.invoice;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import lab.erp.billing.SettableClockConfig;
import lab.erp.billing.TestcontainersConfiguration;
import lab.erp.billing.security.TestJwt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/** Writes the final invoice detail after a billed swap (kmExcessBilled 1250) to frontend/fixtures. Runs only with ERP_WRITE_FIXTURES=1; then run prettier. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteFinalAfterSwapFixtureTest {

    static final UUID CONTRACT = UUID.fromString("0b4e6d2a-3c9f-4e8a-b1d7-2f5a9c7e4d31");
    static final UUID ID = UUID.fromString("5c1e7a93-6b2d-4f48-8e0a-d4a39b7c2e16");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("CONTRACT_SERVICE_URL", () -> "http://localhost:1");
        r.add("KEYCLOAK_INTERNAL_URL", () -> "http://localhost:1");
        r.add("KEYCLOAK_PUBLIC_URL", () -> "http://localhost:8180");
        r.add("ERP_BILLING_CLIENT_SECRET", () -> "test-billing-secret");
        r.add("erp.billing.job.cron", () -> "-");
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    @Test
    void writeFinalAfterSwap() throws Exception {
        jdbc.update("delete from invoice_damage where invoice_id in (select id from invoice where contract_id = ? and kind = 'FINAL')", CONTRACT);
        jdbc.update("delete from invoice where contract_id = ? and kind = 'FINAL'", CONTRACT);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, due_date, amount, "
                + "status, issued_on, created_at, version, return_id, return_date, months_of_use, km_per_year, km_allowance, "
                + "km_driven, km_excess, excess_charge, km_excess_billed) values (?, ?, "
                + "'7d2a9e44-1b8c-4f6e-a3d5-9c0e1f2b3a46', 'Nordlicht Logistik GmbH', 'FINAL', date '2027-08-15', "
                + "date '2027-08-29', 37.50, 'ISSUED', date '2027-08-15', timestamptz '2027-08-15 14:20:03+02', 0, "
                + "'4a9f2c61-7d3e-4b85-a0c4-6e1b8d5f3a97', date '2027-08-15', 8, 15000, 10000, 11500, 250, 37.50, 1250)", ID, CONTRACT);

        String body = RestClient.create("http://localhost:" + port).get().uri("/api/billing/invoices/" + ID)
                .header("Authorization", "Bearer " + TestJwt.token("accountant", "accountant"))
                .retrieve().body(String.class);
        Path out = Path.of("../../frontend/fixtures/invoice-final-after-swap.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, body);
        jdbc.update("delete from invoice where id = ?", ID);
    }
}
