package lab.erp.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import lab.erp.billing.SettableClockConfig;
import lab.erp.billing.TestcontainersConfiguration;
import lab.erp.billing.security.TestJwt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Scenario "Overdue invoices" of add-observability (specs/observability, design D8): three OVERDUE invoices made by
 * the job with the settable clock, {@code erp_invoices_overdue} is 3, and 2 after one is paid through the API.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMetrics
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class OverdueGaugeTests {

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

    final HttpClient http = HttpClient.newHttpClient();
    Instant clockAtStart;

    @BeforeEach
    void clean() {
        clockAtStart = SettableClockConfig.CLOCK.instant();
        jdbc.update("delete from late_fee");
        jdbc.update("delete from invoice_payment");
        jdbc.update("delete from invoice");
    }

    @AfterEach
    void restore() {
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), clockAtStart));
    }

    String send(HttpRequest.Builder b) throws Exception {
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(r.body()).isBetween(200, 299);
        return r.body();
    }

    /** The value of the one {@code erp_invoices_overdue} series, empty when the gauge is not exposed. */
    Optional<Double> overdueGauge() throws Exception {
        String text = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/prometheus")));
        var m = Pattern.compile("(?m)^erp_invoices_overdue(\\{[^}]*})? (\\S+)$").matcher(text);
        return m.find() ? Optional.of(Double.parseDouble(m.group(2))) : Optional.empty();
    }

    UUID issued(String due) {
        UUID id = UUID.randomUUID();
        LocalDate dueDate = LocalDate.parse(due);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, "
                + "issue_date, due_date, amount, status, issued_on, created_at, version) "
                + "values (?, ?, ?, 'Job Leasing GmbH', 1, 1, ?, ?, 316.67, 'ISSUED', ?, now(), 0)",
                id, UUID.randomUUID(), UUID.randomUUID(), dueDate.minusDays(14), dueDate, dueDate.minusDays(14));
        return id;
    }

    @Test
    void overdueInvoices() throws Exception {
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), Instant.parse("2027-02-02T10:00:00Z")));
        UUID first = issued("2027-02-01");
        issued("2027-02-01");
        issued("2027-02-01");
        job.run(LocalDate.parse("2027-02-02"));
        assertThat(jdbc.queryForObject("select count(*) from invoice where status = 'OVERDUE'", Integer.class))
                .isEqualTo(3);

        assertThat(overdueGauge()).as("erp_invoices_overdue exposed").contains(3.0);

        BigDecimal outstanding = jdbc.queryForObject(
                "select amount + late_fees - paid from invoice where id = ?", BigDecimal.class, first);
        long version = jdbc.queryForObject("select version from invoice where id = ?", Long.class, first);
        send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/billing/invoices/" + first + "/payments"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + TestJwt.token("accountant", "accountant"))
                .POST(HttpRequest.BodyPublishers.ofString("{\"amount\":" + outstanding.toPlainString()
                        + ",\"paidOn\":\"2027-02-02\",\"version\":" + version + "}")));

        assertThat(overdueGauge()).as("erp_invoices_overdue exposed").contains(2.0);
    }
}
