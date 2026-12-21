package lab.erp.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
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
 * Specs `fee-waiver`, and the changed `billing` ("Outstanding after a waiver") and `late-fees` scenarios.
 *
 * <p>POST /api/billing/invoices/{id}/fee-waiver {reason, version} answers 200 with the invoice detail (design D4).
 * Detail: {@code waiver {amount, waivedBy, waivedAt, reason?}}, {@code outstanding}, {@code lateFees}, {@code fees[]},
 * {@code version}. Seeding is by SQL on the V1 to V4 columns; waivers are only made through the endpoint, except in the
 * job race where the competing commit is the SQL of design D5 (V5 columns).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class FeeWaiverTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String NAME = "Acme Leasing AG";
    static final String REASON = "Customer Jane Doe in hospital";

    record Resp(int status, String contentType, String raw, JsonNode body) {}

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
        setClock("2027-02-04T10:00:00Z");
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

    // ---- http ----

    Resp call(String method, String path, String token, String json) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
            if (json != null) b.header("Content-Type", "application/json");
            if (token != null) b.header("Authorization", "Bearer " + token);
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            String raw = r.body();
            JsonNode body = null;
            try {
                if (raw != null && !raw.isBlank()) body = JSON.readTree(raw);
            } catch (RuntimeException ignored) {
                // not json
            }
            return new Resp(r.statusCode(), r.headers().firstValue("Content-Type").orElse(""), raw, body);
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    static String accountant() { return TestJwt.token("accountant", "accountant"); }

    static String json(String reason, long version) {
        return "{\"reason\":" + JSON.writeValueAsString(reason) + ",\"version\":" + version + "}";
    }

    Resp waive(UUID id, String token, String body) {
        return call("POST", "/api/billing/invoices/" + id + "/fee-waiver", token, body);
    }

    Resp waive(UUID id, String reason) { return waive(id, accountant(), json(reason, version(id))); }

    Resp pay(UUID id, String amount, String paidOn, long version) {
        return call("POST", "/api/billing/invoices/" + id + "/payments", accountant(),
                "{\"amount\":" + amount + ",\"paidOn\":\"" + paidOn + "\",\"version\":" + version + "}");
    }

    Resp get(UUID id, String token) { return call("GET", "/api/billing/invoices/" + id, token, null); }

    // ---- seeding and reading ----

    UUID seed(UUID contract, int installment, String amount, String due, String status) {
        UUID id = UUID.randomUUID();
        LocalDate dueDate = d(due);
        LocalDate issue = dueDate.minusDays(14);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, "
                + "issue_date, due_date, amount, status, issued_on, created_at, version) "
                + "values (?, ?, ?, ?, ?, 48, ?, ?, ?, ?, ?, now(), 0)",
                id, contract, UUID.randomUUID(), NAME, installment, issue, dueDate, new BigDecimal(amount), status,
                status.equals("SCHEDULED") ? null : issue);
        return id;
    }

    /** Installment 1 of 48, 316.67, due 2027-02-01. */
    UUID seed(String status) { return seed(UUID.randomUUID(), 1, "316.67", "2027-02-01", status); }

    void fee(UUID id, String date, String kind, String amount) {
        jdbc.update("insert into late_fee (invoice_id, fee_date, kind, amount) values (?, ?, ?, ?)",
                id, d(date), kind, new BigDecimal(amount));
        jdbc.update("update invoice set late_fees = late_fees + ?, version = version + 1 where id = ?",
                new BigDecimal(amount), id);
    }

    /** What the job leaves after the runs up to 2027-02-04: 10.00 + 0.16 + 0.16, late fees 10.32, outstanding 326.99. */
    UUID overdueWithThreeLines() {
        UUID id = seed("OVERDUE");
        fee(id, "2027-02-02", "ONE_OFF", "10.00");
        fee(id, "2027-02-02", "DAILY", "0.16");
        fee(id, "2027-02-03", "DAILY", "0.16");
        return id;
    }

    void received(UUID id, String amount) {
        jdbc.update("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at) "
                + "values (?, ?, ?, date '2027-02-03', 'accountant', now())", UUID.randomUUID(), id, new BigDecimal(amount));
        jdbc.update("update invoice set paid = paid + ?, version = version + 1 where id = ?", new BigDecimal(amount), id);
    }

    long version(UUID id) { return jdbc.queryForObject("select version from invoice where id = ?", Long.class, id); }

    String status(UUID id) { return jdbc.queryForObject("select status from invoice where id = ?", String.class, id); }

    Object snapshot(UUID id) {
        return List.of(jdbc.queryForMap("select * from invoice where id = ?", id),
                jdbc.queryForList("select * from invoice_payment where invoice_id = ?", id),
                jdbc.queryForList("select * from late_fee where invoice_id = ? order by fee_date, kind", id));
    }

    int feeLines(UUID id) {
        return jdbc.queryForObject("select count(*) from late_fee where invoice_id = ?", Integer.class, id);
    }

    BigDecimal lateFees(UUID id) {
        return jdbc.queryForObject("select late_fees from invoice where id = ?", BigDecimal.class, id);
    }

    void assertNoWaiverStored(UUID id) {
        assertThat(jdbc.queryForMap("select fees_waived, waived_at, waived_by, waiver_reason from invoice where id = ?", id))
                .containsEntry("fees_waived", new BigDecimal("0.00"))
                .containsEntry("waived_at", null).containsEntry("waived_by", null).containsEntry("waiver_reason", null);
    }

    void assertFieldError(Resp r, String field) {
        assertThat(r.status()).as(r.raw()).isEqualTo(422);
        assertThat(r.contentType()).contains("application/problem+json");
        List<String> fields = new ArrayList<>();
        r.body().path("errors").forEach(e -> fields.add(e.path("field").asString()));
        assertThat(fields).contains(field);
    }

    // ---- Waive the late fees of an invoice ----

    @Test
    void waiveTheFeesOfAnOverdueInstallment() {
        UUID id = overdueWithThreeLines();
        long before = version(id);
        Resp r = waive(id, accountant(), json("Bank transfer delayed by the bank", before));

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        JsonNode b = r.body();
        assertThat(b.path("lateFees").asString()).isEqualTo("10.32");
        assertThat(b.path("fees").size()).isEqualTo(3);
        assertThat(b.path("waiver").path("amount").asString()).isEqualTo("10.32");
        assertThat(b.path("waiver").path("waivedBy").asString()).isEqualTo("accountant");
        assertThat(b.path("waiver").path("waivedAt").asString()).isNotBlank();
        assertThat(b.path("waiver").path("reason").asString()).isEqualTo("Bank transfer delayed by the bank");
        assertThat(b.path("outstanding").asString()).isEqualTo("316.67");
        assertThat(b.path("status").asString()).isEqualTo("OVERDUE");
        assertThat(b.path("version").asLong()).isEqualTo(before + 1);
        assertThat(version(id)).isEqualTo(before + 1);
        assertThat(feeLines(id)).isEqualTo(3);
    }

    // ---- The waived amount is the unpaid part of the fees ----

    @Test
    void onlyTheFeesWereOpen() {
        UUID id = overdueWithThreeLines();
        received(id, "316.67");
        Resp r = waive(id, "Goodwill");

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("waiver").path("amount").asString()).isEqualTo("10.32");
        assertThat(r.body().path("outstanding").asString()).isEqualTo("0.00");
        assertThat(r.body().path("status").asString()).isEqualTo("PAID");
        assertThat(status(id)).isEqualTo("PAID");
    }

    @Test
    void partOfTheFeesAlreadyPaid() {
        UUID id = overdueWithThreeLines();
        received(id, "320.00");
        Resp r = waive(id, "Goodwill");

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("waiver").path("amount").asString()).isEqualTo("6.99");
        assertThat(r.body().path("paid").asString()).isEqualTo("320.00");
        assertThat(r.body().path("outstanding").asString()).isEqualTo("0.00");
        assertThat(r.body().path("status").asString()).isEqualTo("PAID");
    }

    @Test
    void finalInvoice() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, installment, installments, "
                + "issue_date, due_date, amount, status, issued_on, created_at, version, return_id, return_date, "
                + "months_of_use, km_per_year, km_allowance, km_driven, km_excess, excess_charge) "
                + "values (?, ?, ?, ?, 'FINAL', null, null, date '2027-01-18', date '2027-02-01', 958.05, 'OVERDUE', "
                + "date '2027-01-18', now(), 0, ?, date '2027-01-18', 8, 15000, 10000, 11250, 1250, 187.50)",
                id, UUID.randomUUID(), UUID.randomUUID(), NAME, UUID.randomUUID());
        fee(id, "2027-02-02", "ONE_OFF", "10.00");
        Resp r = waive(id, "Goodwill");

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("waiver").path("amount").asString()).isEqualTo("10.00");
        assertThat(r.body().path("outstanding").asString()).isEqualTo("958.05");
    }

    @Test
    void adminWaives() {
        UUID id = overdueWithThreeLines();
        Resp r = waive(id, TestJwt.token("admin", "admin"), json("Goodwill", version(id)));

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("waiver").path("waivedBy").asString()).isEqualTo("admin");
    }

    @Test
    void reasonIsTrimmed() {
        UUID id = overdueWithThreeLines();
        Resp r = waive(id, "  Goodwill  ");

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("waiver").path("reason").asString()).isEqualTo("Goodwill");
        assertThat(jdbc.queryForObject("select waiver_reason from invoice where id = ?", String.class, id)).isEqualTo("Goodwill");
    }

    // ---- A waived invoice stays settled by the new outstanding amount ----

    UUID waivedInstallment() {
        UUID id = overdueWithThreeLines();
        assertThat(waive(id, "Goodwill").status()).isEqualTo(200);
        return id;
    }

    @Test
    void payTheRestAfterAWaiver() {
        UUID id = waivedInstallment();
        Resp r = pay(id, "316.67", "2027-02-04", version(id));

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.body().path("status").asString()).isEqualTo("PAID");
        assertThat(status(id)).isEqualTo("PAID");
    }

    @Test
    void overpaymentAfterAWaiver() {
        UUID id = waivedInstallment();
        Resp r = pay(id, "316.68", "2027-02-04", version(id));

        assertThat(r.status()).as(r.raw()).isEqualTo(422);
        assertThat(r.body().toString()).contains("amount");
        assertThat(status(id)).isEqualTo("OVERDUE");
    }

    @Test
    void listShowsTheNewOutstandingAmount() {
        UUID id = waivedInstallment();
        UUID contract = jdbc.queryForObject("select contract_id from invoice where id = ?", UUID.class, id);
        Resp r = call("GET", "/api/billing/invoices?contractId=" + contract, accountant(), null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        JsonNode item = r.body().path("items").get(0);
        assertThat(item.path("outstanding").asString()).isEqualTo("316.67");
        assertThat(item.has("waiver")).as("list items carry no waiver").isFalse();
    }

    @Test
    void outstandingAfterAWaiverWithPartPaid() {
        UUID id = overdueWithThreeLines();
        jdbc.update("update invoice set late_fees = 10.32 where id = ?", id);
        received(id, "100.00");
        Resp r = waive(id, "Goodwill");

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("outstanding").asString()).isEqualTo("216.67");
    }

    // ---- Which invoices can be waived ----

    @Test
    void secondWaiver() {
        UUID id = overdueWithThreeLines();
        Resp first = waive(id, "First reason");
        assertThat(first.status()).as(first.raw()).isEqualTo(200);
        Object stored = snapshot(id);

        Resp second = waive(id, "Another reason");

        assertThat(second.status()).as(second.raw()).isEqualTo(409);
        assertThat(snapshot(id)).isEqualTo(stored);
        assertThat(jdbc.queryForObject("select waiver_reason from invoice where id = ?", String.class, id)).isEqualTo("First reason");
    }

    @Test
    void overdueWithoutFees() {
        UUID id = seed(UUID.randomUUID(), 1, "0.04", "2027-02-01", "OVERDUE");
        Resp r = waive(id, "Goodwill");

        assertThat(r.status()).as(r.raw()).isEqualTo(409);
        assertThat(version(id)).isZero();
    }

    @Test
    void invoiceInAnotherStatus() {
        UUID scheduled = seed("SCHEDULED");
        UUID issued = seed("ISSUED");
        UUID paid = seed("OVERDUE");
        fee(paid, "2027-02-02", "ONE_OFF", "10.00");
        received(paid, "326.67");
        jdbc.update("update invoice set status = 'PAID' where id = ?", paid);
        UUID voided = seed("VOID");
        for (UUID id : List.of(scheduled, issued, paid, voided)) {
            Object before = snapshot(id);
            Resp r = waive(id, "Goodwill");
            assertThat(r.status()).as(status(id) + " " + r.raw()).isEqualTo(409);
            assertThat(snapshot(id)).isEqualTo(before);
        }
    }

    // ---- Waiver checks run in a fixed order ----

    @Test
    void invalidFields() {
        UUID id = overdueWithThreeLines();
        long v = version(id);
        Object before = snapshot(id);
        String ok = "\"reason\":\"x\",\"version\":" + v;

        assertFieldError(waive(id, accountant(), "{\"version\":" + v + "}"), "reason");
        assertFieldError(waive(id, accountant(), "{\"reason\":null,\"version\":" + v + "}"), "reason");
        assertFieldError(waive(id, accountant(), json("   ", v)), "reason");
        assertFieldError(waive(id, accountant(), json("a".repeat(501), v)), "reason");
        assertFieldError(waive(id, accountant(), "{\"reason\":[\"x\"],\"version\":" + v + "}"), "reason");
        assertFieldError(waive(id, accountant(), "{\"reason\":\"x\"}"), "version");
        assertFieldError(waive(id, accountant(), "{" + ok + ",\"amount\":5}"), "amount");
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void reasonOfInvisibleCharactersOnly() {
        UUID id = overdueWithThreeLines();
        Object before = snapshot(id);
        for (String reason : List.of("\u00A0", "\u200B", "\uFEFF", "\u2003", " \u00A0 \u200B\uFEFF \u2003 ", "\u200B \u00A0")) {
            assertFieldError(waive(id, accountant(), json(reason, version(id))), "reason");
        }
        assertThat(snapshot(id)).isEqualTo(before);
        assertNoWaiverStored(id);
    }

    @Test
    void malformedBody() {
        UUID id = overdueWithThreeLines();
        Object before = snapshot(id);
        Resp r = waive(id, accountant(), "{\"reason\": ");

        assertThat(r.status()).as(r.raw()).isEqualTo(400);
        assertThat(r.contentType()).contains("application/problem+json");
        assertThat(r.body().path("detail").asString()).isEqualTo("Malformed request body");
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void longestReason() {
        UUID id = overdueWithThreeLines();
        assertThat(waive(id, "a".repeat(500)).status()).isEqualTo(200);
    }

    @Test
    void longestReasonAfterTrimming() {
        UUID id = overdueWithThreeLines();
        assertThat(waive(id, "  " + "a".repeat(500) + "  ").status()).isEqualTo(200);
    }

    @Test
    void reasonWithNulCharacterIsRejected() {
        UUID id = overdueWithThreeLines();
        Object before = snapshot(id);
        assertFieldError(waive(id, accountant(), json("Bank\u0000transfer", version(id))), "reason");
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void validationBeforeExistence() {
        Resp r = waive(UUID.randomUUID(), accountant(), json("   ", 0));
        assertFieldError(r, "reason");
    }

    @Test
    void unknownInvoice() {
        Resp r = waive(UUID.randomUUID(), accountant(), json("Goodwill", 0));
        assertThat(r.status()).as(r.raw()).isEqualTo(404);
    }

    @Test
    void staleVersion() {
        UUID id = overdueWithThreeLines();
        long stale = version(id);
        fee(id, "2027-02-04", "DAILY", "0.16"); // the night's job charged a fee
        Object before = snapshot(id);
        Resp r = waive(id, accountant(), json("Goodwill", stale));

        assertThat(r.status()).as(r.raw()).isEqualTo(409);
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void tokenWithoutAUsableUsername() {
        UUID id = overdueWithThreeLines();
        Object before = snapshot(id);
        String invalid = "{\"reason\":\"   \",\"version\":" + version(id) + "}";
        for (String token : List.of(TestJwt.withoutUsername("accountant"), TestJwt.token("", "accountant"),
                TestJwt.token("   ", "accountant"), TestJwt.token("u".repeat(256), "accountant"))) {
            assertThat(waive(id, token, invalid).status()).isEqualTo(403);
        }
        // and with a valid body
        assertThat(waive(id, TestJwt.withoutUsername("accountant"), json("Goodwill", version(id))).status()).isEqualTo(403);
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void usernameOf255CharactersIsAccepted() {
        UUID id = overdueWithThreeLines();
        Resp r = waive(id, TestJwt.token("u".repeat(255), "accountant"), json("Goodwill", version(id)));
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
    }

    // ---- Waiver access by role ----

    @Test
    void readersCannotWaive() {
        UUID id = overdueWithThreeLines();
        Object before = snapshot(id);
        String valid = json("Goodwill", version(id));
        String invalid = "{\"reason\":\"   \"}";
        for (String token : List.of(TestJwt.token("sales", "sales"), TestJwt.token("credit", "credit-officer"),
                TestJwt.token("fleet", "fleet-manager"))) {
            assertThat(waive(id, token, valid).status()).isEqualTo(403);
            assertThat(waive(id, token, invalid).status()).as("403 before the body").isEqualTo(403);
            assertThat(waive(id, token, "{not json").status()).as("403 before the body").isEqualTo(403);
        }
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void serviceRoleCannotWaive() {
        UUID id = overdueWithThreeLines();
        Resp r = waive(id, TestJwt.token("billing-service", "billing-service"), json("Goodwill", version(id)));
        assertThat(r.status()).as(r.raw()).isEqualTo(403);
        assertThat(waive(id, TestJwt.token("billing-service", "billing-service"), "{not json").status()).isEqualTo(403);
    }

    @Test
    void noToken() {
        UUID id = overdueWithThreeLines();
        assertThat(waive(id, null, "{not json").status()).isEqualTo(401);
        assertThat(waive(id, null, "{\"reason\":\"   \"}").status()).isEqualTo(401);
        assertThat(waive(id, "not-a-token", "{not json").status()).isEqualTo(401);
        assertThat(waive(id, TestJwt.expired("accountant", "accountant"), "{\"reason\":\"   \"}").status()).isEqualTo(401);
    }

    // ---- Waivers and concurrent changes ----

    @Test
    void waiverCommitsWhileTheJobWorks() throws Exception {
        UUID id = seed("ISSUED");
        job.run(d("2027-02-02")); // OVERDUE with the one-off line
        assertThat(feeLines(id)).isEqualTo(1);

        raceOnTheRow(id, "2027-02-04", c -> {
            try (var ps = c.prepareStatement("update invoice set fees_waived = 10.00, waiver_reason = 'Goodwill', "
                    + "waived_by = 'accountant', waived_at = now(), version = version + 1 where id = ?")) {
                ps.setObject(1, id);
                ps.executeUpdate();
            }
        });

        assertThat(jdbc.queryForObject("select fees_waived from invoice where id = ?", BigDecimal.class, id)).isEqualByComparingTo("10.00");
        assertThat(feeLines(id)).as("the job handles the invoice again and adds no fee line").isEqualTo(1);
        assertThat(lateFees(id)).isEqualByComparingTo("10.00");
    }

    @Test
    void jobCommitsBeforeAWaiver() {
        UUID id = seed("ISSUED");
        job.run(d("2027-02-02"));
        long readBeforeTheRun = version(id);
        job.run(d("2027-02-04")); // adds DAILY lines, bumps the version
        assertThat(version(id)).isGreaterThan(readBeforeTheRun);

        Resp r = waive(id, accountant(), json("Goodwill", readBeforeTheRun));

        assertThat(r.status()).as(r.raw()).isEqualTo(409);
        assertNoWaiverStored(id);
    }

    @Test
    void twoWaiversAtOnce() throws Exception {
        UUID id = overdueWithThreeLines();
        long v = version(id);
        var gate = new CountDownLatch(1);
        List<Future<Resp>> calls = new ArrayList<>();
        for (String reason : List.of("First", "Second")) {
            calls.add(threads.submit(() -> {
                gate.await();
                return waive(id, accountant(), json(reason, v));
            }));
        }
        gate.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (var f : calls) statuses.add(f.get(30, TimeUnit.SECONDS).status());

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(version(id)).isEqualTo(v + 1);
        assertThat(jdbc.queryForObject("select fees_waived from invoice where id = ?", BigDecimal.class, id)).isEqualByComparingTo("10.32");
    }

    @Test
    void waiverAndPaymentAtOnce() throws Exception {
        UUID id = overdueWithThreeLines();
        long v = version(id);
        var gate = new CountDownLatch(1);
        Future<Resp> w = threads.submit(() -> { gate.await(); return waive(id, accountant(), json("Goodwill", v)); });
        Future<Resp> p = threads.submit(() -> { gate.await(); return pay(id, "100.00", "2027-02-04", v); });
        gate.countDown();
        int ws = w.get(30, TimeUnit.SECONDS).status(), ps = p.get(30, TimeUnit.SECONDS).status();

        assertThat(ws == 200 ^ ps == 201).as("one accepted, one refused: " + ws + " " + ps).isTrue();
        assertThat(ws == 409 || ps == 409).isTrue();
        assertThat(version(id)).isEqualTo(v + 1);
        var row = jdbc.queryForMap("select paid, fees_waived from invoice where id = ?", id);
        if (ws == 200) {
            assertThat((BigDecimal) row.get("fees_waived")).isEqualByComparingTo("10.32");
            assertThat((BigDecimal) row.get("paid")).isEqualByComparingTo("0.00");
        } else {
            assertThat((BigDecimal) row.get("fees_waived")).isEqualByComparingTo("0.00");
            assertThat((BigDecimal) row.get("paid")).isEqualByComparingTo("100.00");
        }
    }

    /** As in BillingJobTests: lock the row, let the job block on its update, commit {@code change}, the job retries. */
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
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
        Future<?> running = threads.submit(() -> job.run(d(businessDate)));
        try {
            await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where wait_event_type = 'Lock' and datname = current_database()",
                    Integer.class) > 0);
        } finally {
            jobIsWaiting.countDown();
        }
        second.get(30, TimeUnit.SECONDS);
        running.get(30, TimeUnit.SECONDS);
    }

    interface ThrowingConsumer { void accept(Connection c) throws Exception; }

    // ---- late-fees: fees stop after a waiver ----

    @Test
    void noFeesAfterAWaiver() {
        UUID id = seed("ISSUED");
        job.run(d("2027-02-02"));
        job.run(d("2027-02-03"));
        job.run(d("2027-02-04"));
        assertThat(lateFees(id)).isEqualByComparingTo("10.32");
        assertThat(waive(id, "Goodwill").status()).isEqualTo(200);

        for (int day = 5; day <= 10; day++) job.run(d("2027-02-" + String.format("%02d", day)));

        assertThat(feeLines(id)).isEqualTo(3);
        assertThat(lateFees(id)).isEqualByComparingTo("10.32");
        assertThat(status(id)).isEqualTo("OVERDUE");
        assertThat(get(id, accountant()).body().path("outstanding").asString()).isEqualTo("316.67");
    }

    @Test
    void missedDaysAreNotCaughtUpAfterAWaiver() {
        UUID id = seed("ISSUED");
        job.run(d("2027-02-02")); // the one-off; no run from 2027-02-03 to 2027-02-07
        setClock("2027-02-06T10:00:00Z");
        assertThat(waive(id, "Goodwill").status()).isEqualTo(200);

        job.run(d("2027-02-08"));

        assertThat(feeLines(id)).as("no line for 2027-02-03 to 2027-02-07").isEqualTo(1);
        assertThat(lateFees(id)).isEqualByComparingTo("10.00");
    }

    // ---- The waiver is shown and kept private ----

    @Test
    void detailOfAWaivedInvoice() {
        UUID id = overdueWithThreeLines();
        assertThat(waive(id, REASON).status()).isEqualTo(200);
        for (String token : List.of(accountant(), TestJwt.token("admin", "admin"))) {
            Resp r = get(id, token);
            assertThat(r.status()).isEqualTo(200);
            JsonNode w = r.body().path("waiver");
            assertThat(w.path("amount").asString()).isEqualTo("10.32");
            assertThat(w.path("reason").asString()).isEqualTo(REASON);
            assertThat(w.path("waivedBy").asString()).isEqualTo("accountant");
            assertThat(w.path("waivedAt").asString()).isNotBlank();
            assertThat(r.body().path("outstanding").asString()).isEqualTo("316.67");
        }
    }

    @Test
    void readersDoNotSeeTheReason() {
        UUID id = overdueWithThreeLines();
        assertThat(waive(id, REASON).status()).isEqualTo(200);
        for (String token : List.of(TestJwt.token("sales", "sales"), TestJwt.token("credit", "credit-officer"))) {
            Resp r = get(id, token);
            assertThat(r.status()).isEqualTo(200);
            JsonNode w = r.body().path("waiver");
            assertThat(w.path("amount").asString()).isEqualTo("10.32");
            assertThat(w.path("waivedBy").asString()).isEqualTo("accountant");
            assertThat(w.path("waivedAt").asString()).isNotBlank();
            assertThat(w.has("reason")).as(r.raw()).isFalse();
            assertThat(r.raw()).doesNotContain(REASON).doesNotContain("Jane Doe");
        }
    }

    @Test
    void detailWithoutAWaiver() {
        UUID id = overdueWithThreeLines();
        Resp r = get(id, accountant());
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().has("waiver")).as(r.raw()).isFalse();
    }

    @Test
    void nothingPrivateInErrorsAndLogs() {
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        var root = (Logger) org.slf4j.LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.addAppender(appender);
        List<Resp> problems = new ArrayList<>();
        try {
            UUID id = overdueWithThreeLines();
            long v = version(id);
            assertThat(waive(id, accountant(), json(REASON, v)).status()).isEqualTo(200);
            problems.add(waive(id, accountant(), json(REASON, v + 1))); // 409
            problems.add(waive(id, accountant(), "{\"reason\":" + JSON.writeValueAsString(REASON) + "}")); // 422
        } finally {
            root.detachAppender(appender);
        }
        assertThat(problems.stream().map(Resp::status)).containsExactly(409, 422);
        List<String> texts = new ArrayList<>(problems.stream().map(Resp::raw).toList());
        appender.list.forEach(e -> texts.add(e.getFormattedMessage()
                + (e.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(e.getThrowableProxy()))));
        for (String t : texts) {
            assertThat(t).doesNotContain(REASON).doesNotContain("Jane Doe").doesNotContain("hospital").doesNotContain(NAME)
                    .doesNotContain("10.32").doesNotContain("316.67").doesNotContain("326.99");
        }
    }
}
