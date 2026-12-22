package lab.erp.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The daily job through the database: invoices and payments are seeded with SQL, the job is called directly with a
 * business date ({@code BillingJob.run(LocalDate)}, design D6), the cron is off. Races follow design D13: a second
 * thread holds the invoice row with {@code select ... for update}, the job's versioned update blocks on it, the
 * thread commits a change that bumps the version, and the job must retry on fresh state.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class BillingJobTests {

    static final BigDecimal A = new BigDecimal("316.67");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("CONTRACT_SERVICE_URL", () -> "http://localhost:1");
        r.add("KEYCLOAK_INTERNAL_URL", () -> "http://localhost:1");
        r.add("KEYCLOAK_PUBLIC_URL", () -> "http://localhost:8180");
        r.add("ERP_BILLING_CLIENT_SECRET", () -> "test-billing-secret");
        r.add("erp.billing.job.cron", () -> "-");
    }

    @LocalServerPort int port;
    @Autowired BillingJob job;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired ConfigurableApplicationContext context;

    private Instant clockAtStart;
    private final ExecutorService threads = Executors.newCachedThreadPool();

    @BeforeEach
    void clean() {
        clockAtStart = SettableClockConfig.CLOCK.instant();
        jdbc.update("delete from credit_note");
        jdbc.update("delete from credit_balance");
        jdbc.update("delete from late_fee");
        jdbc.update("delete from invoice_payment");
        jdbc.update("delete from invoice");
    }

    @AfterEach
    void restoreClock() {
        threads.shutdownNow();
        setClock(clockAtStart);
        assertCreditInvariants();
    }

    /** The two invariants of the credit-notes spec, after every test. */
    void assertCreditInvariants() {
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
        assertThat(jdbc.queryForList("select i.id::text from invoice i where i.credited > coalesce((select sum(p.amount) "
                + "from invoice_payment p where p.invoice_id = i.id and p.source = 'PAYMENT'), 0)", String.class))
                .as("invariant: credited <= sum of PAYMENT entries").isEmpty();
    }

    static void setClock(Instant t) {
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), t));
    }

    // ---- seeding and reading ----

    static LocalDate d(String s) { return LocalDate.parse(s); }

    void run(String businessDate) { job.run(d(businessDate)); }

    /** An invoice due on {@code due}, issue date 14 days before; ISSUED and later statuses carry issuedOn. */
    UUID seed(UUID contract, int installment, int of, String amount, String due, String status) {
        UUID id = UUID.randomUUID();
        LocalDate dueDate = d(due);
        LocalDate issue = dueDate.minusDays(14);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, "
                + "issue_date, due_date, amount, status, issued_on, created_at, version) "
                + "values (?, ?, ?, 'Job Leasing GmbH', ?, ?, ?, ?, ?, ?, ?, now(), 0)",
                id, contract, UUID.randomUUID(), installment, of, issue, dueDate, new BigDecimal(amount), status,
                status.equals("SCHEDULED") ? null : issue);
        return id;
    }

    UUID seed(String amount, String due, String status) {
        return seed(UUID.randomUUID(), 1, 1, amount, due, status);
    }

    /** What the payment API does: a payment row, paid up, version bumped, PAID when nothing is outstanding. */
    void pay(UUID id, String amount, String paidOn) {
        jdbc.update("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at) "
                + "values (?, ?, ?, ?, 'accountant', now())", UUID.randomUUID(), id, new BigDecimal(amount), d(paidOn));
        jdbc.update("update invoice set paid = paid + ?, version = version + 1, "
                + "status = case when amount + late_fees - (paid + ?) = 0 then 'PAID' else status end where id = ?",
                new BigDecimal(amount), new BigDecimal(amount), id);
    }

    Map<String, Object> inv(UUID id) { return jdbc.queryForMap("select * from invoice where id = ?", id); }

    String status(UUID id) { return (String) inv(id).get("status"); }

    LocalDate issuedOn(UUID id) {
        var v = inv(id).get("issued_on");
        return v == null ? null : ((java.sql.Date) v).toLocalDate();
    }

    BigDecimal lateFees(UUID id) { return (BigDecimal) inv(id).get("late_fees"); }

    /** "2027-02-02 DAILY 0.16", by date with the one-off first. */
    List<String> fees(UUID id) {
        return jdbc.queryForList("select fee_date, kind, amount from late_fee where invoice_id = ? order by fee_date, kind desc", id)
                .stream().map(r -> r.get("fee_date") + " " + r.get("kind") + " " + ((BigDecimal) r.get("amount")).toPlainString()).toList();
    }

    List<String> dailyDates(UUID id) {
        return jdbc.queryForList("select fee_date from late_fee where invoice_id = ? and kind = 'DAILY' order by fee_date",
                String.class, id);
    }

    /** Everything a run may touch, to prove "changes nothing". */
    Object snapshot() {
        return List.of(jdbc.queryForList("select id, status, version, late_fees, paid, issued_on from invoice order by id"),
                jdbc.queryForList("select invoice_id, fee_date, kind, amount from late_fee order by invoice_id, fee_date, kind"));
    }

    void assertLateFeesAreTheSumOfTheLines(UUID id) {
        BigDecimal sum = jdbc.queryForObject("select coalesce(sum(amount), 0) from late_fee where invoice_id = ?", BigDecimal.class, id);
        assertThat(lateFees(id)).isEqualByComparingTo(sum);
    }

    // ---- The daily job issues invoices ----

    /** Installment 1 due 2027-02-01 (issue 2027-01-18), installment 2 due 2027-03-01 (issue 2027-02-15). */
    UUID[] twoScheduled() {
        UUID c = UUID.randomUUID();
        return new UUID[] {seed(c, 1, 2, "316.67", "2027-02-01", "SCHEDULED"), seed(c, 2, 2, "316.67", "2027-03-01", "SCHEDULED")};
    }

    @Test
    void issueOnTheIssueDate() {
        var i = twoScheduled();
        run("2027-01-18");
        assertThat(status(i[0])).isEqualTo("ISSUED");
        assertThat(issuedOn(i[0])).isEqualTo(d("2027-01-18"));
        assertThat(status(i[1])).isEqualTo("SCHEDULED");
        assertThat(issuedOn(i[1])).isNull();
    }

    @Test
    void dayBeforeTheIssueDate() {
        var i = twoScheduled();
        run("2027-01-17");
        assertThat(status(i[0])).isEqualTo("SCHEDULED");
        assertThat(issuedOn(i[0])).isNull();
    }

    @Test
    void businessDateInBerlinNotUtc() {
        var i = twoScheduled();
        setClock(Instant.parse("2027-01-17T23:30:00Z")); // 00:30 on 2027-01-18 in Berlin
        // the start-up trigger of design D6 takes the business date from the injected clock
        context.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0], context, Duration.ZERO));

        await().atMost(Duration.ofSeconds(10)).until(() -> status(i[0]).equals("ISSUED"));
        assertThat(issuedOn(i[0])).isEqualTo(d("2027-01-18"));
        assertThat(status(i[1])).isEqualTo("SCHEDULED");
    }

    @Test
    void catchUpAfterMissedDays() {
        var i = twoScheduled();
        run("2027-02-20"); // no run between 2027-01-10 and 2027-02-20
        assertThat(issuedOn(i[0])).isEqualTo(d("2027-02-20"));
        assertThat(issuedOn(i[1])).isEqualTo(d("2027-02-20"));
        assertThat(status(i[1])).isEqualTo("ISSUED");
        // installment 1 (due 2027-02-01) is also past due in that run, so it is OVERDUE by the rules of the
        // next requirement; the scenario text says ISSUED. See the report of task 3.1.
    }

    @Test
    void voidedInvoicesAreNeverIssuedByALaterRun() {
        UUID c = UUID.randomUUID();
        List<UUID> all = new java.util.ArrayList<>();
        for (int n = 1; n <= 48; n++) {
            all.add(seed(c, n, 48, "316.67", d("2027-01-01").plusMonths(n).toString(), "SCHEDULED"));
        }
        kafka.send(new org.apache.kafka.clients.producer.ProducerRecord<>("contract.contract-events", c.toString(),
                "{\"tenantId\":\"acme\",\"eventId\":\"" + UUID.randomUUID() + "\",\"type\":\"ContractCancelled\",\"occurredAt\":\"2027-01-05T10:00:00Z\","
                        + "\"contractId\":\"" + c + "\"}"));
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.queryForObject(
                "select count(*) from invoice where contract_id = ? and status = 'VOID'", Integer.class, c) == 48);

        run("2031-12-31");

        assertThat(jdbc.queryForObject("select count(*) from invoice where contract_id = ? and status = 'VOID' "
                + "and issued_on is null", Integer.class, c)).isEqualTo(48);
        all.forEach(id -> assertThat(fees(id)).isEmpty());
    }

    // ---- The scheduled run logs the exception class only (task 8.2) ----

    @Test
    void scheduledRunWithAFailingIdQueryLogsTheExceptionClassOnly() {
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        var root = (Logger) org.slf4j.LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.addAppender(appender);
        jdbc.execute("alter table invoice rename to invoice_renamed");
        try {
            assertThatCode(job::scheduled).doesNotThrowAnyException();
        } finally {
            jdbc.execute("alter table invoice_renamed rename to invoice");
            root.detachAppender(appender);
        }
        String all = String.join("\n", appender.list.stream()
                .filter(e -> e.getLoggerName().contains("BillingJob"))
                .map(e -> e.getFormattedMessage() + (e.getThrowableProxy() == null ? ""
                        : "\n" + ThrowableProxyUtil.asString(e.getThrowableProxy())))
                .toList());
        assertThat(all).contains("BadSqlGrammarException");
        assertThat(all).doesNotContainIgnoringCase("select").doesNotContain("from invoice")
                .doesNotContain("does not exist").doesNotContain("PSQLException").doesNotContain("\tat ");
    }

    // ---- Unpaid invoices become overdue ----

    @Test
    void overdueTheDayAfterTheDueDate() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        run("2027-02-01");
        assertThat(status(id)).isEqualTo("ISSUED");
        run("2027-02-02");
        assertThat(status(id)).isEqualTo("OVERDUE");
    }

    @Test
    void monthEnd() {
        UUID id = seed("316.67", "2027-02-28", "ISSUED");
        run("2027-03-01");
        assertThat(status(id)).isEqualTo("OVERDUE");
    }

    @Test
    void paidOnTheDueDate() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        pay(id, "316.67", "2027-02-01");
        run("2027-02-02");
        assertThat(status(id)).isEqualTo("PAID");
        assertThat(lateFees(id)).isEqualByComparingTo("0.00");
        assertThat(fees(id)).isEmpty();
    }

    @Test
    void partlyPaidByTheDueDate() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        pay(id, "100.00", "2027-02-01");
        run("2027-02-02");
        assertThat(status(id)).isEqualTo("OVERDUE");
    }

    @Test
    void issuedAndOverdueInOneRun() {
        UUID id = seed("316.67", "2027-02-01", "SCHEDULED"); // issue date 2027-01-18, stored late on 2027-02-05
        run("2027-02-05");
        assertThat(status(id)).isEqualTo("OVERDUE");
        assertThat(issuedOn(id)).isEqualTo(d("2027-02-05"));
        assertThat(fees(id)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16",
                "2027-02-03 DAILY 0.16", "2027-02-04 DAILY 0.16");
        assertThat(lateFees(id)).isEqualByComparingTo("10.48");
    }

    // ---- The job can run twice ----

    @Test
    void sameDayTwice() {
        seed("316.67", "2027-02-01", "ISSUED");
        seed("316.67", "2027-03-01", "SCHEDULED");
        run("2027-02-03");
        var after = snapshot();
        run("2027-02-03");
        assertThat(snapshot()).isEqualTo(after);
    }

    @Test
    void clockMovedBack() {
        seed("316.67", "2027-02-01", "ISSUED");
        seed("316.67", "2027-03-01", "SCHEDULED");
        run("2027-02-05");
        var after = snapshot();
        run("2027-02-03");
        assertThat(snapshot()).isEqualTo(after);
    }

    @Test
    void paymentCommitsWhileTheJobWorks() throws Exception {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        run("2027-02-02"); // OVERDUE with the one-off line, nothing else yet

        // the payment commits after the job read the invoice and before its update
        raceOnTheRow(id, "2027-02-04", c -> {
            try (var ps = c.prepareStatement("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, "
                    + "recorded_at) values (?, ?, 200.00, date '2027-02-03', 'accountant', now())")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, id);
                ps.executeUpdate();
            }
            try (var ps = c.prepareStatement("update invoice set paid = paid + 200.00, version = version + 1 where id = ?")) {
                ps.setObject(1, id);
                ps.executeUpdate();
            }
        });

        assertThat(jdbc.queryForObject("select count(*) from invoice_payment where invoice_id = ?", Integer.class, id)).isEqualTo(1);
        // handled again on the new state: 0.16 for 2027-02-02 (nothing paid before), 0.16 for 02-03 (paid on 02-03 counts from 02-04)
        assertThat(fees(id)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16", "2027-02-03 DAILY 0.16");
        assertThat(inv(id).get("paid")).isEqualTo(new BigDecimal("200.00"));
        assertThat(lateFees(id)).isEqualByComparingTo("10.32");
        assertLateFeesAreTheSumOfTheLines(id);
        assertThat(dailyDates(id)).doesNotHaveDuplicates();
    }

    // ---- Cancel versus the job ----

    @Test
    void cancelCommitsWhileTheJobIssuesTheSameInvoice() throws Exception {
        var i = twoScheduled();
        UUID contract = (UUID) inv(i[0]).get("contract_id");

        raceOnTheRow(i[0], "2027-01-18", c -> {
            try (var ps = c.prepareStatement("update invoice set status = 'VOID', version = version + 1 "
                    + "where contract_id = ? and status = 'SCHEDULED'")) {
                ps.setObject(1, contract);
                ps.executeUpdate();
            }
        });

        assertThat(status(i[0])).isEqualTo("VOID");
        assertThat(issuedOn(i[0])).isNull();
        assertThat(status(i[1])).isEqualTo("VOID");
    }

    @Test
    void jobCommitsTheIssueBeforeTheCancel() {
        var i = twoScheduled();
        UUID contract = (UUID) inv(i[0]).get("contract_id");
        run("2027-01-18");
        jdbc.update("update invoice set status = 'VOID', version = version + 1 where contract_id = ? and status = 'SCHEDULED'", contract);

        assertThat(status(i[0])).isEqualTo("ISSUED");
        assertThat(issuedOn(i[0])).isEqualTo(d("2027-01-18"));
        assertThat(status(i[1])).isEqualTo("VOID");
    }

    // ---- The daily job applies the balance (credit-notes spec, task 3.1) ----

    /**
     * A settled installment of 316.67 due {@code due}: late fees as lines (10.00 one-off, the rest daily) when
     * {@code cash} is above 316.67, paid by one user payment of {@code cash}, then {@code credited} refunded by a
     * credit note into the contract's balance. Seeded as the credit-note transaction leaves it.
     */
    UUID paidWithCredit(UUID contract, int n, String due, String cash, String credited) {
        UUID id = seed(contract, n, 48, "316.67", due, "ISSUED");
        BigDecimal feeTotal = new BigDecimal(cash).subtract(A);
        if (feeTotal.signum() > 0) {
            jdbc.update("insert into late_fee (invoice_id, fee_date, kind, amount) values (?, ?, 'ONE_OFF', 10.00)", id, d(due).plusDays(1));
            BigDecimal rest = feeTotal.subtract(new BigDecimal("10.00"));
            if (rest.signum() > 0) {
                jdbc.update("insert into late_fee (invoice_id, fee_date, kind, amount) values (?, ?, 'DAILY', ?)", id, d(due).plusDays(2), rest);
            }
            jdbc.update("update invoice set late_fees = ?, version = version + 1 where id = ?", feeTotal, id);
        }
        pay(id, cash, due);
        if (new BigDecimal(credited).signum() > 0) {
            BigDecimal amount = new BigDecimal(credited);
            jdbc.update("insert into credit_note (id, invoice_id, contract_id, amount, reason, issued_by, issued_at) "
                    + "values (?, ?, ?, ?, 'Goodwill', 'accountant', now())", UUID.randomUUID(), id, contract, amount);
            jdbc.update("update invoice set credited = credited + ?, version = version + 1 where id = ?", amount, id);
            jdbc.update("insert into credit_balance (contract_id, balance, updated_at) values (?, ?, now()) "
                    + "on conflict (contract_id) do update set balance = credit_balance.balance + excluded.balance", contract, amount);
        }
        assertThat(status(id)).isEqualTo("PAID");
        return id;
    }

    BigDecimal balance(UUID contract) {
        return jdbc.queryForObject("select coalesce((select balance from credit_balance where contract_id = ?), 0)", BigDecimal.class, contract);
    }

    /** "10.32 2027-02-15 system" per allocation of the invoice. */
    List<String> creditEntries(UUID id) {
        return jdbc.queryForList("select amount, paid_on, recorded_by from invoice_payment where invoice_id = ? "
                + "and source = 'CREDIT' order by recorded_at, id", id).stream()
                .map(r -> ((BigDecimal) r.get("amount")).toPlainString() + " " + r.get("paid_on") + " " + r.get("recorded_by")).toList();
    }

    BigDecimal paidOf(UUID id) { return (BigDecimal) inv(id).get("paid"); }

    BigDecimal outstanding(UUID id) {
        return jdbc.queryForObject("select amount + late_fees - fees_waived - paid from invoice where id = ?", BigDecimal.class, id);
    }

    long versionOf(UUID id) { return ((Number) inv(id).get("version")).longValue(); }

    @Test
    void runTwiceAppliesTheBalanceOnce() {
        UUID c = UUID.randomUUID();
        paidWithCredit(c, 1, "2027-02-01", "326.99", "10.32");
        UUID i2 = seed(c, 2, 48, "316.67", "2027-03-01", "SCHEDULED");

        run("2027-02-15");
        run("2027-02-15");

        assertThat(creditEntries(i2)).containsExactly("10.32 2027-02-15 system");
        assertThat(paidOf(i2)).isEqualByComparingTo("10.32");
        assertThat(balance(c)).isEqualByComparingTo("0.00");
    }

    @Test
    void balanceWaitsForTheNextInvoice() {
        UUID c = UUID.randomUUID();
        UUID i1 = paidWithCredit(c, 1, "2027-02-01", "326.99", "10.32");
        UUID i2 = seed(c, 2, 48, "316.67", "2027-03-01", "SCHEDULED");

        run("2027-02-14");

        assertThat(status(i2)).isEqualTo("SCHEDULED");
        assertThat(creditEntries(i2)).isEmpty();
        assertThat(balance(c)).isEqualByComparingTo("10.32");

        run("2027-02-15");

        assertThat(status(i2)).isEqualTo("ISSUED");
        assertThat(paidOf(i2)).isEqualByComparingTo("10.32");
        assertThat(outstanding(i2)).isEqualByComparingTo("306.35");
        assertThat(creditEntries(i2)).containsExactly("10.32 2027-02-15 system");
        assertThat(balance(c)).isEqualByComparingTo("0.00");
        assertThat(creditEntries(i1)).isEmpty(); // the credited invoice never takes the balance back
        assertThat(status(i1)).isEqualTo("PAID");
    }

    @Test
    void invoiceIssuedWithAFutureDueDateIsPaidBeforeItCanBeOverdue() {
        UUID c = UUID.randomUUID();
        paidWithCredit(c, 1, "2027-02-01", "316.67", "316.67");
        UUID i2 = seed(c, 2, 48, "316.67", "2027-03-01", "SCHEDULED");

        run("2027-02-15");

        assertThat(status(i2)).isEqualTo("PAID");
        assertThat(paidOf(i2)).isEqualByComparingTo("316.67");
        assertThat(outstanding(i2)).isEqualByComparingTo("0.00");
        run("2027-03-05");
        assertThat(status(i2)).isEqualTo("PAID");
        assertThat(fees(i2)).isEmpty();
        assertThat(lateFees(i2)).isEqualByComparingTo("0.00");
        assertThat(balance(c)).isEqualByComparingTo("0.00");
    }

    @Test
    void catchUpRunChargesTheOneOffFeeFirstThenTheBalancePaysAmountAndFee() {
        UUID c = UUID.randomUUID();
        paidWithCredit(c, 1, "2026-12-01", "316.67", "316.67");
        paidWithCredit(c, 2, "2027-01-01", "316.67", "10.48");
        UUID i3 = seed(c, 3, 48, "316.67", "2027-02-01", "SCHEDULED"); // issue date 2027-01-18, issued late
        assertThat(balance(c)).isEqualByComparingTo("327.15");

        run("2027-02-05");

        assertThat(fees(i3)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16",
                "2027-02-03 DAILY 0.16", "2027-02-04 DAILY 0.16");
        assertThat(lateFees(i3)).isEqualByComparingTo("10.48");
        assertThat(creditEntries(i3)).containsExactly("327.15 2027-02-05 system");
        assertThat(paidOf(i3)).isEqualByComparingTo("327.15");
        assertThat(outstanding(i3)).isEqualByComparingTo("0.00");
        assertThat(status(i3)).isEqualTo("PAID");
        assertThat(balance(c)).isEqualByComparingTo("0.00");
    }

    @Test
    void earlyTerminationFinalInvoiceTakesTheBalanceOnTheNextRun() {
        // The ContractReturned handler (voids 8 to 48, stores the final invoice, publishes FinalInvoiceIssued) is covered
        // by FinalInvoiceTests; here its result is seeded and the job must leave all of it alone but the balance.
        UUID c = UUID.randomUUID();
        for (int n = 1; n <= 6; n++) paidWithCredit(c, n, d("2027-01-01").plusMonths(n).toString(), "316.67", "0.00");
        paidWithCredit(c, 7, "2027-08-01", "316.67", "50.00");
        List<UUID> voided = new java.util.ArrayList<>();
        for (int n = 8; n <= 48; n++) voided.add(seed(c, n, 48, "316.67", d("2027-01-01").plusMonths(n).toString(), "VOID"));
        UUID fin = UUID.randomUUID();
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, issue_date, "
                + "due_date, amount, status, issued_on, created_at, version, kind, return_id, return_date, installments_voided, "
                + "remaining_principal, termination_penalty) values (?, ?, ?, 'Job Leasing GmbH', null, null, date '2027-08-15', "
                + "date '2027-08-29', 11691.66, 'ISSUED', date '2027-08-15', now(), 0, 'FINAL', ?, date '2027-08-15', 41, "
                + "10420.98, 312.63)", fin, c, UUID.randomUUID(), UUID.randomUUID());
        Object voidedBefore = jdbc.queryForList("select id, status, version, paid, allocated, late_fees from invoice "
                + "where contract_id = ? and status = 'VOID' order by id", c);
        int outboxBefore = jdbc.queryForObject("select count(*) from outbox", Integer.class);
        assertThat(balance(c)).isEqualByComparingTo("50.00");

        run("2027-08-16");

        assertThat(creditEntries(fin)).containsExactly("50.00 2027-08-16 system");
        assertThat(paidOf(fin)).isEqualByComparingTo("50.00");
        assertThat(outstanding(fin)).isEqualByComparingTo("11641.66");
        assertThat(status(fin)).isEqualTo("ISSUED");
        assertThat(versionOf(fin)).isEqualTo(1L);
        assertThat(balance(c)).isEqualByComparingTo("0.00");
        assertThat(jdbc.queryForList("select id, status, version, paid, allocated, late_fees from invoice "
                + "where contract_id = ? and status = 'VOID' order by id", c)).isEqualTo(voidedBefore);
        assertThat(voided).allSatisfy(id -> assertThat(creditEntries(id)).isEmpty());
        assertThat(jdbc.queryForObject("select count(*) from outbox", Integer.class)).as("the job publishes nothing").isEqualTo(outboxBefore);
    }

    @Test
    void cancelledContractKeepsItsBalance() {
        UUID c = UUID.randomUUID();
        UUID i1 = paidWithCredit(c, 1, "2027-02-01", "326.99", "10.32");
        UUID i2 = seed(c, 2, 48, "316.67", "2027-03-01", "SCHEDULED");
        UUID i3 = seed(c, 3, 48, "316.67", "2027-04-01", "SCHEDULED");
        kafka.send(new org.apache.kafka.clients.producer.ProducerRecord<>("contract.contract-events", c.toString(),
                "{\"tenantId\":\"acme\",\"eventId\":\"" + UUID.randomUUID() + "\",\"type\":\"ContractCancelled\",\"occurredAt\":\"2027-02-10T10:00:00Z\","
                        + "\"contractId\":\"" + c + "\"}"));
        await().atMost(Duration.ofSeconds(20)).until(() -> status(i2).equals("VOID") && status(i3).equals("VOID"));

        run("2027-02-15");
        run("2027-02-16");
        run("2027-03-01");

        assertThat(status(i2)).isEqualTo("VOID");
        assertThat(status(i3)).isEqualTo("VOID");
        assertThat(creditEntries(i2)).isEmpty();
        assertThat(creditEntries(i3)).isEmpty();
        assertThat(paidOf(i2)).isEqualByComparingTo("0.00");
        assertThat(status(i1)).isEqualTo("PAID");
        assertThat(balance(c)).isEqualByComparingTo("10.32");
    }

    @Test
    void balanceLeftOnAClosedContract() throws Exception {
        UUID c = UUID.randomUUID();
        UUID i1 = paidWithCredit(c, 1, "2027-02-01", "326.99", "10.32");
        UUID i2 = seed(c, 2, 48, "316.67", "2027-03-01", "VOID");
        UUID i3 = paidWithCredit(c, 3, "2027-04-01", "316.67", "0.00");

        run("2027-02-15");
        run("2027-03-02");
        run("2027-05-01");

        assertThat(balance(c)).isEqualByComparingTo("10.32");
        for (UUID id : List.of(i1, i2, i3)) {
            assertThat(creditEntries(id)).isEmpty();
            assertThat(creditBalanceOnTheDetail(id)).isEqualTo("10.32");
        }
        assertThat(status(i2)).isEqualTo("VOID");
    }

    String creditBalanceOnTheDetail(UUID id) throws Exception {
        HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/billing/invoices/" + id))
                .header("Authorization", "Bearer " + TestJwt.token("accountant", "accountant")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return tools.jackson.databind.json.JsonMapper.builder().build().readTree(r.body()).path("creditBalance").asString();
    }

    @Test
    void jobAndCreditNoteOnTheSameInvoice() throws Exception {
        UUID c = UUID.randomUUID();
        UUID i1 = paidWithCredit(c, 1, "2027-02-01", "326.99", "0.00");
        UUID i2 = seed(c, 2, 48, "316.67", "2027-03-01", "ISSUED");
        run("2027-03-02"); // OVERDUE with the one-off line, nothing else yet
        assertThat(status(i2)).isEqualTo("OVERDUE");

        // the credit note of 200.00 on installment 1 commits its allocation to installment 2 (what the credit-note
        // transaction does, design D3) after the job read installment 2 and before its update
        raceOnTheRow(i2, "2027-03-04", conn -> {
            try (var st = conn.createStatement()) {
                st.executeUpdate("insert into credit_note (id, invoice_id, contract_id, amount, reason, issued_by, issued_at) values ('"
                        + UUID.randomUUID() + "', '" + i1 + "', '" + c + "', 200.00, 'Goodwill', 'accountant', now())");
                st.executeUpdate("update invoice set credited = credited + 200.00, version = version + 1 where id = '" + i1 + "'");
                st.executeUpdate("insert into credit_balance (contract_id, balance, updated_at) values ('" + c + "', 0.00, now()) "
                        + "on conflict (contract_id) do update set balance = 0.00");
                st.executeUpdate("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at, source) "
                        + "values ('" + UUID.randomUUID() + "', '" + i2 + "', 200.00, date '2027-03-02', 'system', now(), 'CREDIT')");
                st.executeUpdate("update invoice set paid = paid + 200.00, allocated = allocated + 200.00, version = version + 1 "
                        + "where id = '" + i2 + "'");
            }
        });

        // handled again on the new state: the allocation of 03-02 lowers the base from 03-03 on
        assertThat(fees(i2)).containsExactly("2027-03-02 ONE_OFF 10.00", "2027-03-02 DAILY 0.16", "2027-03-03 DAILY 0.06");
        assertThat(creditEntries(i2)).containsExactly("200.00 2027-03-02 system");
        assertThat(paidOf(i2)).isEqualByComparingTo("200.00");
        assertThat(lateFees(i2)).isEqualByComparingTo("10.22");
        assertLateFeesAreTheSumOfTheLines(i2);
        BigDecimal allocated = jdbc.queryForObject("select coalesce(sum(amount), 0) from invoice_payment where source = 'CREDIT'", BigDecimal.class);
        BigDecimal notes = jdbc.queryForObject("select coalesce(sum(amount), 0) from credit_note", BigDecimal.class);
        assertThat(allocated).isLessThanOrEqualTo(notes);
        assertThat(balance(c)).isEqualByComparingTo("0.00");
    }

    /**
     * Design D13: a second thread locks the row, the job starts and blocks on its versioned update, the thread
     * writes {@code change} and commits, and the job (which then fails optimistically) retries on fresh state.
     */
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

    // ---- late-fees scenarios through the database ----

    @Test
    void lateFeesFirstOverdueDay() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        run("2027-02-02");
        assertThat(status(id)).isEqualTo("OVERDUE");
        assertThat(fees(id)).containsExactly("2027-02-02 ONE_OFF 10.00");
    }

    @Test
    void lateFeesMarkedLateAfterMissedRuns() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        run("2027-02-05");
        assertThat(fees(id)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16",
                "2027-02-03 DAILY 0.16", "2027-02-04 DAILY 0.16");
        assertThat(lateFees(id)).isEqualByComparingTo("10.48");
    }

    @Test
    void lateFeesFirstTwoOverdueDays() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        run("2027-02-02");
        run("2027-02-03");
        run("2027-02-04");
        assertThat(fees(id)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16", "2027-02-03 DAILY 0.16");
        assertThat(lateFees(id)).isEqualByComparingTo("10.32");
    }

    @Test
    void lateFeesPartialPaymentLowersTheDailyFeeFromTheNextDay() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        run("2027-02-02");
        run("2027-02-03");
        pay(id, "200.00", "2027-02-03");
        run("2027-02-04");
        run("2027-02-05");
        assertThat(fees(id)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16",
                "2027-02-03 DAILY 0.16", "2027-02-04 DAILY 0.06");
    }

    @Test
    void lateFeesPaymentDatedYesterdayRecordedTodayAfterTheRun() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        run("2027-02-02");
        run("2027-02-03");
        run("2027-02-04"); // charges 2027-02-03
        pay(id, "316.67", "2027-02-03");
        run("2027-02-05");
        assertThat(fees(id)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16", "2027-02-03 DAILY 0.16");
        assertThat(lateFees(id)).isEqualByComparingTo("10.32");
    }

    @Test
    void lateFeesLeapDayCounts() {
        UUID id = seed("316.67", "2028-02-28", "ISSUED");
        run("2028-03-01");
        run("2028-03-02");
        assertThat(dailyDates(id)).containsExactly("2028-02-29", "2028-03-01");
        assertThat(fees(id)).contains("2028-02-29 ONE_OFF 10.00");
    }

    @Test
    void lateFeesCapReached() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        for (LocalDate day = d("2027-02-02"); !day.isAfter(d("2027-06-17")); day = day.plusDays(1)) run(day.toString());
        assertThat(lateFees(id)).isEqualByComparingTo("31.60");
        assertThat(dailyDates(id)).last().isEqualTo("2027-06-16");

        run("2027-06-18");
        assertThat(lateFees(id)).isEqualByComparingTo("31.67");
        assertThat(fees(id)).last().isEqualTo("2027-06-17 DAILY 0.07");

        run("2027-06-19");
        assertThat(lateFees(id)).isEqualByComparingTo("31.67");
        assertThat(fees(id)).last().isEqualTo("2027-06-17 DAILY 0.07");
        assertLateFeesAreTheSumOfTheLines(id);
    }

    @Test
    void lateFeesCapBelowTheOneOffFee() {
        UUID id = seed("50.00", "2027-02-01", "ISSUED");
        run("2027-02-02");
        run("2027-02-10");
        run("2027-04-01");
        assertThat(status(id)).isEqualTo("OVERDUE");
        assertThat(fees(id)).containsExactly("2027-02-02 ONE_OFF 5.00");
    }

    @Test
    void lateFeesCapRounding() {
        UUID id = seed("316.65", "2027-02-01", "ISSUED");
        run("2030-01-01");
        assertThat(lateFees(id)).isEqualByComparingTo("31.66");
    }

    @Test
    void lateFeesCapOfZero() {
        UUID id = seed("0.04", "2027-02-01", "ISSUED");
        run("2027-02-02");
        run("2027-02-03");
        run("2027-03-01");
        assertThat(status(id)).isEqualTo("OVERDUE");
        assertThat(fees(id)).isEmpty();
        assertThat(lateFees(id)).isEqualByComparingTo("0.00");
    }

    @Test
    void lateFeesDailyFeeThatRoundsToZero() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        pay(id, "306.67", "2027-02-01"); // 10.00 unpaid at the start of every overdue day
        run("2027-02-02");
        run("2027-02-03");
        run("2027-02-10");
        assertThat(status(id)).isEqualTo("OVERDUE");
        assertThat(fees(id)).containsExactly("2027-02-02 ONE_OFF 10.00");
    }

    @Test
    void lateFeesAmountPaidFeesStillOpen() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        run("2027-02-02");
        run("2027-02-03");
        pay(id, "316.67", "2027-02-03");
        for (LocalDate day = d("2027-02-04"); !day.isAfter(d("2027-02-10")); day = day.plusDays(1)) run(day.toString());
        assertThat(dailyDates(id)).last().isEqualTo("2027-02-03");
        assertThat(lateFees(id)).isEqualByComparingTo("10.32");
        assertThat(status(id)).isEqualTo("OVERDUE");
    }

    @Test
    void lateFeesPaidInvoiceGetsNoLine() {
        UUID paid = seed("316.67", "2027-02-01", "ISSUED");
        pay(paid, "316.67", "2027-02-01");
        UUID voided = seed("316.67", "2027-02-01", "VOID");
        run("2027-02-02");
        run("2027-03-01");
        assertThat(status(paid)).isEqualTo("PAID");
        assertThat(fees(paid)).isEmpty();
        assertThat(status(voided)).isEqualTo("VOID");
        assertThat(fees(voided)).isEmpty();
    }

    @Test
    void lateFeesBackdatedPayment() {
        UUID id = seed("316.67", "2027-02-01", "ISSUED");
        run("2027-02-02");
        run("2027-02-03");
        run("2027-02-04");
        pay(id, "316.67", "2027-02-01");
        for (LocalDate day = d("2027-02-05"); !day.isAfter(d("2027-02-10")); day = day.plusDays(1)) run(day.toString());
        assertThat(fees(id)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16", "2027-02-03 DAILY 0.16");
        assertThat(status(id)).isEqualTo("OVERDUE");
        assertThat(lateFees(id)).isEqualByComparingTo("10.32");
    }
}
