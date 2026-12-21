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

/** Writes the worked-example buyout invoice details (7479.97 in the window, 7305.56 ten days after the end) to frontend/fixtures. Runs only with ERP_WRITE_FIXTURES=1; then run prettier. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteBuyoutFixtureTest {

    static final UUID ID = UUID.fromString("e4a7c1d8-3f92-4b60-8a15-7d0c2b9e6f43");
    static final UUID LATE_ID = UUID.fromString("a8d3f5b2-1c74-4e96-b0a9-5e2d7c4f1b68");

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
    void writeBuyoutInvoices() throws Exception {
        jdbc.update("delete from invoice where id in (?, ?)", ID, LATE_ID);
        String head = "insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, due_date, amount, "
                + "status, issued_on, created_at, version, buyout_date, residual_value, installments_voided, remaining_principal, "
                + "contract_end, days_late, monthly_payment, late_return_charge) values (?, ?, "
                + "'7d2a9e44-1b8c-4f6e-a3d5-9c0e1f2b3a46', 'Nordlicht Logistik GmbH', 'BUYOUT', ";
        jdbc.update(head + "date '2030-12-10', date '2030-12-24', 7479.97, 'ISSUED', date '2030-12-10', "
                + "timestamptz '2030-12-10 10:00:03+01', 0, date '2030-12-10', 7200.00, 1, 279.97, null, null, null, null)", ID,
                UUID.fromString("0b4e6d2a-3c9f-4e8a-b1d7-2f5a9c7e4d31"));
        jdbc.update(head + "date '2031-01-11', date '2031-01-25', 7305.56, 'ISSUED', date '2031-01-11', "
                + "timestamptz '2031-01-11 10:00:03+01', 0, date '2031-01-11', 7200.00, null, null, date '2031-01-01', 10, 316.67, 105.56)",
                LATE_ID, UUID.fromString("c2f8a6d4-9b13-4d57-8e0c-1a7b3e5f9d20"));
        write(ID, "invoice-buyout.json");
        write(LATE_ID, "invoice-buyout-late.json");
    }

    private void write(UUID id, String file) throws Exception {
        String body = RestClient.create("http://localhost:" + port).get().uri("/api/billing/invoices/" + id)
                .header("Authorization", "Bearer " + TestJwt.token("accountant", "accountant"))
                .retrieve().body(String.class);
        Path out = Path.of("../../frontend/fixtures/" + file);
        Files.createDirectories(out.getParent());
        Files.writeString(out, body);
    }
}
