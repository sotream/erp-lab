package lab.erp.billing.invoice;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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

/**
 * Writes the credited installment 1 detail (PAID by 326.99, one credit note of 10.32 with its reason, creditable 316.67,
 * contract credit balance 10.32) to frontend/fixtures. Runs only with ERP_WRITE_FIXTURES=1; then run prettier.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteCreditedFixtureTest {

    static final UUID ID = UUID.fromString("5c1f7a3e-9d24-4b68-a0e5-3f8b2c6d1e97");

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

    /** Reachable state: fees 10.32 by the run of 2027-02-04, 326.99 paid the same day, a credit note of 10.32 on 2027-02-05. */
    @Test
    void writeCreditedInvoice() throws Exception {
        if (jdbc.queryForObject("select to_regclass('credit_note') is not null", Boolean.class)) {
            jdbc.update("delete from credit_note where invoice_id = ?", ID);
        }
        jdbc.update("delete from invoice_payment where invoice_id = ?", ID);
        jdbc.update("delete from late_fee where invoice_id = ?", ID);
        jdbc.update("delete from invoice where id = ?", ID);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, issue_date, "
                + "due_date, amount, status, issued_on, created_at, version) values (?, '2e9a4c71-6b3d-4f58-8a10-d7c5e3b9f264', "
                + "'7d2a9e44-1b8c-4f6e-a3d5-9c0e1f2b3a46', 'Nordlicht Logistik GmbH', 1, 48, date '2027-01-18', "
                + "date '2027-02-01', 316.67, 'ISSUED', date '2027-01-18', timestamptz '2027-01-18 00:05:00+01', 0)", ID);
        setClock("2027-02-04T10:30:00Z");
        job.run(LocalDate.parse("2027-02-04"));

        var client = RestClient.create("http://localhost:" + port);
        String auth = "Bearer " + TestJwt.token("accountant", "accountant");
        client.post().uri("/api/billing/invoices/" + ID + "/payments").header("Authorization", auth)
                .header("Content-Type", "application/json")
                .body("{\"amount\":\"326.99\",\"paidOn\":\"2027-02-04\",\"version\":" + version() + "}")
                .retrieve().toBodilessEntity();
        setClock("2027-02-05T10:30:00Z");
        client.post().uri("/api/billing/invoices/" + ID + "/credit-notes").header("Authorization", auth)
                .header("Content-Type", "application/json")
                .body("{\"amount\":\"10.32\",\"reason\":\"Bank transfer delayed by the bank\",\"version\":" + version() + "}")
                .retrieve().toBodilessEntity();
        String body = client.get().uri("/api/billing/invoices/" + ID).header("Authorization", auth)
                .retrieve().body(String.class);
        org.assertj.core.api.Assertions.assertThat(body).contains("\"creditable\":\"316.67\"", "\"creditBalance\":\"10.32\"",
                "Bank transfer delayed by the bank", "\"credited\":\"10.32\"");
        Path out = Path.of("../../frontend/fixtures/invoice-credited.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, body);
    }

    static void setClock(String instant) {
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), Instant.parse(instant)));
    }

    long version() {
        return jdbc.queryForObject("select version from invoice where id = ?", Long.class, ID);
    }
}
