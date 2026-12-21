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

/** Writes an overdue invoice detail to frontend/fixtures. Runs only with ERP_WRITE_FIXTURES=1; then run prettier. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteFixtureTest {

    static final UUID ID = UUID.fromString("5b1c8f0e-6a1d-4c57-9a52-0d3f6f2b7e11");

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
    void writeOverdueInvoice() throws Exception {
        jdbc.update("delete from late_fee where invoice_id = ?", ID);
        jdbc.update("delete from invoice_payment where invoice_id = ?", ID);
        jdbc.update("delete from invoice where id = ?", ID);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, "
                + "issue_date, due_date, amount, late_fees, paid, status, issued_on, created_at, version) values "
                + "(?, '0b4e6d2a-3c9f-4e8a-b1d7-2f5a9c7e4d31', '7d2a9e44-1b8c-4f6e-a3d5-9c0e1f2b3a46', 'Nordlicht Logistik GmbH', "
                + "1, 48, date '2027-01-18', date '2027-02-01', 316.67, 10.32, 200.00, 'OVERDUE', date '2027-01-18', "
                + "timestamptz '2027-01-18 00:05:00+01', 3)", ID);
        jdbc.update("insert into late_fee (invoice_id, fee_date, kind, amount) values "
                + "(?, date '2027-02-02', 'ONE_OFF', 10.00), (?, date '2027-02-02', 'DAILY', 0.16), "
                + "(?, date '2027-02-03', 'DAILY', 0.16)", ID, ID, ID);
        jdbc.update("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at) values "
                + "('c1f3a8d2-5e47-4b69-8a0c-7d9e2b4f6a18', ?, 200.00, date '2027-02-03', 'accountant', "
                + "timestamptz '2027-02-03 10:15:00+01')", ID);

        String body = RestClient.create("http://localhost:" + port).get().uri("/api/billing/invoices/" + ID)
                .header("Authorization", "Bearer " + TestJwt.token("accountant", "accountant"))
                .retrieve().body(String.class);
        Path out = Path.of("../../frontend/fixtures/invoice-overdue.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, body);
    }
}
