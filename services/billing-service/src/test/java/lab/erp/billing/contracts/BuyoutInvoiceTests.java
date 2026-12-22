package lab.erp.billing.contracts;

import static lab.erp.billing.contracts.ContractStub.Answer;
import static lab.erp.billing.contracts.ContractStub.BUYOUT_NAME;
import static lab.erp.billing.contracts.ContractStub.Row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import lab.erp.billing.SettableClockConfig;
import lab.erp.billing.security.TestJwt;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Specs {@code buyout-invoice}, the changed {@code billing} "Find invoices" and design D3, D8, D9 of add-vehicle-buyout,
 * through Kafka: {@code ContractBoughtOut {eventId, type, occurredAt, contractId}} on contract.contract-events, the contract
 * (status {@code BUYING_OUT}, {@code buyout.date}, {@code residualValue}, {@code vehicle.listPrice}, {@code monthlyPayment},
 * schedule with principals) from {@link ContractStub}; results from the tables ({@code invoice.kind = 'BUYOUT'},
 * buyout_date, residual_value, installments_voided, remaining_principal, contract_end, days_late, monthly_payment,
 * late_return_charge, outbox) and billing.billing-events; the find API over HTTP. The worked example is 48 installments
 * from 2027-01-01 (47 x 316.67 then 316.75, last due 2031-01-01, residual 7200.00, list price 24000.00). Today is moved with
 * the settable clock (Berlin = UTC + 1 in winter).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(TestJwt.Config.class)
class BuyoutInvoiceTests extends ContractEventsTestBase {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String REPLIES = "billing.billing-events";
    static final Duration WAIT = Duration.ofSeconds(10);

    @Autowired KafkaContainer kafkaContainer;
    @Autowired DataSource dataSource;
    @Autowired ApplicationContext context;
    @LocalServerPort int port;

    final ExecutorService threads = Executors.newCachedThreadPool();
    final HttpClient http = HttpClient.newHttpClient();
    Instant clockAtStart;

    @BeforeEach
    void rememberClock() { clockAtStart = SettableClockConfig.CLOCK.instant(); }

    @AfterEach
    void restoreClock() {
        threads.shutdownNow();
        setClock(clockAtStart);
    }

