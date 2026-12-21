package lab.erp.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lab.erp.billing.SettableClockConfig;
import lab.erp.billing.TestcontainersConfiguration;
import lab.erp.billing.security.TestJwt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Swap invoices seeded with SQL (V9 columns, design D8), then the job, the payment, waiver and credit-note API and the
 * find API: swap-invoice "Late fees on a swap invoice" and "Waiver and credit note keep the km", billing "Swap invoice
 * detail", "Swap invoice in the contract's list" and the final invoice's {@code kmExcessBilled}. The cron is off.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class SwapInvoiceStoredTests {

    static final JsonMapper JSON = JsonMapper.builder().build();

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
        setClock("2027-05-25T10:00:00Z");
        jdbc.update("delete from credit_note");
        jdbc.update("delete from late_fee");
        jdbc.update("delete from invoice_payment");
        jdbc.update("delete from invoice_damage");
        jdbc.update("delete from invoice");
    }

    @AfterEach
    void restore() {
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), clockAtStart));
    }

    static void setClock(String instant) {
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), Instant.parse(instant)));
    }

    static LocalDate d(String s) { return LocalDate.parse(s); }

    // ---- seeding ----

    /** The worked-example swap invoice: 607.50, due 2027-05-24, 1250 excess km, one damage line of 420.00. */
    UUID seedSwap(UUID contract, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, due_date, amount, status, "
                + "issued_on, created_at, version, swap_id, swap_date, months_of_use, km_per_year, km_allowance, km_driven, "
                + "km_excess, km_excess_billed, excess_charge) values (?, ?, ?, 'Swap Leasing GmbH', 'SWAP', date '2027-05-10', "
                + "date '2027-05-24', 607.50, ?, date '2027-05-10', now(), 0, ?, date '2027-05-10', 5, 15000, 6250, 7500, 1250, 0, 187.50)",
                id, contract, UUID.randomUUID(), status, UUID.randomUUID());
        jdbc.update("insert into invoice_damage (invoice_id, position, description, amount) values (?, 1, 'Dented door', 420.00)", id);
        return id;
    }

    UUID seedInstallment(UUID contract, int installment, String due, String status) {
        UUID id = UUID.randomUUID();
        LocalDate dueDate = d(due);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, installment, installments, "
                + "issue_date, due_date, amount, status, issued_on, created_at, version) "
                + "values (?, ?, ?, 'Swap Leasing GmbH', 'INSTALLMENT', ?, 48, ?, ?, 316.67, ?, ?, now(), 0)",
                id, contract, UUID.randomUUID(), installment, dueDate.minusDays(14), dueDate, status,
                status.equals("SCHEDULED") ? null : dueDate.minusDays(14));
        return id;
    }

    Object col(UUID id, String column) { return jdbc.queryForMap("select * from invoice where id = ?", id).get(column); }

    // ---- http ----

    record Resp(int status, JsonNode body, String raw) {}

    Resp call(String method, String path, String json) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json))
                    .header("Authorization", "Bearer " + TestJwt.token("accountant", "accountant"));
            if (json != null) b.header("Content-Type", "application/json");
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Resp(r.statusCode(), r.body() == null || r.body().isBlank() ? null : JSON.readTree(r.body()), r.body());
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    long version(UUID id) { return call("GET", "/api/billing/invoices/" + id, null).body().path("version").asLong(); }

    // ---- Late fees on a swap invoice ----

    @Test
    void lateFeesOnASwapInvoice() {
        UUID id = seedSwap(UUID.randomUUID(), "ISSUED");
        job.run(d("2027-05-25"));

        assertThat(col(id, "status")).isEqualTo("OVERDUE");
        assertThat(jdbc.queryForList("select kind, amount from late_fee where invoice_id = ? and kind = 'ONE_OFF'", id)).hasSize(1);

        job.run(d("2029-01-01"));
        assertThat((BigDecimal) col(id, "late_fees")).isEqualByComparingTo("60.75"); // cap 10 % of 607.50
    }

    // ---- Waiver and credit note keep the km ----

    @Test
    void waiverAndCreditNoteKeepTheKm() {
        UUID id = seedSwap(UUID.randomUUID(), "ISSUED");
        job.run(d("2027-05-25"));

        Resp waived = call("POST", "/api/billing/invoices/" + id + "/fee-waiver",
                "{\"reason\":\"Goodwill\",\"version\":" + version(id) + "}");
        assertThat(waived.status()).as(waived.raw()).isEqualTo(200);

        Resp paid = call("POST", "/api/billing/invoices/" + id + "/payments",
                "{\"amount\":607.50,\"paidOn\":\"2027-05-25\",\"version\":" + version(id) + "}");
        assertThat(paid.status()).as(paid.raw()).isEqualTo(201);
        assertThat(col(id, "status")).isEqualTo("PAID");

        Resp credit = call("POST", "/api/billing/invoices/" + id + "/credit-notes",
                "{\"amount\":100.00,\"reason\":\"Goodwill\",\"version\":" + version(id) + "}");
        assertThat(credit.status()).as(credit.raw()).isEqualTo(201);

        assertThat(col(id, "km_excess")).isEqualTo(1250);
        assertThat(col(id, "km_excess_billed")).isEqualTo(0);
        assertThat((BigDecimal) col(id, "credited")).isEqualByComparingTo("100.00");
        assertThat((BigDecimal) col(id, "fees_waived")).isGreaterThan(BigDecimal.ZERO);
    }

    // ---- Find invoices ----

    @Test
    void swapInvoiceDetail() {
        UUID id = seedSwap(UUID.randomUUID(), "ISSUED");
        Resp r = call("GET", "/api/billing/invoices/" + id, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        JsonNode b = r.body();
        assertThat(b.path("kind").asString()).isEqualTo("SWAP");
        assertThat(b.path("installment").isNull() || b.path("installment").isMissingNode()).isTrue();
        assertThat(b.path("installments").isNull() || b.path("installments").isMissingNode()).isTrue();
        assertThat(b.path("amount").asString()).isEqualTo("607.50");
        JsonNode s = b.path("swap");
        assertThat(s.path("swapId").asString()).isEqualTo(jdbc.queryForObject("select swap_id from invoice where id = ?", UUID.class, id).toString());
        assertThat(s.path("swapDate").asString()).isEqualTo("2027-05-10");
        assertThat(s.path("monthsOfUse").asInt()).isEqualTo(5);
        assertThat(s.path("kmPerYear").asInt()).isEqualTo(15000);
        assertThat(s.path("kmAllowance").asInt()).isEqualTo(6250);
        assertThat(s.path("kmDriven").asInt()).isEqualTo(7500);
        assertThat(s.path("kmExcessBilled").isNumber()).as("a number, also 0").isTrue();
        assertThat(s.path("kmExcessBilled").asInt()).isEqualTo(0);
        assertThat(s.path("kmExcess").asInt()).isEqualTo(1250);
        assertThat(s.path("ratePerKm").asString()).isEqualTo("0.15");
        assertThat(s.path("excessCharge").asString()).isEqualTo("187.50");
        assertThat(s.path("damages").size()).isEqualTo(1);
        assertThat(s.path("damages").get(0).path("description").asString()).isEqualTo("Dented door");
        assertThat(s.path("damages").get(0).path("amount").asString()).isEqualTo("420.00");
        assertThat(s.path("damagesTotal").asString()).isEqualTo("420.00");
    }

    @Test
    void swapInvoiceInTheContractsList() {
        UUID contract = UUID.randomUUID();
        seedInstallment(contract, 4, "2027-05-01", "PAID");
        seedSwap(contract, "ISSUED");
        seedInstallment(contract, 5, "2027-06-01", "ISSUED");
        Resp r = call("GET", "/api/billing/invoices?contractId=" + contract, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        List<String> kinds = new ArrayList<>(), dues = new ArrayList<>();
        r.body().path("items").forEach(i -> {
            kinds.add(i.path("kind").asString());
            dues.add(i.path("dueDate").asString());
        });
        assertThat(kinds).containsExactly("INSTALLMENT", "SWAP", "INSTALLMENT");
        assertThat(dues).containsExactly("2027-05-01", "2027-05-24", "2027-06-01");
        assertThat(r.body().path("total").asInt()).isEqualTo(3);
    }

    // ---- final.kmExcessBilled ----

    UUID seedFinal(Integer kmExcessBilled) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, due_date, amount, status, "
                + "issued_on, created_at, version, return_id, return_date, months_of_use, km_per_year, km_allowance, km_driven, "
                + "km_excess, excess_charge, km_excess_billed) values (?, ?, ?, 'Swap Leasing GmbH', 'FINAL', date '2027-08-15', "
                + "date '2027-08-29', 37.50, 'ISSUED', date '2027-08-15', now(), 0, ?, date '2027-08-15', 8, 15000, 10000, 11500, 250, "
                + "37.50, ?)", id, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), kmExcessBilled);
        return id;
    }

    @Test
    void finalInvoiceAfterASwapShowsKmExcessBilled() {
        Resp r = call("GET", "/api/billing/invoices/" + seedFinal(1250), null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        JsonNode f = r.body().path("final");
        assertThat(f.path("kmDriven").asInt()).isEqualTo(11500);
        assertThat(f.path("kmExcess").asInt()).isEqualTo(250);
        assertThat(f.path("kmExcessBilled").asInt()).isEqualTo(1250);
        assertThat(f.path("excessCharge").asString()).isEqualTo("37.50");
    }

    @Test
    void finalInvoiceWithoutSwapInvoicesHasNoKmExcessBilled() {
        Resp r = call("GET", "/api/billing/invoices/" + seedFinal(null), null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("final").has("kmExcessBilled")).as("omitted, not null").isFalse();
        assertThat(r.body().path("final").path("kmExcess").asInt()).isEqualTo(250);
    }
}
