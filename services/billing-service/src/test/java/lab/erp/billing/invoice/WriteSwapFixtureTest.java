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

/** Writes the worked-example swap invoice detail (607.50, 1250 excess km, one damage line) to frontend/fixtures. Runs only with ERP_WRITE_FIXTURES=1; then run prettier. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteSwapFixtureTest {

    static final UUID CONTRACT = UUID.fromString("0f8e6a4c-2b7d-4c61-8d35-1a9b3c5d7e21");
    static final UUID ID = UUID.fromString("a82f4d17-9c3e-4b60-8d15-7e0b6c2a9f48");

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
    void writeSwap() throws Exception {
        jdbc.update("delete from invoice_damage where invoice_id in (select id from invoice where contract_id = ? and kind = 'SWAP')", CONTRACT);
        jdbc.update("delete from invoice where contract_id = ? and kind = 'SWAP'", CONTRACT);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, due_date, amount, "
                + "status, issued_on, created_at, version, swap_id, swap_date, months_of_use, km_per_year, km_allowance, "
                + "km_driven, km_excess, km_excess_billed, excess_charge) values (?, ?, "
                + "'7b74b510-2737-4ae1-b50f-12ac33e974f9', 'Olena Koval', 'SWAP', date '2027-05-10', "
                + "date '2027-05-24', 607.50, 'ISSUED', date '2027-05-10', timestamptz '2027-05-10 11:42:17+02', 0, "
                + "'a7c3e951-0b4d-4f26-8d7a-3e5b9c1f6d08', date '2027-05-10', 5, 15000, 6250, 7500, 1250, 0, 187.50)", ID, CONTRACT);
        jdbc.update("insert into invoice_damage (invoice_id, position, description, amount) values (?, 1, 'Dented door', 420.00)", ID);

        String body = RestClient.create("http://localhost:" + port).get().uri("/api/billing/invoices/" + ID)
                .header("Authorization", "Bearer " + TestJwt.token("accountant", "accountant"))
                .retrieve().body(String.class);
        Path out = Path.of("../../frontend/fixtures/invoice-swap.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, body);
        jdbc.update("delete from invoice_damage where invoice_id = ?", ID);
        jdbc.update("delete from invoice where id = ?", ID);
    }
}
