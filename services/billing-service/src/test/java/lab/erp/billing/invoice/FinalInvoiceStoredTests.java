package lab.erp.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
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
 * Final invoices seeded with SQL (V2 columns, design D7), then the job, the payment API and the find API:
 * `final-invoice` "Late fees on the final invoice", "Nothing to charge" (payment 409), "Void races the job", and
 * `billing` "Find invoices" (kind, final detail, list). The cron is off; the job is called with a business date.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class FinalInvoiceStoredTests {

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
    @Autowired DataSource dataSource;
    @Autowired BillingJob job;

    final HttpClient http = HttpClient.newHttpClient();
    final ExecutorService threads = Executors.newCachedThreadPool();
    Instant clockAtStart;

    @BeforeEach
    void clean() {
        clockAtStart = SettableClockConfig.CLOCK.instant();
        setClock("2027-08-30T10:00:00Z");
        jdbc.update("delete from late_fee");
        jdbc.update("delete from invoice_payment");
        jdbc.update("delete from invoice_damage");
        jdbc.update("delete from invoice");
    }

    @AfterEach
    void restore() {
        threads.shutdownNow();
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), clockAtStart));
    }

    static void setClock(String instant) {
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), Instant.parse(instant)));
    }

    static LocalDate d(String s) { return LocalDate.parse(s); }

    // ---- seeding ----

    /** A FINAL invoice (due {@code due}, issued 14 days before) with the excess part of the worked example. */
    UUID seedFinal(UUID contract, String amount, String due, String status) {
        UUID id = UUID.randomUUID();
        LocalDate dueDate = d(due);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, installment, installments, "
                + "issue_date, due_date, amount, status, issued_on, created_at, version, return_id, return_date, "
                + "months_of_use, km_per_year, km_allowance, km_driven, km_excess, excess_charge) "
                + "values (?, ?, ?, 'Return Leasing GmbH', 'FINAL', null, null, ?, ?, ?, ?, ?, now(), 0, ?, date '2027-08-15', "
                + "8, 15000, 10000, 11250, 1250, 187.50)",
                id, contract, UUID.randomUUID(), dueDate.minusDays(14), dueDate, new BigDecimal(amount), status,
                dueDate.minusDays(14), UUID.randomUUID());
        return id;
    }

    /** The three early-termination columns of the worked example (V7, design D7) on a seeded FINAL invoice. */
    UUID seedEarlyTermination(UUID id) {
        jdbc.update("update invoice set installments_voided = 41, remaining_principal = 10420.98, termination_penalty = 312.63 "
                + "where id = ?", id);
        return id;
    }

    void damage(UUID invoice, int position, String description, String amount) {
        jdbc.update("insert into invoice_damage (invoice_id, position, description, amount) values (?, ?, ?, ?)",
                invoice, position, description, new BigDecimal(amount));
    }

    UUID seedInstallment(UUID contract, int installment, String due, String status) {
        UUID id = UUID.randomUUID();
        LocalDate dueDate = d(due);
        LocalDate issue = dueDate.minusDays(14);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, installment, installments, "
                + "issue_date, due_date, amount, status, issued_on, created_at, version) "
                + "values (?, ?, ?, 'Return Leasing GmbH', 'INSTALLMENT', ?, 48, ?, ?, 316.67, ?, ?, now(), 0)",
                id, contract, UUID.randomUUID(), installment, issue, dueDate, status,
                status.equals("SCHEDULED") ? null : issue);
        return id;
    }

    Object col(UUID id, String column) { return jdbc.queryForMap("select * from invoice where id = ?", id).get(column); }

    List<String> fees(UUID id) {
        return jdbc.queryForList("select fee_date, kind, amount from late_fee where invoice_id = ? order by fee_date, kind desc", id)
                .stream().map(r -> r.get("fee_date") + " " + r.get("kind") + " " + ((BigDecimal) r.get("amount")).toPlainString()).toList();
    }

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

    // ---- Late fees on the final invoice ----

    @Test
    void finalInvoiceOverdue() {
        UUID id = seedEarlyTermination(seedFinal(UUID.randomUUID(), "11691.66", "2027-08-29", "ISSUED"));
        job.run(d("2027-08-30"));

        assertThat(col(id, "status")).isEqualTo("OVERDUE");
        assertThat(fees(id)).contains("2027-08-30 ONE_OFF 10.00");

        job.run(d("2028-06-01"));
        assertThat((BigDecimal) col(id, "late_fees")).isEqualByComparingTo("1169.17"); // cap 1169.166 half-even, payoff included
    }

    @Test
    void smallFinalInvoice() {
        UUID id = seedFinal(UUID.randomUUID(), "4.95", "2027-08-29", "ISSUED");
        job.run(d("2027-08-30"));

        assertThat(col(id, "status")).isEqualTo("OVERDUE");
        assertThat(fees(id)).containsExactly("2027-08-30 ONE_OFF 0.50");
        assertThat((BigDecimal) col(id, "late_fees")).isEqualByComparingTo("0.50"); // cap 0.495 half-even
    }

    // ---- Nothing to charge ----

    @Test
    void paymentForAZeroFinalInvoiceGets409() {
        UUID id = seedFinal(UUID.randomUUID(), "0.00", "2027-08-29", "PAID");
        Resp r = call("POST", "/api/billing/invoices/" + id + "/payments",
                "{\"amount\":10.00,\"paidOn\":\"2027-08-30\",\"version\":0}");

        assertThat(r.status()).as(r.raw()).isEqualTo(409);
        assertThat(jdbc.queryForObject("select count(*) from invoice_payment where invoice_id = ?", Integer.class, id)).isZero();
    }

    // ---- Void races the job ----

    @Test
    void voidRacesTheJob() throws Exception {
        UUID contract = UUID.randomUUID();
        UUID eighth = seedInstallment(contract, 8, "2027-09-01", "SCHEDULED"); // issue date 2027-08-18
        UUID ninth = seedInstallment(contract, 9, "2027-10-01", "SCHEDULED");

        // the final invoice's void (design D7) commits after the job read installment 8 and before it issues it
        raceOnTheRow(eighth, "2027-08-18", c -> {
            try (var ps = c.prepareStatement("update invoice set status = 'VOID', version = version + 1 where contract_id = ? "
                    + "and kind = 'INSTALLMENT' and status = 'SCHEDULED' and due_date > date '2027-08-15'")) {
                ps.setObject(1, contract);
                ps.executeUpdate();
            }
        });

        assertThat(col(eighth, "status")).isEqualTo("VOID");
        assertThat(col(eighth, "issued_on")).isNull();
        assertThat(col(ninth, "status")).isEqualTo("VOID");
    }

    void raceOnTheRow(UUID invoiceId, String businessDate, ThrowingConsumer change) throws Exception {
        var locked = new CountDownLatch(1);
        var jobIsWaiting = new CountDownLatch(1);
        Future<?> second = threads.submit(() -> {
            try (Connection c = dataSource.getConnection()) {
                c.setAutoCommit(false);
                try (var ps = c.prepareStatement("select id from invoice where id = ? for update")) {
                    ps.setObject(1, invoiceId);
                    ps.executeQuery();
                }
                locked.countDown();
                assertThat(jobIsWaiting.await(30, TimeUnit.SECONDS)).as("the job never blocked on the row").isTrue();
                change.accept(c);
                c.commit();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
        Future<?> running = threads.submit(() -> job.run(d(businessDate)));
        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where wait_event_type = 'Lock' and datname = current_database()",
                    Integer.class) > 0);
        } finally {
            jobIsWaiting.countDown();
        }
        second.get(30, TimeUnit.SECONDS);
        running.get(30, TimeUnit.SECONDS);
    }

    interface ThrowingConsumer { void accept(Connection c) throws Exception; }

    // ---- Find invoices ----

    @Test
    void finalInvoiceDetail() {
        UUID id = seedFinal(UUID.randomUUID(), "958.05", "2027-08-29", "ISSUED");
        damage(id, 1, "Scratched rear bumper", "350.00");
        damage(id, 2, "Cracked windscreen", "420.55");
        Resp r = call("GET", "/api/billing/invoices/" + id, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        JsonNode b = r.body();
        assertThat(b.path("kind").asString()).isEqualTo("FINAL");
        assertThat(b.path("installment").isNull() || b.path("installment").isMissingNode()).isTrue();
        assertThat(b.path("installments").isNull() || b.path("installments").isMissingNode()).isTrue();
        assertThat(b.path("amount").asString()).isEqualTo("958.05");
        JsonNode f = b.path("final");
        assertThat(f.path("returnId").asString()).isNotBlank();
        assertThat(f.path("returnDate").asString()).isEqualTo("2027-08-15");
        assertThat(f.path("monthsOfUse").asInt()).isEqualTo(8);
        assertThat(f.path("kmPerYear").asInt()).isEqualTo(15000);
        assertThat(f.path("kmAllowance").asInt()).isEqualTo(10000);
        assertThat(f.path("kmDriven").asInt()).isEqualTo(11250);
        assertThat(f.path("kmExcess").asInt()).isEqualTo(1250);
        assertThat(f.path("ratePerKm").asString()).isEqualTo("0.15");
        assertThat(f.path("excessCharge").asString()).isEqualTo("187.50");
        assertThat(f.path("damages").size()).isEqualTo(2);
        assertThat(f.path("damages").get(0).path("description").asString()).isEqualTo("Scratched rear bumper");
        assertThat(f.path("damages").get(0).path("amount").asString()).isEqualTo("350.00");
        assertThat(f.path("damages").get(1).path("description").asString()).isEqualTo("Cracked windscreen");
        assertThat(f.path("damages").get(1).path("amount").asString()).isEqualTo("420.55");
        assertThat(f.path("damagesTotal").asString()).isEqualTo("770.55");
    }

    @Test
    void installmentDetailShowsItsKind() {
        UUID id = seedInstallment(UUID.randomUUID(), 1, "2027-02-01", "ISSUED");
        Resp r = call("GET", "/api/billing/invoices/" + id, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("kind").asString()).isEqualTo("INSTALLMENT");
        assertThat(r.body().path("installment").asInt()).isEqualTo(1);
    }

    @Test
    void finalInvoiceInTheContractsList() {
        UUID contract = UUID.randomUUID();
        seedInstallment(contract, 6, "2027-07-01", "PAID");
        seedInstallment(contract, 7, "2027-08-01", "ISSUED");
        seedFinal(contract, "958.05", "2027-08-29", "ISSUED");
        seedInstallment(contract, 8, "2027-09-01", "VOID");
        Resp r = call("GET", "/api/billing/invoices?contractId=" + contract, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        List<String> kinds = new ArrayList<>(), dues = new ArrayList<>();
        r.body().path("items").forEach(i -> {
            kinds.add(i.path("kind").asString());
            dues.add(i.path("dueDate").asString());
        });
        assertThat(kinds).containsExactly("INSTALLMENT", "INSTALLMENT", "FINAL", "INSTALLMENT");
        assertThat(dues).containsExactly("2027-07-01", "2027-08-01", "2027-08-29", "2027-09-01");
        assertThat(r.body().path("total").asInt()).isEqualTo(4);
    }

    // ---- Rent for a late return (V4 columns, design D8) ----

    /** A FINAL invoice of the worked-example contract returned 2031-01-11 with no excess and no damages: only the rent. */
    UUID seedLate(String amount, String monthly, int daysLate, String charge, String due, String status) {
        UUID id = seedFinal(UUID.randomUUID(), amount, due, status);
        jdbc.update("update invoice set return_date = date '2031-01-11', months_of_use = 49, km_allowance = 61250, km_driven = 0, "
                + "km_excess = 0, excess_charge = 0.00, contract_end = date '2031-01-01', days_late = ?, monthly_payment = ?, "
                + "late_return_charge = ? where id = ?", daysLate, new BigDecimal(monthly), new BigDecimal(charge), id);
        return id;
    }

    @Test
    void lateReturnInTheInvoiceDetail() {
        UUID id = seedLate("105.56", "316.67", 10, "105.56", "2031-01-25", "ISSUED");
        Resp r = call("GET", "/api/billing/invoices/" + id, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("amount").asString()).isEqualTo("105.56");
        assertThat(r.body().path("status").asString()).isEqualTo("ISSUED");
        JsonNode late = r.body().path("final").path("lateReturn");
        assertThat(late.path("contractEnd").asString()).isEqualTo("2031-01-01");
        assertThat(late.path("daysLate").asInt()).isEqualTo(10);
        assertThat(late.path("monthlyPayment").asString()).isEqualTo("316.67");
        assertThat(late.path("charge").asString()).isEqualTo("105.56");
    }

    @Test
    void rentThatRoundsToZeroInTheDetail() {
        UUID id = seedLate("10.00", "0.01", 1, "0.00", "2031-01-25", "ISSUED");
        Resp r = call("GET", "/api/billing/invoices/" + id, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        JsonNode late = r.body().path("final").path("lateReturn");
        assertThat(late.isMissingNode() || late.isNull()).as("lateReturn present").isFalse();
        assertThat(late.path("charge").asString()).isEqualTo("0.00");
        assertThat(late.path("daysLate").asInt()).isEqualTo(1);
    }

    @Test
    void noLateReturnInTheDetail() {
        UUID id = seedFinal(UUID.randomUUID(), "958.05", "2027-08-29", "ISSUED"); // on time or issued before V4: null columns
        Resp r = call("GET", "/api/billing/invoices/" + id, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("final").has("lateReturn")).as(r.raw()).isFalse();
        // red reason: the V4 columns must exist and stay null for such a row
        assertThat(jdbc.queryForList("select days_late, late_return_charge from invoice where id = ?", id)).hasSize(1);
    }

    @Test
    void capIncludesTheRent() {
        setClock("2031-01-26T10:00:00Z");
        UUID id = seedLate("105.56", "316.67", 10, "105.56", "2031-01-25", "ISSUED");
        job.run(d("2031-01-26"));

        assertThat(col(id, "status")).isEqualTo("OVERDUE");
        assertThat(fees(id)).contains("2031-01-26 ONE_OFF 10.00");

        job.run(d("2031-12-01"));
        assertThat((BigDecimal) col(id, "late_fees")).isEqualByComparingTo("10.56"); // cap 10.556 half-even
    }

    // ---- Early termination in the invoice detail (V7 columns, design D7 and D8) ----

    @Test
    void workedExampleDetail() {
        UUID id = seedEarlyTermination(seedFinal(UUID.randomUUID(), "11691.66", "2027-08-29", "ISSUED"));
        damage(id, 1, "Scratched rear bumper", "350.00");
        damage(id, 2, "Cracked windscreen", "420.55");
        Resp r = call("GET", "/api/billing/invoices/" + id, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("amount").asString()).isEqualTo("11691.66");
        JsonNode e = r.body().path("final").path("earlyTermination");
        assertThat(e.path("installmentsVoided").asInt()).isEqualTo(41);
        assertThat(e.path("remainingPrincipal").asString()).isEqualTo("10420.98");
        assertThat(e.path("penaltyRate").asString()).isEqualTo("0.03");
        assertThat(e.path("penalty").asString()).isEqualTo("312.63");
    }

    @Test
    void finalInvoiceFromBeforeTheChange() {
        UUID id = seedFinal(UUID.randomUUID(), "958.05", "2027-08-29", "ISSUED"); // null columns, as stored before V7
        Resp r = call("GET", "/api/billing/invoices/" + id, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("amount").asString()).isEqualTo("958.05");
        assertThat(r.body().path("final").has("earlyTermination")).as(r.raw()).isFalse();
        // red reason: the V7 columns must exist and stay null for such a row
        assertThat(jdbc.queryForList("select installments_voided, remaining_principal, termination_penalty from invoice where id = ?", id))
                .hasSize(1);
    }

    @Test
    void theListDoesNotCarryTheEarlyTermination() {
        UUID contract = UUID.randomUUID();
        seedEarlyTermination(seedFinal(contract, "11691.66", "2027-08-29", "ISSUED"));
        Resp r = call("GET", "/api/billing/invoices?contractId=" + contract, null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("items").size()).isEqualTo(1);
        assertThat(r.raw()).doesNotContain("earlyTermination").doesNotContain("10420.98");
    }

    @Test
    void voidedInstallmentCannotBePaid() {
        UUID contract = UUID.randomUUID();
        UUID fin = seedEarlyTermination(seedFinal(contract, "11691.66", "2027-08-29", "ISSUED"));
        UUID voided = seedInstallment(contract, 8, "2027-09-01", "VOID");
        Resp r = call("POST", "/api/billing/invoices/" + voided + "/payments",
                "{\"amount\":316.67,\"paidOn\":\"2027-08-30\",\"version\":0}");

        assertThat(r.status()).as(r.raw()).isEqualTo(409);
        assertThat(jdbc.queryForObject("select count(*) from invoice_payment where invoice_id = ?", Integer.class, voided)).isZero();
        assertThat((BigDecimal) col(fin, "remaining_principal")).isEqualByComparingTo("10420.98");
    }
}
