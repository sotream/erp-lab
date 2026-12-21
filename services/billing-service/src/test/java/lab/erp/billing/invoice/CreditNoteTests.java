package lab.erp.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
 * Spec `credit-notes` (job scenarios live in BillingJobTests, task 3.1), design D1 to D10.
 *
 * <p>POST /api/billing/invoices/{id}/credit-notes {amount, reason, version} answers 201 with Location and the detail.
 * Detail adds {@code credited}, {@code creditable}, {@code creditNotes[{amount, reason?, issuedBy, issuedAt}]},
 * {@code creditBalance}, and {@code payments[].source}. Seeding is by SQL on V1 to V7 columns only; allocations and
 * credit notes are made through the endpoint, except the equal-timestamp ordering test. After every test the two
 * invariants of the spec are checked.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class CreditNoteTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String NAME = "Acme Leasing AG";
    static final String REASON = "Customer Jane Doe in hospital";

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

    /** Until V8 exists the new tables are missing; the tests then fail on their assertions, not in the clean-up. */
    boolean built() {
        return jdbc.queryForObject("select to_regclass('credit_note') is not null", Boolean.class);
    }

    @BeforeEach
    void clean() {
        clockAtStart = SettableClockConfig.CLOCK.instant();
        setClock("2027-02-05T10:00:00Z");
        if (built()) {
            jdbc.update("delete from credit_note");
            jdbc.update("delete from credit_balance");
        }
        jdbc.update("delete from late_fee");
        jdbc.update("delete from invoice_payment");
        jdbc.update("delete from invoice_damage");
        jdbc.update("delete from invoice");
    }

    @AfterEach
    void restoreAndCheckInvariants() {
        threads.shutdownNow();
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), clockAtStart));
        if (!built()) return;
        for (UUID c : jdbc.queryForList("select contract_id from invoice union select contract_id from credit_note "
                + "union select contract_id from credit_balance", UUID.class)) {
            BigDecimal balance = jdbc.queryForObject("select coalesce((select balance from credit_balance where contract_id = ?), 0)",
                    BigDecimal.class, c);
            BigDecimal notes = jdbc.queryForObject("select coalesce(sum(amount), 0) from credit_note where contract_id = ?",
                    BigDecimal.class, c);
            BigDecimal credits = jdbc.queryForObject("select coalesce(sum(p.amount), 0) from invoice_payment p "
                    + "join invoice i on i.id = p.invoice_id where i.contract_id = ? and p.source = 'CREDIT'", BigDecimal.class, c);
            assertThat(balance).as("invariant: balance = credit notes - CREDIT entries").isEqualByComparingTo(notes.subtract(credits));
        }
        List<String> over = jdbc.queryForList("select i.id::text from invoice i where i.credited > coalesce((select sum(p.amount) "
                + "from invoice_payment p where p.invoice_id = i.id and p.source = 'PAYMENT'), 0)", String.class);
        assertThat(over).as("invariant: credited <= sum of PAYMENT entries").isEmpty();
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
            return new Resp(r.statusCode(), r.headers().firstValue("Content-Type").orElse(""),
                    r.headers().firstValue("Location").orElse(null), raw, body);
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    static String accountant() { return TestJwt.token("accountant", "accountant"); }

    static String body(String amount, String reason, long version) {
        return "{\"amount\":" + amount + ",\"reason\":" + JSON.writeValueAsString(reason) + ",\"version\":" + version + "}";
    }

    Resp credit(UUID id, String token, String body) {
        return call("POST", "/api/billing/invoices/" + id + "/credit-notes", token, body);
    }

    Resp creditWith(UUID id, String amount, String reason) { return credit(id, accountant(), body(amount, reason, version(id))); }

    Resp credit(UUID id, String amount) { return creditWith(id, amount, "Goodwill"); }

    /** A credit note the scenario needs as its starting point: it must work, or the test fails right here. */
    void issued(UUID id, String amount) {
        Resp r = credit(id, amount);
        assertThat(r.status()).as("setup credit note " + amount + ": " + r.raw()).isEqualTo(201);
    }

    Resp pay(UUID id, String amount, String paidOn, long version) {
        return call("POST", "/api/billing/invoices/" + id + "/payments", accountant(),
                "{\"amount\":" + amount + ",\"paidOn\":\"" + paidOn + "\",\"version\":" + version + "}");
    }

    Resp waive(UUID id, String reason, long version) {
        return call("POST", "/api/billing/invoices/" + id + "/fee-waiver", accountant(),
                "{\"reason\":" + JSON.writeValueAsString(reason) + ",\"version\":" + version + "}");
    }

    Resp get(UUID id, String token) { return call("GET", "/api/billing/invoices/" + id, token, null); }

    Resp get(UUID id) { return get(id, accountant()); }

    void assertFieldError(Resp r, String field) {
        assertThat(r.status()).as(r.raw()).isEqualTo(422);
        assertThat(r.contentType()).contains("application/problem+json");
        List<String> fields = new ArrayList<>();
        r.body().path("errors").forEach(e -> fields.add(e.path("field").asString()));
        assertThat(fields).contains(field);
    }

    // ---- seeding and reading (V1 to V7 columns) ----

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

    void fee(UUID id, String date, String kind, String amount) {
        jdbc.update("insert into late_fee (invoice_id, fee_date, kind, amount) values (?, ?, ?, ?)",
                id, d(date), kind, new BigDecimal(amount));
        jdbc.update("update invoice set late_fees = late_fees + ?, version = version + 1 where id = ?",
                new BigDecimal(amount), id);
    }

    /** Fee lines of {@code total} (10.00 one-off plus the rest as one daily line) the day after {@code due}. */
    void fees(UUID id, String due, String total) {
        BigDecimal t = new BigDecimal(total);
        String first = d(due).plusDays(1).toString();
        fee(id, first, "ONE_OFF", "10.00");
        if (t.compareTo(new BigDecimal("10.00")) > 0) fee(id, first, "DAILY", t.subtract(new BigDecimal("10.00")).toPlainString());
    }

    void received(UUID id, String amount) {
        jdbc.update("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at) "
                + "values (?, ?, ?, date '2027-02-03', 'accountant', now())", UUID.randomUUID(), id, new BigDecimal(amount));
        jdbc.update("update invoice set paid = paid + ?, version = version + 1 where id = ?", new BigDecimal(amount), id);
    }

    /** A {@code PAID} installment of 316.67 settled by {@code cash} (326.99 means fees of 10.32 were paid too). */
    UUID paid(UUID contract, int installment, String due, String cash) {
        UUID id = seed(contract, installment, "316.67", due, "OVERDUE");
        BigDecimal fees = new BigDecimal(cash).subtract(new BigDecimal("316.67"));
        if (fees.signum() > 0) fees(id, due, fees.toPlainString());
        received(id, cash);
        jdbc.update("update invoice set status = 'PAID' where id = ?", id);
        return id;
    }

    /** An open installment: amount 316.67, late fees and the cash received so far. */
    UUID open(UUID contract, int installment, String due, String status, String fees, String received) {
        UUID id = seed(contract, installment, "316.67", due, status);
        if (fees != null) fees(id, due, fees);
        if (received != null) received(id, received);
        return id;
    }

    UUID finalInvoice(UUID contract, String amount, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, installment, installments, "
                + "issue_date, due_date, amount, status, issued_on, created_at, version, return_id, return_date, "
                + "months_of_use, km_per_year, km_allowance, km_driven, km_excess, excess_charge) "
                + "values (?, ?, ?, ?, 'FINAL', null, null, date '2027-01-18', date '2027-02-01', ?, ?, date '2027-01-18', "
                + "now(), 0, ?, date '2027-01-18', 8, 15000, 10000, 10000, 0, 0.00)",
                id, contract, UUID.randomUUID(), NAME, new BigDecimal(amount), status, UUID.randomUUID());
        return id;
    }

    /** The contract of the refund example: installment 1 paid by 326.99, installment 2 scheduled. */
    record Refund(UUID contract, UUID i1, UUID i2) {}

    Refund refund() {
        UUID c = UUID.randomUUID();
        return new Refund(c, paid(c, 1, "2027-02-01", "326.99"), seed(c, 2, "316.67", "2027-03-01", "SCHEDULED"));
    }

    /** The named race fixture: installments 1 and 3 paid by cash, installment 2 issued with outstanding 316.67. */
    Refund raceContract() {
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-02-01", "326.99");
        UUID i2 = seed(c, 2, "316.67", "2027-03-01", "ISSUED");
        paid(c, 3, "2027-04-01", "316.67");
        setClock("2027-03-03T10:00:00Z");
        return new Refund(c, i1, i2);
    }

    UUID third(Refund r) {
        return jdbc.queryForObject("select id from invoice where contract_id = ? and installment = 3", UUID.class, r.contract());
    }

    long version(UUID id) { return jdbc.queryForObject("select version from invoice where id = ?", Long.class, id); }

    String status(UUID id) { return jdbc.queryForObject("select status from invoice where id = ?", String.class, id); }

    BigDecimal money(String sql, Object... args) { return jdbc.queryForObject(sql, BigDecimal.class, args); }

    BigDecimal balanceRow(UUID contract) {
        return money("select coalesce((select balance from credit_balance where contract_id = ?), 0)", contract);
    }

    int creditEntries(UUID id) {
        return jdbc.queryForObject("select count(*) from invoice_payment where invoice_id = ? and source = 'CREDIT'",
                Integer.class, id);
    }

    int creditNoteRows(UUID id) {
        return jdbc.queryForObject("select count(*) from credit_note where invoice_id = ?", Integer.class, id);
    }

    Object snapshot(UUID id) {
        List<Object> all = new ArrayList<>(List.of(jdbc.queryForMap("select * from invoice where id = ?", id),
                jdbc.queryForList("select * from invoice_payment where invoice_id = ?", id),
                jdbc.queryForList("select * from late_fee where invoice_id = ? order by fee_date, kind", id)));
        if (built()) all.add(jdbc.queryForList("select * from credit_note where invoice_id = ?", id));
        return all;
    }

    Object contractSnapshot(UUID contract) {
        List<Object> all = new ArrayList<>(jdbc.queryForList("select * from invoice where contract_id = ? order by id", contract));
        all.add(jdbc.queryForList("select p.* from invoice_payment p join invoice i on i.id = p.invoice_id "
                + "where i.contract_id = ? order by p.id", contract));
        if (built()) {
            all.add(jdbc.queryForList("select * from credit_note where contract_id = ? order by id", contract));
            all.add(jdbc.queryForList("select * from credit_balance where contract_id = ?", contract));
        }
        return all;
    }

    // ---- Issue a credit note on a paid invoice ----

    @Test
    void refundPaidLateFees() {
        Refund x = refund();
        long before = version(x.i1());

        Resp r = credit(x.i1(), accountant(), body("10.32", "Bank transfer delayed by the bank", before));

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.location()).endsWith("/api/billing/invoices/" + x.i1());
        JsonNode b = r.body();
        assertThat(b.path("status").asString()).isEqualTo("PAID");
        assertThat(b.path("paid").asString()).isEqualTo("326.99");
        assertThat(b.path("outstanding").asString()).isEqualTo("0.00");
        assertThat(b.path("credited").asString()).isEqualTo("10.32");
        assertThat(b.path("creditable").asString()).isEqualTo("316.67");
        assertThat(b.path("creditNotes").size()).isEqualTo(1);
        JsonNode n = b.path("creditNotes").get(0);
        assertThat(n.path("amount").asString()).isEqualTo("10.32");
        assertThat(n.path("reason").asString()).isEqualTo("Bank transfer delayed by the bank");
        assertThat(n.path("issuedBy").asString()).isEqualTo("accountant");
        assertThat(n.path("issuedAt").asString()).isNotBlank();
        assertThat(b.path("version").asLong()).isEqualTo(before + 1);
        assertThat(version(x.i1())).isEqualTo(before + 1);
        assertThat(b.path("creditBalance").asString()).isEqualTo("10.32");
        assertThat(status(x.i2())).isEqualTo("SCHEDULED");
    }

    @Test
    void adminIssuesACreditNote() {
        Refund x = refund();
        Resp r = credit(x.i1(), TestJwt.token("admin", "admin"), body("10.00", "Goodwill", version(x.i1())));

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.body().path("creditNotes").get(0).path("issuedBy").asString()).isEqualTo("admin");
    }

    @Test
    void reasonIsTrimmed() {
        Refund x = refund();
        Resp r = creditWith(x.i1(), "10.00", "  Goodwill  ");

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.body().path("creditNotes").get(0).path("reason").asString()).isEqualTo("Goodwill");
        assertThat(jdbc.queryForObject("select reason from credit_note where invoice_id = ?", String.class, x.i1()))
                .isEqualTo("Goodwill");
    }

    @Test
    void amountAsAStringOrANumber() {
        Refund x = refund();
        Resp s = credit(x.i1(), accountant(), body("\"1.00\"", "Goodwill", version(x.i1())));
        Resp n = credit(x.i1(), accountant(), body("1.00", "Goodwill", version(x.i1())));

        assertThat(s.status()).as(s.raw()).isEqualTo(201);
        assertThat(n.status()).as(n.raw()).isEqualTo(201);
        assertThat(n.body().path("creditNotes").size()).isEqualTo(2);
        assertThat(n.body().path("creditNotes").get(0).path("amount").asString()).isEqualTo("1.00");
        assertThat(n.body().path("creditNotes").get(1).path("amount").asString()).isEqualTo("1.00");
    }

    // ---- Only cash paid on a settled invoice is creditable ----

    @Test
    void creditTheWholeCashPaid() {
        Refund x = refund();
        Resp r = credit(x.i1(), "326.99");

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.body().path("credited").asString()).isEqualTo("326.99");
        assertThat(r.body().path("creditable").asString()).isEqualTo("0.00");
    }

    @Test
    void aboveTheCashPaid() {
        Refund x = refund();
        Object before = contractSnapshot(x.contract());

        Resp r = credit(x.i1(), "327.00");

        assertFieldError(r, "amount");
        assertThat(contractSnapshot(x.contract())).isEqualTo(before);
    }

    @Test
    void netOfEarlierCreditNotes() {
        Refund x = refund();
        issued(x.i1(), "10.32");

        Resp first = credit(x.i1(), "316.68");
        Resp second = credit(x.i1(), "316.67");

        assertFieldError(first, "amount");
        assertThat(second.status()).as(second.raw()).isEqualTo(201);
        assertThat(second.body().path("credited").asString()).isEqualTo("326.99");
    }

    @Test
    void invoiceNotPaid() {
        UUID c = UUID.randomUUID();
        UUID scheduled = seed(c, 1, "316.67", "2027-02-01", "SCHEDULED");
        UUID voided = seed(c, 2, "316.67", "2027-03-01", "VOID");
        UUID issued = open(c, 3, "2027-04-01", "ISSUED", null, "100.00");
        UUID overdue = open(c, 4, "2027-01-01", "OVERDUE", "10.32", "316.67");
        Object before = contractSnapshot(c);

        for (UUID id : List.of(scheduled, voided, issued, overdue)) {
            Resp r = credit(id, "0.01");
            assertThat(status(id)).isNotEqualTo("PAID");
            assertFieldError(r, "amount");
        }
        assertThat(contractSnapshot(c)).isEqualTo(before);
    }

    @Test
    void paidByTheBalanceOnly() {
        setClock("2027-02-20T10:00:00Z");
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-02-01", "326.99");
        UUID i2 = open(c, 2, "2027-03-01", "ISSUED", null, null);
        issued(i1, "316.67");
        assertThat(status(i2)).isEqualTo("PAID");

        Resp r = credit(i2, "0.01");

        assertFieldError(r, "amount");
        assertThat(get(i2).body().path("creditable").asString()).isEqualTo("0.00");
    }

    @Test
    void paidPartlyByTheBalance() {
        setClock("2027-02-20T10:00:00Z");
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-02-01", "326.99");
        UUID i2 = open(c, 2, "2027-03-01", "ISSUED", null, null);
        issued(i1, "10.32");
        Resp p = pay(i2, "306.35", "2027-02-20", version(i2));
        assertThat(p.status()).as(p.raw()).isEqualTo(201);
        assertThat(status(i2)).isEqualTo("PAID");

        Resp first = credit(i2, "306.36");
        Resp second = credit(i2, "306.35");

        assertFieldError(first, "amount");
        assertThat(second.status()).as(second.raw()).isEqualTo(201);
    }

    @Test
    void finalInvoiceOf0_00() {
        UUID id = finalInvoice(UUID.randomUUID(), "0.00", "PAID");
        assertFieldError(credit(id, "0.01"), "amount");
    }

    // ---- The credit balance of a contract ----

    @Test
    void balanceLeftOnAClosedContractIsShownOnEveryInvoice() {
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-02-01", "326.99");
        UUID i2 = seed(c, 2, "316.67", "2027-03-01", "VOID");
        UUID i3 = paid(c, 3, "2027-04-01", "316.67");

        issued(i1, "10.32");

        assertThat(balanceRow(c)).isEqualByComparingTo("10.32");
        for (UUID id : List.of(i1, i2, i3)) {
            assertThat(get(id).body().path("creditBalance").asString()).isEqualTo("10.32");
        }
        assertThat(creditEntries(i2) + creditEntries(i3)).isZero();
    }

    // ---- The balance pays open invoices oldest first ----

    /** Installment 2 overdue after the run on 2027-03-03: fees 10.16 (10.00 + 0.16), nothing paid. */
    Refund overdueTrap() {
        setClock("2027-03-03T10:00:00Z");
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-02-01", "326.99");
        UUID i2 = seed(c, 2, "316.67", "2027-03-01", "OVERDUE");
        fee(i2, "2027-03-02", "ONE_OFF", "10.00");
        fee(i2, "2027-03-02", "DAILY", "0.16");
        return new Refund(c, i1, i2);
    }

    @Test
    void balancePaysAnOverdueInvoice() {
        Refund x = overdueTrap();
        long v2 = version(x.i2());

        Resp r = credit(x.i1(), "200.00");

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        JsonNode i2 = get(x.i2()).body();
        assertThat(i2.path("paid").asString()).isEqualTo("200.00");
        assertThat(i2.path("outstanding").asString()).isEqualTo("126.83");
        assertThat(i2.path("status").asString()).isEqualTo("OVERDUE");
        assertThat(i2.path("version").asLong()).isEqualTo(v2 + 1);
        assertThat(i2.path("payments").size()).isEqualTo(1);
        JsonNode p = i2.path("payments").get(0);
        assertThat(p.path("amount").asString()).isEqualTo("200.00");
        assertThat(p.path("source").asString()).isEqualTo("CREDIT");
        assertThat(p.path("paidOn").asString()).isEqualTo("2027-03-03");
        assertThat(p.path("recordedBy").asString()).isEqualTo("system");
        assertThat(r.body().path("creditBalance").asString()).isEqualTo("0.00");
        assertThat(balanceRow(x.contract())).isEqualByComparingTo("0.00");
    }

    @Test
    void dailyFeesFromTheNextDay() {
        Refund x = overdueTrap();
        issued(x.i1(), "200.00");

        job.run(d("2027-03-04"));
        job.run(d("2027-03-05"));

        List<String> lines = jdbc.queryForList("select fee_date || ' ' || kind || ' ' || amount from late_fee "
                + "where invoice_id = ? order by fee_date, kind", String.class, x.i2());
        assertThat(lines).contains("2027-03-03 DAILY 0.16", "2027-03-04 DAILY 0.06");
    }

    @Test
    void severalOpenInvoices() {
        setClock("2027-02-20T10:00:00Z");
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-01-15", "326.99");
        UUID overdue = open(c, 2, "2027-02-01", "OVERDUE", "10.32", "200.00");
        UUID issued = open(c, 3, "2027-03-15", "ISSUED", null, null);
        assertThat(get(overdue).body().path("outstanding").asString()).isEqualTo("126.99");

        Resp r = credit(i1, "300.00");

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(status(overdue)).isEqualTo("PAID");
        JsonNode o = get(overdue).body();
        assertThat(o.path("outstanding").asString()).isEqualTo("0.00");
        assertThat(money("select amount from invoice_payment where invoice_id = ? and source = 'CREDIT'", overdue))
                .isEqualByComparingTo("126.99");
        JsonNode s = get(issued).body();
        assertThat(s.path("status").asString()).isEqualTo("ISSUED");
        assertThat(s.path("outstanding").asString()).isEqualTo("143.66");
        assertThat(money("select amount from invoice_payment where invoice_id = ? and source = 'CREDIT'", issued))
                .isEqualByComparingTo("173.01");
        assertThat(balanceRow(c)).isEqualByComparingTo("0.00");
    }

    @Test
    void balanceLargerThanWhatIsOpen() {
        setClock("2027-02-20T10:00:00Z");
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-01-15", "326.99");
        UUID i2 = open(c, 2, "2027-03-01", "ISSUED", null, "216.67");
        assertThat(get(i2).body().path("outstanding").asString()).isEqualTo("100.00");

        Resp r = credit(i1, "150.00");

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(status(i2)).isEqualTo("PAID");
        assertThat(money("select amount from invoice_payment where invoice_id = ? and source = 'CREDIT'", i2))
                .isEqualByComparingTo("100.00");
        assertThat(r.body().path("creditBalance").asString()).isEqualTo("50.00");
        assertThat(balanceRow(c)).isEqualByComparingTo("50.00");
    }

    @Test
    void openFeesEndTheOverdueTrap() {
        setClock("2027-02-20T10:00:00Z");
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-01-15", "326.99");
        UUID trap = open(c, 2, "2027-02-01", "OVERDUE", "10.32", "316.67");
        assertThat(get(trap).body().path("outstanding").asString()).isEqualTo("10.32");

        Resp r = credit(i1, "10.32");

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(status(trap)).isEqualTo("PAID");
        assertThat(get(trap).body().path("outstanding").asString()).isEqualTo("0.00");
    }

    @Test
    void unissuedAndVoidInvoicesAreSkipped() {
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-02-01", "326.99");
        UUID scheduled = seed(c, 2, "316.67", "2027-03-01", "SCHEDULED");
        UUID voided = seed(c, 3, "316.67", "2027-04-01", "VOID");
        Object s = snapshot(scheduled), v = snapshot(voided);

        Resp r = credit(i1, "50.00");

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(snapshot(scheduled)).isEqualTo(s);
        assertThat(snapshot(voided)).isEqualTo(v);
        assertThat(creditEntries(scheduled) + creditEntries(voided)).isZero();
        assertThat(balanceRow(c)).isEqualByComparingTo("50.00");
    }

    // ---- An allocation counts as a payment ----

    @Test
    void paymentCheckedAgainstTheNewOutstandingAmount() {
        setClock("2027-02-20T10:00:00Z");
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-02-01", "326.99");
        UUID i2 = open(c, 2, "2027-03-01", "ISSUED", null, null);
        issued(i1, "10.32");
        assertThat(get(i2).body().path("outstanding").asString()).isEqualTo("306.35");

        Resp first = pay(i2, "306.36", "2027-02-20", version(i2));
        Resp second = pay(i2, "306.35", "2027-02-20", version(i2));

        assertFieldError(first, "amount");
        assertThat(second.status()).as(second.raw()).isEqualTo(201);
        assertThat(second.body().path("status").asString()).isEqualTo("PAID");
        List<String> sources = new ArrayList<>();
        second.body().path("payments").forEach(p -> sources.add(p.path("source").asString()));
        assertThat(sources).containsExactlyInAnyOrder("CREDIT", "PAYMENT");
        assertThat(get(i1).body().path("payments").get(0).path("source").asString()).isEqualTo("PAYMENT");
    }

    @Test
    void waiverAfterAnAllocation() {
        setClock("2027-02-20T10:00:00Z");
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-01-15", "326.99");
        UUID i2 = open(c, 2, "2027-02-01", "OVERDUE", "10.32", null);
        issued(i1, "316.67");
        assertThat(get(i2).body().path("outstanding").asString()).isEqualTo("10.32");

        Resp r = waive(i2, "Goodwill", version(i2));

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("waiver").path("amount").asString()).isEqualTo("10.32");
        assertThat(r.body().path("outstanding").asString()).isEqualTo("0.00");
        assertThat(r.body().path("status").asString()).isEqualTo("PAID");
    }

    @Test
    void creditNotesAndPaymentsWithEqualTimestampsSortById() {
        UUID c = UUID.randomUUID();
        UUID i1 = seed(c, 1, "316.67", "2027-02-01", "OVERDUE");
        fees(i1, "2027-02-01", "10.32");
        UUID p1 = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
        UUID p2 = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
        for (Object[] row : new Object[][] {{p2, "226.99"}, {p1, "100.00"}}) {
            jdbc.update("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at) values "
                    + "(?, ?, ?, date '2027-02-03', 'accountant', timestamptz '2027-02-03 10:00:00+00')",
                    row[0], i1, new BigDecimal((String) row[1]));
        }
        jdbc.update("update invoice set paid = 326.99, status = 'PAID' where id = ?", i1);
        UUID n1 = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
        UUID n2 = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
        for (Object[] row : new Object[][] {{n2, "2.00"}, {n1, "1.00"}}) {
            jdbc.update("insert into credit_note (id, invoice_id, contract_id, amount, reason, issued_by, issued_at) values "
                    + "(?, ?, ?, ?, 'Goodwill', 'accountant', timestamptz '2027-02-04 10:00:00+00')",
                    row[0], i1, c, new BigDecimal((String) row[1]));
        }
        jdbc.update("update invoice set credited = 3.00 where id = ?", i1);
        jdbc.update("insert into credit_balance (contract_id, balance, updated_at) values (?, 3.00, now())", c);

        JsonNode b = get(i1).body();

        assertThat(b.path("payments").get(0).path("amount").asString()).isEqualTo("100.00");
        assertThat(b.path("payments").get(1).path("amount").asString()).isEqualTo("226.99");
        assertThat(b.path("creditNotes").get(0).path("amount").asString()).isEqualTo("1.00");
        assertThat(b.path("creditNotes").get(1).path("amount").asString()).isEqualTo("2.00");
    }

    // ---- Credit-note checks run in a fixed order ----

    @Test
    void invalidFields() {
        Refund x = refund();
        long v = version(x.i1());
        Object before = contractSnapshot(x.contract());
        String ok = "\"amount\":1.00,\"reason\":\"x\",\"version\":" + v;

        assertFieldError(credit(x.i1(), accountant(), "{\"reason\":\"x\",\"version\":" + v + "}"), "amount");
        for (String amount : List.of("0", "-1.00", "1.001", "12345678901.00")) {
            assertFieldError(credit(x.i1(), accountant(), body(amount, "x", v)), "amount");
        }
        assertFieldError(credit(x.i1(), accountant(), "{\"amount\":1.00,\"version\":" + v + "}"), "reason");
        assertFieldError(credit(x.i1(), accountant(), "{\"amount\":1.00,\"reason\":null,\"version\":" + v + "}"), "reason");
        assertFieldError(credit(x.i1(), accountant(), body("1.00", "   ", v)), "reason");
        assertFieldError(credit(x.i1(), accountant(), body("1.00", "a".repeat(501), v)), "reason");
        assertFieldError(credit(x.i1(), accountant(), "{\"amount\":1.00,\"reason\":[\"x\"],\"version\":" + v + "}"), "reason");
        assertFieldError(credit(x.i1(), accountant(), "{\"amount\":1.00,\"reason\":\"x\"}"), "version");
        assertFieldError(credit(x.i1(), accountant(), "{" + ok + ",\"paidOn\":\"2027-02-05\"}"), "paidOn");
        assertThat(contractSnapshot(x.contract())).isEqualTo(before);
    }

    @Test
    void reasonOfInvisibleCharactersOnly() {
        Refund x = refund();
        Object before = contractSnapshot(x.contract());
        for (String reason : List.of("\u00A0", "\u200B", "\uFEFF", "\u2003", " \u00A0 \u200B\uFEFF \u2003 ", "\u200B \u00A0")) {
            assertFieldError(credit(x.i1(), accountant(), body("1.00", reason, version(x.i1()))), "reason");
        }
        assertThat(contractSnapshot(x.contract())).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from credit_note where invoice_id = ?", Integer.class, x.i1())).isZero();
    }

    @Test
    void visibleTextWithInvisibleCharacters() {
        Refund x = refund();
        Resp r = creditWith(x.i1(), "1.00", "Goodwill\u00A0");
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
    }

    @Test
    void malformedBody() {
        Refund x = refund();
        Object before = contractSnapshot(x.contract());
        Resp r = credit(x.i1(), accountant(), "{\"amount\": ");

        assertThat(r.status()).as(r.raw()).isEqualTo(400);
        assertThat(r.contentType()).contains("application/problem+json");
        assertThat(r.body().path("detail").asString()).isEqualTo("Malformed request body");
        assertThat(contractSnapshot(x.contract())).isEqualTo(before);
    }

    @Test
    void longestReason() {
        Refund x = refund();
        Resp r = creditWith(x.i1(), "1.00", "a".repeat(500));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
    }

    @Test
    void validationBeforeExistence() {
        assertFieldError(credit(UUID.randomUUID(), accountant(), body("1.00", "   ", 0)), "reason");
    }

    @Test
    void unknownInvoice() {
        Resp r = credit(UUID.randomUUID(), accountant(), body("1.00", "Goodwill", 0));
        assertThat(r.status()).as(r.raw()).isEqualTo(404);
    }

    @Test
    void staleVersionBeforeTheAmountCheck() {
        UUID id = seed(UUID.randomUUID(), 1, "316.67", "2027-02-01", "VOID");
        long stale = version(id) + 5;
        Object before = snapshot(id);

        Resp r = credit(id, accountant(), body("1.00", "Goodwill", stale));

        assertThat(r.status()).as(r.raw()).isEqualTo(409);
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void tokenWithoutAUsableUsername() {
        Refund x = refund();
        assertThat(credit(x.i1(), "0.01").status()).as("control: an accountant can issue it").isEqualTo(201);
        Object before = contractSnapshot(x.contract());
        String invalid = "{\"reason\":\"   \",\"version\":" + version(x.i1()) + "}";
        for (String token : List.of(TestJwt.withoutUsername("accountant"), TestJwt.token("", "accountant"),
                TestJwt.token("   ", "accountant"), TestJwt.token("u".repeat(256), "accountant"))) {
            assertThat(credit(x.i1(), token, invalid).status()).isEqualTo(403);
        }
        assertThat(credit(x.i1(), TestJwt.withoutUsername("accountant"), body("1.00", "Goodwill", version(x.i1()))).status())
                .isEqualTo(403);
        assertThat(contractSnapshot(x.contract())).isEqualTo(before);
    }

    // ---- Credit-note access by role ----

    @Test
    void readersCannotIssueCreditNotes() {
        Refund x = refund();
        assertThat(credit(x.i1(), "0.01").status()).as("control: an accountant can issue it").isEqualTo(201);
        Object before = contractSnapshot(x.contract());
        String valid = body("1.00", "Goodwill", version(x.i1()));
        for (String token : List.of(TestJwt.token("sales", "sales"), TestJwt.token("credit", "credit-officer"),
                TestJwt.token("fleet", "fleet-manager"))) {
            assertThat(credit(x.i1(), token, valid).status()).isEqualTo(403);
            assertThat(credit(x.i1(), token, "{\"reason\":\"   \"}").status()).as("403 before the body").isEqualTo(403);
            assertThat(credit(x.i1(), token, "{not json").status()).as("403 before the body").isEqualTo(403);
        }
        assertThat(contractSnapshot(x.contract())).isEqualTo(before);
    }

    @Test
    void serviceRoleCannotIssueCreditNotes() {
        Refund x = refund();
        assertThat(credit(x.i1(), "0.01").status()).as("control: an accountant can issue it").isEqualTo(201);
        String token = TestJwt.token("billing-service", "billing-service");
        assertThat(credit(x.i1(), token, body("1.00", "Goodwill", version(x.i1()))).status()).isEqualTo(403);
        assertThat(credit(x.i1(), token, "{not json").status()).isEqualTo(403);
    }

    @Test
    void noToken() {
        Refund x = refund();
        assertThat(credit(x.i1(), "0.01").status()).as("control: an accountant can issue it").isEqualTo(201);
        assertThat(credit(x.i1(), null, "{not json").status()).isEqualTo(401);
        assertThat(credit(x.i1(), null, "{\"reason\":\"   \"}").status()).isEqualTo(401);
        assertThat(credit(x.i1(), "not-a-token", "{not json").status()).isEqualTo(401);
        assertThat(credit(x.i1(), TestJwt.expired("accountant", "accountant"), "{\"reason\":\"   \"}").status()).isEqualTo(401);
    }

    // ---- Credit notes and concurrent changes ----

    <T> List<T> together(List<Callable<T>> calls) throws Exception {
        var gate = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        for (var c : calls) futures.add(threads.submit(() -> { gate.await(); return c.call(); }));
        gate.countDown();
        List<T> out = new ArrayList<>();
        for (var f : futures) out.add(f.get(30, TimeUnit.SECONDS));
        return out;
    }

    @Test
    void creditNoteAndPaymentOnThePaidToInvoiceAtOnce() throws Exception {
        Refund x = raceContract();
        long v1 = version(x.i1()), v2 = version(x.i2());

        var rs = together(List.<Callable<Resp>>of(
                () -> credit(x.i1(), accountant(), body("100.00", "Goodwill", v1)),
                () -> pay(x.i2(), "316.67", "2027-03-03", v2)));
        Resp credit = rs.get(0), pay = rs.get(1);

        assertThat(credit.status()).as(credit.raw()).isEqualTo(201);
        assertThat(version(x.i1())).isEqualTo(v1 + 1);
        assertThat(version(x.i2())).isEqualTo(v2 + 1);
        if (pay.status() == 201) {
            assertThat(status(x.i2())).isEqualTo("PAID");
            assertThat(creditEntries(x.i2())).isZero();
            assertThat(balanceRow(x.contract())).isEqualByComparingTo("100.00");
        } else {
            assertThat(pay.status()).as(pay.raw()).isEqualTo(409);
            assertThat(creditEntries(x.i2())).isEqualTo(1);
            assertThat(get(x.i2()).body().path("outstanding").asString()).isEqualTo("216.67");
            assertThat(balanceRow(x.contract())).isEqualByComparingTo("0.00");
        }
    }

    @Test
    void twoCreditNotesOnOneContractAtOnce() throws Exception {
        Refund x = raceContract();
        UUID i3 = third(x);
        long v1 = version(x.i1()), v3 = version(i3), v2 = version(x.i2());

        var rs = together(List.<Callable<Resp>>of(
                () -> credit(x.i1(), accountant(), body("200.00", "Goodwill", v1)),
                () -> credit(i3, accountant(), body("200.00", "Goodwill", v3))));

        assertThat(rs.get(0).status()).as(rs.get(0).raw()).isEqualTo(201);
        assertThat(rs.get(1).status()).as(rs.get(1).raw()).isEqualTo(201);
        List<BigDecimal> entries = jdbc.queryForList("select amount from invoice_payment where invoice_id = ? and source = 'CREDIT'",
                BigDecimal.class, x.i2());
        assertThat(entries).usingElementComparator(BigDecimal::compareTo)
                .containsExactlyInAnyOrder(new BigDecimal("200.00"), new BigDecimal("116.67"));
        assertThat(status(x.i2())).isEqualTo("PAID");
        assertThat(version(x.i2())).isEqualTo(v2 + 2);
        assertThat(balanceRow(x.contract())).isEqualByComparingTo("83.33");
    }

    @Test
    void twoCreditNotesOnOneInvoiceWithTheSameVersion() throws Exception {
        Refund x = raceContract();
        long v1 = version(x.i1());

        var rs = together(List.<Callable<Resp>>of(
                () -> credit(x.i1(), accountant(), body("10.00", "Goodwill", v1)),
                () -> credit(x.i1(), accountant(), body("10.00", "Goodwill", v1))));

        assertThat(rs.stream().map(Resp::status).toList()).containsExactlyInAnyOrder(201, 409);
        assertThat(money("select credited from invoice where id = ?", x.i1())).isEqualByComparingTo("10.00");
        assertThat(version(x.i1())).isEqualTo(v1 + 1);
        assertThat(creditNoteRows(x.i1())).isEqualTo(1);
    }

    @Test
    void waiverWithAVersionFromBeforeAnAllocation() {
        setClock("2027-02-20T10:00:00Z");
        UUID c = UUID.randomUUID();
        UUID i1 = paid(c, 1, "2027-01-15", "326.99");
        UUID i2 = open(c, 2, "2027-02-01", "OVERDUE", "10.32", null);
        long readBefore = version(i2);
        issued(i1, "100.00");
        assertThat(creditEntries(i2)).isEqualTo(1);

        Resp r = waive(i2, "Goodwill", readBefore);

        assertThat(r.status()).as(r.raw()).isEqualTo(409);
        assertThat(money("select fees_waived from invoice where id = ?", i2)).isEqualByComparingTo("0.00");
        assertThat(money("select late_fees from invoice where id = ?", i2)).isEqualByComparingTo("10.32");
        assertThat(creditEntries(i2)).isEqualTo(1);
    }

    // ---- Credit notes are shown and kept private ----

    @Test
    void detailForAnAccountant() {
        Refund x = refund();
        assertThat(creditWith(x.i1(), "10.32", REASON).status()).isEqualTo(201);

        for (String token : List.of(accountant(), TestJwt.token("admin", "admin"))) {
            Resp r = get(x.i1(), token);
            assertThat(r.status()).isEqualTo(200);
            JsonNode b = r.body();
            assertThat(b.path("credited").asString()).isEqualTo("10.32");
            assertThat(b.path("creditable").asString()).isEqualTo("316.67");
            assertThat(b.path("creditNotes").size()).isEqualTo(1);
            JsonNode n = b.path("creditNotes").get(0);
            assertThat(n.path("amount").asString()).isEqualTo("10.32");
            assertThat(n.path("reason").asString()).isEqualTo(REASON);
            assertThat(n.path("issuedBy").asString()).isEqualTo("accountant");
            assertThat(n.path("issuedAt").asString()).isNotBlank();
            assertThat(b.path("creditBalance").asString()).isEqualTo("10.32");
            assertThat(b.path("payments").get(0).path("amount").asString()).isEqualTo("326.99");
            assertThat(b.path("payments").get(0).path("source").asString()).isEqualTo("PAYMENT");
        }
    }

    @Test
    void readersDoNotSeeTheReason() {
        Refund x = refund();
        assertThat(creditWith(x.i1(), "10.32", REASON).status()).isEqualTo(201);

        for (String token : List.of(TestJwt.token("sales", "sales"), TestJwt.token("credit", "credit-officer"))) {
            Resp r = get(x.i1(), token);
            assertThat(r.status()).isEqualTo(200);
            JsonNode n = r.body().path("creditNotes").get(0);
            assertThat(n.path("amount").asString()).isEqualTo("10.32");
            assertThat(n.path("issuedBy").asString()).isEqualTo("accountant");
            assertThat(n.path("issuedAt").asString()).isNotBlank();
            assertThat(n.has("reason")).as(r.raw()).isFalse();
            assertThat(r.raw()).doesNotContain(REASON).doesNotContain("Jane Doe");
        }
    }

    @Test
    void invoiceWithoutCreditNotes() {
        UUID id = open(UUID.randomUUID(), 1, "2027-02-01", "ISSUED", null, null);
        Resp r = get(id);

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().path("credited").asString()).isEqualTo("0.00");
        assertThat(r.body().path("creditable").asString()).isEqualTo("0.00");
        assertThat(r.body().path("creditNotes").isArray()).as(r.raw()).isTrue();
        assertThat(r.body().path("creditNotes").size()).isZero();
        assertThat(r.body().path("creditBalance").asString()).isEqualTo("0.00");
    }

    @Test
    void listItems() {
        Refund x = refund();
        assertThat(creditWith(x.i1(), "10.32", REASON).status()).isEqualTo(201);

        Resp r = call("GET", "/api/billing/invoices?contractId=" + x.contract(), accountant(), null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("items").size()).isEqualTo(2);
        r.body().path("items").forEach(item -> {
            assertThat(item.has("creditNotes")).isFalse();
            assertThat(item.has("creditBalance")).isFalse();
            assertThat(item.has("reason")).isFalse();
        });
        assertThat(r.raw()).doesNotContain(REASON);
    }

    @Test
    void nothingPrivateInErrorsAndLogs() {
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        var root = (Logger) org.slf4j.LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.addAppender(appender);
        List<Resp> problems = new ArrayList<>();
        List<Integer> statuses = new ArrayList<>();
        try {
            Refund x = refund();
            long v = version(x.i1());
            Resp ok = credit(x.i1(), accountant(), body("10.32", REASON, v));
            statuses.add(ok.status());
            problems.add(credit(x.i1(), accountant(), body("10.32", REASON, v))); // 409
            problems.add(credit(x.i1(), accountant(), "{\"amount\":10.32,\"reason\":" + JSON.writeValueAsString(REASON) + "}")); // 422
            problems.add(credit(x.i1(), accountant(), body("500.00", REASON, version(x.i1())))); // 422 above creditable
        } finally {
            root.detachAppender(appender);
        }
        assertThat(statuses).containsExactly(201);
        assertThat(problems.stream().map(Resp::status)).containsExactly(409, 422, 422);
        List<String> texts = new ArrayList<>(problems.stream().map(Resp::raw).toList());
        appender.list.forEach(e -> texts.add(e.getFormattedMessage()
                + (e.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(e.getThrowableProxy()))));
        for (String t : texts) {
            assertThat(t).doesNotContain(REASON).doesNotContain("Jane Doe").doesNotContain("hospital").doesNotContain(NAME)
                    .doesNotContain("10.32").doesNotContain("316.67").doesNotContain("326.99").doesNotContain("500.00");
        }
    }
}
