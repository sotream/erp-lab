package lab.erp.billing.invoice;

import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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

/** Writes a partly waived overdue invoice detail (fees 10.32, paid 320.00, waived 6.99, PAID) to frontend/fixtures. Runs only with ERP_WRITE_FIXTURES=1; then run prettier. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteWaivedFixtureTest {

    static final UUID ID = UUID.fromString("8e3b5d17-2a64-4c90-b7f1-6d0a4e92c385");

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
    @Autowired BillingJob job;

    /** Reachable state: the job charges 10.32 by 2027-02-04, 320.00 is paid (6.99 outstanding), the waiver takes the 6.99. */
    @Test
    void writeWaivedInvoice() throws Exception {
        jdbc.update("delete from invoice_payment where invoice_id = ?", ID);
        jdbc.update("delete from late_fee where invoice_id = ?", ID);
        jdbc.update("delete from invoice where id = ?", ID);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, issue_date, "
                + "due_date, amount, status, issued_on, created_at, version) values (?, '0b4e6d2a-3c9f-4e8a-b1d7-2f5a9c7e4d31', "
                + "'7d2a9e44-1b8c-4f6e-a3d5-9c0e1f2b3a46', 'Nordlicht Logistik GmbH', 1, 48, date '2027-01-18', "
                + "date '2027-02-01', 316.67, 'ISSUED', date '2027-01-18', timestamptz '2027-01-18 00:05:00+01', 0)", ID);
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), Instant.parse("2027-02-04T10:30:00Z")));
        job.run(LocalDate.parse("2027-02-04"));

        var client = RestClient.create("http://localhost:" + port);
        String auth = "Bearer " + TestJwt.token("accountant", "accountant");
        client.post().uri("/api/billing/invoices/" + ID + "/payments").header("Authorization", auth)
                .header("Content-Type", "application/json")
                .body("{\"amount\":\"320.00\",\"paidOn\":\"2027-02-04\",\"version\":" + version() + "}")
                .retrieve().toBodilessEntity();
        client.post().uri("/api/billing/invoices/" + ID + "/fee-waiver").header("Authorization", auth)
                .header("Content-Type", "application/json")
                .body("{\"reason\":\"Bank transfer delayed by the bank\",\"version\":" + version() + "}")
                .retrieve().toBodilessEntity();
        String body = client.get().uri("/api/billing/invoices/" + ID).header("Authorization", auth)
                .retrieve().body(String.class);
        Path out = Path.of("../../frontend/fixtures/invoice-waived.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, body);
    }

    long version() {
        return jdbc.queryForObject("select version from invoice where id = ?", Long.class, ID);
    }
}
