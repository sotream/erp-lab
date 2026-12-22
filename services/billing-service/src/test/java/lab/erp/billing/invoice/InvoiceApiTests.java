package lab.erp.billing.invoice;

import tools.jackson.databind.node.ObjectNode;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
 * `billing` scenarios "Record a payment", "Payment checks run in a fixed order", "Find invoices",
 * "Billing access by role" and the payment races of "The job can run twice".
 *
 * <p>Requests (design D8, D9): POST /api/billing/invoices/{id}/payments {amount, paidOn, version};
 * GET /api/billing/invoices/{id}; GET /api/billing/invoices?status&contractId&customerId&page&size.
 * Invoice response: id, contractId, customerId, customerName, installment, installments, issueDate, dueDate, amount,
 * lateFees, paid, outstanding (strings, 2 decimals), status, issuedOn, version, payments[{amount, paidOn, recordedBy,
 * recordedAt}], fees[{feeDate, kind, amount}] (detail and 201 only). List: {items[], page, size, total}.
 * Errors: problem+json with errors[{field, message}]. Bad paging, unknown status and non-UUID filters are 400 (spec
 * "Find invoices"). Today is Berlin today from the settable clock; the cron is off.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class InvoiceApiTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String NAME = "Job Leasing GmbH";

    record Resp(int status, String contentType, String location, String raw, JsonNode body) {}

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
    final ExecutorService threads = Executors.newCachedThreadPool();
    Instant clockAtStart;

    @BeforeEach
    void clean() {
        clockAtStart = SettableClockConfig.CLOCK.instant();
        setClock("2027-01-25T10:00:00Z");
        jdbc.update("delete from late_fee");
        jdbc.update("delete from invoice_payment");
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
            return new Resp(r.statusCode(), r.headers().firstValue("Content-Type").orElse(""),
                    r.headers().firstValue("Location").orElse(null), raw, body);
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    static String accountant() { return TestJwt.token("accountant", "accountant"); }

    Resp pay(UUID id, String token, String json) {
        return call("POST", "/api/billing/invoices/" + id + "/payments", token, json);
    }

    Resp pay(UUID id, String amount, String paidOn, long version) {
        return pay(id, accountant(), body(amount, paidOn, version));
    }

    static String body(String amount, String paidOn, long version) {
        return "{\"amount\":" + amount + ",\"paidOn\":\"" + paidOn + "\",\"version\":" + version + "}";
    }

    Resp get(String path, String token) { return call("GET", path, token, null); }

    // ---- seeding and reading ----

    static LocalDate d(String s) { return LocalDate.parse(s); }

    UUID seed(UUID contract, UUID customer, int installment, int of, String amount, String due, String status) {
        UUID id = UUID.randomUUID();
        LocalDate dueDate = d(due);
        LocalDate issue = dueDate.minusDays(14);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, "
                + "issue_date, due_date, amount, status, issued_on, created_at, version) "
                + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), 0)",
                id, contract, customer, NAME, installment, of, issue, dueDate, new BigDecimal(amount), status,
                status.equals("SCHEDULED") ? null : issue);
        return id;
    }

    /** Installment 1 of 48, 316.67, due 2027-02-01, issue date 2027-01-18. */
    UUID seed(String status) {
        return seed(UUID.randomUUID(), UUID.randomUUID(), 1, 48, "316.67", "2027-02-01", status);
    }

    void fee(UUID id, String date, String kind, String amount) {
        jdbc.update("insert into late_fee (invoice_id, fee_date, kind, amount) values (?, ?, ?, ?)",
                id, d(date), kind, new BigDecimal(amount));
        jdbc.update("update invoice set late_fees = late_fees + ?, version = version + 1 where id = ?",
                new BigDecimal(amount), id);
    }

    long version(UUID id) { return jdbc.queryForObject("select version from invoice where id = ?", Long.class, id); }

    String status(UUID id) { return jdbc.queryForObject("select status from invoice where id = ?", String.class, id); }

    int payments(UUID id) {
        return jdbc.queryForObject("select count(*) from invoice_payment where invoice_id = ?", Integer.class, id);
    }

    Object snapshot(UUID id) {
        return List.of(jdbc.queryForMap("select * from invoice where id = ?", id),
                jdbc.queryForList("select * from invoice_payment where invoice_id = ?", id));
    }

    void assertFieldError(Resp r, String field) {
        assertThat(r.status()).as(r.raw()).isEqualTo(422);
        assertThat(r.contentType()).contains("application/problem+json");
        List<String> fields = new ArrayList<>();
        r.body().path("errors").forEach(e -> fields.add(e.path("field").asString()));
        assertThat(fields).contains(field);
    }

    // ---- Record a payment ----

    @Test
    void partialPayment() {
        UUID id = seed("ISSUED");
        Resp r = pay(id, "100.00", "2027-01-25", 0);

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.location()).endsWith("/api/billing/invoices/" + id);
        assertThat(r.body().path("status").asString()).isEqualTo("ISSUED");
        assertThat(r.body().path("paid").asString()).isEqualTo("100.00");
        assertThat(r.body().path("outstanding").asString()).isEqualTo("216.67");
        assertThat(r.body().path("version").asLong()).isEqualTo(1);
        JsonNode p = r.body().path("payments").get(0);
        assertThat(p.path("amount").asString()).isEqualTo("100.00");
        assertThat(p.path("paidOn").asString()).isEqualTo("2027-01-25");
        assertThat(p.path("recordedBy").asString()).isEqualTo("accountant");
        assertThat(p.path("recordedAt").asString()).isNotBlank();
        assertThat(payments(id)).isEqualTo(1);
        assertThat(version(id)).isEqualTo(1);
    }

    @Test
    void paymentThatSettlesTheInvoice() {
        UUID id = seed("ISSUED");
        pay(id, "100.00", "2027-01-25", 0);
        setClock("2027-01-26T10:00:00Z");
        Resp r = pay(id, "216.67", "2027-01-26", 1);

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.body().path("status").asString()).isEqualTo("PAID");
        assertThat(r.body().path("outstanding").asString()).isEqualTo("0.00");
        assertThat(status(id)).isEqualTo("PAID");
    }

    @Test
    void settleAnOverdueInvoiceWithItsFees() {
        UUID id = seed("OVERDUE");
        fee(id, "2027-02-02", "ONE_OFF", "10.00");
        fee(id, "2027-02-02", "DAILY", "0.16");
        fee(id, "2027-02-03", "DAILY", "0.16"); // late fees 10.32, outstanding 326.99
        setClock("2027-02-04T10:00:00Z");
        Resp r = pay(id, "326.99", "2027-02-04", version(id));

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.body().path("status").asString()).isEqualTo("PAID");
        int lines = jdbc.queryForObject("select count(*) from late_fee where invoice_id = ?", Integer.class, id);
        setClock("2027-02-10T10:00:00Z");
        job.run(d("2027-02-10"));
        assertThat(jdbc.queryForObject("select count(*) from late_fee where invoice_id = ?", Integer.class, id)).isEqualTo(lines);
        assertThat(status(id)).isEqualTo("PAID");
    }

    @Test
    void payTheAmountButNotTheFees() {
        UUID id = seed("OVERDUE");
        fee(id, "2027-02-02", "ONE_OFF", "10.00");
        fee(id, "2027-02-02", "DAILY", "0.16");
        fee(id, "2027-02-03", "DAILY", "0.16");
        setClock("2027-02-04T10:00:00Z");
        Resp r = pay(id, "316.67", "2027-02-04", version(id));

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.body().path("status").asString()).isEqualTo("OVERDUE");
        assertThat(r.body().path("outstanding").asString()).isEqualTo("10.32");
    }

    @Test
    void amountAsAStringOrANumber() {
        UUID a = seed("ISSUED");
        UUID b = seed("ISSUED");
        Resp s = pay(a, accountant(), "{\"amount\":\"100.00\",\"paidOn\":\"2027-01-25\",\"version\":0}");
        Resp n = pay(b, accountant(), "{\"amount\":100.00,\"paidOn\":\"2027-01-25\",\"version\":0}");

        assertThat(s.status()).as(s.raw()).isEqualTo(201);
        assertThat(n.status()).as(n.raw()).isEqualTo(201);
        assertThat(s.body().path("payments").get(0).path("amount").asString()).isEqualTo("100.00");
        assertThat(n.body().path("payments").get(0).path("amount").asString()).isEqualTo("100.00");
    }

    @Test
    void adminRecordsAPayment() {
        UUID id = seed("ISSUED");
        Resp r = pay(id, TestJwt.token("admin", "admin"), body("100.00", "2027-01-25", 0));

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.body().path("payments").get(0).path("recordedBy").asString()).isEqualTo("admin");
    }

    @Test
    void everyPaymentBumpsTheVersion() {
        UUID id = seed("ISSUED");
        assertThat(pay(id, "10.00", "2027-01-25", 0).body().path("version").asLong()).isEqualTo(1);
        assertThat(pay(id, "10.00", "2027-01-25", 1).body().path("version").asLong()).isEqualTo(2);
        assertThat(version(id)).isEqualTo(2);
    }

    // ---- Payment checks run in a fixed order ----

    @Test
    void overpayment() {
        UUID id = seed("ISSUED");
        var before = snapshot(id);
        Resp r = pay(id, "316.68", "2027-01-25", 0);

        assertFieldError(r, "amount");
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void exactlyTheOutstandingAmount() {
        UUID id = seed("ISSUED");
        Resp r = pay(id, "316.67", "2027-01-25", 0);

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.body().path("status").asString()).isEqualTo("PAID");
    }

    @Test
    void invalidFields() {
        UUID id = seed("ISSUED");
        assertFieldError(pay(id, accountant(), body("0", "2027-01-25", 0)), "amount");
        assertFieldError(pay(id, accountant(), body("-5.00", "2027-01-25", 0)), "amount");
        assertFieldError(pay(id, accountant(), body("10.005", "2027-01-25", 0)), "amount");
        assertFieldError(pay(id, accountant(), body("12345678901.00", "2027-01-25", 0)), "amount");
        assertFieldError(pay(id, accountant(), "{\"paidOn\":\"2027-01-25\",\"version\":0}"), "amount");
        assertFieldError(pay(id, accountant(), "{\"amount\":10.00,\"version\":0}"), "paidOn");
        assertFieldError(pay(id, accountant(), body("10.00", "2027-01-27", 0)), "paidOn"); // tomorrow
        assertFieldError(pay(id, accountant(), "{\"amount\":10.00,\"paidOn\":\"2027-01-25\"}"), "version");
        assertThat(pay(id, accountant(), "{\"amount\":10.00,\"paidOn\":\"2027-01-25\",\"version\":0,\"extra\":1}").status())
                .isEqualTo(422);
        assertThat(payments(id)).isZero();
    }

    @Test
    void todayIsABerlinDate() {
        setClock("2027-01-17T23:30:00Z"); // 00:30 on 2027-01-18 in Berlin
        UUID a = seed("ISSUED");
        UUID b = seed("ISSUED");

        assertThat(pay(a, "10.00", "2027-01-18", 0).status()).isEqualTo(201);
        assertFieldError(pay(b, "10.00", "2027-01-19", 0), "paidOn");
    }

    @Test
    void paymentDateBeforeTheIssueDate() {
        UUID id = seed("ISSUED"); // issue date 2027-01-18
        assertFieldError(pay(id, "10.00", "2027-01-17", 0), "paidOn");
        assertThat(payments(id)).isZero();
    }

    @Test
    void tokenWithoutAUsername() {
        UUID id = seed("ISSUED");
        Resp r = pay(id, TestJwt.withoutUsername("accountant"), "{\"amount\":0}");
        assertThat(r.status()).isEqualTo(403);
    }

    @Test
    void unknownInvoice() {
        assertThat(pay(UUID.randomUUID(), "10.00", "2027-01-25", 0).status()).isEqualTo(404);
    }

    @Test
    void staleVersion() {
        UUID id = seed("ISSUED");
        fee(id, "2027-01-24", "ONE_OFF", "1.00"); // bumps the version to 1, as the night's job would
        var before = snapshot(id);
        Resp r = pay(id, "10.00", "2027-01-25", 0);

        assertThat(r.status()).isEqualTo(409);
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void twoPaymentsAtOnce() throws Exception {
        UUID id = seed("ISSUED");
        var go = new CountDownLatch(1);
        List<Future<Integer>> f = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            f.add(threads.submit(() -> {
                go.await();
                return pay(id, "10.00", "2027-01-25", 0).status();
            }));
        }
        go.countDown();
        List<Integer> statuses = new ArrayList<>(List.of(f.get(0).get(), f.get(1).get()));
        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(payments(id)).isEqualTo(1);
    }

    @Test
    void invoiceThatTakesNoPayment() {
        UUID scheduled = seed("SCHEDULED");
        UUID paid = seed("PAID");
        UUID voided = seed("VOID");
        for (UUID id : List.of(scheduled, paid, voided)) {
            assertThat(pay(id, "10.00", "2027-01-25", 0).status()).as(status(id)).isEqualTo(409);
            assertThat(payments(id)).isZero();
        }
    }

    @Test
    void validationBeforeExistence() {
        assertFieldError(pay(UUID.randomUUID(), accountant(), body("0", "2027-01-25", 0)), "amount");
    }

    @Test
    void notFoundComesBeforeConflict() {
        assertThat(pay(UUID.randomUUID(), "10.00", "2027-01-25", 7).status()).isEqualTo(404);
    }

    @Test
    void conflictComesBeforeTheSemanticChecks() {
        UUID id = seed("SCHEDULED"); // issue date 2027-01-18
        assertThat(pay(id, "999.00", "2027-01-17", 0).status()).isEqualTo(409);
    }

    // ---- races ----

    @Test
    void jobCommitsBeforeAPayment() {
        UUID id = seed("ISSUED");
        job.run(d("2027-02-02")); // overdue, one-off line, version bumped
        assertThat(status(id)).isEqualTo("OVERDUE");
        assertThat(version(id)).isGreaterThan(0);
        setClock("2027-02-02T10:00:00Z");
        Resp r = pay(id, "10.00", "2027-02-02", 0); // the version read before the run

        assertThat(r.status()).isEqualTo(409);
        assertThat(payments(id)).isZero();
    }

    // ---- No names or amounts in errors ----

    @Test
    void noNamesOrAmountsInErrors() {
        UUID id = seed("ISSUED");
        fee(id, "2027-01-24", "ONE_OFF", "1.00");
        Resp conflict = pay(id, "316.68", "2027-01-25", 0);
        UUID other = seed("ISSUED");
        Resp unprocessable = pay(other, "316.68", "2027-01-25", 0);

        assertThat(conflict.status()).isEqualTo(409);
        assertThat(unprocessable.status()).isEqualTo(422);
        for (Resp r : List.of(conflict, unprocessable)) {
            ObjectNode fields = (ObjectNode) r.body().deepCopy();
            fields.remove("instance"); // the request path: its ids can contain "316" by chance
            assertThat(fields.toString()).doesNotContain(NAME).doesNotContain("316").doesNotContain("Leasing");
        }
    }

    // ---- Find invoices ----

    List<UUID> contractOf48(UUID contract, UUID customer) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 48; i >= 1; i--) { // inserted backwards: the order must come from the query
            LocalDate due = d("2027-02-01").plusMonths(i - 1);
            ids.add(seed(contract, customer, i, 48, "316.67", due.toString(), "SCHEDULED"));
        }
        return ids;
    }

    @Test
    void invoicesOfAContract() {
        UUID contract = UUID.randomUUID();
        contractOf48(contract, UUID.randomUUID());
        seed("SCHEDULED"); // another contract
        Resp r = get("/api/billing/invoices?contractId=" + contract, TestJwt.token("sales", "sales"));

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("total").asInt()).isEqualTo(48);
        assertThat(r.body().path("page").asInt()).isZero();
        assertThat(r.body().path("size").asInt()).isEqualTo(20); // default
        assertThat(r.body().path("items")).hasSize(20);
        assertThat(r.body().path("items").get(0).path("installment").asInt()).isEqualTo(1);
        assertThat(r.body().path("items").get(0).path("amount").asString()).isEqualTo("316.67");
        assertThat(r.body().path("items").get(19).path("installment").asInt()).isEqualTo(20);
        assertThat(r.body().path("items").get(0).has("payments")).isFalse();
        assertThat(r.body().path("items").get(0).has("fees")).isFalse();

        Resp last = get("/api/billing/invoices?contractId=" + contract + "&page=2&size=20", TestJwt.token("sales", "sales"));
        assertThat(last.body().path("items")).hasSize(8);
        assertThat(last.body().path("items").get(7).path("installment").asInt()).isEqualTo(48);

        Resp big = get("/api/billing/invoices?contractId=" + contract + "&size=100", TestJwt.token("sales", "sales"));
        assertThat(big.body().path("items")).hasSize(48);
    }

    @Test
    void filterByCustomer() {
        UUID customer = UUID.randomUUID();
        seed(UUID.randomUUID(), customer, 1, 1, "10.00", "2027-02-01", "ISSUED");
        seed("ISSUED");
        Resp r = get("/api/billing/invoices?customerId=" + customer, accountant());

        assertThat(r.body().path("total").asInt()).isEqualTo(1);
        assertThat(r.body().path("items").get(0).path("customerId").asString()).isEqualTo(customer.toString());
    }

    @Test
    void filterByStatus() {
        seed("ISSUED");
        UUID late = seed("OVERDUE");
        seed("PAID");
        Resp r = get("/api/billing/invoices?status=OVERDUE", accountant());

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().path("total").asInt()).isEqualTo(1);
        assertThat(r.body().path("items").get(0).path("id").asString()).isEqualTo(late.toString());
        assertThat(r.body().path("items").get(0).path("status").asString()).isEqualTo("OVERDUE");
    }

    @Test
    void pagingOutOfRange() {
        for (String q : List.of("size=101", "size=0", "page=-1", "status=LATE", "contractId=abc", "customerId=abc")) {
            Resp r = get("/api/billing/invoices?" + q, accountant());
            assertThat(r.status()).as(q).isEqualTo(400);
            assertThat(r.contentType()).as(q).contains("application/problem+json");
        }
    }

    @Test
    void detailWithPaymentsAndFees() {
        UUID id = seed("OVERDUE");
        fee(id, "2027-02-02", "ONE_OFF", "10.00");
        fee(id, "2027-02-02", "DAILY", "0.16");
        fee(id, "2027-02-03", "DAILY", "0.16");
        jdbc.update("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at) "
                + "values (?, ?, 100.00, date '2027-02-03', 'accountant', now())", UUID.randomUUID(), id);
        jdbc.update("update invoice set paid = 100.00, version = version + 1 where id = ?", id);
        Resp r = get("/api/billing/invoices/" + id, TestJwt.token("credit", "credit-officer"));

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        JsonNode b = r.body();
        assertThat(b.path("amount").asString()).isEqualTo("316.67");
        assertThat(b.path("lateFees").asString()).isEqualTo("10.32");
        assertThat(b.path("paid").asString()).isEqualTo("100.00");
        assertThat(b.path("outstanding").asString()).isEqualTo("226.99");
        assertThat(b.path("status").asString()).isEqualTo("OVERDUE");
        assertThat(b.path("version").asLong()).isEqualTo(version(id));
        assertThat(b.path("payments")).hasSize(1);
        assertThat(b.path("payments").get(0).path("amount").asString()).isEqualTo("100.00");
        assertThat(b.path("payments").get(0).path("paidOn").asString()).isEqualTo("2027-02-03");
        assertThat(b.path("fees")).hasSize(3);
        assertThat(b.path("fees").get(0).path("kind").asString()).isEqualTo("ONE_OFF");
        assertThat(b.path("fees").get(0).path("feeDate").asString()).isEqualTo("2027-02-02");
        assertThat(b.path("fees").get(0).path("amount").asString()).isEqualTo("10.00");
        assertThat(b.path("fees").get(1).path("kind").asString()).isEqualTo("DAILY");
        assertThat(b.path("fees").get(2).path("feeDate").asString()).isEqualTo("2027-02-03");
    }

    @Test
    void unknownInvoiceOnRead() {
        Resp r = get("/api/billing/invoices/" + UUID.randomUUID(), accountant());
        assertThat(r.status()).isEqualTo(404);
        assertThat(r.contentType()).contains("application/problem+json");
    }

    // ---- Billing access by role ----

    @Test
    void salesReadsButCannotRecordAPayment() {
        UUID id = seed("ISSUED");
        String sales = TestJwt.token("sales", "sales");

        assertThat(get("/api/billing/invoices", sales).status()).isEqualTo(200);
        assertThat(pay(id, sales, body("10.00", "2027-01-25", 0)).status()).isEqualTo(403);
        assertThat(payments(id)).isZero();
    }

    @Test
    void creditOfficerReads() {
        UUID id = seed("ISSUED");
        assertThat(get("/api/billing/invoices/" + id, TestJwt.token("credit", "credit-officer")).status()).isEqualTo(200);
        assertThat(pay(id, TestJwt.token("credit", "credit-officer"), body("10.00", "2027-01-25", 0)).status()).isEqualTo(403);
    }

    @Test
    void accountantAndAdminRead() {
        assertThat(get("/api/billing/invoices", accountant()).status()).isEqualTo(200);
        assertThat(get("/api/billing/invoices", TestJwt.token("admin", "admin")).status()).isEqualTo(200);
    }

    @Test
    void fleetManagerHasNoAccess() {
        UUID id = seed("ISSUED");
        String fleet = TestJwt.token("fleet", "fleet-manager");

        assertThat(get("/api/billing/invoices", fleet).status()).isEqualTo(403);
        assertThat(get("/api/billing/invoices/" + id, fleet).status()).isEqualTo(403);
        assertThat(pay(id, fleet, body("10.00", "2027-01-25", 0)).status()).isEqualTo(403);
    }

    @Test
    void serviceRoleIsNotAUserRole() {
        UUID id = seed("ISSUED");
        String service = TestJwt.token("service-account-erp-billing", "billing-service");

        assertThat(get("/api/billing/invoices", service).status()).isEqualTo(403);
        assertThat(get("/api/billing/invoices/" + id, service).status()).isEqualTo(403);
        assertThat(pay(id, service, body("10.00", "2027-01-25", 0)).status()).isEqualTo(403);
    }

    @Test
    void noToken() {
        UUID id = seed("ISSUED");
        assertThat(get("/api/billing/invoices", null).status()).isEqualTo(401);
        assertThat(get("/api/billing/invoices", TestJwt.wrongKey("accountant", "accountant")).status()).isEqualTo(401);
        assertThat(get("/api/billing/invoices", TestJwt.expired("accountant", "accountant")).status()).isEqualTo(401);
        assertThat(pay(id, null, "{\"amount\":0}").status()).isEqualTo(401); // invalid body, still 401
        assertThat(pay(id, TestJwt.wrongIssuer("accountant", "accountant"), "{\"amount\":0}").status()).isEqualTo(401);
    }

    @Test
    void roleIsCheckedBeforeTheBody() {
        UUID id = seed("ISSUED");
        assertThat(pay(id, TestJwt.token("sales", "sales"), "{\"amount\":0}").status()).isEqualTo(403);
    }

    @Test
    void everythingElseIsDenied() {
        UUID id = seed("ISSUED");
        assertThat(call("DELETE", "/api/billing/invoices/" + id, accountant(), null).status()).isEqualTo(403);
        assertThat(call("POST", "/api/billing/invoices", accountant(), "{}").status()).isEqualTo(403);
    }
}