    static void setClock(Instant t) {
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), t));
    }

    /** Berlin noon of the given date (winter and summer alike: 10:00Z is 11:00 or 12:00 in Berlin). */
    static void today(String date) { setClock(Instant.parse(date + "T10:00:00Z")); }

    // ---- scenario setup ----

    record Lease(UUID contract, UUID customer) {}

    /** Signs the worked example (48 SCHEDULED installments), then marks installments 1 to 46 PAID. */
    Lease signedWorked() {
        Lease l = new Lease(UUID.randomUUID(), UUID.randomUUID());
        STUB.always(l.contract(), Answer.ok(ContractStub.contract(l.contract(), "SIGNED", l.customer(), BUYOUT_NAME,
                ContractStub.workedExampleRows())));
        signed(l.contract());
        awaitInvoices(l.contract(), 48);
        jdbc.update("update invoice set status = 'PAID', issued_on = issue_date, paid = amount where contract_id = ? and installment <= 46",
                l.contract());
        return l;
    }

    /** The worked example with installments 47 and 48 in the given states (SCHEDULED, ISSUED, OVERDUE with a 10.00 fee, PAID). */
    Lease worked(String state47, String state48) {
        Lease l = signedWorked();
        set(l.contract(), 47, state47);
        set(l.contract(), 48, state48);
        return l;
    }

    void set(UUID contract, int number, String state) {
        switch (state) {
            case "SCHEDULED" -> jdbc.update("update invoice set status = 'SCHEDULED', issued_on = null where contract_id = ? and installment = ?",
                    contract, number);
            case "ISSUED" -> jdbc.update("update invoice set status = 'ISSUED', issued_on = issue_date where contract_id = ? and installment = ?",
                    contract, number);
            case "PAID" -> jdbc.update("update invoice set status = 'PAID', issued_on = issue_date, paid = amount where contract_id = ? and installment = ?",
                    contract, number);
            case "OVERDUE" -> {
                jdbc.update("update invoice set status = 'OVERDUE', issued_on = issue_date, late_fees = 10.00 where contract_id = ? and installment = ?",
                        contract, number);
                jdbc.update("insert into late_fee (invoice_id, fee_date, kind, amount) select id, due_date + 1, 'ONE_OFF', 10.00 from invoice "
                        + "where contract_id = ? and installment = ?", contract, number);
            }
            default -> throw new IllegalArgumentException(state);
        }
    }

    /** The contract as the contract service answers it for a buyout dated {@code date}: BUYING_OUT, residual 7200.00, list price 24000.00. */
    void reads(Lease l, String date) {
        read(l, "BUYING_OUT", ContractStub.workedExampleRows(), "\"7200.00\"", "\"24000.00\"", "\"316.67\"", date);
    }

    void read(Lease l, String status, List<Row> rows, String residual, String listPrice, String monthly, String date) {
        STUB.always(l.contract(), Answer.ok(ContractStub.contractBuyout(l.contract(), status, l.customer(), rows, residual, listPrice,
                monthly, date)));
    }

    Sent bought(Lease l) { return bought(l, UUID.randomUUID()); }

    Sent bought(Lease l, UUID eventId) { return send("ContractBoughtOut", eventId, l.contract()); }

    // ---- reading ----

    int buyoutCount(UUID contract) {
        return jdbc.queryForObject("select count(*) from invoice where contract_id = ? and kind = 'BUYOUT'", Integer.class, contract);
    }

    void awaitBuyout(UUID contract) { await().atMost(WAIT).until(() -> buyoutCount(contract) == 1); }

    Map<String, Object> buyoutOf(UUID contract) {
        return jdbc.queryForMap("select * from invoice where contract_id = ? and kind = 'BUYOUT'", contract);
    }

    int installmentsIn(UUID contract, String status) {
        return jdbc.queryForObject("select count(*) from invoice where contract_id = ? and kind = 'INSTALLMENT' and status = ?",
                Integer.class, contract, status);
    }

    static LocalDate date(Object o) { return ((java.sql.Date) o).toLocalDate(); }

    static BigDecimal money(Object o) { return (BigDecimal) o; }

    static String status(Map<String, Object> row) { return (String) row.get("status"); }

    List<String> errorsOf(UUID contract) { return log.errors().stream().filter(m -> m.contains(contract.toString())).toList(); }

    /** Pins the literal {@code topic-partition@offset} followed by a non-digit, never a loose number match. */
    static Pattern position(long offset) { return Pattern.compile(Pattern.quote(TOPIC + "-0@" + offset) + "(?!\\d)"); }

    List<ConsumerRecord<String, String>> repliesFor(UUID contract, Duration window) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<ConsumerRecord<String, String>> out = new ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(p)) {
            var infos = consumer.partitionsFor(REPLIES, Duration.ofSeconds(2));
            if (infos == null || infos.isEmpty()) return out;
            List<TopicPartition> parts = infos.stream().map(i -> new TopicPartition(REPLIES, i.partition())).toList();
            consumer.assign(parts);
            consumer.seekToBeginning(parts);
            long end = System.nanoTime() + window.toNanos();
            while (System.nanoTime() < end) {
                for (var r : consumer.poll(Duration.ofMillis(200))) {
                    if (contract.toString().equals(r.key())) out.add(r);
                }
            }
        }
        return out;
    }

    List<ConsumerRecord<String, String>> awaitReplies(UUID contract, int n) {
        await().atMost(WAIT).until(() -> repliesFor(contract, Duration.ofMillis(600)).size() >= n);
        return repliesFor(contract, Duration.ofMillis(600));
    }

    /** Every reply of the contract names this invoice, and there are exactly {@code n}. */
    void assertReplies(UUID contract, UUID invoiceId, int n) {
        var replies = awaitReplies(contract, n);
        assertThat(replies).hasSize(n);
        for (var r : replies) {
            assertThat(JSON.readTree(r.value()).get("type").asString()).isEqualTo("FinalInvoiceIssued");
            assertThat(JSON.readTree(r.value()).get("invoiceId").asString()).isEqualTo(invoiceId.toString());
        }
    }

    /** The event is handled and skipped: no buyout invoice, nothing voided, no reply, one ERROR line of ids only at its position. */
    void assertSkipped(Lease l, Sent sent) {
        assertNextEventIsHandled();
        assertThat(buyoutCount(l.contract())).isZero();
        assertThat(installmentsIn(l.contract(), "VOID")).isZero();
        assertThat(repliesFor(l.contract(), Duration.ofSeconds(1))).isEmpty();
        var lines = errorsOf(l.contract());
        assertThat(lines).as("ERROR lines").hasSize(1);
        assertThat(lines.getFirst()).matches(m -> position(sent.offset()).matcher(m).find())
                .doesNotContain(sent.eventId().toString()).doesNotContain("eventId").doesNotContain("{")
                .doesNotContain(BUYOUT_NAME).doesNotContain("7200.00").doesNotContain("279.97").doesNotContain("7479.97");
    }

    /** A signed contract for another id afterwards: the skipped event neither blocked nor retried the partition. */
    void assertNextEventIsHandled() { seedSigned(2); }

    // ---- Buyout invoice on a buyout ----

    @Test
    void workedExampleInTheWindow() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        var before = jdbc.queryForList("select * from invoice where contract_id = ? and installment <= 47 order by installment", l.contract());
        long version48 = (Long) invoice(l.contract(), 48).get("version");
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());

        var inv = buyoutOf(l.contract());
        assertThat(inv.get("kind")).isEqualTo("BUYOUT");
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("7479.97"); // 7200.00 + 279.97
        assertThat(inv.get("status")).isEqualTo("ISSUED");
        assertThat(date(inv.get("issue_date"))).isEqualTo(LocalDate.parse("2030-12-10"));
        assertThat(date(inv.get("issued_on"))).isEqualTo(LocalDate.parse("2030-12-10"));
        assertThat(date(inv.get("due_date"))).isEqualTo(LocalDate.parse("2030-12-24"));
        assertThat(inv.get("customer_id")).isEqualTo(l.customer());
        assertThat(inv.get("customer_name")).isEqualTo(BUYOUT_NAME);
        assertThat(inv.get("installment")).isNull();
        assertThat(inv.get("installments")).isNull();
        assertThat(date(inv.get("buyout_date"))).isEqualTo(LocalDate.parse("2030-12-10"));
        assertThat(money(inv.get("residual_value"))).isEqualByComparingTo("7200.00");
        assertThat(inv.get("installments_voided")).isEqualTo(1);
        assertThat(money(inv.get("remaining_principal"))).isEqualByComparingTo("279.97");
        assertThat(inv.get("termination_penalty")).as("no penalty").isNull();
        for (String col : List.of("return_id", "return_date", "swap_id", "swap_date", "months_of_use", "km_per_year", "km_allowance",
                "km_driven", "km_excess", "km_excess_billed", "excess_charge", "contract_end", "days_late", "monthly_payment",
                "late_return_charge")) {
            assertThat(inv.get(col)).as(col).isNull();
        }
        assertThat(jdbc.queryForObject("select count(*) from invoice_damage where invoice_id = ?", Integer.class, inv.get("id"))).isZero();
        var last = invoice(l.contract(), 48);
        assertThat(status(last)).isEqualTo("VOID");
        assertThat(last.get("issued_on")).isNull();
        assertThat((Long) last.get("version")).isGreaterThan(version48);
        assertThat(jdbc.queryForList("select * from invoice where contract_id = ? and installment <= 47 order by installment", l.contract()))
                .as("installments 1 to 47 unchanged").isEqualTo(before);
        assertReplies(l.contract(), (UUID) inv.get("id"), 1);
    }

    @Test
    void unpaidDueInstallmentStaysPayable() {
        today("2030-12-10");
        Lease l = worked("OVERDUE", "SCHEDULED");
        var before47 = invoice(l.contract(), 47);
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());

        assertThat(money(buyoutOf(l.contract()).get("amount"))).isEqualByComparingTo("7479.97");
        assertThat(invoice(l.contract(), 47)).isEqualTo(before47);
        assertThat(status(invoice(l.contract(), 47))).isEqualTo("OVERDUE");
        assertThat(money(invoice(l.contract(), 47).get("late_fees"))).isEqualByComparingTo("10.00");
        assertThat(status(invoice(l.contract(), 48))).isEqualTo("VOID");
    }

    @Test
    void lastInstallmentAlreadyIssued() {
        today("2030-12-20");
        Lease l = worked("PAID", "ISSUED"); // the job issued 48 on 2030-12-18
        var before48 = invoice(l.contract(), 48);
        reads(l, "2030-12-20");
        bought(l);
        awaitBuyout(l.contract());

        var inv = buyoutOf(l.contract());
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("7200.00");
        assertThat(invoice(l.contract(), 48)).isEqualTo(before48);
        assertThat(money((BigDecimal) invoice(l.contract(), 48).get("amount"))).isEqualByComparingTo("316.75");
        assertThat(installmentsIn(l.contract(), "VOID")).isZero();
        assertThat(inv.get("installments_voided")).isNull();
        assertThat(inv.get("remaining_principal")).isNull();
        assertThat(inv.get("termination_penalty")).isNull();
        assertThat(inv.get("days_late")).isNull();
    }

    @Test
    void onTheContractEnd() {
        today("2031-01-01");
        Lease l = worked("PAID", "ISSUED");
        reads(l, "2031-01-01");
        bought(l);
        awaitBuyout(l.contract());

        var inv = buyoutOf(l.contract());
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("7200.00");
        assertThat(installmentsIn(l.contract(), "VOID")).isZero();
        assertThat(inv.get("contract_end")).isNull();
        assertThat(inv.get("days_late")).isNull();
        assertThat(inv.get("monthly_payment")).isNull();
        assertThat(inv.get("late_return_charge")).isNull();
    }

    @Test
    void windowStartWhileInstallment47IsStillScheduled() {
        today("2030-12-01");
        Lease l = worked("SCHEDULED", "SCHEDULED"); // the job has been down: 47 (due 2030-12-01) was never issued
        reads(l, "2030-12-01");
        bought(l);
        awaitBuyout(l.contract());

        assertThat(money(buyoutOf(l.contract()).get("amount"))).isEqualByComparingTo("7479.97");
        assertThat(status(invoice(l.contract(), 47))).as("due on, not after, the buyout date").isEqualTo("SCHEDULED");
        assertThat(status(invoice(l.contract(), 48))).isEqualTo("VOID");
        assertThat(installmentsIn(l.contract(), "VOID")).isEqualTo(1);

        runJob("2030-12-01"); // on the due date: issued, not yet overdue
        assertThat(status(invoice(l.contract(), 47))).as("issued by the job later, payable").isEqualTo("ISSUED");
        assertThat(invoice(l.contract(), 47).get("issued_on")).isNotNull();
        assertThat(status(invoice(l.contract(), 48))).isEqualTo("VOID");
    }

    @Test
    void buyoutOnTheLastRowsDueDate() {
        today("2031-01-01");
        Lease l = worked("PAID", "SCHEDULED"); // 48 is due that day and still SCHEDULED
        reads(l, "2031-01-01");
        bought(l);
        awaitBuyout(l.contract());

        var inv = buyoutOf(l.contract());
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("7200.00");
        assertThat(status(invoice(l.contract(), 48))).isEqualTo("SCHEDULED");
        assertThat(installmentsIn(l.contract(), "VOID")).isZero();
        assertThat(inv.get("days_late")).as("0 days late, no rent").isNull();
        assertThat(inv.get("late_return_charge")).isNull();
        assertThat(inv.get("installments_voided")).isNull();
    }

    @Test
    void contractAlreadyHasItsClosingInvoice() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());
        UUID invoiceId = (UUID) buyoutOf(l.contract()).get("id");
        var before = buyoutOf(l.contract());
        awaitReplies(l.contract(), 1);
        int reads = STUB.readsOf(l.contract());

        Sent second = bought(l);
        await().atMost(WAIT).until(() -> processed(second.eventId()));

        assertThat(buyoutCount(l.contract())).isEqualTo(1);
        assertThat(buyoutOf(l.contract())).isEqualTo(before);
        assertThat(STUB.readsOf(l.contract())).as("nothing is read").isEqualTo(reads);
        assertReplies(l.contract(), invoiceId, 2);
    }

    // ---- Buyout price ----

    @Test
    void interestOfTheVoidedRowIsForgiven() {
        today("2030-12-01");
        Lease l = worked("ISSUED", "SCHEDULED");
        reads(l, "2030-12-01");
        bought(l);
        awaitBuyout(l.contract());

        var inv = buyoutOf(l.contract());
        assertThat(inv.get("installments_voided")).isEqualTo(1);
        assertThat(money(inv.get("remaining_principal"))).isEqualByComparingTo("279.97"); // 316.75 - 36.78
        assertThat(inv.get("termination_penalty")).isNull();
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("7479.97");
        assertThat(status(invoice(l.contract(), 47))).as("47 stays payable").isEqualTo("ISSUED");
    }

    @Test
    void theStoredPrincipalIsChargedNotThePaymentMinusAnything() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        var rows = ContractStub.replacing(ContractStub.workedExampleRows(), 48, r -> r.withPrincipal("100.00"));
        read(l, "BUYING_OUT", rows, "\"7200.00\"", "\"24000.00\"", "\"316.67\"", "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());

        assertThat(money(buyoutOf(l.contract()).get("remaining_principal"))).isEqualByComparingTo("100.00");
        assertThat(money(buyoutOf(l.contract()).get("amount"))).isEqualByComparingTo("7300.00");
    }

    @Test
    void buyoutAfterTheContractEnd() {
        today("2031-01-11");
        Lease l = worked("PAID", "ISSUED");
        reads(l, "2031-01-11");
        bought(l);
        awaitBuyout(l.contract());

        var inv = buyoutOf(l.contract());
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("7305.56"); // 7200.00 + 316.67 x 10 / 30 = 105.5567
        assertThat(installmentsIn(l.contract(), "VOID")).isZero();
        assertThat(inv.get("installments_voided")).isNull();
        assertThat(date(inv.get("contract_end"))).isEqualTo(LocalDate.parse("2031-01-01"));
        assertThat(inv.get("days_late")).isEqualTo(10);
        assertThat(money(inv.get("monthly_payment"))).isEqualByComparingTo("316.67");
        assertThat(money(inv.get("late_return_charge"))).isEqualByComparingTo("105.56");
    }

    @Test
    void rentComesFromTheMonthlyPaymentNotTheLastRow() {
        today("2031-01-11");
        Lease l = worked("PAID", "ISSUED");
        read(l, "BUYING_OUT", ContractStub.workedExampleRows(), "\"7200.00\"", "\"24000.00\"", "\"400.00\"", "2031-01-11");
        bought(l);
        awaitBuyout(l.contract());

        assertThat(money(buyoutOf(l.contract()).get("late_return_charge"))).isEqualByComparingTo("133.33"); // not 316.75 x 10 / 30
        assertThat(money(buyoutOf(l.contract()).get("amount"))).isEqualByComparingTo("7333.33");
    }

    @Test
    void zeroResidual() {
        today("2030-12-20");
        Lease l = worked("PAID", "ISSUED");
        read(l, "BUYING_OUT", ContractStub.workedExampleRows(), "\"0.00\"", "\"24000.00\"", "\"316.67\"", "2030-12-20");
        bought(l);
        awaitBuyout(l.contract());

        var inv = buyoutOf(l.contract());
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("0.00");
        assertThat(inv.get("status")).isEqualTo("PAID");
        assertReplies(l.contract(), (UUID) inv.get("id"), 1);
        var r = call("POST", "/api/billing/invoices/" + inv.get("id") + "/payments",
                "{\"amount\":10.00,\"paidOn\":\"2030-12-20\",\"version\":0}");
        assertThat(r.status()).as(r.raw()).isEqualTo(409);
        assertThat(jdbc.queryForObject("select count(*) from invoice_payment where invoice_id = ?", Integer.class, inv.get("id"))).isZero();
    }

    @Test
    void roundingHalfEven() {
        today("2031-01-02");
        Lease l = worked("PAID", "ISSUED");
        read(l, "BUYING_OUT", ContractStub.workedExampleRows(), "\"7200.00\"", "\"24000.00\"", "\"300.15\"", "2031-01-02");
        bought(l);
        awaitBuyout(l.contract());

        assertThat(inv(l).get("days_late")).isEqualTo(1);
        assertThat(money(inv(l).get("late_return_charge"))).isEqualByComparingTo("10.00"); // 10.005 half-even
        assertThat(money(inv(l).get("amount"))).isEqualByComparingTo("7210.00");
    }

    Map<String, Object> inv(Lease l) { return buyoutOf(l.contract()); }

    // ---- Buyout invoice dates and status ----

    @Test
    void handledLaterThanTheBuyout() {
        today("2030-12-12");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());

        var inv = buyoutOf(l.contract());
        assertThat(date(inv.get("issue_date"))).isEqualTo(LocalDate.parse("2030-12-12"));
        assertThat(date(inv.get("issued_on"))).isEqualTo(LocalDate.parse("2030-12-12"));
        assertThat(date(inv.get("due_date"))).isEqualTo(LocalDate.parse("2030-12-26"));
        assertThat(date(inv.get("buyout_date"))).isEqualTo(LocalDate.parse("2030-12-10"));
        assertThat(status(invoice(l.contract(), 48))).isEqualTo("VOID");
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("7479.97");
    }

    @Test
    void issueDateIsBerlinToday() {
        setClock(Instant.parse("2030-12-09T23:30:00Z")); // 00:30 on the 10th in Berlin
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());

        assertThat(date(inv(l).get("issue_date"))).isEqualTo(LocalDate.parse("2030-12-10"));
        assertThat(date(inv(l).get("due_date"))).isEqualTo(LocalDate.parse("2030-12-24"));
    }

    @Test
    void lastInstallmentIssuedBeforeBillingHandlesTheBuyout() {
        today("2030-12-18");
        Lease l = worked("PAID", "SCHEDULED");
        runJob("2030-12-18"); // issues 48 (issue date 2030-12-18)
        assertThat(status(invoice(l.contract(), 48))).as("job precondition").isEqualTo("ISSUED");
        today("2030-12-19");
        reads(l, "2030-12-10"); // dated before 48's issue date
        bought(l);
        awaitBuyout(l.contract());

        assertThat(status(invoice(l.contract(), 48))).isEqualTo("ISSUED");
        assertThat(money((BigDecimal) invoice(l.contract(), 48).get("amount"))).isEqualByComparingTo("316.75");
        assertThat(installmentsIn(l.contract(), "VOID")).isZero();
        assertThat(money(inv(l).get("amount"))).isEqualByComparingTo("7200.00"); // 36.78 less than handled on 2030-12-10
        assertThat(inv(l).get("installments_voided")).isNull();
    }

    @Test
    void lateFeesOnABuyoutInvoice() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());
        UUID id = (UUID) inv(l).get("id");

        runJob("2030-12-25"); // the day after the due date 2030-12-24
        assertThat(jdbc.queryForObject("select status from invoice where id = ?", String.class, id)).isEqualTo("OVERDUE");
        assertThat(jdbc.queryForObject("select count(*) from late_fee where invoice_id = ? and kind = 'ONE_OFF'", Integer.class, id))
                .isEqualTo(1);

        runJob("2032-01-01");
        assertThat(jdbc.queryForObject("select late_fees from invoice where id = ?", BigDecimal.class, id))
                .isEqualByComparingTo("748.00"); // 10 % of 7479.97 = 747.997
    }

    @Test
    void jobRacesTheVoiding() throws Exception {
        today("2030-12-18");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Future<?> holder = threads.submit(() -> {
            try (Connection c = dataSource.getConnection()) {
                c.setAutoCommit(false);
                try (var ps = c.prepareStatement("select id from invoice where contract_id = ? and installment = 48 for update")) {
                    ps.setObject(1, l.contract());
                    ps.executeQuery();
                }
                locked.countDown();
                assertThat(release.await(30, TimeUnit.SECONDS)).as("never released").isTrue();
                c.commit();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
        Future<?> running;
        try {
            bought(l);
            await().atMost(WAIT).until(() -> lockWaiters() >= 1);
            running = threads.submit(() -> runJob("2030-12-18"));
            await().atMost(WAIT).until(() -> lockWaiters() >= 2);
        } finally {
            release.countDown();
        }
        holder.get(30, TimeUnit.SECONDS);
        running.get(30, TimeUnit.SECONDS);
        awaitBuyout(l.contract());

        var last = invoice(l.contract(), 48);
        var inv = buyoutOf(l.contract());
        if (status(last).equals("VOID")) {
            assertThat(last.get("issued_on")).isNull();
            assertThat(money(inv.get("amount"))).isEqualByComparingTo("7479.97");
            assertThat(inv.get("installments_voided")).isEqualTo(1);
        } else {
            assertThat(status(last)).isEqualTo("ISSUED");
            assertThat(money(inv.get("amount"))).isEqualByComparingTo("7200.00");
            assertThat(inv.get("installments_voided")).isNull();
        }
    }

    /** {@code BillingJob} is package-private in another package. */
    void runJob(String businessDate) {
        try {
            Class<?> type = Class.forName("lab.erp.billing.invoice.BillingJob");
            var run = type.getDeclaredMethod("run", LocalDate.class);
            run.setAccessible(true);
            run.invoke(context.getBean(type), LocalDate.parse(businessDate));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    int lockWaiters() {
        return jdbc.queryForObject("select count(*) from pg_stat_activity where wait_event_type = 'Lock' "
                + "and datname = current_database()", Integer.class);
    }

    // ---- The buyout read is checked ----

    @Test
    void contractNotFoundIsSkipped() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        STUB.always(l.contract(), Answer.notFoundProblem());
        int reads = STUB.readsOf(l.contract());
        Sent s = bought(l);

        assertSkipped(l, s);
        assertThat(STUB.readsOf(l.contract())).as("not retried").isEqualTo(reads + 1);
    }

    @ParameterizedTest(name = "failedCheck {0}")
    @ValueSource(strings = {"signedWithBuyoutBlock", "buyingOutWithoutBlock", "closedWithoutBlock", "missingStatus",
            "residualMinusOne", "residualExponent", "residualAboveListPrice", "missingResidual", "missingListPrice",
            "missingMonthlyPayment", "rowWithoutPrincipal", "dateBeforeTheWindow"})
    void failedCheck(String defect) {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        var rows = ContractStub.workedExampleRows();
        switch (defect) {
            case "signedWithBuyoutBlock" -> read(l, "SIGNED", rows, "\"7200.00\"", "\"24000.00\"", "\"316.67\"", "2030-12-10");
            case "buyingOutWithoutBlock" -> read(l, "BUYING_OUT", rows, "\"7200.00\"", "\"24000.00\"", "\"316.67\"", null);
            case "closedWithoutBlock" -> read(l, "CLOSED", rows, "\"7200.00\"", "\"24000.00\"", "\"316.67\"", null);
            case "missingStatus" -> read(l, null, rows, "\"7200.00\"", "\"24000.00\"", "\"316.67\"", "2030-12-10");
            case "residualMinusOne" -> read(l, "BUYING_OUT", rows, "\"-1.00\"", "\"24000.00\"", "\"316.67\"", "2030-12-10");
            case "residualExponent" -> read(l, "BUYING_OUT", rows, "\"1E+3\"", "\"24000.00\"", "\"316.67\"", "2030-12-10");
            case "residualAboveListPrice" -> read(l, "BUYING_OUT", rows, "\"24000.01\"", "\"24000.00\"", "\"316.67\"", "2030-12-10");
            case "missingResidual" -> read(l, "BUYING_OUT", rows, null, "\"24000.00\"", "\"316.67\"", "2030-12-10");
            case "missingListPrice" -> read(l, "BUYING_OUT", rows, "\"7200.00\"", null, "\"316.67\"", "2030-12-10");
            case "missingMonthlyPayment" -> read(l, "BUYING_OUT", rows, "\"7200.00\"", "\"24000.00\"", null, "2030-12-10");
            case "rowWithoutPrincipal" -> read(l, "BUYING_OUT", ContractStub.replacing(rows, 20, Row::withoutPrincipal), "\"7200.00\"",
                    "\"24000.00\"", "\"316.67\"", "2030-12-10");
            case "dateBeforeTheWindow" -> read(l, "BUYING_OUT", rows, "\"7200.00\"", "\"24000.00\"", "\"316.67\"", "2030-11-30");
            default -> throw new IllegalArgumentException(defect);
        }
        Sent s = bought(l);

        assertSkipped(l, s);
        assertThat(status(invoice(l.contract(), 48))).isEqualTo("SCHEDULED");
    }

    @Test
    void closedWithABuyoutBlockPassesTheCheck() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        read(l, "CLOSED", ContractStub.workedExampleRows(), "\"7200.00\"", "\"24000.00\"", "\"316.67\"", "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());

        assertThat(money(inv(l).get("amount"))).isEqualByComparingTo("7479.97");
    }

    @Test
    void residualEqualToTheListPricePassesTheCheck() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        read(l, "BUYING_OUT", ContractStub.workedExampleRows(), "\"24000.00\"", "\"24000.00\"", "\"316.67\"", "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());

        assertThat(money(inv(l).get("amount"))).isEqualByComparingTo("24279.97");
    }

    @Test
    void noInstallmentsWereStored() {
        today("2030-12-10"); // ContractSigned was skipped earlier: the lock finds no rows and nothing mismatches
        Lease l = new Lease(UUID.randomUUID(), UUID.randomUUID());
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());

        assertThat(money(inv(l).get("amount"))).isEqualByComparingTo("7200.00");
        assertThat(inv(l).get("installments_voided")).isNull();
    }

    @Test
    void contractServiceUnavailableThenBack() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        int base = STUB.readsOf(l.contract());
        String body = ContractStub.contractBuyout(l.contract(), "BUYING_OUT", l.customer(), ContractStub.workedExampleRows(),
                "\"7200.00\"", "\"24000.00\"", "\"316.67\"", "2030-12-10");
        STUB.on(l.contract(), r -> r.attempt() <= base + 2 ? Answer.status(503) : Answer.ok(body));
        bought(l);
        awaitBuyout(l.contract());
        assertNextEventIsHandled();

        assertThat(STUB.readsOf(l.contract())).isEqualTo(base + 3);
        assertThat(buyoutCount(l.contract())).isEqualTo(1);
        assertThat(money(inv(l).get("amount"))).isEqualByComparingTo("7479.97");
        assertThat(errorsOf(l.contract())).as("a retried read is not a skip").isEmpty();
    }

    @Test
    void rowCountMismatchIsSkippedAndNotRetried() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        var shorter = ContractStub.workedExampleRows().subList(0, 47); // 48 stored, 47 read: the locked row 48 has no schedule row
        read(l, "BUYING_OUT", shorter, "\"7200.00\"", "\"24000.00\"", "\"316.67\"", "2030-12-10");
        int reads = STUB.readsOf(l.contract());
        Sent s = bought(l);

        assertSkipped(l, s);
        assertThat(status(invoice(l.contract(), 48))).isEqualTo("SCHEDULED");
        assertThat(STUB.readsOf(l.contract())).isEqualTo(reads + 1);
    }

    @Test
    void whatASkipLogs() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        read(l, "SIGNED", ContractStub.workedExampleRows(), "\"7200.00\"", "\"24000.00\"", "\"316.67\"", "2030-12-10");
        Sent s = bought(l);
        assertNextEventIsHandled();

        var lines = errorsOf(l.contract());
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).matches(m -> position(s.offset()).matcher(m).find()).doesNotContain(s.eventId().toString())
                .doesNotContain("eventId").doesNotContain("{").doesNotContain(BUYOUT_NAME)
                .doesNotContain(l.customer().toString());
        // without the ids: their hex digits can spell the amount by chance
        assertThat(lines.getFirst().replaceAll("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", "")).doesNotContain("7200");
        assertThat(jdbc.queryForObject("select count(*) from invoice where contract_id = ? and kind = 'BUYOUT'", Integer.class, l.contract()))
                .isZero();
    }

    // ---- A return never closes a bought-out contract ----

    @Test
    void returnAfterABuyoutInvoice() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());
        UUID invoiceId = (UUID) inv(l).get("id");
        awaitReplies(l.contract(), 1);
        UUID ret = UUID.randomUUID(), vehicle = UUID.randomUUID();
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "RETURNING", ret, vehicle, "2027-01-01", 15000,
                ContractStub.workedExampleRows())));
        STUB.alwaysReturn(ret, Answer.ok(ContractStub.fleetReturn(ret, l.contract(), vehicle, "2030-12-10", 12, 11262, List.of())));
        int reads = STUB.readsOf(l.contract());
        UUID eventId = UUID.randomUUID();
        String json = event("ContractReturned", eventId, l.contract());
        long offset = sendRaw(l.contract().toString(), json.substring(0, json.length() - 1) + ",\"returnId\":\"" + ret + "\"}");
        await().atMost(WAIT).until(() -> processed(eventId));

        assertThat(jdbc.queryForObject("select count(*) from invoice where contract_id = ? and kind = 'FINAL'", Integer.class, l.contract()))
                .isZero();
        assertThat(STUB.fleetReadsOf(ret)).isZero();
        assertThat(STUB.readsOf(l.contract())).isEqualTo(reads);
        assertReplies(l.contract(), invoiceId, 1);
        assertThat(repliesFor(l.contract(), Duration.ofSeconds(1))).hasSize(1);
        var lines = errorsOf(l.contract());
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).matches(m -> position(offset).matcher(m).find()).doesNotContain("{")
                .doesNotContain(eventId.toString()).doesNotContain(ret.toString());
    }

    @Test
    void lostInsertAgainstTheOtherKind() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        // a FINAL invoice of the contract exists: the buyout invoice insert loses to invoice_closing_idx
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, due_date, amount, status, "
                + "issued_on, created_at, version, return_id, return_date, months_of_use, km_per_year, km_allowance, km_driven, "
                + "km_excess, excess_charge) values (?, ?, ?, ?, 'FINAL', date '2030-12-01', date '2030-12-15', 187.50, 'ISSUED', "
                + "date '2030-12-01', now(), 0, ?, date '2030-12-01', 8, 15000, 10000, 11250, 1250, 187.50)",
                UUID.randomUUID(), l.contract(), l.customer(), BUYOUT_NAME, UUID.randomUUID());
        Sent s = bought(l);
        assertNextEventIsHandled();

        assertThat(buyoutCount(l.contract())).isZero();
        assertThat(installmentsIn(l.contract(), "VOID")).isZero();
        assertThat(status(invoice(l.contract(), 48))).isEqualTo("SCHEDULED");
        assertThat(repliesFor(l.contract(), Duration.ofSeconds(1))).isEmpty();
        var lines = errorsOf(l.contract());
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).doesNotContain("{").doesNotContain(s.eventId().toString()).doesNotContain("187.50");
    }

    @Test
    void lostInsertOfAReturnAgainstABuyoutInvoice() throws Exception {
        today("2027-08-15");
        Lease l = signedWorked();
        UUID ret = UUID.randomUUID(), vehicle = UUID.randomUUID();
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "RETURNING", ret, vehicle, "2027-01-01", 15000,
                ContractStub.workedExampleRows())));
        STUB.alwaysReturn(ret, Answer.ok(ContractStub.fleetReturn(ret, l.contract(), vehicle, "2027-08-15", 12, 11262, List.of())));
        holdingBalance(l.contract(), c -> insertBuyoutInvoice(c, l), () -> {
            String json = event("ContractReturned", UUID.randomUUID(), l.contract());
            sendRaw(l.contract().toString(), json.substring(0, json.length() - 1) + ",\"returnId\":\"" + ret + "\"}");
            await().atMost(WAIT).until(() -> lockWaiters() >= 1); // the return handler waits for the balance row
        });
        assertNextEventIsHandled();

        assertThat(jdbc.queryForObject("select count(*) from invoice where contract_id = ? and kind = 'FINAL'", Integer.class, l.contract()))
                .isZero();
        assertThat(buyoutCount(l.contract())).isEqualTo(1);
        assertThat(installmentsIn(l.contract(), "VOID")).isZero();
        assertThat(repliesFor(l.contract(), Duration.ofSeconds(1))).as("a reply names only a FINAL invoice").isEmpty();
        assertThat(errorsOf(l.contract())).hasSize(1);
    }

    // ---- Buyout events are applied once ----

    @Test
    void sameEventTwice() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        int base = STUB.readsOf(l.contract());
        UUID eventId = UUID.randomUUID();
        bought(l, eventId);
        bought(l, eventId);
        awaitBuyout(l.contract());
        assertNextEventIsHandled();

        assertThat(buyoutCount(l.contract())).isEqualTo(1);
        assertThat(STUB.readsOf(l.contract())).isEqualTo(base + 1);
        assertReplies(l.contract(), (UUID) inv(l).get("id"), 1);
        assertThat(repliesFor(l.contract(), Duration.ofSeconds(1))).hasSize(1);
    }

    @Test
    void twoEventsForOneContractInParallel() throws Exception {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        long version48 = (Long) invoice(l.contract(), 48).get("version");
        // while the first event waits for the balance row, the other handler commits the buyout invoice and the void
        holdingBalance(l.contract(), c -> {
            insertBuyoutInvoice(c, l);
            try (var ps = c.prepareStatement("update invoice set status = 'VOID', version = version + 1 where contract_id = ? and installment = 48")) {
                ps.setObject(1, l.contract());
                ps.executeUpdate();
            }
        }, () -> {
            bought(l);
            await().atMost(WAIT).until(() -> lockWaiters() >= 1);
        });
        UUID invoiceId = (UUID) inv(l).get("id");
        assertReplies(l.contract(), invoiceId, 1);

        assertThat(buyoutCount(l.contract())).isEqualTo(1);
        assertThat((Long) invoice(l.contract(), 48).get("version")).as("voided once").isEqualTo(version48 + 1);
        assertThat(installmentsIn(l.contract(), "VOID")).isEqualTo(1);
        assertThat(errorsOf(l.contract())).isEmpty();
    }

    @Test
    void twoEventsOneAfterTheOther() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        bought(l);
        bought(l); // one partition and one consumer: they follow each other
        awaitBuyout(l.contract());
        assertNextEventIsHandled();

        assertThat(buyoutCount(l.contract())).isEqualTo(1);
        assertThat(installmentsIn(l.contract(), "VOID")).isEqualTo(1);
        assertReplies(l.contract(), (UUID) inv(l).get("id"), 2);
    }

    @Test
    void creditBalanceIsLockedBeforeTheInstallmentRows() throws Exception {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        holdingBalance(l.contract(), c -> {}, () -> {
            bought(l);
            await().atMost(WAIT).until(() -> lockWaiters() >= 1); // the handler waits for the balance row
            try (Connection other = dataSource.getConnection()) {
                other.setAutoCommit(false);
                try (var ps = other.prepareStatement("select id from invoice where contract_id = ? and installment = 48 for update nowait")) {
                    ps.setObject(1, l.contract());
                    assertThat(ps.executeQuery().next()).as("row 48 is not locked yet: balance first, then invoices").isTrue();
                }
                other.rollback();
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException("row 48 was locked before the balance row", e);
            }
            assertThat(buyoutCount(l.contract())).isZero();
        });
        awaitBuyout(l.contract());

        assertThat(status(invoice(l.contract(), 48))).isEqualTo("VOID");
    }

    interface SqlWork { void accept(Connection c) throws Exception; }

    /** Holds the contract's credit_balance row (the lock of design D8) in a transaction, runs {@code whileHeld} on it, commits after {@code during}. */
    void holdingBalance(UUID contract, SqlWork whileHeld, Runnable during) throws Exception {
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Future<?> holder = threads.submit(() -> {
            try (Connection c = dataSource.getConnection()) {
                c.setAutoCommit(false);
                try (var ps = c.prepareStatement("insert into credit_balance (contract_id, balance, updated_at) values (?, 0, now()) "
                        + "on conflict do nothing")) {
                    ps.setObject(1, contract);
                    ps.executeUpdate();
                }
                try (var ps = c.prepareStatement("select balance from credit_balance where contract_id = ? for update")) {
                    ps.setObject(1, contract);
                    ps.executeQuery();
                }
                locked.countDown();
                assertThat(release.await(30, TimeUnit.SECONDS)).as("never released").isTrue();
                whileHeld.accept(c);
                c.commit();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            during.run();
        } finally {
            release.countDown();
        }
        holder.get(30, TimeUnit.SECONDS);
    }

    /** The worked-example buyout invoice as the other handler's transaction leaves it. */
    void insertBuyoutInvoice(Connection c, Lease l) throws Exception {
        try (var ps = c.prepareStatement("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, due_date, "
                + "amount, status, issued_on, created_at, version, buyout_date, residual_value, installments_voided, remaining_principal) "
                + "values (?, ?, ?, ?, 'BUYOUT', date '2030-12-10', date '2030-12-24', 7479.97, 'ISSUED', date '2030-12-10', now(), 0, "
                + "date '2030-12-10', 7200.00, 1, 279.97)")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, l.contract());
            ps.setObject(3, l.customer());
            ps.setString(4, BUYOUT_NAME);
            ps.executeUpdate();
        }
    }

    @Test
    void malformedEvent() {
        today("2030-12-10");
        UUID contract = UUID.randomUUID();
        String m = "MARKER" + UUID.randomUUID().toString().substring(0, 8);
        sendRaw(contract.toString(), event("ContractBoughtOut", UUID.randomUUID(), contract).replace(contract.toString(), "not-a-uuid-" + m));
        sendRaw(contract.toString(), event("ContractBoughtOut", UUID.randomUUID(), contract).replace("\"eventId\"", "\"eventid\"")
                .replace("}", ",\"note\":\"" + m + "\"}"));
        sendRaw(contract.toString(), event("ContractBoughtOut", UUID.randomUUID(), contract).replaceFirst("\"eventId\":\"[^\"]*\"",
                "\"eventId\":\"not-a-uuid-" + m + "\""));
        sendRaw(contract.toString(), "{ not json " + m);
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());

        assertThat(STUB.readsOf(contract)).isZero();
        assertThat(buyoutCount(contract)).isZero();
        assertThat(log.all()).doesNotContain(m);
    }

    // ---- Reply, outbox ----

    @Test
    void replyFields() throws Exception {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());

        var records = awaitReplies(l.contract(), 1);
        JsonNode msg = JSON.readTree(records.getFirst().value());
        Path example = Path.of("../../docs/events/FinalInvoiceIssued.json");
        Set<String> expected = new HashSet<>(JSON.readTree(Files.readString(example)).propertyNames());
        assertThat(new HashSet<>(msg.propertyNames())).isEqualTo(expected)
                .isEqualTo(Set.of("eventId", "type", "occurredAt", "tenantId", "contractId", "invoiceId"));
        assertThat(records.getFirst().key()).isEqualTo(l.contract().toString());
        assertThat(msg.get("type").asString()).isEqualTo("FinalInvoiceIssued");
        assertThat(msg.get("contractId").asString()).isEqualTo(l.contract().toString());
        assertThat(msg.get("invoiceId").asString()).isEqualTo(inv(l).get("id").toString());
        // Every field is checked, so no amount can be in it (a raw search hits random ids by chance).
        assertThat(UUID.fromString(msg.get("eventId").asString())).isNotNull();
        assertThat(Instant.parse(msg.get("occurredAt").asString())).isNotNull();
        assertThat(msg.get("tenantId").asString()).isEqualTo("acme");
    }

    @Test
    void rollbackLeavesNoReply() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        int base = STUB.readsOf(l.contract());
        jdbc.execute("create or replace function fail_outbox() returns trigger language plpgsql as $$ begin raise exception 'rollback test'; end $$");
        jdbc.execute("create trigger fail_outbox before insert on outbox for each row execute function fail_outbox()");
        try {
            bought(l);
            await().atMost(WAIT).until(() -> STUB.readsOf(l.contract()) >= base + 2); // the record is retried
            assertThat(buyoutCount(l.contract())).isZero();
            assertThat(installmentsIn(l.contract(), "VOID")).isZero();
            assertThat(jdbc.queryForObject("select count(*) from outbox where payload::json->>'contractId' = ?", Integer.class,
                    l.contract().toString())).isZero();
        } finally {
            jdbc.execute("drop trigger if exists fail_outbox on outbox");
        }
        awaitBuyout(l.contract());
        assertThat(installmentsIn(l.contract(), "VOID")).isEqualTo(1);
    }

    // ---- Find invoices ----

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

    static boolean absent(JsonNode n) { return n.isMissingNode() || n.isNull(); }

    @Test
    void buyoutInvoiceDetail() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());
        Resp r = call("GET", "/api/billing/invoices/" + inv(l).get("id"), null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        JsonNode b = r.body();
        assertThat(b.path("kind").asString()).isEqualTo("BUYOUT");
        assertThat(absent(b.path("installment"))).isTrue();
        assertThat(absent(b.path("installments"))).isTrue();
        assertThat(absent(b.path("final"))).isTrue();
        assertThat(absent(b.path("swap"))).isTrue();
        assertThat(b.path("amount").asString()).isEqualTo("7479.97");
        JsonNode o = b.path("buyout");
        assertThat(o.path("buyoutDate").asString()).isEqualTo("2030-12-10");
        assertThat(o.path("residualValue").asString()).isEqualTo("7200.00");
        assertThat(o.path("installmentsVoided").asInt()).isEqualTo(1);
        assertThat(o.path("remainingPrincipal").asString()).isEqualTo("279.97");
        for (String late : List.of("contractEnd", "daysLate", "monthlyPayment", "lateUseCharge")) {
            assertThat(absent(o.path(late))).as(late).isTrue();
        }
    }

    @Test
    void buyoutInvoiceAfterTheContractEnd() {
        today("2031-01-11");
        Lease l = worked("PAID", "ISSUED");
        reads(l, "2031-01-11");
        bought(l);
        awaitBuyout(l.contract());
        Resp r = call("GET", "/api/billing/invoices/" + inv(l).get("id"), null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("kind").asString()).isEqualTo("BUYOUT");
        assertThat(r.body().path("amount").asString()).isEqualTo("7305.56");
        JsonNode o = r.body().path("buyout");
        assertThat(o.path("residualValue").asString()).isEqualTo("7200.00");
        assertThat(absent(o.path("installmentsVoided"))).isTrue();
        assertThat(absent(o.path("remainingPrincipal"))).isTrue();
        assertThat(o.path("contractEnd").asString()).isEqualTo("2031-01-01");
        assertThat(o.path("daysLate").asInt()).isEqualTo(10);
        assertThat(o.path("monthlyPayment").asString()).isEqualTo("316.67");
        assertThat(o.path("lateUseCharge").asString()).isEqualTo("105.56");
    }

    @Test
    void buyoutInvoiceInTheContractsList() {
        today("2030-12-10");
        Lease l = worked("PAID", "SCHEDULED");
        reads(l, "2030-12-10");
        bought(l);
        awaitBuyout(l.contract());
        Resp r = call("GET", "/api/billing/invoices?contractId=" + l.contract() + "&size=100", null);

        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().path("total").asInt()).isEqualTo(49);
        var items = r.body().path("items");
        assertThat(items.get(46).path("kind").asString()).isEqualTo("INSTALLMENT");
        assertThat(items.get(46).path("dueDate").asString()).isEqualTo("2030-12-01");
        assertThat(items.get(47).path("kind").asString()).as("ordered by its due date 2030-12-24").isEqualTo("BUYOUT");
        assertThat(items.get(47).path("dueDate").asString()).isEqualTo("2030-12-24");
        assertThat(items.get(48).path("status").asString()).isEqualTo("VOID");
        assertThat(items.get(48).path("dueDate").asString()).isEqualTo("2031-01-01");
    }
}
